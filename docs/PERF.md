# Performance measurements

Go / no-go limits from `docs/PLAN.md` section 6: cold start at most 120 s (no-go above 180 s), warm `/health` p95 at most 300 ms, RSS at most 420 MB, no OOM restart.

## 22 Dec 2026 - skeleton (Spring Boot 3.5.16, Java 21, only `/health`)

Image `ndr-rescue:final`, 235 MB, Alpine JRE 21. Run with `docker run --memory=512m --memory-swap=512m --cpus=0.1`. Host: Windows 11, Docker Desktop (WSL2), 12 CPUs. "Start" is `docker run` to first `/health` 200, polled every 250 ms from the host. Warm latency is 100 sequential requests from the host, so it includes the Docker port-forward.

| Run | Start to first 200 | Spring "Started in" | Memory idle | Memory after 100 requests | Warm p50 | Warm p95 |
|---|---|---|---|---|---|---|
| 1 | 50.3 s | 41.2 s | 97 MiB | 101 MiB | 19.0 ms | 60.4 ms |
| 2 | 46.7 s | 37.3 s | 96 MiB | 100 MiB | 17.5 ms | 29.5 ms |
| 3 | 43.9 s | 34.3 s | 96 MiB | 98 MiB | 7.0 ms | 31.4 ms |

No OOM kill and no restart in any run. Local verdict against the limits: start 44 to 50 s (limit 120 s), memory about 100 MiB (limit 420 MB), warm p95 30 to 60 ms (limit 300 ms): **pass**.

### Variants tried (same limits, one run each unless noted)

| Variant | Start to first 200 | Spring "Started in" | Verdict |
|---|---|---|---|
| Baseline, fat jar through `JarLauncher` | 44.8 s | 35.5 s | reference |
| AppCDS archive (verified mapped with `-Xshare:on`) | 48.2 s | 36.5 s | no gain |
| AppCDS + `lazy-initialization=true` | 29.7 s | 22.7 s | faster, but moves cost to the first request and hides startup errors; not adopted |
| AppCDS + `CICompilerCount=1` | 40.8 s | 31.3 s | no gain |
| AppCDS baseline re-run | 35.2 s | 26.4 s | same config as the 48.2 s run |

The same configuration ranged from 35 s to 48 s, so differences under about 10 s are noise. AppCDS and the single JIT thread were dropped. Lazy initialisation is the only lever that might matter; it is re-measured once the real app exists.

### Caveats

- A skeleton is much smaller than the final app (Flyway, Hikari, HTTP clients, Jackson, static React files). Startup grows with bean count, so the same measurement is repeated at the end of each day's work and the final app is measured on Render before submission.
- Docker's 0.1 CPU limit and Render's 0.1 CPU are similar in intent but are not the same machine; the Render numbers below are the ones that count.

## 23 Dec 2026 - phase A app (database, TMS client, eval endpoints)

Image 240 MB, `--memory=512m --cpus=0.1`, Postgres in a second local container.

| Measure | Result |
|---|---|
| `docker run` to first `/health` 200 (3 runs) | 47.9 s, 49.6 s, 48.8 s |
| Memory idle / after traffic | 134 MiB / 144 MiB |
| OOM kills, restarts | none |
| First eval start (cold JVM, real sandbox) | 5.0 s |
| Reschedule message with TMS write | 0.55 s |
| Repeat "yes" | 20 ms |
| `/health` p50 / p95 | 2 ms / 94 ms |

## 24 Dec 2026 - Render (Singapore, free), phase B

| Measure | Result |
|---|---|
| First `/health` after about 25 minutes idle (cold start) | **43.7 s** |
| `/health` when already awake | 98 to 530 ms |
| 12 live chats in four languages, request time | median 0.4 s, max 23.7 s |

An earlier try after 22 idle minutes answered in 0.5 s: the instance had not gone to sleep, cause unknown.

The 23.7 s request: not reproduced, and that build had no timing logs. A local run of the same chats with timing logs showed the TMS answering 429 with `retry-after` 29 s, which the client sleeps through when the budget allows; the test script shares the key's 30 calls a minute. Those 10 s and 25 s budgets have since been replaced: a request may now queue up to 55 s for a free TMS call.

## 24 Dec 2026 - 12 chats back to back on one new key (live)

| Round | Correct in the TMS | All 12 chats | Request median | Slowest |
|---|---|---|---|---|
| 1 | 12/12 | 67 s | 277 ms | 51 s |
| 3 | 12/12 | 65 s | 343 ms | 50 s |
| 4 | 12/12 | 67 s | 373 ms | 50 s |

On build `17f3e87`, one more round: 12/12 in 105 s, median 343 ms, slowest 2.4 s.

On build `134138b`: 12/12 in 65 s, median 339 ms, slowest 53 s.

On build `4611f48`: 12/12 in 63 s, median 298 ms, slowest 527 ms.

The slow request in each round is the one that waits for the next TMS minute. Round 2 broke off with a connection
reset on the testing PC; that request never reached the server log, so two fresh rounds were run.
