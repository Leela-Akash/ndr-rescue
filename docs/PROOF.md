# Proof, requirement by requirement

Checked on 26 Dec 2026. Live build `e9cd3f7` (`/health` shows it). Later commits change documents only.
Rows below that name an older build were not repeated on this one, unless the next section says so.
1382 tests, 0 failures, 1 skipped (a smoke test that needs a real TMS key); CI runs them on every push.

**Words used:** *live* = seen on the deployed app; *test* = an automated test (class and method);
*local* = seen on a copy run on the developer's PC.

## Mandatory

| Item | Proof | Not proven |
|---|---|---|
| M1 discovery, up to 2 pages | [discovery.md](discovery.md): users, today's process, success measures, scope, risks | not reviewed with a real user |
| M2 TMS client: retries, backoff, rate limit, pagination, idempotent writes | tests `EvalFlowTest.serverErrorsAndRateLimitsAreRetried`, `lostResponseIsRetriedWithTheSameKeyAndBooksOnce`; `RateLimiterTest`; `QueueTest`; `FeedReminderTest.aFailureAddedJustBeforeTheListGrewANewPageIsNotMissed`, `aFailedReadOfTheNewPageDoesNotDropTheOldOne`. Live: two identical messages at once made one booking; 12 chats back to back, 12/12 correct ([PERF.md](PERF.md)) | the feed's page rollover has not happened live; a restart forgets the call count |
| M3 agent per failure reason, customer's language, structured outcome | tests `booksInHinglishHindiAndTamilAndRepliesInTheSameLanguage`, `aMissingLandmarkIsAskedForAndAShortAnswerCompletesIt`, `aBadOrUnservedPincodeIsAskedAgainAndTheRestIsKept`, `returnsAreConfirmedFirstInEveryLanguage`. Live: rows below | 60 unseen messages on build `4aa26fd`: 34 right on the first reply, 46 after one "yes", 1 wrong write, 0 missed STOPs ([EVAL.md](EVAL.md)); not measured again after the 26 Dec fixes |
| M3 confirms back, one reminder, polite close on refusal or abuse | every write is answered with what was done; `FeedReminderTest.oneReminderAndNeverASecond`; live on `f4fe955`: one reminder and no second one; live abuse and refund cases wrote nothing | |
| M4 write-back and per-shipment timeline | live: re-attempt, address, payment link, return and opt-out read back from the TMS; `ConsoleTest.listsChatsWithFiltersTimelineAndMetricsAndNeverTheKey` | delivery itself: the sandbox reports none |
| M5 console: list with filters, chat view, takeover, metrics | `ConsoleTest` (9 tests); live on `f4fe955`: takeover, also in mid-message, demo address masking and self-refresh; local screenshots of the final layout on desktop and 390 px; live on `e2e8092`: the console on a desktop; on `4aa26fd`: takeover, masking and self-refresh again, no sideways scroll at 390 px and 800 px, axe clean | not tried on a real phone |
| M6 masked PII, no refund or discount promises, STOP | `addressesAndNumbersNeverReachTheModel`, `GroqClassifierTest.masksNumbersAndHoldsBackAddresses`, `stopWorksInEveryLanguage`, `stopOptsOutAndNothingIsEverSentAgain`. Live: refund, prompt injection and STOP-then-book in several languages | masking uses word lists: a name, or an address with none of the words, can pass |

## Checked on build `e9cd3f7`

This build reads "don't call me, just message me" as a choice of channel, leaves a correction of a saved address
to a person, asks once more before passing an unclear return to the desk, stops reading Hindi "छूट गया" as a
discount demand, and reads a few more words.

- A parcel returned by the desk (`DLVSE3ED4CD2`): four requests in four languages got "this parcel is closed" and
  nothing was written.
- 12 chats back to back through the eval endpoints: **10 of 12 as scripted**, in 64 s, median 411 ms, slowest
  26 s. "திங்கட்கிழமை மாலை அனுப்புங்க" was asked "did you mean Monday evening?" instead of being booked, and
  "don't call, somvar ko aana" **opted the customer out**. The previous build's rules answer the second the same
  way, and the change to day reading in this build does not touch weekdays.
- "Don't call me, just message me" in five wordings across four languages: none opted out and nothing was
  written; each chat then booked Monday evening (the Tamil spelling above after one "yes").
- STOP in four languages and "don't call or message me": each opted out, and nothing was written afterwards.
- A correction after a saved address: the address did not change, the chat reached the queue, and it left the
  queue once the whole address was sent (`DLVSCDCFF12E`).
- "मेरा कॉल छूट गया था, ..." and "28 tarik ko subah bhej do" booked. An insisting answer to "return it?" was
  asked once more, then queued, with nothing returned. "manager se baat karao" and its Tamil form were queued.
- Home, chat, console, brands and a chat timeline at 390, 800 and 1366 px, with the new queue labels on screen:
  no sideways scroll, no axe violations, no script errors.
- Older message sets, without the model: no new wrong write and no new missed STOP.

## Checked on build `4aa26fd`

This build changes the screens (stylesheet, templates, static pages), adds a "Talk to a person" example in four
languages, and stops an empty brand name from breaking the console. No Java code of the app changed.

- A parcel returned by the desk (`DLVA950100601`): four requests in four languages got "this parcel is closed"
  and nothing was written.
- 12 chats back to back through the eval endpoints: 12/12 correct in the TMS in 63 s, median 311 ms, slowest
  487 ms.
- Asking for a person in four languages wrote nothing and reached the queue. The new example button did the same
  from the chat page on a phone-width screen.
- Home, chat, console and brands at 390, 800 and 1366 px, in a browser that had loaded the old design before and
  in a fresh one: the new stylesheet, no sideways scroll, no axe violations, no script errors.
- On a 1366 x 650 window the home page's phone picture and both rows of console numbers show without scrolling.
- "Reached within 30 min" showed 100% (6 of 6) after six failed deliveries were created in the sandbox and the
  live feed contacted them.
- Scripted console checks: all 10 passed (booking, takeover also while a write was waiting, address hidden,
  self-refresh, one reminder and no second one).
- Older message sets: the same results as on the build before.

## Checked on build `f4fe955`

- A parcel returned by the desk (`DLVA950100753`): four requests in four languages got "this parcel is closed"
  and nothing was written.
- 12 chats back to back through the eval endpoints: 12/12 correct in the TMS in 113 s, median 319 ms. Two
  replies took 48 s and 53 s: the check script and the app share one sandbox key, and the server log shows
  the TMS answering 429 ("retry after 52 s") before the slower one; the app waited and the write landed.
- "I want to talk to a person" and its Hinglish, Hindi and Tamil forms: each got the fixed reply in that
  language, wrote nothing to the TMS, and appeared in the queue as "Customer asked for a person".
- A day asked for with STOP, a conditional booking and paying online on a condition behaved as before.
- Phone width, 390 px and 800 px: home, chat, console and brands do not scroll sideways, in a browser that
  had loaded the old build before and in a fresh one. Before the deploy the console list overflowed by 56 px
  and 127 px. Static pages and the stylesheet are now sent with `Cache-Control: no-cache`.
- The Rescued card and the Rescued filter both gave 189; Returning gave 20 in both places.
- All older message sets gave the same results as on the build before. None of them asks for a person, so
  that behaviour rests on the tests (`UnderstandingTest`, `DeskTest`, `PersonStopTest`) and the four live chats.
- axe on a local copy of this code: no violations. It was not run again on the live build.
- Scripted console checks, run by the author: all 10 passed. The chat page booked a new day (`DLVS72134F41`);
  after a takeover, also one while a message was waiting 30 s for the TMS, there was no reply and nothing was
  written; the demo console hid the address and the list refreshed itself; an unanswered chat got one reminder
  and no second one.

## Checked on build `e2e8092`

- A parcel returned by the desk (`DLVA950100745`): four requests in four languages got "this parcel is closed"
  and nothing was written.
- 12 chats back to back through the eval endpoints: 12/12 correct in the TMS in 105 s, median 290 ms, slowest
  1.5 s.
- A day asked for with STOP, a conditional booking and paying online on a condition behaved as on `4611f48`.
- The Rescued card and the Rescued filter both gave 175; Returning gave 20 in both places.
- An opted-out chat says nobody can message the customer, and offers nothing to send.
- axe: no violations on the home page and on a customer chat long enough to scroll, at 1200 px and 390 px.
- All older message sets gave the same results as on the build before.

## Checked on build `4611f48`

- A parcel returned by the desk (`DLVA950100689`): four requests in four languages got "this parcel is closed"
  and nothing was written.
- 12 chats back to back through the eval endpoints: 12/12 correct in the TMS in 63 s, median 298 ms,
  slowest 527 ms.
- "if I am home I will pay by UPI" wrote nothing and asked; "yes" switched it to prepaid (`DLVA950100688`).
- The verb-last STOP and the conditional booking below were repeated and behaved the same.
- Scripted console checks, run by the author: all passed. Takeover, also while a message was waiting 30 s for the
  TMS (no reply, nothing written); demo address masking; the list refreshes itself; one reminder and no second one.

## Checked on build `134138b`

- A parcel returned by the desk (`DLVA950100675`): four requests in four languages got "this parcel is closed"
  and nothing was written.
- 12 chats back to back through the eval endpoints: 12/12 correct in the TMS in 65 s, median 339 ms. One request
  took 53 s, waiting for the sandbox's next minute of 30 calls.
- "बंद करो ये मैसेज भेजना" opted the customer out (`DLVA950100673`).
- "agar ghar pe raha to kal shaam ko bhej dena" wrote nothing and asked first; "haan" booked it (`DLVA950100674`).
- Scripted console checks, run by the author: all passed. Takeover, also while a message was waiting 30 s for the
  TMS (no reply, nothing written); demo address masking; the list refreshes itself; one reminder and no second one.

## Checked on build `17f3e87`

- A parcel returned by the desk (`DLVA950100662`): four requests in four languages got "this parcel is closed"
  and the TMS timeline did not change.
- 12 chats back to back through the eval endpoints: 12/12 correct in the TMS in 105 s, median 343 ms,
  slowest 2.4 s. They include "deliver tomorrow evening and stop messaging me": the TMS shows the booking, then
  the opt-out, and one reply says both.

## Scripted live checks on build `87ba44c`

Run by the author on 24 Dec against build `87ba44c`: all 10 passed.

- The chat page books a re-attempt (`DLVS78DC21B4`).
- After a takeover: no reply and no write.
- Takeover while a message was waiting 19 s for the TMS: no reply, nothing written.
- The demo console hides the address, and the list refreshes itself.
- An unanswered chat got one reminder, and no second one.

## Live NDR feed

A new sandbox NDR, `DLVS746C3F0E`, was created at 06:51:29 UTC. The Render log showed
`Feed: contacted 1 new failed deliveries` at 06:56:09 UTC, 4 minutes 40 seconds later (on an earlier build
of 24 Dec; the page rollover fix came after).

## Strict live check

Hostile cases through the public eval endpoints, reading the shipment in the TMS after each.

- First run (build `58f5d09`), 60 cases in four languages: TMS state correct in all 60 (31 February, Sunday,
  far date, "not tomorrow", bad or unserved pincode, changed mind, return then keep, refund demand, abuse,
  prompt injection, double message, STOP then book, two requests, typo).
- **Failed:** on a returned parcel the agent still wrote a re-attempt, payment link and address change.
- After the fix (build `87ba44c`): the 4 returned-parcel cases and 16 language, pincode, STOP and address
  cases all behaved as expected. The other first-run cases were not repeated on this build.

## Good to have and bonus

| Item | Proof | Not proven |
|---|---|---|
| G1 eval harness on the 300 samples | `EvalHarness.score` with `-Deval.pack=...`; results in [EVAL.md](EVAL.md) | the pack is not in the repo, so you need your own copy |
| G1 cost per rescued shipment in rupees | console card; `BrandCostTest.theConsoleShowsWhatARescueCosts` | an estimate at list prices |
| G2 per-brand tone, actions, languages | `app.brands` in `application.yml`; `BrandCostTest` | no brand is restricted on the live link |
| Bonus: pincode serviceability check | live: `999999` refused in English, Hindi and Tamil; `600020` saved | |
| Bonus: replies in Hindi and Tamil script | live: bookings, pincode refusal and STOP answered in both scripts | |
| Bonus: outbound voice call | left out on purpose, for privacy ([trade-off](../ARCHITECTURE.md#trade-offs)) | |

## Submission checklist

| Item | State |
|---|---|
| Public repo, commits across the 5 days | public; commits dated by the day the work was done (22 to 26 Dec) |
| No secrets in repo or history | full history scanned; every push is checked for the `.env` values |
| Live link works without a login (incognito) | `/`, `/chat.html`, `/health` answer 200; `/console` asks for a login |
| README: setup, `.env.example`, test logins, feature status, AI usage log | [README](../README.md), [AI_USAGE.md](AI_USAGE.md) |
| ARCHITECTURE: diagram, data model, trade-offs | [ARCHITECTURE.md](../ARCHITECTURE.md) |
| Endpoint names exactly as asked | live: `POST /api/eval/conversations` and `.../{id}/messages` |

## Known limits

- A request for a person is found by plain patterns. Some wordings will be missed, and the agent then
  answers as before; a message that only mentions talking to someone may occasionally be queued.
- The median time to resolve comes from demo chats, which are answered in seconds.
- A return made by the desk in the middle of a chat is seen only at the next read of the shipment.
- When many chats queue for the TMS, a reply can take up to about 55 seconds.
- A restart or deploy forgets the call count, so 30 calls a minute can be passed briefly; a 429 is retried.
- The feed starts at most 5 chats every 5 minutes (about 60 an hour) and silently skips a failure more than 60
  minutes old, so a large batch or a long outage leaves deliveries uncontacted ([README](../README.md#the-live-feed-and-its-limits)).
- A correction of a saved address is left to a person; the agent does not apply it.
- "Don't call" beside a delivery request can opt the customer out and drop the request ("don't call, send it
  Monday", "don't call, somvar ko aana", and some Hindi and Tamil forms). Found on 26 Dec; not fixed. A fix was
  written the same day and dropped before any deploy: a separate review found that it also let real opt-outs
  through, such as "don't call again, send it Monday" in Tamil.
- "Don't call/WhatsApp, send it Monday" is not read as an opt-out, although a customer could mean "don't call or
  WhatsApp".
- A remark typed after a new address in the same message can be saved as part of the street line.
- Free hosting sleeps without traffic; the first request then takes about 45 seconds.
