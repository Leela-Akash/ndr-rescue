> Original build plan, kept for history.

# NDR Rescue - build plan (revision 5, 23 Dec 2026)

Replaces revision 4 (see git history). Approved on 23 Dec with a zero budget.

Deadline: **26 Dec 11:59 PM IST** (rules page). Live link must stay up until 31 Jan 2027.

## Decisions

- **Zero cost, no card.** LLM is Groq free tier only; no Anthropic, Google or Azure.
- Java 21, Spring Boot 3.5, `JdbcClient` + Flyway, Thymeleaf with a little JavaScript (no React).
- Render free (Docker, Singapore), pinged every 10 min by cron-job.org on `GET /health`.
  January needs 744 of 750 free hours: **no other free service in the Render workspace.**
- Neon free (Singapore).
- All state in Postgres; unfinished TMS writes resume on startup. The image stays portable.

## Understanding (Phase B)

Java rules answer clear messages in English, Hinglish, Hindi and Tamil. Groq is called only when
rules are unsure, on masked text, returning labels only. Fallback:
`gpt-oss-120b -> qwen3.8-27b -> gpt-oss-20b -> rules -> clarifying question`. A 429 never fails or
hangs a reply. Unit tests use a fake LLM. Eval results are cached and runs spread over days.
Rules-only accuracy on held-out and reworded messages is reported. Address messages never go to the LLM.

## When we write to the TMS

| Situation | Behaviour |
|---|---|
| STOP | write now |
| Reschedule with a clear, valid day and slot | write now, state it, accept a change |
| Complete valid address, or explicit pay-online request | write now |
| Return (RTO) | wait for yes, or a second insistence |
| Guessed, partial or unclear | ask first |

## Write safety

One UUID per customer decision, stored with the frozen request body before the call, reused only for
retries. Success means the TMS timeline shows the decision reference. One unsettled decision per
shipment.

## Neon compute hours

`/health` never touches the database. The feed check compares the TMS list with what is in memory and
opens the database only for new work. Each wake costs the activity plus 5 idle minutes.
January = 31 days x hours awake per day x 0.25 CU: idle 0.5 h/day = 4 CU-h, normal 2.5 h/day = 19,
heavy 8 h/day = 62. Limit 100. Assumes a 0.25 CU minimum: check in the console and weekly after.

## Phases

| Phase | When | Proof |
|---|---|---|
| A | 24 Dec | deploy, TMS client, safe writes, English reschedule on the live eval endpoints, discovery note |
| B | 25 Dec | all outcomes, four languages, STOP, masking, Groq fallback, eval harness, pincode check |
| C | 26 Dec by 4 PM | feed, one reminder, console, takeover, metrics, brand settings, cost per rescue |
| D | 26 Dec by 10 PM | hardening, README, ARCHITECTURE, rehearsal, owner submits |

## Working rules

Tests first, then review agents, then commit. Stop after each phase with proof. `pack/` and `.env`
are never committed; check before every push. Keep `docs/AI_USAGE.md` current. Customer replies are
templates only. Measurements go in `docs/PERF.md`.
