# NDR Rescue

[![CI](https://github.com/Leela-Akash/ndr-rescue/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/Leela-Akash/ndr-rescue/actions/workflows/ci.yml)

A chat agent that rescues failed cash-on-delivery deliveries and writes the result back to the
transport system (Dellivery TMS sandbox). India AI Open, Round 2.

**Live:** <https://ndr-rescue-85co.onrender.com> (`/health` shows the commit that is running)

![The ops console with a needs-a-person queue and results (demo data)](docs/screenshots/console.png)

| Customer chat, with what was saved in the TMS | One chat in the console |
|---|---|
| ![Customer chat (demo data)](docs/screenshots/customer.png) | ![Chat and timeline (demo data)](docs/screenshots/chat.png) |

Screenshots are from a local copy with made-up demo data.

## What it is and why it matters

When a cash-on-delivery parcel cannot be delivered, someone has to call the customer before the courier
sends it back, and every return is paid for twice with nothing sold. This app messages the customer as
soon as the failure appears, understands English, Hinglish, Hindi and Tamil, and writes the answer into the
courier's system exactly once, even when that system is slow or loses a reply. A person sees what needs
them and can take over any chat.

## Two-minute guide for judges

1. Open the live link, then **Customer chat**. Press "Start a failed delivery", then the example "Book a day".
   The panel beside the chat shows what was saved in the TMS.
2. Try "Ask a discount", "Pincode we do not serve", and a Hindi or Tamil example.
3. Press "Open this chat in the ops console" (`demo` / `rescue-demo`), then "Take over", and reply as the desk.
4. Open **Console**: results, then who needs a person ("Mark as handled" clears one), search and filters.
5. In a new chat tap "Stop": one confirmation, then silence.

The first page load can take about 45 seconds if the free server is asleep.

## Test logins

| Page | Login |
|---|---|
| `/` guide and `/chat.html` customer demo chat | none |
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
| Bonus: outbound voice call | left out on purpose, for privacy: browser speech recognition would send a spoken address to a third party ([trade-off](ARCHITECTURE.md#trade-offs)) |
| English, Hinglish, Hindi, Tamil | working; last unseen set scored 83.3% on the first message, 90% after one "yes" (before the final two fixes), weak points in [EVAL](docs/EVAL.md) |
| PII masking in model prompts and logs | working |
| Ops console: needs-a-person queue, search, filters, chat beside a plain-language timeline, human takeover, metrics, self-refresh; fits a phone | working |
| Guide page with cached demo counts, example buttons on the demo chat, read-only brand settings | working |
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
