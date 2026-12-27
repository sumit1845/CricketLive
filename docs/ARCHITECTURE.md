# CricketLive — Architecture & Walkthrough Notes

This document answers the key engineering walkthrough questions directly with exact code references.

---

## 1. How a Reconnecting Fan Gets Missed Balls (Exact Replay-Before-Live Protocol)

**Problem:** A naïve implementation ("query DB for `seq > since`, send rows, *then* subscribe to live room") has a race condition: any ball bowled between the DB query returning and the session joining the room is permanently lost.

**Our Solution (`MatchWebSocketHandler.java`):**
1. **Unique increasing `seq` per match:** Each delivery is persisted inside a per-match synchronized lock (`MatchService.matchLocks`) with DB constraint `UNIQUE(match_id, seq)` and index `idx_balls_match_seq`.
2. **Subscribe *before* snapshot:** When a client connects to `/ws?matchId=<id>&since=<seq>`, the server creates a `ClientSubscription` with `replaying = true` and adds it to the match room **before** querying the database.
3. **Buffer live deliveries during replay:** While `sub.replaying == true`, any live ball broadcast appends to `sub.ballBuffer` instead of writing straight to the socket.
4. **Replay missed balls strictly ordered:** The server queries `SELECT * FROM balls WHERE match_id = ? AND seq > ? ORDER BY seq ASC` and sends every missed ball in ascending order, advancing `sub.lastSentSeq`.
5. **Atomic switch to live mode:** Under `synchronized (sub)`, the handler sorts `sub.ballBuffer` by `seq`, emits only balls with `seq > sub.lastSentSeq` (eliminating any overlap/duplicates), flushes buffered non-ball events, and sets `sub.replaying = false`.
6. **Client tracking:** `src/lib/ws.js` persists `lastSeqRef` on every received ball and always reconnects with `/ws?matchId=<id>&since=<lastSeq>` using exponential backoff + jitter.

```mermaid
sequenceDiagram
    participant Client
    participant WS as MatchWebSocketHandler
    participant DB as SQL Database

    Client->>WS: Connect /ws?matchId=1&since=12
    WS->>WS: Register sub (replaying=true) in room[1]
    WS->>DB: SELECT * FROM balls WHERE match_id=1 AND seq>12 ORDER BY seq
    Note over WS: Any live ball (e.g. seq=15) goes into sub.ballBuffer
    DB-->>WS: Returns seq 13, 14, 15
    WS-->>Client: Send seq=13, 14, 15 (lastSentSeq=15)
    WS->>WS: Lock sub: drain buffer where seq > 15 (dedups seq=15!)
    WS->>WS: Set replaying=false
    WS-->>Client: Live ball seq=16 delivered immediately
```

---

## 2. How We Stop the AI From Inventing Stats (Anti-Hallucination Guardrails)

1. **Deterministic computation in Java, never LLM arithmetic:**
   - Every run, wicket, legal-ball over (`legalBalls / 6` + `.` + `legalBalls % 6`), run rate, strike rate, economy, extras breakdown, and fall-of-wickets record is computed directly in `ScorecardService.java` from stored `balls` rows.
2. **M6a — Grounded, non-blocking commentary:**
   - Live balls are committed and fanned out over WebSocket **immediately** (`eventPublisher.publishBall(...)`), and commentary runs asynchronously (`@Async CommentaryService.generateAndBroadcastAsync`).
   - Commentary is synthesized strictly from the ball's stored fields (`batsman`, `bowler`, `runsOffBat`, `extraType`, `wicketType`, `inningsRunsAfter`, `inningsWicketsAfter`, `overLabel`).
3. **M6b — Strict refusal in "Ask the match" (`AskMatchService.java`):**
   - **Topic allowlist + out-of-scope refusal:** Questions about weather, career stats, auction prices, salaries, ticket prices, injuries, umpires, pitch reports, future win probability, or trivia are immediately rejected with `grounded: false` and zero numbers.
   - **No-data refusal:** Before the first ball is bowled, stat queries refuse cleanly instead of inventing sample values.
   - **Unknown intent refusal:** Unmatched queries return the safe refusal message (`"I can only answer questions using the stored ball-by-ball data for this match..."`) instead of guessing.
   - **Source attribution:** Every grounded response returns `grounded: true` and `sources: [...]` pointing to the DB tables/aggregations used.
4. **M5 — Moderation with cricket context awareness (`ModerationService.java`):**
   - Normalizes leetspeak, strips repeated characters and punctuation obfuscation (`f.u.c.k`, `sh1t`), blocks profanity, slurs, threats, harassment, and spam/betting URLs with **HTTP 422**.
   - Preserves harmless cricket idioms (`"killer yorker"`, `"smashed that ball"`, `"die-hard fan"`, `"deadly spell"`).
   - Optional OpenAI moderation hook activates automatically when `AI_API_KEY` is provided.

---

## 3. What Breaks First at 100,000 Concurrent Fans (and How to Scale)

| Scale stage | First bottleneck | Why it breaks | Fix |
|---|---|---|---|
| **1–2k fans** | Single JVM thread-per-send fan-out & embedded H2 file DB | H2 single-writer lock contends on chat/prediction bursts; synchronous per-client socket writes increase p99 tail latency | Switch to **PostgreSQL** (`docker-compose.yml`), add dedicated async outbound send pool + bounded queue per session |
| **10–25k fans** | Single-node memory/sockets & DB read amplification | Every reconnecting fan or match-detail poll runs `SELECT * FROM balls ORDER BY seq`; 10k simultaneous reconnects hammer Postgres | Add **Redis snapshot caching** for scorecard/leaderboard + **Redis Pub/Sub** across multiple stateless backend nodes (already wired via `REDIS_ENABLED=true`!) |
| **50–100k fans** | **Single-node WebSocket fan-out & TCP epoll / OS file descriptors + Redis Pub/Sub publish amplification** | One node holding 100k open sockets exhausts `ulimit -n`, RAM (~3–6 GB socket buffers), and CPU serializing/writing 100k TCP frames per ball inside 1 second; **thundering-herd reconnects** after a brief network blip overwhelm the DB replay query | 1. **Tiered WebSocket Edge Gateways** (10–20 horizontally scaled nodes behind L4/L7 LB, ~5–10k WS conns/node, Netty/virtual threads or Go/Rust edge fan-out).<br>2. **Sharded Pub/Sub (Redis Streams / Kafka)** so each edge node subscribes once and fans out in parallel batches using **pre-serialized `ByteBuffer` frames**.<br>3. **Jittered reconnect backoff + CDN-cached replay chunks** (immutable ball segments like `seq 1..50`) so 100k reconnects never hit Postgres directly.<br>4. **Write path separation:** Redis atomic sliding-window rate limits (Lua script) for chat (since in-memory `rateWindows` is per-node!) + batch DB writes for chat & predictions. |
| **Read spikes (viral wicket)** | Prediction burst & leaderboard re-aggregation | Computing leaderboard with `findByMatchId` across 100k predictions per over becomes slow | Maintain incremental **Redis Sorted Set (`ZINCRBY`)** leaderboard and batch-score pending predictions via queue worker. |

> **Honest single-sentence answer for the walkthrough:** *"First thing to break at 100k fans is **TCP socket / outbound fan-out saturation on one node** (plus **in-memory per-node chat rate limiting** and **DB thundering-herd on reconnect replay**). We already solved multi-node fan-out with Redis Pub/Sub (`docker-compose.yml`), and the next step is moving reconnect replay snapshots to Redis/CDN, rate limits to Redis Lua, and leaderboard aggregation to a Redis Sorted Set."*
