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

## 23 Dec 2026 - phase A build

| Where AI helped | What we checked | What was wrong | How it was fixed |
|---|---|---|---|
| Wrote the TMS client, decision ledger, English reschedule, eval endpoints and tests | Fake TMS that commits a write then drops the reply; real sandbox timeline shows one booking | All tests shared one key, so the rate limiter ran out; unconfirmed writes were retried only on restart | Limit made configurable; a retry job that leaves the database alone unless a write is waiting |
| Separate Java review agent | Read each finding against the code; wrote failing tests first | Repeating a choice after an unconfirmed write could book twice; "not tomorrow" then "morning" still booked; opted-out customers still got replies | Compare with the latest booking; remember refused days; store the opt-out |
| Separate security review agent | Read each finding against the code | No cap on busy threads or body size; non-ASCII key could reach the logs | 12-request cap, 8 KB filter, ASCII-only key pattern |
| Wrote the measurement script | Compared its number with the app's own start log | It reported a 355 s start: `curl` could not write to `/dev/null` with path conversion off | Re-measured three times: 48 to 50 s |

## 24 Dec 2026 - phase B understanding

| Where AI helped | What we checked | What was wrong | How it was fixed |
|---|---|---|---|
| Wrote rules for STOP, payment, return and addresses in four languages | Sets of 60 messages written by separate agents that did not see the code | First set: 66.7% rules only, two addresses saved without the house word | Fixed causes, tests first; scores in EVAL.md |
| Separate Java review agent | Ran its inputs as tests | Block-lists let "ok wait" return a parcel and complaints opt a customer out | Money and returns need a whole "yes" from an allow-list; STOP needs the negation next to the contact word |
| Ran the eval with the model | Read the unanswered count | The key was not passed to the test, so the model was silently skipped | Key exported; only runs with every call answered are reported |

## 24 Dec 2026 - phase C: console, chat page, feed, reminder, brands, cost

| Where AI helped | What we checked | What was wrong | How it was fixed |
|---|---|---|---|
| Wrote the demo chat page, feed poller, reminder, brand rules and cost estimate, tests with each | Full test run; local run of the chat flow; live checks and screenshots | Nothing caught by the tests at first | - |
| Separate Java review agent over the phase C diff | Read each finding against the code; added tests | A chat id shown in the console was enough to read it unmasked; reminders ignored an opt-out made in the TMS; the chat page could take every thread; a retried sandbox create could make two deliveries | Signed chat token; reminder asks the TMS first; 3-thread cap; one attempt only |
| Added a queue for the TMS call limit and cut calls per chat | Full test run; second review agent | The queue let a waiting write go out after STOP or takeover; console posts bypassed the thread cap; a slow TMS could stall every chat start through the reminder; a failing reminder kept the database awake | A queued write is checked again before sending; shared cap; no lock held while sending reminders; give up on what can never be checked |
| Scanned the whole git history | Script over every file version | No secrets; 24 sample messages and 4 house lines from the pilot pack are in the tests | Noted for the author to decide |

## 24 Dec 2026 - strict check of the live app

| Where AI helped | What we checked | What was wrong | How it was fixed |
|---|---|---|---|
| Attacked the live app with 64 hostile cases in four languages and read the shipment after each | TMS timeline per case | After a return, the agent still booked, sent a payment link and changed the address; plain English was answered in Hindi or Tamil | A closed parcel gets no writes but STOP; language detection extended |
| Separate Java review agent over that fix | Each finding turned into a failing test | Five gaps: an unconfirmed return or the retry job could still write; a model-only STOP was lost on a closed parcel | All five fixed |
| A fresh agent wrote 60 new messages without reading the code | Ran once; then the same set without the new change | The typo change made no difference (46/60 both); "txt" missed a STOP; "opposite" was dropped from landmarks | Change reverted; the two faults fixed with tests |
| Separate Java review agent over the feed's page fix | Read both findings against the code; failing test first | My first fix dropped the older page if the new one could not be read, or if a round was full | Move on only after every page is handled |
| Took two STOP spellings from the dropped typo change and shortened the replies in four languages; a separate Java review agent read both commits | Each finding turned into a failing test | Reading "stp" and "mt" as words everywhere would have opted a customer out for an address with "STP" (sewage treatment plant) and blanked a "Mt Carmel" landmark; the new reminder claimed a parcel was still waiting without checking; two replies promised to act | The spellings are read only by the STOP patterns; wording fixed |
| Made a request and a STOP in one message both happen, asked the model for a missing day or time, widened "yes, return it", added spoken forms; two rounds by a Java review agent | Each finding turned into a failing test; a fresh agent's 60 messages run once, on old and new code | A day after "return it?" with a STOP returned the parcel; complaints naming a time were booked; a short-form fix hid a STOP | After a STOP only a bare request is carried out; all findings fixed; no new wrong write or missed STOP on five sets |
| Let the stop word come before the message word; asked instead of booking on a condition; review agent rounds until nothing new | Failing tests first; old and new STOP rules run side by side on 1,705 strings | The first version lost a common polite Hindi STOP and added false opt-outs | Fixed before release; code frozen |

## 25 Dec 2026 - polish: console, chat page, guide page, demo masking

Tools used: Claude Code; the ECC 2.2.3 plugin (its planning, design-direction and accessibility skills, and
its Java and security review agents); Chrome DevTools MCP (screenshots, Lighthouse); axe-core 4.14.1 (one
script, run against a local copy, not part of the app); a small script driving headless Chrome for the
README screenshots. Nothing new was added to the application's dependencies.

| Where AI helped | What we checked | What was wrong | How it was fixed |
|---|---|---|---|
| Planned the work; you approved it with changes, adding that visual quality matters | Plan read and approved before any code | - | - |
| Rebuilt the console, chat view, demo chat and home page with one shared stylesheet; added the brand view | Tests written with each part; screenshots on desktop and phone width; all older message sets gave the same result lines as `main` | The demo console showed a landmark given on its own, in all four languages | Failing test first, then a stricter demo view |
| Separate security review agent over the branch | It ran the masking code on made-up messages; each finding became a failing test | Three leaks left: the first message of an address, the answer to the desk's question, and a correction after the read-back | Once an address comes up, later messages show only if they cannot name a place |
| Separate Java review agent over the branch | Each finding checked against the code | The queue showed the oldest 8; a failed start left the chat page dead; the timeline claimed a dropped change was never sent | Newest first; the old chat is kept; wording claims less |
| axe-core and Lighthouse on the local copy | Read each finding | An invalid list in the result cards; no favicon or page description | Fixed |

## 25 Dec 2026 (evening) - a person on request, the new design, a final review

| Where AI helped | What we checked | What was wrong | How it was fixed |
|---|---|---|---|
| Added "talk to a person": the chat is queued for the desk with a fixed reply; a separate Java review agent | Each finding turned into a failing test | The first version would have returned a parcel on "yes cancel it, but I want to talk to a person first", and switched a payment on "I will pay online, if not possible I want to talk to a person" | Nothing beside such a request confirms an open question, and a conditional message writes nothing |
| New look for the home page, chat and console, to your six points; a "Talk to a person" example | Screens at three widths, axe, the older message sets, live checks | An empty brand name from the sandbox would have broken the whole console list | A failing test first, then fixed |
| A review that played the graders: three agents judged the live app, another wrote 60 unseen messages, and 76 scripted chats were run | Claims re-run on the live app, reading the TMS | "Don't call me, just message me" opted the customer out for good; a correction of a saved address was ignored; Hindi "कॉल छूट गया" was read as asking for a discount; the unseen messages were right 57% of the time on the first reply, not the 83% the README quoted from an older set | Nothing changed that night; you approved a narrow fix round |

## 26 Dec 2026 - the approved fix round

| Where AI helped | What we checked | What was wrong | How it was fixed |
|---|---|---|---|
| Fixed channel preference, address correction, the discount misreading, the insisting return answer and missing words; tests first, one commit each | Every older message set and the last 60, before and after, without the model; old and new STOP decisions side by side on 2,147 strings from the pack, the sets and the tests | The only STOP changes are the intended ones. Reviewing its own diff, Claude Code found "just message me" beside a request for a person could still reach the model, which may read it as an opt-out | A failing test first, then fixed. No separate review agent this round |
| Replaced the accuracy claim, described the feed's limits and brought this log up to date | Numbers recomputed from the raw run file | The README still quoted the older, higher figures | Replaced |
| Deployed once and ran the live checks | Closed parcel, 12 chats, the "don't call" sentences, STOP, each fix, three screen widths | "don't call, somvar ko aana" opts the customer out; the old rules do the same, so this round did not cause it | Recorded as a known limit; left unfixed as outside the approved round |
| Tried to fix that opt-out bug under one rule: any real STOP lost means no deploy | Tests first; old against new STOP decisions on every test string; older sets; full tests; a review by a separate fresh agent | Tests and sets passed, but the reviewer found real opt-outs the change lost (checked on both builds) | Fix dropped; nothing deployed; the limit stays listed |
