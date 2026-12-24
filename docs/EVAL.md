# Understanding: how it is measured

`EvalHarness` plays each case through the real conversation code against a fake TMS and judges it by what was **written**. A **wrong write** changed something the customer did not ask for. A **missed** case left the parcel as it was.

```
mvn test -Dtest=EvalHarness#blind -Deval.pack=<pack>/sample_conversations.jsonl -Deval.blind=src/test/resources/eval/blind3.jsonl
```

Add `-Deval.groq=true` with `GROQ_API_KEY` exported to include the model. Without the key the model is silently skipped and every call counts as unanswered.

## Blind sets, first run only

Each set of 60 (15 per language) was written by a separate agent that was told not to read the code. It is the same model family as the one that wrote the code, so real customers may well be harder.

| Set | Code at | Rules only | Rules + Groq | Wrong writes | Missed STOPs |
|---|---|---|---|---|---|
| `blind.jsonl` | cb0c328 | 66.7% | 71.7% | 2 | 1 rules only, 0 with Groq |
| `blind2.jsonl` | 001d502 (round 1) | 86.7% | 88.3% | 0 | 2 |
| `blind3.jsonl` | b849ff4 (round 2) | 81.7% | 85.0% | 0 | 3 rules only, 1 with Groq |

| `blind4.jsonl` | 1c75af5 | not run | **76.7%** (46/60) | 5 by label, all addresses | 1 |

A set becomes development data once its failures have been read, so later runs on it are not reported. The three STOP misses of round 2 were fixed afterwards and are not re-scored.

**What the fourth set showed.** It was written by a fresh agent that read no code, and it is harder on typos and
two-requests-in-one. A change aimed at typos scored exactly the same (46/60) and was thrown away.

- Of the five address "wrong writes", three differ from the label only because the agent drops "near" / "के पास" /
  "அருகில்". One dropped "opposite" (a real fault: the courier would look on the wrong side) and one kept the
  misspelt word "landmrk" in the house line. Both real faults were fixed afterwards.
- "dont txt me again" was a missed STOP. Fixed afterwards.
- "deliver tomorrow, and no more messages" opts out and does not book. That is deliberate: STOP wins.
- Not fixed: heavy typos in a day ("tmrw aftrnoon", "நாளக்கு") are asked about instead of booked, and a few
  insistent return replies ("yes return it. final.") are asked again.

## The pilot pack (300 conversations)

`mvn test -Dtest=EvalHarness#score -Deval.pack=<pack>/sample_conversations.jsonl`, rules only, 24 Dec:

| Part | Outcome correct |
|---|---|
| 198 used while building | 100% |
| 81 held out | 100% |
| 38 reworded by us | 94.7% |

Read these as a regression check, not as accuracy. The pack's messages repeat a small set of phrasings, and the
rules were written with them in view. The blind sets above are the better guide to real messages.

Zero wrong writes on 60 cases is weak evidence: a code review between the rounds found wrong-write paths (returns, prepaid, false opt-outs) that no set had exercised.

## Known weak points

- Heavy typos: a day read from a misspelling is confirmed with the customer, not written, so a one-message case counts as missed.
- Tamil is the weakest language (11/15 on the third set).
- Only a whole "yes" moves money or returns a parcel. An unusual way of agreeing is asked again.
- A request to return and to stop messaging in one message opts out and does not return the parcel.
