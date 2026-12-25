/**
 * Reports that a person chose to share with the maintainer (docs/PRIVACY.md, "Sharing with the maintainer").
 * Anyone may post one (the app holds no secret); only the owner, with `REPORTS_OWNER_TOKEN`, may read or
 * delete them. They are kept in one Durable Object, bounded in size, number and age. The client address
 * is used only for rate limiting and is never stored with a report.
 */

import { bearerToken, countCreate, sha256Hex, timingSafeEqual } from "./protocol.js";

/** Upper bound on one report, in UTF-8 bytes. */
export const MAX_REPORT_BYTES = 64 * 1024;

/** Reports one source (an IPv4 address or an IPv6 /64) may post per [REPORT_WINDOW_MILLIS]. */
export const MAX_REPORTS_PER_WINDOW = 10;
export const REPORT_WINDOW_MILLIS = 60 * 60 * 1000;

/** Reports one source may post per day, so a few of them cannot use up everyone's day. */
export const MAX_REPORTS_PER_SOURCE_PER_DAY = 20;

/** Reports accepted from everyone per day, which bounds what a flood can write. */
export const MAX_REPORTS_PER_DAY = 500;
export const DAY_MILLIS = 24 * 60 * 60 * 1000;

/** Reports held at once (a full store refuses new ones, so a flood cannot push out what has not been read) and for how long. */
export const MAX_STORED_REPORTS = 2000;
export const REPORT_TTL_MILLIS = 90 * DAY_MILLIS;

export const MAX_RECALL_ROWS = 200;
export const MAX_IMPROVEMENT_ROWS = 100;
export const MAX_BUG_REPORTS = 5;
export const MAX_BUG_CHARS = 2000;

/** An owner token shorter than this is treated as not set. */
export const MIN_OWNER_TOKEN_CHARS = 32;

const SLUG = /^[a-z0-9_-]{1,32}$/;
const VERSION = /^[A-Za-z0-9.+_-]{1,32}$/;
const PLATFORMS = ["android", "desktop"];
export const REPORT_ID = /^\d{13}-[0-9a-f]{16}$/;
const PREFIX = "r:";
/** The most keys one Durable Object `delete` call takes. */
const DELETE_BATCH = 128;

const isObject = (value) => value !== null && typeof value === "object" && !Array.isArray(value);
const onlyKeys = (value, keys) => Object.keys(value).every((key) => keys.includes(key));
const isCount = (value) => Number.isSafeInteger(value) && value >= 0;

/** [rows] as count rows with exactly the slug fields [names] and a count, or null when any row is not one. */
function countRows(rows, names, max) {
  if (rows === undefined) return [];
  if (!Array.isArray(rows) || rows.length > max) return null;
  const out = [];
  for (const row of rows) {
    if (!isObject(row) || !onlyKeys(row, [...names, "count"]) || !isCount(row.count)) return null;
    if (!names.every((name) => typeof row[name] === "string" && SLUG.test(row[name]))) return null;
    out.push({ ...Object.fromEntries(names.map((name) => [name, row[name]])), count: row.count });
  }
  return out;
}

/**
 * The report in [value] rebuilt from its allowed fields, or null when it has any other field or a value out
 * of bounds. The only free text is `bugReports`, which the app redacts before showing and sending it.
 */
export function validateReport(value) {
  if (!isObject(value) || value.schema !== 1) return null;
  if (!onlyKeys(value, ["schema", "appVersion", "platform", "recall", "improvements", "bugReports"])) return null;
  if (typeof value.appVersion !== "string" || !VERSION.test(value.appVersion)) return null;
  if (!PLATFORMS.includes(value.platform)) return null;
  const recall = countRows(value.recall, ["origin", "sizeLevel", "uptake", "outcome"], MAX_RECALL_ROWS);
  const improvements = countRows(value.improvements, ["source", "kind", "status"], MAX_IMPROVEMENT_ROWS);
  if (recall === null || improvements === null) return null;
  const bugReports = value.bugReports ?? [];
  if (!Array.isArray(bugReports) || bugReports.length > MAX_BUG_REPORTS) return null;
  if (!bugReports.every((text) => typeof text === "string" && text.length > 0 && text.length <= MAX_BUG_CHARS)) return null;
  if (!recall.length && !improvements.length && !bugReports.length) return null;
  return { schema: 1, appVersion: value.appVersion, platform: value.platform, recall, improvements, bugReports };
}

async function isOwner(request, env) {
  const expected = env.REPORTS_OWNER_TOKEN;
  if (typeof expected !== "string" || expected.length < MIN_OWNER_TOKEN_CHARS) return false;
  const given = bearerToken(request);
  return given !== "" && timingSafeEqual(await sha256Hex(given), await sha256Hex(expected));
}

/** What a report's rate limit is counted against: an IPv4 address, or the /64 one IPv6 host can roam in. */
export function sourceOf(ip) {
  if (!ip.includes(":")) return ip;
  const [head, tail] = ip.toLowerCase().split("::");
  const left = head ? head.split(":") : [];
  const right = tail ? tail.split(":") : [];
  const groups = tail === undefined ? left : [...left, ...Array(Math.max(0, 8 - left.length - right.length)).fill("0"), ...right];
  return `${groups.slice(0, 4).map((g) => g.replace(/^0+(?=.)/, "")).join(":")}::/64`;
}

/** The body as text, or null once it passes [max] bytes; reading stops there. */
async function readCapped(request, max) {
  if (!request.body) return "";
  const decoder = new TextDecoder();
  const reader = request.body.getReader();
  let text = "";
  let size = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) return text + decoder.decode();
    size += value.byteLength;
    if (size > max) {
      await reader.cancel();
      return null;
    }
    text += decoder.decode(value, { stream: true });
  }
}

/** `/v1/reports[/{id}]`. */
export async function handleReports(request, env, id) {
  if (!env.REPORTS) return new Response("Not found", { status: 404 });
  const store = () => env.REPORTS.get(env.REPORTS.idFromName("reports"));
  if (request.method === "POST" && id === undefined) {
    if (Number(request.headers.get("Content-Length") || 0) > MAX_REPORT_BYTES) {
      return new Response("Report too large", { status: 413 });
    }
    if (env.LIMITER) {
      const ip = request.headers.get("CF-Connecting-IP") || "unknown";
      const verdict = await env.LIMITER.get(env.LIMITER.idFromName(`report:${sourceOf(ip)}`)).fetch("https://limiter/report");
      if (verdict.status === 429) return new Response("Too many reports; try again later", { status: 429 });
    }
    const text = await readCapped(request, MAX_REPORT_BYTES);
    if (text === null) return new Response("Report too large", { status: 413 });
    let report;
    try {
      report = validateReport(JSON.parse(text));
    } catch {
      report = null;
    }
    if (!report) return new Response("Not a report", { status: 400 });
    return store().fetch("https://reports/add", { method: "POST", body: JSON.stringify(report) });
  }
  const reading = request.method === "GET" && id === undefined;
  const deleting = request.method === "DELETE" && id !== undefined;
  if (!reading && !deleting) return new Response("Method not allowed", { status: 405 });
  if (!(await isOwner(request, env))) return new Response("Unauthorized", { status: 401 });
  if (deleting) return store().fetch(`https://reports/item/${id}`, { method: "DELETE" });
  return store().fetch(`https://reports/list${new URL(request.url).search}`);
}

/** The one instance that holds the reports, keyed by arrival time so listing is oldest first. */
export class ReportStore {
  constructor(state) {
    this.state = state;
  }

  async fetch(url, init = {}) {
    const request = typeof url === "string" ? { url, method: init.method || "GET", text: async () => init.body } : url;
    const { pathname, searchParams } = new URL(request.url);
    if (request.method === "POST" && pathname === "/add") return this.add(JSON.parse(await request.text()));
    if (request.method === "GET" && pathname === "/list") return this.list(searchParams);
    if (request.method === "DELETE" && pathname.startsWith("/item/")) return this.remove(pathname.slice("/item/".length));
    return new Response("Not found", { status: 404 });
  }

  async add(report) {
    const now = Date.now();
    let count = (await this.state.storage.get("count")) ?? 0;
    if (count >= MAX_STORED_REPORTS) return new Response("The report store is full; try again later", { status: 429 });
    const day = countCreate(await this.state.storage.get("day"), now, MAX_REPORTS_PER_DAY, DAY_MILLIS);
    if (!day.allowed) return new Response("Too many reports today; try again later", { status: 429 });
    const random = [...crypto.getRandomValues(new Uint8Array(8))].map((b) => b.toString(16).padStart(2, "0")).join("");
    const id = `${String(now).padStart(13, "0")}-${random}`;
    await this.state.storage.put({ [PREFIX + id]: { id, receivedAt: now, report }, day: day.window, count: count + 1 });
    // A later report must not push a scheduled cleanup back, or nothing would ever expire.
    if ((await this.state.storage.getAlarm()) == null) await this.state.storage.setAlarm(now + DAY_MILLIS);
    return new Response(null, { status: 201 });
  }

  /** `?after={id}&limit={1..50}`: a page, oldest first, and the cursor for the next one (null at the end). */
  async list(params) {
    const limit = Math.min(50, Math.max(1, Number(params.get("limit")) || 20));
    const after = params.get("after");
    if (after !== null && !REPORT_ID.test(after)) return new Response("Bad cursor", { status: 400 });
    const page = await this.state.storage.list({ prefix: PREFIX, limit, ...(after ? { startAfter: PREFIX + after } : {}) });
    const reports = [...page.values()];
    const next = reports.length === limit ? reports[reports.length - 1].id : null;
    return new Response(JSON.stringify({ reports, next }), { status: 200, headers: { "Content-Type": "application/json" } });
  }

  async remove(id) {
    if (!REPORT_ID.test(id) || (await this.state.storage.get(PREFIX + id)) === undefined) {
      return new Response("No such report", { status: 404 });
    }
    await this.drop([PREFIX + id], (await this.state.storage.get("count")) ?? 1);
    return new Response(null, { status: 204 });
  }

  async drop(keys, count) {
    if (!keys.length) return;
    await this.state.storage.delete(keys);
    await this.state.storage.put("count", Math.max(0, count - keys.length));
  }

  /** Deletes reports past [REPORT_TTL_MILLIS]; runs daily while any are held. */
  async alarm() {
    const now = Date.now();
    const end = PREFIX + String(Math.max(0, now - REPORT_TTL_MILLIS)).padStart(13, "0");
    const expired = await this.state.storage.list({ prefix: PREFIX, end, limit: DELETE_BATCH });
    await this.drop([...expired.keys()], (await this.state.storage.get("count")) ?? 0);
    const remaining = (await this.state.storage.get("count")) ?? 0;
    if (remaining > 0) await this.state.storage.setAlarm(now + (expired.size === DELETE_BATCH ? 1000 : DAY_MILLIS));
  }
}
