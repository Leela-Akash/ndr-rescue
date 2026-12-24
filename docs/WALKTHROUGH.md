# Walkthrough notes

## The system in plain words

A parcel could not be delivered. We message the customer, understand what they want, change the
shipment in the transport system (TMS), and tell the customer what we did.

| Part | Plain explanation | Where |
|---|---|---|
| Understanding | A list of rules reads the message. A language model is asked only when the rules are unsure, and it may only pick from fixed labels. | `chat/Rules.java`, `llm/` |
| Writing once | Like a cheque number: each customer decision gets one number, written down before we send it. Sending the same number again changes nothing. | `write/DecisionService.java` |
| Unsure answer | If the TMS does not reply, we look at the shipment before saying anything. If still unsure we say "not confirmed yet" and retry. | same |
| Call limit | The TMS takes 30 calls a minute. We count ours and wait for a free slot. | `tms/RateLimiter.java` |
| STOP and takeover | Checked at the start, again just before a queued write is sent, and again before replying. | `chat/ConversationService.java`, `write/DecisionService.java` |
| Privacy | Numbers and addresses are masked in model prompts and logs; address messages never go to the model. | `llm/Masker.java` |

Why does a "yes" matter so much? A wrong return cannot be undone, so only a whole, clear yes does it.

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
| Their words say Saturday, we booked Friday | we misread; our fault | take the failing sentence into a test, fix the rule, rerun the blind sets |
| They wrote something unclear and we acted | we should have asked | make that pattern a question |
| Our reply said Friday and they agreed or did not notice | the confirmation was too easy to miss | ask before writing for that case |
| Our write says Saturday, a later entry says Friday | someone or something else changed it | raise it with the TMS team |
| Two writes of ours for one choice | should be impossible (one key per decision); treat as a serious bug | stop automated writes and investigate |

**Right now for this customer:** take over the chat, have the desk book the day they want,
apologise, and have a person confirm with the courier. I will not offer money or free delivery;
that is not the agent's or my call.

**Ops head:** How often does this happen?

**Me:** I do not know yet for real customers. On test sets written by a separate AI that had not seen
the code, there were no wrong writes in the last two sets of 60, but that is small and not real
traffic. A code review found wrong-write paths that those sets had missed. That is why week one
measures it.

## Scoping trade-offs

| Cut or simplified | Why | What it costs |
|---|---|---|
| Real WhatsApp and voice | no paid accounts; the sandbox has no channel | the demo page stands in; no delivery or read receipts |
| Free-form model replies | a promise made by mistake is expensive | stiff wording |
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
