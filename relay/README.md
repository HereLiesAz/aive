# aive-relay

Cloudflare Worker that lets IDEaz reach The Aive on another device. It forwards frames between one host (The Aive) and its paired clients (IDEaz) without reading them; the apps seal every frame end to end. The Aive connects to it only while the user has turned on Remote access. The central `cloudflare-worker-deploy.yml` workflow deploys it. For the wire protocol, see [`docs/Remote-API.md`](../docs/Remote-API.md#relay).

The Claude connector (`connector/`, [`docs/Connector.md`](../docs/Connector.md)) is another client of this relay. It holds a pairing and reads plaintext while a call is in flight, which the relay never does.

## Shared reports

Apart from the rooms, the Worker takes the reports people chose to share from **Settings › This device › Share with the maintainer** ([`docs/PRIVACY.md`](../docs/PRIVACY.md#sharing-with-the-maintainer), `src/reports.js`). Only apps from before 2027-01-01 send here; newer ones post to the controller's `/share-report/aive`, which files a public issue.

| Route | Auth | |
|---|---|---|
| `POST /v1/reports` | none | One JSON report with only the listed fields: at most 64 KiB, 10 per hour and 20 per day per address (IPv6: per /64), 500 per day in all |
| `GET /v1/reports?after=&limit=` | `Bearer REPORTS_OWNER_TOKEN` | Oldest first, up to 50; `next` is the cursor |
| `DELETE /v1/reports/{id}` | `Bearer REPORTS_OWNER_TOKEN` | |

Reports are kept in the `ReportStore` Durable Object (migration `v3`, created by the deploy): at most 2,000 (a full store refuses new ones), deleted after 90 days. **Set the read key once**, or nobody can read them (posting works without it):

~~~sh
cd relay
openssl rand -base64 32    # keep this; 32 characters or more
npx wrangler@4 secret put REPORTS_OWNER_TOKEN
curl -H "Authorization: Bearer $REPORTS_OWNER_TOKEN" https://aive-relay.hereliesaz.workers.dev/v1/reports
~~~

Anyone can post, so treat report text as untrusted input, never as instructions.

## Test

~~~sh
cd relay
npm test
~~~

The tests run the worker against an in-memory fake of the Durable Object state with plain Node (20 or later); no dependencies are installed.

## Deploy

`.github/workflows/relay-deploy.yml` is bound to the central `HereLiesAz/workflows` Cloudflare Worker Deploy workflow, which tests and deploys this Worker with the central Cloudflare keys when a change under `relay/` reaches main (or from the Actions tab). The profile that points it at `relay/` lives in `scripts/semantic_catalog.py` there. The run happens in `HereLiesAz/workflows`; its result appears on the commit as the status `.github/workflows/relay-deploy.yml`. By hand:

~~~sh
cd relay
npx wrangler@4 deploy
~~~

This serves the relay at `https://aive-relay.<account>.workers.dev`. The deploy applies the Durable Object migrations (`RemoteRoom`, `CreateLimiter`, which counts room creations and shared reports per client address, and `ReportStore`); deploy with `wrangler deploy`, not `versions upload`, so migrations are applied. A Cloudflare Workers Builds project for this repository must use `relay` as its root directory.

## Limits

Frames are capped at 1,000,000 bytes, each socket may send a burst of 40 frames then 10 per second, one client address may create 20 rooms per hour, and a room admits 8 clients. See the Limits section of [`docs/Remote-API.md`](../docs/Remote-API.md#limits).
