# Walkthrough notes

## The system in ten lines

A courier could not deliver a parcel. We write to the customer and ask what they want. They answer in
English, Hinglish, Hindi or Tamil. Java rules read the answer. If the rules are not sure, a language model
is asked, and it may only pick from fixed labels. If the answer is a clear choice, we write it into the
courier's system (the TMS). The TMS is slow, limited to 30 calls a minute and sometimes loses replies, so
every choice gets one number that is saved before we send it. We then reply with a fixed sentence.
STOP ends it at once. The desk can watch every chat and take any of them over. A returned parcel gets no
more changes.

## Read the code in this order

All under `src/main/java/com/ndrrescue/`.

| # | File | What it does, in one line | What to notice |
|---|---|---|---|
| 1 | `web/EvalController.java` | the two endpoints the graders call | turns HTTP into `start` and `handle` |
| 2 | `chat/ConversationService.java` | the brain: what to say and what to write | read `start`, then `answer`, then `reply` |
| 3 | `chat/Rules.java` | patterns for STOP, pay, return, yes and no | what counts as a *clear* yes |
| 4 | `chat/RescheduleParser.java` | finds the day and time in a message | "not tomorrow" is remembered as refused |
| 5 | `chat/AddressReader.java` | finds house, landmark, pincode | addresses never go to the model |
| 6 | `write/DecisionService.java` | writes one customer choice exactly once | `write`, then `send`, then `isOnShipment` |
| 7 | `tms/TmsClient.java` and `tms/RateLimiter.java` | retries, waiting, 28 calls a minute | who waits and who goes first |
| 8 | `llm/Masker.java`, `llm/GroqClassifier.java` | what may be sent to the model, and the call | three models, one after another |
| 9 | `console/`, `chat/Screen.java` | the desk's screens, login, numbers, timeline | `Screen` decides what the demo login must not see |
| 10 | `chat/Reminders.java`, `feed/FeedPoller.java` | one reminder; new failures from the TMS | both leave the database asleep when idle |

Then `src/main/resources/db/migration/` (the tables) and `src/test/java/com/ndrrescue/EvalFlowTest.java`
(the behaviour, written as examples).

## 25 likely questions

**1. What happens when a customer sends a message?**
STOP is checked first. Then a lock for that parcel, then the rules, then maybe the model, then only the
writes the customer chose, then a fixed reply.

**2. Why rules first and not a model for everything?**
The free model quota is small, rules answer the same way every time, and every write can be traced to a
rule.

**3. What can the model do?**
Only return labels: what is asked, a day, a time, yes or no. It never writes text to the customer, and on
its own it never completes a return or a payment: those are asked again.

**4. How do you stop a double booking?**
Each choice gets a UUID, used as the `Idempotency-Key`, saved in `decisions` with the exact request before
the call. A retry sends the same key and body, so the TMS ignores the repeat.

**5. Why not build the key from shipment plus action?**
A customer who changes their mind, then changes back, would reuse an old key and be silently ignored.

**6. The TMS does the write but the reply is lost. What then?**
We retry with the same key. If we still get nothing, we read the shipment. For a re-attempt or return we
look for our reference (`ref:` plus eight characters) on the timeline; for the others we check the new
state. If unsure, the customer is told it is not confirmed yet.

**7. What if the server restarts in the middle of a write?**
The decision is already in the database. On start-up, unfinished ones are sent again with the same key.

**8. How do you respect 30 calls a minute?**
A sliding window per key allows 28. A request that finds no room waits, up to 55 seconds. The feed and
reminders may use only two thirds, so customers go first.

**9. Which errors do you retry?**
No answer, 429 and 5xx, up to four attempts with growing pauses. Other 4xx answers will not change.

**10. Two messages arrive at the same moment?**
A lock per shipment makes them take turns, and the database allows only one unfinished write per shipment.

**11. How does STOP work?**
It is recorded before anything else, even before waiting for the lock. It is checked again just before any
queued write is sent. One confirmation, then silence, and the TMS opt-out call is retried until it lands.

**12. What if the customer says STOP and also asks for delivery?**
The opt-out is saved first, so it cannot be lost. A clear and complete request from that same message is
then carried out, then the opt-out goes to the TMS, then one last reply. Anything doubtful is left alone:
only plain request words are accepted, because nothing can be asked afterwards. A return is done only if we
had already asked "return it?" and this is the yes.

**What if the customer asks for a person?**
The chat goes to "Needs a person" with that reason, and one fixed reply says the team can see the chat. It
promises no call and no time. The agent stays on: if they then give a day, it books it. "Delivery person" or
"wrong person" does not count.

**13. Why ask before a return but not before a reschedule?**
A return cannot be undone. A wrong day can be changed, and the reply states what was booked.

**14. How do you treat dates near midnight or a Sunday?**
All dates are Indian time. Allowed days are today to three days ahead, never Sunday, and a slot that has
already ended today is refused.

**15. What about a parcel that is already returned?**
Nothing but STOP is written. An AI-run attack on the live app, which I asked for, found this: the sandbox
accepts a re-attempt after a return, so the rule has to be ours.

**16. How is personal data protected?**
A message with a digit or an address word, and every message of an address problem, is not sent to the
model. Other text has long numbers and e-mails replaced first. Logs hold no message text.

**17. Where are the callers' TMS keys?**
Encrypted with AES-GCM in the database, using a key derived from `APP_SECRET`. A hash of the TMS key tells
tenants apart.

**18. What if the model is down or out of quota?**
The next model is tried, within about 8 seconds. Then the rules carry on and ask a question. The console
counts these.

**19. What does "rescued" mean, and what does it not?**
The TMS accepted a re-attempt, address or prepaid change. It does not prove delivery: the sandbox reports
none.

**20. What does it cost per rescue?**
The console estimates model tokens plus one WhatsApp utility message per message sent, at list prices.
Hosting is left out.

**21. How did you test it?**
Unit and flow tests with a fake TMS that loses replies and fails on purpose; blind message sets written by
an AI agent that had not read the code; and hostile cases against the live app, reading the TMS after each.
Claude Code wrote and ran these at my request. I ran the scripted live checks, which it also wrote.

**22. How accurate is it?**
On the latest set of 60 messages written without sight of the code: 83.3% right on the first message, 90%
after one "yes" to our question. That run had 3 wrong writes (one booked a conditional "if I am home", two
saved an address without the word "near") and 1 missed STOP. The missed STOP and the conditional booking were
fixed afterwards, so that set is now seen and gives no new score.
The 100% on the pilot pack is a regression check, not real accuracy.

**23. What are the weak spots?**
Heavy typos, unusual ways of agreeing, a return made by the desk in the middle of a chat (seen only at the
next read), and a slow answer when many chats queue for the TMS.

**24. What did AI do and what did you do?**
Claude Code wrote code, tests and documents to my instructions. I set the limits, approved the plan, set the
rule for what to keep and ran the scripted live checks. The [AI usage log](AI_USAGE.md) lists what was wrong and how it
was found.

**25. What would you change for production?**
A real WhatsApp provider with opt-in, a shared rate limiter with more than one instance, delivery events to
measure real rescues, proper sign-on for the desk, and a larger test set from real chats.

## Role-play: "you rescheduled a parcel to the wrong day"

**Ops head:** A customer says they asked for Saturday and the courier came on Friday. What happened?

**Me:** I will not guess. There are four things to read, in this order:

1. **The chat** (console, open the shipment): the exact words and our reply. Our reply always states
   the day and time we booked.
2. **The timeline** on the same page: when the write was sent and whether it succeeded.
3. **The decision row** in the database: the exact request we sent and its key. The first eight
   characters of the key are in the note on the TMS timeline, so we can prove which write is ours.
4. **The TMS timeline:** did anyone else, such as the desk, change it afterwards?

**Then I say which of these it was:**

| Finding | Meaning | Fix |
|---|---|---|
| Their words say Saturday, we booked Friday | we misread; our fault | take the failing sentence into a test, fix the rule, run a new blind set |
| They wrote something unclear and we acted | we should have asked | make that pattern a question |
| Our reply said Friday and they agreed or did not notice | the confirmation was too easy to miss | ask before writing for that case |
| Our write says Saturday, a later entry says Friday | someone or something else changed it | raise it with the TMS team |
| Two writes of ours for one choice | should be impossible (one key per decision); treat as a serious bug | stop automated writes and investigate |

**Right now for this customer:** take over the chat, have the desk book the day they want in the TMS,
apologise, and have a person confirm with the courier. I will not offer money or free delivery; that is
not the agent's or my call.

**Ops head:** How often does this happen?

**Me:** I do not know yet for real customers. On the last blind set of 60, written by an AI that had not
read the code, no day or time was booked wrongly, but two addresses were saved imperfectly. Both were fixed afterwards.
That is a small test and not real traffic, so week one measures it.

## Scoping trade-offs

| Cut or simplified | Why | What it costs |
|---|---|---|
| Real WhatsApp | no paid account; the sandbox has no channel | the demo page stands in; a tick means "received by us", not read |
| Voice call, considered and dropped | the browser's speech recognition sends audio to its maker's servers by default, so a spoken address would reach a third party; not worth it for a bonus in the last days | no voice bonus; customers who prefer to talk are not served |
| Free-form model replies | a promise made by mistake is expensive | fixed wording, the same every time |
| Delivery results | the sandbox reports none | "rescued" means the TMS accepted a change, not that the parcel arrived |
| Languages beyond the four | the client named these | others get the chat's current language |
| Scale | one free instance | a burst waits for TMS calls; a restart forgets the call count |

## Week 1 with the client: what I would measure

| Question | Measure | Act if |
|---|---|---|
| Do we ever write the wrong thing? | every write checked against the chat by the desk for the first 200 | any wrong write: switch that action to confirm-first |
| Do customers answer? | reply rate within 2 h, by language and reason | under 40%: change the opening message and timing |
| Do we rescue? | re-attempts booked, and delivered once the TMS reports it | delivered under 70% of booked: confirm the slot on the day |
| Where do we fail to understand? | share of replies that were "please clarify", read weekly | top phrases become tests and rules |
| Is anyone contacted who said STOP? | audit of messages after opt-out | any one: stop the feed and fix |
| What does it cost? | model, channel and hosting per rescue, from real invoices | above INR 10 per rescue |

Questions for the client are at the end of the [discovery note](discovery.md).
