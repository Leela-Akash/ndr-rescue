# NDR Rescue

A chat agent that rescues failed cash-on-delivery deliveries and writes the result back to the
transport system (Dellivery TMS sandbox). India AI Open, Round 2.

## Feature status

| Feature | Status |
|---|---|
| Grader endpoints `/api/eval/conversations` | working |
| TMS client: rate limit, retries, one write per customer decision, resume after restart | working |
| Reschedule | working |
| Address, prepaid, return, opt-out; Hinglish, Hindi, Tamil; masking | working, limits in [EVAL](docs/EVAL.md) |
| Ops console: list, filters, chat view, takeover, metrics. Login `ops` (`CONSOLE_PASSWORD`) or `demo` / `rescue-demo` (masked) | working |
| Demo chat page at `/` (needs `TMS_API_KEY`) | working |
| NDR feed (every 5 min, needs `TMS_API_KEY`) and one reminder | working |
| Per-brand tone, allowed actions and languages (`app.brands` in application.yml) | working |
| Cost per rescue in rupees on the console (estimate at list prices) | working |

## Run locally

Needs JDK 21 and a Postgres database.

```
cp .env.example .env      # fill in the values
set -a; . ./.env; set +a  # bash; on Windows set the same variables in your shell
mvn spring-boot:run
```

Tests need no database or network (embedded Postgres, fake TMS): `mvn test`.
Real-sandbox check: `mvn test -Dsandbox=true -Dtest=SandboxSmokeTest` (uses `TMS_API_KEY` from `.env`).

## Deploy (Render free, Docker)

Environment variables: `DATABASE_URL`, `APP_SECRET`, `EVAL_ENABLED=true`. Health check path: `/health`.
An external cron pings `/health` every 10 minutes; it never touches the database.

## Documents

- [Discovery note](docs/discovery.md)
- [Build plan](docs/PLAN.md)
- [Measurements](docs/PERF.md)
- [How understanding is measured](docs/EVAL.md)
- [AI usage log](docs/AI_USAGE.md)

## Cost per rescue

Shown on the console: (model tokens + messages sent) / rescued shipments. It is an estimate for a real rollout; the demo runs on free tiers and costs nothing. Assumptions, all in `application.yml`:

- Groq list prices from <https://console.groq.com/docs/models>, checked 24 Dec 2026.
- ₹92 to the dollar (about the mid-December 2026 rate).
- ₹0.115 per outbound message, the WhatsApp utility rate for India as reported by third parties. Not checked against Meta's own rate card.
- Hosting and database are left out. Model tokens are counted from 24 Dec 2026 onwards.
