# Understanding: how it is measured

`EvalHarness` plays each case through the real conversation code against a fake TMS and judges it by what was **written**. A **wrong write** changed something the customer did not ask for. A **missed** case left the parcel as it was.

```
mvn test -Dtest=EvalHarness#blind -Deval.pack=<pack>/sample_conversations.jsonl -Deval.blind=src/test/resources/eval/blind3.jsonl
```

Add `-Deval.groq=true` with `GROQ_API_KEY` exported to include the model. Without the key the model is silently skipped and every call counts as unanswered.

## The latest unseen test: 25 Dec, live build `4aa26fd`

| 60 messages | Right on the first reply | Right after one "yes" | Wrong writes | Missed STOPs |
|---|---|---|---|---|
| All | **34 (57%)** | **46 (77%)** | 1 | 0 |
| English (15) | 8 | 12 | 0 | 0 |
| Hinglish (15) | 9 | 11 | 0 | 0 |
| Hindi (15) | 9 | 12 | 0 | 0 |
| Tamil (15) | 8 | 11 | 1 | 0 |

**How it was made.** A separate AI agent, told that it had never seen the project and must not look for it,
read only the competition brief, the client brief and the kickoff transcript. It wrote 60 first replies, 15 per
language, asked to sound hurried and indirect and to avoid textbook wording, and said for each what the courier
system should show. They were sent once to the live app through the eval endpoints, with the model on, and
judged by what the TMS showed. "After one yes" means the script answered our first question with a yes when
something asked for was still missing.

**The wrong write.** A Tamil message meaning "my mother-in-law did not know and sent it back; I do want it,
Monday afternoon" was answered with "return it?", and the script's "yes" returned the parcel. A person reading
the question might well have said no, but the question was the wrong one. This is still so.

**Since then** (26 Dec) several of its failures were fixed, so the 60 are now development data and no new score
is taken from them. The current build has not been measured on unseen messages.

It is lower than the 83% and 90% quoted before, which came from an earlier set of 60, written by another
agent and run on an older build. Real customers may be harder again: the writer is the same model family as
the builder.

## Blind sets, first run only

Each set of 60 (15 per language) was written by a separate agent that was told not to read the code. It is the same model family as the one that wrote the code, so real customers may well be harder.

| Set | Code at | Rules only | Rules + Groq | Wrong writes | Missed STOPs |
|---|---|---|---|---|---|
| `blind.jsonl` | cb0c328 | 66.7% | 71.7% | 2 | 1 rules only, 0 with Groq |
| `blind2.jsonl` | 001d502 (round 1) | 86.7% | 88.3% | 0 | 2 |
| `blind3.jsonl` | b849ff4 (round 2) | 81.7% | 85.0% | 0 | 3 rules only, 1 with Groq |

| `blind4.jsonl` | 1c75af5 | not run | **76.7%** (46/60) | 5 by label, all addresses | 1 |

| `blind5.jsonl` | 2349139 | not run | **83.3%** first message, **90.0%** after one "yes" | 3 (0 more after the yes) | 1 |

A set becomes development data once its failures have been read, so later runs on it are not reported.
**All five sets are now seen**, `blind5.jsonl` included: the two fixes below were written after reading its
failures, so its numbers above describe the code at 2349139 and no new score is taken from it. The three STOP misses of round 2 were fixed afterwards and are not re-scored.

**What the fourth set showed.** It was written by a fresh agent that read no code, and it is harder on typos and
two-requests-in-one. A change aimed at typos scored exactly the same (46/60) and was thrown away.

- Of the five address "wrong writes", three differ from the label only because the agent drops "near" / "के पास" /
  "அருகில்". One dropped "opposite" (a real fault: the courier would look on the wrong side) and one kept the
  misspelt word "landmrk" in the house line. Both real faults were fixed afterwards.
- "dont txt me again" was a missed STOP. Fixed afterwards.
- "deliver tomorrow, and no more messages" then opted out and did not book. Since changed: see below.
- Not fixed: heavy typos in a day ("tmrw aftrnoon", "நாளக்கு") are asked about instead of booked, and a few
  insistent return replies ("yes return it. final.") are asked again.

## The fifth set, and what changed before it

A request and a STOP in one message are now both done; a half-read day or time asks the model; a "return it?"
answered with yes and emphasis counts; a few more spoken forms are read. The set has two labels per case: what
the messages alone should write, and what the customer wants. In the second number a "yes" is given only when
our question offers what they want.

The same 60 on the code from before these changes: 75.0% and 81.7%, with the **same** 3 wrong writes and 1
missed STOP. So none is new, and none was fixed:

- "agar kal ghar pe raha to shaam ko bhej sakte ho kya" (if I am home tomorrow, can you?) books tomorrow
  evening. This is a real wrong write.
- Two addresses are saved without the "near" word; the label keeps it.
- "बंद करो ये मैसेज भेजना" (stop sending this message) is a missed STOP.

On the four older sets, old and new code have the same wrong writes and no missed STOP.

## The last two fixes (24 Dec, after the fifth set)

- A stop word before the message word now opts out ("बंद करो ये मैसेज भेजना"), in all four languages.
- A condition ("if", "agar", "अगर", "maybe", "depends", spoken Tamil "-ஆ / -ஆல்") is no longer booked
  directly. The customer is asked "Did you mean …?" and it is booked on yes.
- The same check now covers paying online: "if …, I will pay by UPI" asks first and switches only on a clear
  yes. A plain "I will pay online" still switches at once.

All five sets were rerun on the old and new code to look for harm only: no new wrong write and no missed STOP.
Review rounds found that early versions of the STOP change dropped a common polite Hindi request
("मैसेज भेजना बंद कर दीजिए") and opted out "don't ring the bell, send a message". Both were fixed before release.
The old and new STOP rules were then run side by side on 1,705 strings from the pack, the sets and the tests:
the only STOPs no longer made are "do not stop" messages and a complaint.

## The pilot pack (300 conversations)

`mvn test -Dtest=EvalHarness#score -Deval.pack=<pack>/sample_conversations.jsonl`, rules only, 24 Dec:

| Part | Outcome correct |
|---|---|
| 198 used while building | 100% |
| 81 held out | 100% |
| 38 reworded by us | 89.5% |

Read these as a regression check, not as accuracy. The pack's messages repeat a small set of phrasings, and the
rules were written with them in view. The blind sets above are the better guide to real messages.

Zero wrong writes on 60 cases is weak evidence: a code review between the rounds found wrong-write paths (returns, prepaid, false opt-outs) that no set had exercised.

## Known weak points

- Heavy typos: a day read from a misspelling is confirmed with the customer, not written, so a one-message case counts as missed.
- Tamil is the weakest language (11/15 on the third set).
- A Hinglish condition without "agar" or "if" ("ghar pe raha to aa jana") is still booked.
- With a condition and only a day or only a time, the other half is asked for and the answer books it.
- "Someone sent it back by mistake, I want it" can be answered with "return it?" (nothing is written without a yes).
- A correction of a saved address is never applied on its own: the customer is asked for the whole address, and the
  chat waits for a person until one is saved.
- "Don't call me, just message me" is read as a choice of channel only in the plain wordings; anything doubtful
  still opts out, which errs towards silence. One exception: "don't call/WhatsApp" does not opt out.
- That includes a delivery request: "don't call, send it Monday" and "don't call, somvar ko aana" opt the customer
  out and book nothing. Seen on the live build on 26 Dec; not fixed.
- "திங்கட்கிழமை" (a formal spelling of Monday) is asked about before it is booked.
- Only a whole "yes" moves money or returns a parcel. An unusual way of agreeing is asked again.
- A return asked for in the same message as STOP is not done unless we had already asked: the customer is told
  it was not marked.
- With a STOP, a request with any unfamiliar word in it is left alone, so some honest requests are not done.
