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
| Brand settings, cost per rescue | planned (phase C) |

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
