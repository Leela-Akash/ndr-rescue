# Architecture

One Spring Boot application (Java 21) and one Postgres database. No queue service, no cache, no
front-end build: everything fits a free 512 MB instance and can be explained line by line.

```mermaid
flowchart LR
  G[Grader] -->|/api/eval| E[EvalController]
  C[Customer demo page] -->|/chat/api| W[ChatController]
  D[Ops desk] -->|/console| O[ConsoleController]
  P[cron-job.org] -->|/health| H[HealthController]
  E --> S[ConversationService<br/>rules decide what to say]
  W --> S
  O --> S
  F[FeedPoller] --> S
  S --> M[Masker + GroqClassifier]
  S --> X[DecisionService<br/>one write per decision]
  X --> T[TmsClient + RateLimiter]
  S --> T
  F --> T
  R[Reminders] --> T
  T --> TMS[(Dellivery TMS)]
  M -->|masked text only| GQ[(Groq)]
  S --> DB[(Neon Postgres)]
  X --> DB
  O --> DB
  R --> DB
```

## One customer message

1. STOP is checked first, and saved before anything queues behind it. A clear, complete request in the same
   message is sent to the TMS next, then the opt-out, then one last reply. That order is needed: the sandbox
   refuses every write once it has the opt-out. A restart still sends the saved opt-out, and not the request.
2. A lock per shipment makes messages about one parcel take turns. A parcel that is returned or closed gets
   no more writes: the sandbox would accept them, so this rule is ours.
3. Rules read the message (four languages). Only if they cannot, or only in part, is the masked text
   sent to Groq, which returns fixed labels. It never writes a reply. If the rules read a day without a time
   or a time without a day, the model may supply the other half, and the customer must say yes to it. A day
   given with a condition ("if", "maybe") is also asked about, not booked.
4. A write goes through `DecisionService`: the decision and its idempotency key are saved, then sent.
   If it has to wait for a free TMS call, STOP and takeover are checked again just before sending.
5. The reply comes from a fixed template, so nothing can promise a refund or a discount.
6. A customer who clearly asks for a person is put in "Needs a person" and told so, with no call or time
   promised; nothing is written for that. A clear request in the same message is still carried out, unless
   it is conditional or wanted only afterwards. A question asked earlier (return, payment) is dropped, so a
   "yes" in that message completes nothing. Plain patterns in four languages find these requests; they
   will miss some wordings, and the agent then answers as before.

## Data model

| Table | One row is | Notable columns |
|---|---|---|
| `conversations` | one chat about one shipment | `source` (EVAL, WEB, FEED), `attempted_at` (when delivery failed), `key_hash`, `key_enc` (AES-GCM), `ask_kind` (open question), `draft_*`, `booked_*`, `opted_out`, `taken_over`, `needs_human`, `asked_person_at`, `reminded_at`, `city` |
| `messages` | one message in or out | `direction`, `body`, `by_ops` |
| `decisions` | one change the customer decided on | `id` = idempotency key, exact `body`, `status` (PENDING, UNKNOWN, SUCCEEDED, FAILED, SUPERSEDED) |
| `events` | one line of a shipment's timeline | `type`, `detail` (never message or address text) |
| `model_usage` | tokens of one model call | `model`, token counts |

A partial unique index allows only one unfinished write per shipment (STOP excepted). "Closed" is learned
when a chat starts, from our own return, or from any later status read; a return made by the desk in the
middle of a chat is seen only at the next read.

## Trade-offs

| Choice | Gain | Cost |
|---|---|---|
| Rules first, model second | works with no model quota; predictable; every write is explainable | unusual phrasing gets a question instead of an action |
| Model returns labels, never text | cannot invent a promise or leak data in a reply | replies sound fixed |
| Messages that may hold an address are never sent to the model | no address reaches a third party | address parsing is ours, and simple |
| Ask before anything that costs money or cannot be undone | no wrong returns or payments | one more message |
| Idempotency key per decision, saved before the call | retries and restarts cannot book twice | one extra insert per write |
| Rate limit and pincode cache in memory | no extra service | after a restart or deploy the count starts again, so one minute can exceed 30; the TMS answers 429, which pauses all calls |
| A request may wait up to 55 s for a free TMS call | a burst is served, not refused | a slow answer under load; a client with a shorter timeout would give up |
| Server-rendered console that re-reads itself every 5 s | no front-end build | not push; stops after 10 idle minutes so Neon can sleep |
| No voice call | no spoken address reaches a third party: the browser's speech recognition sends audio to its maker's servers by default | customers who prefer to talk are not served |
| The demo login's view hides more than it needs to | its password is public, so an address, even a bare landmark, must not show | some harmless lines are hidden too. The one exception: a message that is exactly a published example button with no address in it is shown |
| Home page counts are kept for 15 minutes, read only when someone opens the page | visitors do not keep the database awake | the numbers can be 15 minutes old |
| The timeline shows only events that were recorded | nothing shown is guessed | chats from before this change have fewer lines |
| Free tiers (Render, Neon, Groq) | costs nothing | cold start about 45 s without the pinger; 100 model calls a day per model |

## What would change for production

A real WhatsApp provider and its opt-in rules; a shared rate limiter and more than one instance;
delivery results from the TMS to measure real rescues; single sign-on and an audit log for the desk;
a paid model tier with a larger labelled test set from real chats.
