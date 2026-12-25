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

Evidence for each line, and what is not proven, is in [PROOF.md](docs/PROOF.md).

### Mandatory

| Item | Status |
|---|---|
| M1 Discovery note | done |
| M2 TMS client: rate limit, retries, pagination, one write per decision | working |
| M3 Chat agent in English, Hinglish, Hindi and Tamil, with one reminder | working; on 60 unseen messages: 57% right on the first reply, 77% after one "yes", 1 wrong write ([how it was measured](docs/EVAL.md)) |
| M4 Write-back: new day, address, prepaid, return, opt-out | working |
| M5 Ops console: needs-a-person queue, filters, timeline, takeover, metrics | working |
| M6 Masked personal data, no promises, STOP | working |

### Good to have

| Item | Status |
|---|---|
| G1 Eval harness on the 300 sample conversations | working |
| G1 Cost per rescue in rupees | an estimate at list prices, see below |
| G2 Per-brand tone, actions and languages | working; no brand is restricted by default |

### Bonus

| Item | Status |
|---|---|
| Pincode serviceability check before saving an address | working |
| Replies in Hindi and Tamil script | working |

### Not built

| Item | Why |
|---|---|
| Outbound voice call | privacy: [a spoken address would reach a third party](ARCHITECTURE.md#trade-offs) |
| Real WhatsApp | no paid account |
| Delivery results | the sandbox reports none |

## The live feed and its limits

The app reads the sandbox's list of failed deliveries and opens a chat for each new one. There is no SMS or
WhatsApp here, so that opening message is only recorded and shown in the console.

- It reads the list every 5 minutes, for the one sandbox key in its settings, and leaves a new failure 60 seconds.
  A chat therefore starts 1 to 6 minutes after the failure.
- At most 5 chats start per round, about 60 an hour.
- A failure more than 60 minutes old is skipped, and the console says nothing about it. After a burst of more than
  about 60 in an hour, or an hour's outage, the rest are never contacted: they are only in the TMS's own list.
- One shipment gets one feed chat, also after a restart.

A real rollout would need a stored queue in place of the 60-minute window.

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
- [Code tour](docs/CODE_TOUR.md)
- [Discovery note](docs/discovery.md)
- [How understanding is measured](docs/EVAL.md)
- [AI usage log](docs/AI_USAGE.md)
- [Performance measurements](docs/PERF.md)
- [Build plan](docs/PLAN.md)
