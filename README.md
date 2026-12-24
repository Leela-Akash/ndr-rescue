# NDR Rescue

A chat agent that rescues failed cash-on-delivery deliveries and writes the result back to the
transport system (Dellivery TMS sandbox). India AI Open, Round 2.

**Live:** <https://ndr-rescue-85co.onrender.com> (`/health` shows the commit that is running)

## Test logins

| Page | Login |
|---|---|
| `/` customer demo chat | none |
| `/console` ops console, demo view | `demo` / `rescue-demo` (addresses and numbers hidden; can act on demo chats only) |
| `/console` ops console, full view | `ops` / the value of `CONSOLE_PASSWORD` (not published) |
| `/api/eval/conversations` | none; the caller sends their own TMS key |

## Feature status

| Feature | Status |
|---|---|
| Grader endpoints: start a chat, send a message | working |
| TMS client: rate limit with a queue, retries, one write per customer decision, resume after restart | working |
| Reschedule, corrected address, prepaid, return, opt-out | working |
| Bonus: pincode serviceability check before an address is saved | working on the live link |
| Bonus: replies in Hindi and Tamil script | working on the live link |
| Bonus: outbound voice call | not built |
| English, Hinglish, Hindi, Tamil | working; last unseen set scored 83.3% on the first message, 90% after one "yes" (before the final two fixes), weak points in [EVAL](docs/EVAL.md) |
| PII masking in model prompts and logs | working |
| Ops console: list, filters, chat view, human takeover, metrics, shipment timeline, self-refresh; fits a phone | working |
| Returned or closed parcel: nothing but STOP is written | working |
| Demo chat page | working on the live link (checked 24 Dec); needs `TMS_API_KEY` |
| NDR feed (every 5 min) and one reminder | working on the live link (checked 24 Dec); needs `TMS_API_KEY` |
| Per-brand tone, allowed actions, languages | working; no brand is restricted by default |
| Cost per rescue in rupees | estimate at list prices, see below |
| Real WhatsApp | not built |
| Delivery results ("was it really delivered?") | not available from the sandbox |

## Set up

Needs JDK 21, Maven and a Postgres database.

```
cp .env.example .env      # fill in the values
set -a; . ./.env; set +a  # bash; on Windows set the same variables in your shell
mvn spring-boot:run       # http://localhost:10000
```

A sandbox key: `POST https://d2fx6o52qv8n2b.cloudfront.net/v1/sandbox/tenants` with `{"name":"..."}`.

Tests need no database or network (embedded Postgres, fake TMS): `mvn test`. GitHub Actions runs
them on every push. Real-sandbox check: `mvn test -Dsandbox=true -Dtest=SandboxSmokeTest`.

## Deploy (Render free, Docker)

Docker web service from this repository, health check path `/health`, the variables from
`.env.example`. Deploys are manual: **Manual Deploy > Deploy latest commit**. An external cron pings
`/health` every 10 minutes; it never touches the database.

## Cost per rescue

Shown on the console: (model tokens + messages sent) / rescued shipments. An estimate for a real
rollout; the demo runs on free tiers. Assumptions, all in `application.yml`:

- Groq list prices from <https://console.groq.com/docs/models>, checked 24 Dec 2026.
- ₹92 to the dollar (about the mid-December 2026 rate).
- ₹0.115 per outbound message, the WhatsApp utility rate for India as reported by third parties, not
  checked against Meta's own rate card.
- Hosting and database are left out. Model tokens are counted from 24 Dec 2026.

## Documents

- [Proof, requirement by requirement](docs/PROOF.md)
- [Architecture](ARCHITECTURE.md)
- [Walkthrough notes](docs/WALKTHROUGH.md)
- [Discovery note](docs/discovery.md)
- [How understanding is measured](docs/EVAL.md)
- [AI usage log](docs/AI_USAGE.md)
- [Performance measurements](docs/PERF.md)
- [Build plan](docs/PLAN.md)
