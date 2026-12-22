# NDR Rescue - build plan (approved 22 Dec 2026, revision 2)

Submit: **Sat 26 Dec 2026, evening** (portal says 27 Dec 11:59 PM, rules page says 26 Dec; we use the earlier date).
Live link must stay up until 31 Jan 2027. Solo build, public repo, commits across the days.

## 1. Scoring map (100 core + up to 30 bonus, capped at 100)

| Area | Pts | Delivered by |
|---|---|---|
| Discovery and scoping (M1) | 10 | `docs/discovery.md`, drafted Wed, finalised Sat |
| TMS integration (M2) | 15 | rate limiter, retries, paging, per-decision idempotency, verify step |
| Conversation agent (M3) | 20 | state machine, LLM intent reading, code-owned actions, 4 languages |
| Write-back and timeline (M4) | 15 | decisions outbox, per-shipment timeline |
| Ops console (M5) | 15 | live list, filters, conversation view, takeover, metrics, Sync now |
| Safety (M6) | 10 | masker, llm_audit, templates for promises, STOP opt-out |
| Engineering | 15 | deploy, README, ARCHITECTURE, tests, eval report |
| Bonus | +30 | pincode serviceability check, Hindi and Tamil script replies. No voice call |

## 2. Stack (final)

- Java 21, Spring Boot 3, Spring `JdbcClient` + Flyway (no JPA: explicit SQL is easier to explain and to lock rows for the outbox).
- React + Vite + TypeScript, built and served as static files by the same Spring Boot container (one origin, no CORS).
- PostgreSQL on Neon free, region `aws-ap-southeast-1` (Singapore). Neon has no Mumbai region.
- Cloud Run in `asia-southeast1` (Singapore), same region as the database, because every request runs several queries. Mumbai would add a cross-region hop on each query.
- LLM: Claude Haiku 5.5 or Gemini Flash-Lite behind one `LlmClient` interface, chosen by a bake-off on the 200 tuning conversations. Budget: $5.
- Cloud Scheduler (2 jobs, inside the 3 free per billing account; paused jobs count too).
- Local dev: Docker Postgres 17 (Docker Desktop must be started), so Neon CU-hours are not spent on development.

## 3. Changes accepted in this revision

1. **No background threads.** Cloud Run allocates CPU only while a request is being handled, so `@Scheduled` and worker threads are unreliable.
   - Job `ndr-tick`: every 15 min, `POST /internal/tick`. It polls the TMS, starts conversations for new NDRs, sends due reminders and hand-offs, and resends PENDING decisions with their saved key.
   - The endpoint verifies the Google OIDC token itself (issuer, audience = service URL, email = the Scheduler service account), because the service is public for the graders.
   - Job `ndr-warm`: every 5 min, `GET /health`. It is not needed once `min-instances=1` is on.
   - No Cloud Run health probes: the docs say any probe forces instance-based billing.
   - Eval hook: the TMS write and the verify `GET` run inside the request, before the reply is returned. No work happens after the response.
2. **Neon.** Poll about every 15 min, plus a **Sync now** button (`POST /api/admin/sync`, same code path as the tick, one call per 30 s). CU-hours are recalculated in section 5.
3. **`/health`, not `/healthz`.** Cloud Run docs reserve some paths ending in `z`. `/health` does not touch the database, so Neon can sleep.
4. **Understanding pipeline** (code decides every action):
   1. Code first: STOP/opt-out lexicon (4 languages), pincodes (6-digit, 5-digit flagged, native digits normalised), dates and slots (relative day words, IST, today to +3, no Sunday), address parsing.
   2. Everything else: the LLM reads intent from **masked text**, JSON-schema output (`intent`, `confidence`, `language`). Rules (lexicon) are the fallback on timeout, 429, invalid JSON or low confidence.
   3. The state machine, not the model, picks the action, checks brand-allowed actions, and blocks writes after RTO or opt-out.
   4. Confirmations and anything that could be read as a promise (refund, discount, free delivery, delivery time) are templates in 4 languages. In v1 the LLM never writes customer-facing text.
5. **Address-waiting state.** If the message has address content (a pincode-like number, a house marker with digits, a landmark marker, or the parser extracted any field) it is handled locally and never leaves our servers. If it has none (a question, a refusal, a topic change) the **masked** text goes to the LLM for intent. Residual risk: an address fragment with no such signal could be classed as "no address content". Mitigations: the detector leans towards "address", masking removes digits and NDR name/address tokens, messages are capped at 160 chars, and `llm_audit` stores exactly what was sent.
6. **Eval split.** The 300 conversations are split 200 tune / 100 holdout, stratified by (action, language), fixed seed, ids committed in `eval/split.json`. Prompts and lexicons are tuned on the 200 only. The 100 are run at milestones. Both scores are reported in the README.
7. **Wed 23 must end** with one English reschedule working through `POST /api/eval/conversations` and `POST /api/eval/conversations/{id}/messages` on the live Cloud Run URL. The rules fallback is enough for this if the LLM key is not ready.
8. **Commit after every working step** (build and tests green), conventional commit messages, local until the GitHub repo exists.

## 4. Design rules that came from probing the TMS

- **Idempotency key = one UUID per customer decision.** Insert the `decisions` row (state PENDING, key = row id) in the same transaction as the conversation update, before calling the TMS. Retries reuse that key. A changed mind creates a new decision and a new key. Keys are global per tenant, so never derive them from AWB, action or payload.
- **Verify every write.** The TMS returns 200 with the first answer when a key is reused with a different body, and replays return the cached answer. After each write, `GET /v1/shipments/{awb}` and compare `awb` and the payload. A mismatch marks the decision FAILED and flags the desk.
- **We own the state machine.** The TMS has no guard: a reattempt after `RTO_CONFIRMED` flips the status back, and two prepaid writes log two payment links.
- **Enforce what the TMS does not:** landmark required, city and pincode consistent, city taken from the NDR record, 6-digit pincode plus `/v1/pincodes` serviceability check.
- **Limiter:** one token bucket per API key, 30 per rolling 60 s. Read `retry-after` case-insensitively (the TMS sends it lowercase). Interactive and eval requests get reserved tokens ahead of polling. Cloud Run `max-instances=1` keeps the limiter correct.
- **Retry:** 5xx and timeouts with exponential backoff and jitter (GETs failed about 5% of the time in probes).
- **Dates:** compute "today" in IST, parse the allowed range from the 422 `BAD_DATE` message as server truth.
- **Still to probe:** a Sunday inside the window (24 Dec, when 27 Dec is in range), the IST/UTC midnight boundary, and webhooks (skipped, we poll).

## 5. Neon CU-hours, 23 Dec to 31 Jan (recalculated)

Facts (Neon docs, read 22 Dec): free plan 100 CU-hours per project per billing period; metering is per second of running time times CU size; scale-to-zero after a fixed 5 minutes idle; suspended compute accrues nothing; at the limit compute is suspended until the next period. **Not documented:** the free-plan minimum CU (the size table starts at 0.25), whether idle pooled connections count as activity, and whether the period is a calendar month or anchored to signup.

Assumptions: a tick every 15 min wakes the compute; it then stays active about 5 min idle timeout plus about 20 s of work, so about 5.3 min per tick, 96 ticks a day = **8.5 h/day**. Add up to 1 h/day for Sync now, console use and test traffic: **9.5 h/day**.

| Minimum CU | CU-h per day | Per 31-day period | Verdict |
|---|---|---|---|
| 0.25 | 2.1 to 2.4 | 66 to 74 | fits, 26 to 34 CU-h spare |
| 0.5 | 4.3 to 4.8 | 132 to 147 | **runs out around day 21 to 23** |
| 1.0 | 8.5 to 9.5 | 264 to 295 | runs out around day 11 |

The whole window is 40 days, but the counter resets each period, so 31 days is the number that matters either way.

Actions:
- On project creation, read the autoscaling minimum in the Neon console and the reset date (`consumption_period_start`, via the API or the Billing page). If the minimum is above 0.25, switch to **adaptive polling**: every 15 min from 08:00 to 22:00 IST, hourly overnight (about 66 ticks, 5.8 active h/day, 1.45 CU-h/day at 0.25 CU).
- Hikari pool: `minimumIdle=0`, short `idleTimeout`, no keepalive queries, no DB check in `/health`.
- Verify on Day 1: watch "compute active time" in the Neon console for a few ticks and compare with the table.
- Check the console weekly until 31 Jan.

## 6. Architecture

```
Cloud Scheduler --OIDC--> /internal/tick --+
Console "Sync now" ------> /api/admin/sync-+--> TMS poller --> cases
Eval hook / web chat --> conversation engine (code rules -> LLM on masked text -> state machine -> templates)
                              |                                        |
                              v                                        v
                       decisions outbox  --> TMS client (limiter, retry, idempotency, verify) --> TMS sandbox
                              |
                              v
                 timeline_events, messages, llm_audit  --> ops console (React, same container)
```

Data model: `cases`, `conversations`, `messages`, `decisions`, `timeline_events`, `opt_outs`, `llm_audit`, `brand_config`, `tms_call_log`, `eval_runs`.
Console login: one seeded desk user and one admin from environment variables; test logins listed in the README.

## 7. Daily plan

| Day | Done when | Points |
|---|---|---|
| Wed 23 | Spring Boot skeleton, Flyway schema, TMS client core, decisions outbox, eval endpoints (exact paths and payloads), English reschedule through both endpoints **on the live URL** (Cloud Run + Neon), `/health`, first Scheduler job, `docs/discovery.md` draft | TMS 15, write-back (part), discovery 10, engineering (part) |
| Thu 24 | Fake-TMS resilience tests (500s, 429, lost response, silent-drop), all 5 reasons, 4-language templates, masker and LLM client, address parser and pincode check, STOP, abuse, off-topic, no-promise, reminder and hand-off, gold harness on tune split, LLM bake-off, Sunday probe | Agent 20, safety 10 |
| Fri 25 | Poller and Sync now, console (live list, filters, conversation view, takeover, timeline, metrics, ₹ per rescue), WhatsApp-style chat UI, holdout run | Console 15, write-back 15 |
| Sat 26 | Per-brand config, README (setup, `.env.example`, test logins, feature status, AI usage log), ARCHITECTURE.md, security review, incognito and cold-start check, secrets scan, `min-instances=1` if credit allows, **submit in the evening** | Engineering 15, bonus |
| Sun 27 | Buffer only | none |

## 8. Your manual steps (billing, cards and accounts are yours)

1. Start Docker Desktop (the daemon is not running).
2. GCP: create the project, enable billing, add a **budget alert** (suggest $20 with alerts at 50% and 90%), run `gcloud auth login` yourself (`! gcloud auth login`).
3. Neon: create the project in Singapore, note the minimum CU and the reset date, give me the connection string through `.env` only.
4. LLM: create the API key and the $5 limit, put the key in `.env` only.
5. GitHub: create an empty **public** repo (no `gh` CLI is installed) and give me the URL; I push only when you say so.

## 9. Local environment notes

- Default `java` is 17; JDK 21 is at `C:\Program Files\Java\jdk-21`. Set `JAVA_HOME` for builds.
- `gcloud` needs `CLOUDSDK_PYTHON=C:\Users\hp\AppData\Local\Python\pythoncore-3.12-64\python.exe`.
- `psql` is not installed (the PostgreSQL 17 folder has no `psql.exe`). Use the Docker container.
- The sandbox key lives only in `.env` (gitignored). Probe helper scripts and logs are outside the repo.

## 10. Open items

- Whether to commit `pack/` (the dataset) to the public repo. Default: do not, keep `eval/split.json` with ids only, and say in the README where to place the pack.
- Whether the LLM may ever write free text (default: no, templates only).
- Reminder delay (default 60 min, hand-off to the desk after another 60 min, both per brand, applied at the next tick).
