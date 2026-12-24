# Discovery note: Dellivery NDR rescue

Sources: client brief, kick-off transcript, 2,000 NDR events, 300 sample conversations, sandbox probes.

## Users

| User | Needs |
|---|---|
| COD customer whose delivery failed | fix it in one short chat, in their own language; be left alone if they say STOP |
| NDR desk (40 people and a desk lead) | see every chat, take over the hard ones, no double work |
| Ops head | know how many shipments were rescued and what each cost |
| Brand | fewer returns, no promises it did not authorise |

## Today

A courier reports a failed delivery. The desk calls from a spreadsheet and reaches about 35% of
customers, usually after the parcel is already marked for return. About 18% of COD shipments fail
on the first attempt, and each return costs the brand INR 150 to 200.

Failure reasons in the data: not reachable 38%, address issue 23%, asked for later 14%, refused 13%,
cash not ready 12%.

## Success measures (4 weeks, pilot brands)

| Measure | Target | How we count it |
|---|---|---|
| RTO rate | 31% to below 24% | returns / NDR shipments, from the TMS |
| Re-attempt success | above 70% | delivered / re-attempts booked (needs delivery events) |
| Median time to resolve | under 2 h | conversation start to verified TMS write |
| Reach | within 30 min of the failed attempt | first message time minus attempt time |
| Wrong or double writes | zero | audit of decisions against the TMS timeline |
| Cost per rescued shipment | under INR 10 | (model + channel + hosting) / rescues |

"Rescued" in the pilot means the TMS accepted a re-attempt, address or prepaid change. It is not
proof of delivery: the sandbox reports no delivery result.

## Scope

In: the five failure reasons; English, Hinglish, Hindi and Tamil; new slot, corrected address with
pincode check, switch to prepaid, confirmed return; one reminder; opt-out; web chat; desk console
with takeover; per-brand settings.

Out: real WhatsApp, voice calls, refunds or discounts of any kind, courier route planning,
payment collection (the TMS sends the link).

## Risks

| Risk | Handling |
|---|---|
| A lost response causes a second booking | one key per customer decision, saved first, verified on the timeline |
| A misread message books the wrong day | rules skip negated phrases; anything unclear gets a question |
| Address or phone reaches a third-party AI | address messages stay on our server; other text is masked |
| Model quota runs out (free tier) | rules answer clear messages; unclear ones get a question |
| Free hosting restarts or sleeps | all state in the database; unfinished writes resume |
| The TMS lacks guards (reattempt after return is accepted) | our code refuses every write but STOP once it knows the parcel is returned or closed |

## Week-1 questions for the client

Does the TMS report delivery results? Can a prepaid switch be undone? How long are idempotency keys
kept? Which hours may customers be messaged? What should happen when a re-attempt fails again?
