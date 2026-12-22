# AI usage log

Where AI (Claude Code) helped, what we checked, what was wrong, and how it was fixed. Updated after every milestone.

## 22 Dec 2026 - discovery, plan, hosting pivot

| Where AI helped | What we checked | What was wrong | How it was fixed |
|---|---|---|---|
| Read the brief, rules page, TMS docs and the dataset; profiled the 2000 events and 300 conversations with scripts | Compared the brief, kickoff transcript and rules page; counted fields instead of trusting summaries | The portal says 27 Dec but the rules page says 26 Dec; 31% of `preferred_language` is null | Plan targets 26 Dec; language is detected from the message text |
| Probed the TMS sandbox (about 200 calls) | Logged each call and response; used sandbox NDRs only | First plan derived the idempotency key from AWB + action + payload; the probe showed a changed mind would reuse an old key and be silently ignored | One UUID per customer decision, saved before the call, reused only for retries of that decision |
| Researched hosting and LLM options from official docs | Opened each source page | Cloud Run was planned, then Google billing was blocked; one sub-agent claim about Hugging Face conflicted with earlier knowledge and was left out | Switched to Render free + Neon + external cron; unverified claims are not relied on |
| Wrote `docs/PLAN.md` rev 2 and rev 3 | You reviewed and approved with changes | Rev 2 relied on background threads and Cloud Scheduler | Rev 3 uses cron-job.org calling a protected tick endpoint |

## 22 Dec 2026 (late) - skeleton and local measurements

| Where AI helped | What we checked | What was wrong | How it was fixed |
|---|---|---|---|
| Wrote the Spring Boot skeleton: `pom.xml`, `/health` controller, `application.yml`, test, multi-stage Dockerfile | Looked up the latest Spring Boot 3.x on Maven Central (3.5.16) instead of assuming a version; ran the unit tests; built the image | Dockerfile v2 added an AppCDS archive step that failed with "Permission denied" because `/app` belonged to root, and `\|\| true` hid the failure | Fixed ownership, removed `\|\| true`, verified the archive with `-Xshare:on`; then measured and found no gain, so removed AppCDS to keep the image simple |
| Ran container measurements at 512 MB and 0.1 CPU | Repeated the same image three times; reran a baseline to see noise | A single run suggested lazy-init saved about 10 s; the same config varied 35 to 48 s | Treated differences under about 10 s as noise; wrote all numbers to `docs/PERF.md` |
| Checked the setup without printing secrets | Printed only variable names and lengths from `.env` | `.env` has no database URL, LLM key or GitHub remote yet | Listed as missing for you to create |

## 23 Dec 2026 - Render deploy

(filled in as the work happens)
