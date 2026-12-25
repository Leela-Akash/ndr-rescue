# Code tour

How the system works, the order to read the code in, and why it is built this way. The diagram and data
model are in [ARCHITECTURE.md](../ARCHITECTURE.md).

## How it works

A courier could not deliver a parcel. We write to the customer and ask what they want. They answer in
English, Hinglish, Hindi or Tamil. Java rules read the answer. If the rules are not sure, a language model
is asked, and it may only pick from fixed labels. If the answer is a clear choice, we write it into the
courier's system (the TMS). The TMS is slow, limited to 30 calls a minute and sometimes loses replies, so
every choice gets one number that is saved before we send it. We then reply with a fixed sentence.
STOP ends it at once. The desk can watch every chat and take any of them over. A returned parcel gets no
more changes.

One customer message goes through these steps: STOP is checked first, then a lock for that parcel, then the
rules, then maybe the model, then only the writes the customer chose, then a fixed reply.

## Code reading order

All under [`src/main/java/com/ndrrescue/`](../src/main/java/com/ndrrescue).

| # | File | What it does | What to notice |
|---|---|---|---|
| 1 | [`web/EvalController.java`](../src/main/java/com/ndrrescue/web/EvalController.java) | the two endpoints the graders call | turns HTTP into `start` and `handle` |
| 2 | [`chat/ConversationService.java`](../src/main/java/com/ndrrescue/chat/ConversationService.java) | what to say and what to write | read `start`, then `answer`, then `reply` |
| 3 | [`chat/Rules.java`](../src/main/java/com/ndrrescue/chat/Rules.java) | patterns for STOP, pay, return, yes, no, asking for a person | what counts as a *clear* yes |
| 4 | [`chat/RescheduleParser.java`](../src/main/java/com/ndrrescue/chat/RescheduleParser.java) | finds the day and time in a message | "not tomorrow" is remembered as refused |
| 5 | [`chat/AddressReader.java`](../src/main/java/com/ndrrescue/chat/AddressReader.java) | finds house, landmark, pincode | addresses never go to the model |
| 6 | [`write/DecisionService.java`](../src/main/java/com/ndrrescue/write/DecisionService.java) | writes one customer choice exactly once | `write`, then `send`, then `isOnShipment` |
| 7 | [`tms/TmsClient.java`](../src/main/java/com/ndrrescue/tms/TmsClient.java), [`tms/RateLimiter.java`](../src/main/java/com/ndrrescue/tms/RateLimiter.java) | retries, waiting, 28 calls a minute | who waits and who goes first |
| 8 | [`llm/Masker.java`](../src/main/java/com/ndrrescue/llm/Masker.java), [`llm/GroqClassifier.java`](../src/main/java/com/ndrrescue/llm/GroqClassifier.java) | what may be sent to the model, and the call | three models, one after another |
| 9 | [`console/`](../src/main/java/com/ndrrescue/console), [`chat/Screen.java`](../src/main/java/com/ndrrescue/chat/Screen.java) | the desk's screens, login, numbers, timeline | `Screen` decides what the demo login must not see |
| 10 | [`chat/Reminders.java`](../src/main/java/com/ndrrescue/chat/Reminders.java), [`feed/FeedPoller.java`](../src/main/java/com/ndrrescue/feed/FeedPoller.java) | one reminder; new failures from the TMS | both leave the database asleep when idle |

Then [the tables](../src/main/resources/db/migration) and
[`EvalFlowTest.java`](../src/test/java/com/ndrrescue/EvalFlowTest.java), the behaviour written as examples.

## Main design decisions

**Rules first, the model second.** The free model quota is small, rules answer the same way every time, and
every write can be traced to a rule.

**The model only returns labels:** what is asked, a day, a time, yes or no. It never writes text to the
customer, and on its own it never completes a return or a payment: those are asked again.

**Fixed replies.** A promise made by mistake is expensive, so the wording is the same every time and cannot
offer a refund or a discount.

**One key per decision.** Each choice gets a UUID, used as the `Idempotency-Key`, saved with the exact
request before the call. A retry sends the same key and body, so the TMS ignores the repeat. A key built
from shipment and action was rejected: a customer who changes their mind, then changes back, would reuse an
old key and be silently ignored.

**A lost reply is checked, not guessed.** We retry with the same key. If there is still no answer, we read
the shipment: for a re-attempt or return we look for our reference (`ref:` and eight characters) on the
timeline, for the others we check the new state. If unsure, the customer is told it is not confirmed yet.
Unfinished writes are sent again with the same key after a restart.

**Stay under the rate limit.** A sliding window per key allows 28 calls a minute. A request that finds no
room waits, up to 55 seconds. The feed and reminders may use only two thirds, so customers go first. No
answer, 429 and 5xx are retried up to four times with growing pauses; other 4xx answers will not change.

**One thing at a time per parcel.** A lock per shipment makes two messages take turns, and the database
allows only one unfinished write per shipment.

**STOP beats everything.** It is recorded before anything else, even before waiting for the lock, and
checked again just before any queued write is sent. One confirmation, then silence, and the opt-out call is
retried until it lands. A clear, complete request in the same message is carried out before the opt-out
goes to the TMS, because nothing can be asked afterwards. A return is done then only if we had already asked
"return it?" and this is the yes.

**Ask before a return, not before a reschedule.** A return cannot be undone. A wrong day can be changed, and
the reply states what was booked.

**A request for a person goes to the desk** with that reason. The reply promises no call and no time, and
the agent stays on in case the customer then gives a day.

**Indian time for every date.** Today to three days ahead, never Sunday, and no slot that has already ended.

**A returned parcel gets nothing but STOP.** The sandbox accepts a re-attempt after a return, so the rule has
to be ours.

**Personal data stays with us.** A message with a digit or an address word, and every message of an address
problem, is not sent to the model. Other text has long numbers and e-mails replaced first. Logs hold no
message text. Callers' TMS keys are stored encrypted (AES-GCM), and a hash tells tenants apart.

**The model may fail.** The next model is tried, within about 8 seconds. Then the rules carry on and ask a
question, and the console counts these.

**"Rescued" means the TMS accepted** a new day, address or prepaid change. It does not prove delivery: the
sandbox reports none.

## Scoping trade-offs

| Cut or simplified | Why | What it costs |
|---|---|---|
| Real WhatsApp | no paid account; the sandbox has no channel | the demo page stands in; a tick means "received by us", not read |
| Voice call, considered and dropped | the browser's speech recognition sends audio to its maker's servers by default, so a spoken address would reach a third party | no voice bonus; customers who prefer to talk are not served |
| Free-form model replies | a promise made by mistake is expensive | fixed wording, the same every time |
| Delivery results | the sandbox reports none | "rescued" means the TMS accepted a change, not that the parcel arrived |
| Languages beyond the four | the client named these | others get the chat's current language |
| Scale | one free instance | a burst waits for TMS calls; a restart forgets the call count |

For production: a real WhatsApp provider with opt-in, a shared rate limiter across instances, delivery
events to measure real rescues, proper sign-on for the desk, and a larger test set from real chats.

## Week 1 with the client: what to measure

| Question | Measure | Act if |
|---|---|---|
| Do we ever write the wrong thing? | every write checked against the chat by the desk for the first 200 | any wrong write: switch that action to confirm-first |
| Do customers answer? | reply rate within 2 h, by language and reason | under 40%: change the opening message and timing |
| Do we rescue? | re-attempts booked, and delivered once the TMS reports it | delivered under 70% of booked: confirm the slot on the day |
| Where do we fail to understand? | share of replies that were "please clarify", read weekly | top phrases become tests and rules |
| Is anyone contacted who said STOP? | audit of messages after opt-out | any one: stop the feed and fix |
| What does it cost? | model, channel and hosting per rescue, from real invoices | above INR 10 per rescue |

Questions for the client are at the end of the [discovery note](discovery.md).
