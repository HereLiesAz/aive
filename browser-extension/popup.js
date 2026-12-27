// Sends one chat site's cookies to Aive on this computer, only when Send is pressed. Aive says which site it is waiting for; the manifest
// limits which sites can be read at all. Nothing is stored here.
"use strict";

// Firefox names the extension API `browser`, Chromium browsers `chrome`; both return promises under manifest version 3.
const api = globalThis.browser ?? globalThis.chrome;

const say = (words) => { document.getElementById("said").textContent = words; };

async function send() {
  const match = /^(\d{2,5})-([0-9a-f]{32})$/.exec(document.getElementById("code").value.trim());
  if (!match) return say("That is not a pairing code.");
  const [, port, token] = match;
  const base = `http://127.0.0.1:${port}`;
  const headers = { Authorization: `Bearer ${token}` };
  const asked = await fetch(`${base}/wanted`, { headers });
  if (!asked.ok) return say("Aive refused the code. Start again in Aive.");
  const wanted = await asked.json();
  const cookies = [];
  for (const url of wanted.cookieUrls) {
    for (const { name, value } of await api.cookies.getAll({ url })) cookies.push({ name, value });
  }
  const sent = await fetch(`${base}/session`, { method: "POST", headers, body: JSON.stringify({ cookies }) });
  say(sent.ok ? `Aive has your ${wanted.name} sign-in.` : await sent.text());
}

document.getElementById("send").addEventListener("click", () => send().catch(() => say("Aive is not waiting. Start again in Aive.")));
