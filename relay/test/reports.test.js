// The shared-report routes against an in-memory fake of the Durable Object storage: `npm test` (Node 20+).
import assert from "node:assert/strict";
import { test } from "node:test";

import {
  MAX_BUG_CHARS,
  MAX_REPORTS_PER_DAY,
  MAX_REPORTS_PER_SOURCE_PER_DAY,
  MAX_REPORTS_PER_WINDOW,
  MAX_REPORT_BYTES,
  MAX_STORED_REPORTS,
  REPORT_TTL_MILLIS,
  REPORT_WINDOW_MILLIS,
  sourceOf,
  validateReport,
} from "../src/reports.js";
import worker, { CreateLimiter, ReportStore } from "../src/worker.js";

const OWNER = "owner-token-0123456789-abcdefghijklmnop";

function fakeState() {
  const data = new Map();
  const state = {
    data,
    alarmAt: null,
    storage: {
      async get(key) {
        return data.get(key);
      },
      async put(key, value) {
        if (typeof key === "object") for (const [k, v] of Object.entries(key)) data.set(k, v);
        else data.set(key, value);
      },
      async delete(keys) {
        for (const key of [].concat(keys)) data.delete(key);
      },
      async deleteAll() {
        data.clear();
      },
      async list({ prefix = "", startAfter, end, limit = Infinity } = {}) {
        const keys = [...data.keys()]
          .filter((k) => k.startsWith(prefix) && (!startAfter || k > startAfter) && (!end || k < end))
          .sort()
          .slice(0, limit);
        return new Map(keys.map((k) => [k, data.get(k)]));
      },
      async setAlarm(at) {
        state.alarmAt = at;
      },
      async getAlarm() {
        return state.alarmAt;
      },
    },
  };
  return state;
}

function namespace(Type) {
  const objects = new Map();
  return {
    objects,
    idFromName: (name) => name,
    get(name) {
      if (!objects.has(name)) {
        const state = fakeState();
        objects.set(name, { state, object: new Type(state) });
      }
      const { object } = objects.get(name);
      return { fetch: (...args) => object.fetch(...args) };
    },
  };
}

const makeEnv = (extra = {}) => ({ LIMITER: namespace(CreateLimiter), REPORTS: namespace(ReportStore), REPORTS_OWNER_TOKEN: OWNER, ...extra });

const report = (extra = {}) => ({
  schema: 1,
  appVersion: "0.92.5.1",
  platform: "android",
  recall: [{ origin: "lineage", sizeLevel: "summary", uptake: "used", outcome: "passed", count: 3 }],
  ...extra,
});

const call = (env, method, path, { body, token, ip = "192.0.2.1" } = {}) => {
  const headers = { "CF-Connecting-IP": ip };
  if (token) headers.Authorization = `Bearer ${token}`;
  return worker.fetch(new Request(`https://relay.test${path}`, { method, headers, body }), env);
};

const post = (env, value = report(), options = {}) =>
  call(env, "POST", "/v1/reports", { body: typeof value === "string" ? value : JSON.stringify(value), ...options });

const list = async (env, query = "") => (await call(env, "GET", `/v1/reports${query}`, { token: OWNER })).json();

test("a report is stored without the client address and only the owner reads and deletes it", async () => {
  const env = makeEnv();
  assert.equal((await post(env, report({ bugReports: ["the chat froze"] }))).status, 201);
  assert.equal((await call(env, "GET", "/v1/reports")).status, 401);
  assert.equal((await call(env, "GET", "/v1/reports", { token: "x".repeat(43) })).status, 401);
  const page = await list(env);
  assert.equal(page.reports.length, 1);
  assert.deepEqual(page.reports[0].report.bugReports, ["the chat froze"]);
  assert.ok(!JSON.stringify([...env.REPORTS.objects.get("reports").state.data]).includes("192.0.2.1"));
  const id = page.reports[0].id;
  assert.equal((await call(env, "DELETE", `/v1/reports/${id}`)).status, 401);
  assert.equal((await call(env, "DELETE", `/v1/reports/${id}`, { token: OWNER })).status, 204);
  assert.equal((await list(env)).reports.length, 0);
});

test("without an owner secret nothing can be read", async () => {
  for (const secret of [undefined, "", "short"]) {
    const env = makeEnv({ REPORTS_OWNER_TOKEN: secret });
    assert.equal((await post(env)).status, 201);
    assert.equal((await call(env, "GET", "/v1/reports", { token: secret || "anything" })).status, 401);
  }
});

test("only the listed fields are accepted", async () => {
  const env = makeEnv();
  for (const bad of [
    "not json",
    report({ schema: 2 }),
    report({ deviceId: "abc" }),
    report({ platform: "toaster" }),
    report({ recall: [{ origin: "a memory about Sam", sizeLevel: "tag", uptake: "used", outcome: "passed", count: 1 }] }),
    report({ recall: [{ origin: "lineage", sizeLevel: "tag", uptake: "used", outcome: "passed", count: 1, text: "secret" }] }),
    report({ recall: [] }),
    report({ bugReports: ["x".repeat(MAX_BUG_CHARS + 1)] }),
    report({ bugReports: Array(6).fill("x") }),
  ]) {
    assert.equal((await post(env, bad, { ip: `198.51.100.${Math.random()}` })).status, 400, JSON.stringify(bad).slice(0, 80));
  }
  assert.equal(validateReport(report()).recall[0].count, 3);
});

test("an oversized report is refused", async () => {
  const env = makeEnv();
  assert.equal((await post(env, "x".repeat(MAX_REPORT_BYTES + 1))).status, 413);
});

test("one address is limited, another is not", async () => {
  const env = makeEnv();
  for (let i = 0; i < MAX_REPORTS_PER_WINDOW; i++) assert.equal((await post(env)).status, 201);
  assert.equal((await post(env)).status, 429);
  assert.equal((await post(env, report(), { ip: "192.0.2.2" })).status, 201);
});

test("everyone together is limited per day", async () => {
  const env = makeEnv({ LIMITER: undefined });
  for (let i = 0; i < MAX_REPORTS_PER_DAY; i++) assert.equal((await post(env)).status, 201);
  assert.equal((await post(env)).status, 429);
});

test("listing pages oldest first", async () => {
  const env = makeEnv();
  for (let i = 0; i < 3; i++) await post(env, report({ bugReports: [`n${i}`] }));
  const first = await list(env, "?limit=2");
  assert.equal(first.reports.length, 2);
  const rest = await list(env, `?limit=2&after=${first.next}`);
  assert.equal(rest.reports.length, 1);
  assert.equal(rest.next, null);
});

test("old reports expire and a full store refuses new ones", async () => {
  const env = makeEnv();
  await post(env);
  const { state, object } = env.REPORTS.objects.get("reports");
  const old = `${String(Date.now() - REPORT_TTL_MILLIS - 1000).padStart(13, "0")}-${"0".repeat(16)}`;
  state.data.set(`r:${old}`, { id: old, receivedAt: 0, report: report() });
  state.data.set("count", 2);
  await object.alarm();
  assert.equal(state.data.get("count"), 1);
  assert.ok(!state.data.has(`r:${old}`));
  state.data.set(`r:${old}`, { id: old });
  state.data.set("count", MAX_STORED_REPORTS);
  assert.equal((await post(env)).status, 429);
  assert.ok(state.data.has(`r:${old}`), "what was not read is not pushed out");
  assert.equal(state.data.get("count"), MAX_STORED_REPORTS);
});

test("a later report does not push the scheduled cleanup back", async () => {
  const state = fakeState();
  const object = new ReportStore(state);
  await object.add(report());
  state.alarmAt = 1;
  await object.add(report());
  assert.equal(state.alarmAt, 1);
});

test("one source has a daily share, and an IPv6 host cannot get more by changing its low bits", async (t) => {
  let now = Date.now();
  t.mock.method(Date, "now", () => now);
  const env = makeEnv();
  let accepted = 0;
  for (let hour = 0; hour < 5; hour++) {
    for (let i = 0; i < MAX_REPORTS_PER_WINDOW; i++) {
      if ((await post(env, report(), { ip: `2001:db8:1:2::${hour}${i}` })).status === 201) accepted++;
    }
    now += REPORT_WINDOW_MILLIS + 1;
  }
  assert.equal(accepted, MAX_REPORTS_PER_SOURCE_PER_DAY);
  assert.equal((await post(env, report(), { ip: "2001:db8:1:3::1" })).status, 201, "another network is not affected");
  assert.equal(sourceOf("2001:0db8::1"), sourceOf("2001:db8:0:0:9:9:9:9"));
  assert.equal(sourceOf("192.0.2.1"), "192.0.2.1");
});
