import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";

test("the Worker may call the relay on its own account's workers.dev", () => {
  const toml = readFileSync(new URL("../wrangler.toml", import.meta.url), "utf8");
  const top = toml.slice(0, toml.indexOf("\n["));
  assert.match(top, /^compatibility_flags = \[[^\]]*"global_fetch_strictly_public"/m);
});
