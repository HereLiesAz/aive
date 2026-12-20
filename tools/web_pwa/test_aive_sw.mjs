// Run: node --test tools/web_pwa/test_aive_sw.mjs
import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync, existsSync } from "node:fs";
import vm from "node:vm";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const resources = join(here, "..", "..", "webApp", "src", "webMain", "resources");
// Load the worker as a plain script, as a browser does; its module.exports guard hands back the helpers.
const sandbox = { URL, module: { exports: {} } };
vm.runInNewContext(readFileSync(join(resources, "aive-sw.js"), "utf8"), sandbox);
const { shouldCache, CACHE_PREFIX, CACHE_NAME } = sandbox.module.exports;
const origin = "https://example.test";

test("keeps same-origin GETs", () => {
  assert.equal(shouldCache(`${origin}/app/aive.js`, "GET", null, origin), true);
  assert.equal(shouldCache(`${origin}/app/`, "GET", null, origin), true);
});

test("refuses other origins, methods, ranges, model files and bad URLs", () => {
  assert.equal(shouldCache("https://api.other.test/v1/chat", "GET", null, origin), false);
  assert.equal(shouldCache(`${origin}/app/x`, "POST", null, origin), false);
  assert.equal(shouldCache(`${origin}/app/x`, "GET", "bytes=0-9", origin), false);
  assert.equal(shouldCache(`${origin}/models/m.ONNX`, "GET", null, origin), false);
  assert.equal(shouldCache(`${origin}/models/m.gguf`, "GET", null, origin), false);
  assert.equal(shouldCache("not a url", "GET", null, origin), false);
});

test("the cache name carries the prefix old caches are deleted by", () => {
  assert.ok(CACHE_NAME.startsWith(CACHE_PREFIX));
});

test("the page registers the worker and the manifest icons are named", () => {
  assert.match(readFileSync(join(resources, "startup.js"), "utf8"), /register\("aive-sw\.js"\)/);
  const manifest = JSON.parse(readFileSync(join(resources, "manifest.webmanifest"), "utf8"));
  assert.ok(manifest.icons.length >= 2);
  assert.ok(existsSync(join(resources, "startup.js")));
});
