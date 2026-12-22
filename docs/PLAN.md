# NDR Rescue - build plan (revision 4, 22 Dec 2026)

Revision 4 = revision 3 plus the approval decisions (section 12) and the working rules (section 13). Revision 3 replaced revision 2 (commit 2ac085b). Reason: Google Cloud billing is blocked (error OR_BACR2_59), so hosting moves from Cloud Run to **Render free web service (Singapore)**. Cloud Run, Cloud Scheduler, OIDC and the GCP budget alert are removed.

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
| Engineering | 15 | deploy, README, ARCHITECTURE, tests, eval report, PERF numbers |
| Bonus | +30 | pincode serviceability check, Hindi and Tamil script replies. No voice call |

## 2. Stack (final)

- Java 21, Spring Boot 3, Spring `JdbcClient` + Flyway (no JPA: explicit SQL is easier to explain, locks rows for the outbox, and starts faster on 0.1 CPU).
- React + Vite + TypeScript, built in the Docker image and served as static files by the same Spring Boot process (one origin, no CORS).
- PostgreSQL on Neon free, `aws-ap-southeast-1` (Singapore).
- **Hosting: Render free web service, region Singapore, Docker deploy from the public GitHub repo.** Auto-Deploy set to **Off**; we deploy by hand.
- **Scheduling: external cron service, cron-job.org** (free): ping `GET /health` every 10 min and `POST /internal/tick` every 15 min with a secret header. UptimeRobot (free, 5-min GET of `/health`, no secret) is the approved second pinger, so one service failing does not let Render sleep.
- **LLM: Claude Haiku 5.5 (`claude-haiku-5-5`) over plain HTTP** (Spring `RestClient`, no SDK) with `output_config.format` JSON-schema output. Plain HTTP gives exact control of timeouts and retries, a verbatim `llm_audit` record of what was sent, and keeps memory and startup low. The provider is switchable by the env variable `LLM_PROVIDER` (`anthropic` | `groq` | `gemini` | `rules`) behind one `LlmClient` interface, so a billing failure is a config change, not a code change. Gemini's paid tier is not used (same blocked billing). No provider bake-off: the 200-conversation tuning split is used to tune prompts and lexicons.
- Docker everywhere: the same image runs locally, on Render, and on any later host. Config is environment variables only, no Render-specific code.
- Local dev: `docker compose` with Postgres 17 (Docker Desktop must be started), so Neon CU-hours are not spent on development.

## 3. Changes accepted

1. **Tick-driven work, no reliance on background threads.** Render keeps a process alive while awake, but instances restart "at any time" and sleep when unpinged, so all periodic work is pulled by cron calls and every piece of state is in Postgres.
   - `POST /internal/tick` (every 15 min): polls the TMS, starts conversations for new NDRs, sends due reminders and hand-offs, resends PENDING decisions with their saved key. Time-boxed to about 20 s because cron-job.org times out at 30 s; leftovers wait for the next tick. Refuses to run twice within 60 s.
   - **Tick protection:** header `X-Tick-Secret`, compared in constant time with `TICK_SECRET` from the environment. The secret is at least 32 random bytes (base64url). If the variable is missing or shorter than 32 characters the endpoint answers 503 and does nothing. The header is never logged. Rotation: change it on Render and in the cron job together.
   - `GET /health` returns 200 and `{"status":"up"}` from memory. It **never touches the database**, so pings do not wake Neon.
   - Eval hook: the TMS write and the verify `GET` run inside the request, before the reply is returned. No work happens after the response.
2. **Neon.** Poll about every 15 min (the tick), plus a **Sync now** button (`POST /api/admin/sync`, same code path, console login required, one call per 30 s). CU-hours are in section 5.
3. **`/health`.** Chosen so the path is independent of any platform reserved names.
4. **Understanding pipeline** (code decides every action):
   1. Code first: STOP/opt-out lexicon (4 languages), pincodes (6-digit, 5-digit flagged, native digits normalised), dates and slots (relative day words, IST, today to +3, no Sunday), address parsing.
   2. Everything else: the LLM reads intent from **masked text**, JSON-schema output (`intent`, `confidence`, `language`). Rules (lexicon) are the fallback on timeout, 429/529, invalid JSON, `stop_reason` other than `end_turn`, or low confidence.
   3. The state machine, not the model, picks the action, checks brand-allowed actions, and blocks writes after RTO or opt-out.
   4. Confirmations and anything that could be read as a promise (refund, discount, free delivery, delivery time) are templates in 4 languages. The LLM never writes customer-facing text in v1.
5. **Address-waiting state.** If the message has address content (a pincode-like number, a house marker with digits, a landmark marker, or the parser extracted any field) it is handled locally and never leaves our servers. If it has none (a question, a refusal, a topic change) the **masked** text goes to the LLM for intent. Residual risk: an address fragment with no such signal could be classed as "no address content". Mitigations: the detector leans towards "address", masking removes digits and NDR name/address tokens, messages are capped at 160 chars, and `llm_audit` stores exactly what was sent.
6. **Eval split.** The 300 conversations are split 200 tune / 100 holdout, stratified by (action, language), fixed seed, ids committed in `eval/split.json`. Prompts and lexicons are tuned on the 200 only. The 100 are run at milestones. Both scores are reported in the README.
7. **Wed 23 must end** with one English reschedule working through `POST /api/eval/conversations` and `POST /api/eval/conversations/{id}/messages` on the **live Render URL**. The rules fallback is enough for this if the LLM key is not ready.
8. **Commit after every working step** (build and tests green), conventional commit messages, local until the GitHub repo exists.
9. **LLM facts (Anthropic docs, read 22 Dec):** model id `claude-haiku-5-5`; structured output via `output_config.format` (`json_schema`), parse only when `stop_reason` is `end_turn`; commercial terms say Anthropic may not train on customer content, and conversation content is not retained by default (Haiku 5.5 is not on the 30-day-retention model list); India is a supported country; API use is prepaid credits bought by card (minimum purchase not stated; credits expire after a year; a request that times out client-side can still be charged). Errors 429 and 529 are retried with `retry-after` and a retry cap. Verify the `anthropic-version` header value with one minimal call on Wed (the docs page shows `2026-10-21`).

## 4. Design rules that came from probing the TMS

- **Idempotency key = one UUID per customer decision.** Insert the `decisions` row (state PENDING, key = row id) in the same transaction as the conversation update, before calling the TMS. Retries reuse that key. A changed mind creates a new decision and a new key. Keys are global per tenant, so never derive them from AWB, action or payload.
- **Verify every write.** The TMS returns 200 with the first answer when a key is reused with a different body, and replays return the cached answer. After each write, `GET /v1/shipments/{awb}` and compare `awb` and the payload. A mismatch marks the decision FAILED and flags the desk.
- **We own the state machine.** The TMS has no guard: a reattempt after `RTO_CONFIRMED` flips the status back, and two prepaid writes log two payment links.
- **Enforce what the TMS does not:** landmark required, city and pincode consistent, city taken from the NDR record, 6-digit pincode plus `/v1/pincodes` serviceability check.
- **Limiter:** one token bucket per API key, 30 per rolling 60 s. Read `retry-after` case-insensitively (the TMS sends it lowercase). Interactive and eval requests get reserved tokens ahead of polling. Render free runs exactly one instance, so an in-memory limiter is correct; it resets on restart, so the first calls after a restart treat 429 as normal and back off.
- **Retry:** 5xx and timeouts with exponential backoff and jitter (GETs failed about 5% of the time in probes).
- **Dates:** compute "today" in IST, parse the allowed range from the 422 `BAD_DATE` message as server truth.
- **Still to probe:** a Sunday inside the window (24 Dec, when 27 Dec is in range), the IST/UTC midnight boundary, and webhooks (skipped, we poll).

## 5. Neon CU-hours, 23 Dec to 31 Jan (unchanged by the host switch)

Facts (Neon docs, read 22 Dec): free plan 100 CU-hours per project per billing period; metering is per second of running time times CU size; scale-to-zero after a fixed 5 minutes idle; suspended compute accrues nothing; at the limit compute is suspended until the next period. **Not documented:** the free-plan minimum CU (the size table starts at 0.25), whether idle pooled connections count as activity, and whether the period is a calendar month or anchored to signup.

Assumptions: a tick every 15 min wakes the compute; it then stays active about 5 min idle timeout plus about 20 s of work, so about 5.3 min per tick, 96 ticks a day = **8.5 h/day**. Add up to 1 h/day for Sync now, console use, restarts and test traffic: **9.5 h/day**. `/health` pings do not touch the database.

| Minimum CU | CU-h per day | Per 31-day period | Verdict |
|---|---|---|---|
| 0.25 | 2.1 to 2.4 | 66 to 74 | fits, 26 to 34 CU-h spare |
| 0.5 | 4.3 to 4.8 | 132 to 147 | **runs out around day 21 to 23** |
| 1.0 | 8.5 to 9.5 | 264 to 295 | runs out around day 11 |

Actions:
- On project creation, read the autoscaling minimum in the Neon console and the reset date (`consumption_period_start`). If the minimum is above 0.25, switch the tick to **adaptive**: every 15 min from 08:00 to 22:00 IST, hourly overnight (about 66 ticks, 5.8 active h/day; 45 CU-h per 31 days at 0.25 CU, about 90 at 0.5 CU).
- Hikari pool: `minimumIdle=0`, short `idleTimeout`, no keepalive queries, no DB check in `/health`.
- Verify on Wed: watch "compute active time" in the Neon console for a few ticks and compare with the table. Check weekly until 31 Jan.

## 6. Render free tier: limits and what they mean (Render docs, read 22 Dec)

| Limit | Value | Consequence |
|---|---|---|
| Free instance hours | 750 per **workspace** per calendar month, shared by all free services | One free service only in the workspace |
| Memory / CPU | 512 MB / 0.1 CPU | JVM must fit in about 400 MB RSS; startup is CPU-starved |
| Spin-down | after 15 min with no inbound HTTP; wake takes "about one minute" (JVM start comes on top) | pings every 10 min; second pinger optional |
| Region | Singapore listed; no Mumbai | same region as Neon |
| Docker | free plan supports Dockerfile builds; `PORT` defaults to 10000 | `server.port=${PORT:10000}`, bind 0.0.0.0 |
| Builds | 500 pipeline minutes per month on Hobby | Auto-Deploy Off, deploy by hand |
| Outbound bandwidth | 5 GB per month, then free services are suspended unless a payment method is set | our traffic is small |
| Filesystem | ephemeral | all state in Postgres |
| Restarts | "might restart a Free web service at any time"; OOM behaviour is **not documented** | keep memory low, make restarts harmless |

**Hours budget.** Always awake means 24 h a day. 23 to 31 Dec is 216 h of the December 750. January is **744 h of 750: only 6 hours of headroom.** Anything over 750 suspends the service until the 1st of the next month. Rules: no second free service in the workspace; no preview environments; deploy only when needed in January; Auto-Deploy stays Off; check "free instance hours used" in the Render dashboard weekly. Not documented: whether the overlap of old and new instance during a deploy counts as hours. If usage trends high in late January, add a 03:00 to 04:00 IST pause to both cron jobs (saves about 30 h) and accept a one-minute wake for anyone who opens the link in that hour.

**JVM budget for 512 MB (starting point, to be measured, not assumed):**

```
-XX:+UseSerialGC -Xms64m -Xmx200m -XX:MaxMetaspaceSize=96m -XX:ReservedCodeCacheSize=40m
-Xss512k -XX:TieredStopAtLevel=1 -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/./urandom
-Dspring.jmx.enabled=false -Dserver.tomcat.threads.max=16 -Dspring.datasource.hikari.maximum-pool-size=4
```

| Part | MB (worst case) |
|---|---|
| Heap | 200 |
| Metaspace | 60 to 96 |
| Code cache | 40 |
| Thread stacks (about 30 x 0.5) | 16 |
| GC, native, direct buffers, CDS mapping | 50 to 80 |
| **Total** | **about 370 to 430** |

Startup levers, tried in this order and kept only if they measure better: no JPA, no Actuator (own `/health`), layered jar, AppCDS archive created in a build-stage training run, C1-only JIT (`TieredStopAtLevel=1`, already above), `spring.main.lazy-initialization` (off by default, because it moves cost onto the first customer request).

**Measurement protocol (Wed, then recorded in `docs/PERF.md` and committed):**
1. Local, same image: `docker run --memory=512m --cpus=0.1`. Record time from container start to first `/health` 200, resident memory (`docker stats`) at idle and during 30 eval requests, then warm latency p50/p95 for `/health` and for an eval message against a fake TMS (50 requests each). Compare the flag variants above.
2. On Render with the skeleton: deploy-to-ready time, restart-to-first-200, wake from spin-down (stop pings for 20 min, then one request), warm p50/p95 for `/health` and for the live English reschedule.
3. Go / no-go: **go** if cold start is at most 120 s, warm `/health` p95 at most 300 ms, eval message p95 at most 10 s (including TMS write and verify) and RSS at most 420 MB. **No-go** if cold start exceeds 180 s or the instance is OOM-restarted. Then, in order: trim further; GraalVM native image (last resort, harder to explain); a paid Render instance (the pricing page lists "less than 1 CPU | $7/month | 512 MB"; needs your card and the docs do not say it never sleeps); or another Docker host.

## 7. Architecture

```
cron-job.org --GET /health (10 min)-------------------------------+
cron-job.org --POST /internal/tick (15 min, X-Tick-Secret)--+     |
Console "Sync now" ----> /api/admin/sync ------------------+--> TMS poller --> cases        [Render free, Singapore, Docker]
Eval hook / web chat --> conversation engine (code rules -> LLM on masked text -> state machine -> templates)
                              |                                        |
                              v                                        v
                       decisions outbox  --> TMS client (limiter, retry, idempotency, verify) --> TMS sandbox
                              |
                              v
                 timeline_events, messages, llm_audit  --> ops console (React, same container)   [Neon Postgres, Singapore]
```

Data model: `cases`, `conversations`, `messages`, `decisions`, `timeline_events`, `opt_outs`, `llm_audit`, `brand_config`, `tms_call_log`, `eval_runs`.
Console login: one seeded desk user and one admin from environment variables; test logins listed in the README.

## 8. Daily plan

| Day | Done when | Points |
|---|---|---|
| Wed 23 | Spring Boot skeleton, Flyway schema, multi-stage Dockerfile with the tuned flags, local 512 MB / 0.1 CPU measurements, TMS client core, decisions outbox, eval endpoints (exact paths and payloads), `/health`, `/internal/tick` with header secret, deploy to Render, both cron jobs created, English reschedule through both eval endpoints **on the live Render URL**, first `docs/PERF.md`, `docs/discovery.md` draft | TMS 15, write-back (part), discovery 10, engineering (part) |
| Thu 24 | Fake-TMS resilience tests (500s, 429, lost response, silent-drop), all 5 reasons, 4-language templates, masker and Haiku client with fallback, address parser and pincode check, STOP, abuse, off-topic, no-promise, reminder and hand-off, gold harness on the tune split, Sunday probe | Agent 20, safety 10 |
| Fri 25 | Poller and Sync now, console (live list, filters, conversation view, takeover, timeline, metrics, ₹ per rescue), WhatsApp-style chat UI, holdout run | Console 15, write-back 15 |
| Sat 26 | Per-brand config, README (setup, `.env.example`, test logins, feature status, AI usage log), ARCHITECTURE.md, security review, incognito and cold-start check, secrets scan, freeze deploys, **submit in the evening** | Engineering 15, bonus |
| Sun 27 | Buffer only | none |

## 9. Your manual steps (accounts, cards and billing are yours)

1. Start Docker Desktop (the daemon is not running).
2. GitHub: create an empty **public** repo on **Wed morning** (no `gh` CLI is installed) and give me the URL; I push only when you say so. Render builds from it.
3. Render: create the account and the web service (Docker, region Singapore, **Free**, Auto-Deploy **Off**), authorise Render's GitHub app for this one repo, and set env vars on the service. Keep it the only free service in the workspace.
4. Neon: create the project in Singapore, note the minimum CU and the reset date, put the connection string in `.env` and on Render.
5. LLM: buy the $5 of Anthropic API credits and put the key in `.env` and on Render. If the purchase fails, see open items.
6. cron-job.org: create the account and two jobs (see section 3). I generate `TICK_SECRET` into `.env`; you paste it into Render and into the tick job's header. Turn on failure e-mails for both jobs.
7. UptimeRobot (approved): one HTTP monitor on `/health`, 5 min, e-mail alert on.

## 10. Local environment notes

- Default `java` is 17; JDK 21 is at `C:\Program Files\Java\jdk-21`. Set `JAVA_HOME` for builds.
- `psql` is not installed (the PostgreSQL 17 folder has no `psql.exe`). Use the Docker container.
- The sandbox key lives only in `.env` (gitignored). Probe helper scripts and logs are outside the repo.

## 11. Open items and risks

- **cron-job.org terms.** Their ToS §7 says users must not send "security-critical secrets" in URLs, headers or payloads. Our secret only triggers a bounded, idempotent, rate-limited job, and a leak cannot read or change customer data, but it is a clause to be aware of. Alternative if you prefer: a Cloudflare Worker with a cron trigger holds the secret in its own secret store; it needs about 10 lines of Worker code, and the minimum free interval was not confirmed in the docs I read.
- **cron-job.org auto-disables a job after more than 25 consecutive failures.** A long outage could silently stop the pings. Failure e-mails must be on, and the optional UptimeRobot monitor is the independent backstop.
- **Free-hours margin in January is 6 h**, and the effect of deploy overlap on hours is not documented.
- **OOM behaviour on Render free is not documented**, and 0.1 CPU may make JVM startup slow. This is the main technical risk, so the measurements come first on Wednesday.
- **Anthropic purchase.** The minimum credit purchase was not found in the docs. Fallback order is fixed in section 12 (Anthropic, then Groq, then Gemini free, then rules only).
- Reminder delay (default 60 min, hand-off to the desk after another 60 min, both per brand, applied at the next tick).

## 12. Decisions approved on 22 Dec (revision 3 review)

1. **cron-job.org** with the secret in the `X-Tick-Secret` header is accepted.
2. **UptimeRobot** is added as the second pinger (5-minute `GET /health`, no secret).
3. **LLM fallback order, all by `LLM_PROVIDER`, masked text only for every provider:**
   1. Anthropic Haiku 5.5, if the credit purchase works.
   2. Groq with your own key, **only if its current free limit is enough** (to verify at that time: requests per day and per minute, tokens per day, and whether the free tier trains on prompts). Not yet checked; no Groq key is in `.env` yet.
   3. Gemini free tier, if Groq is not enough.
   4. Rules only, as the last resort.
4. **`pack/` is never committed.** The README says where to place it. `eval/split.json` holds ids only. **Customer replies are templates only**, never LLM-written text.

## 13. Working rules (added 22 Dec)

1. **Milestone check-in.** After each milestone I ask you 3 walkthrough-style questions about the code, one at a time. If you cannot answer, I explain with a simple analogy or simplify the code before moving on.
2. **`docs/AI_USAGE.md`** is updated at every milestone: where AI helped, what we checked, what was wrong, and how we fixed it.
3. **Before every push** I check that no secret and no `pack/` file is tracked: `git ls-files` for `.env*`, `pack/`, key-shaped strings, and the TMS key and tick secret values searched in the tracked files and in the history; the push does not happen if any check fails. Pushes only happen when you say so.
4. **Measurements** are recorded in `docs/PERF.md`.
