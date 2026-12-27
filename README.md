# CricketLive — Real-Time Live Cricket Match Companion

A full-stack **Java 21 (Spring Boot 3.5)** + **React 18 (Vite PWA)** real-time cricket companion built to satisfy every mandatory requirement (M1–M7), exact REST/WebSocket contract, multi-instance Redis Pub/Sub scaling (G1), AI innings summaries (G2), and bonus features (PWA offline scorecard, browser wicket push notifications, voice "Ask the match").

---

## Features Checklist

| Req | Feature | Status |
|---|---|---|
| **M1** | JWT auth (`signup`/`login`/`me`), BCrypt passwords, server-enforced `fan` and `admin` roles | ✅ |
| **M2** | Sequenced deliveries (`UNIQUE(match_id, seq)`), exact scorecard (runs, wickets, legal-ball overs, CRR/RRR, extras, fall of wickets) | ✅ |
| **M3** | Native WebSocket `/ws?matchId=<id>&since=<seq>` with zero-gap, zero-duplicate replay-before-live ordering; 50-client fan-out < 1s | ✅ |
| **M4** | Pre-over runs bucket predictions (`0-5`, `6-10`, `11+`), locked on over start (HTTP 409), no duplicates (HTTP 409), auto-scored (10 exact / 3 adjacent), live leaderboard | ✅ |
| **M5** | Real-time match chat, sliding-window rate limit (5 msgs / 10s → HTTP 429), AI moderation blocking abuse/harassment/profanity/spam (HTTP 422) | ✅ |
| **M6** | Async grounded 1-line commentary (never blocks live feed); grounded "Ask the match" with strict refusal for out-of-scope questions | ✅ |
| **M7** | Responsive mobile-first dark broadcast UI, loading/empty/error states, keyboard focus rings, skip link, ARIA live regions | ✅ |
| **G1** | Horizontal scaling across 2 backend instances with Redis Pub/Sub (`docker-compose.yml` + zero-dep RESP2 bridge) | ✅ |
| **G2** | AI innings summary with 3 grounded highlights when an innings completes | ✅ |
| **Bonus** | PWA with offline cached scorecard (`manifest.webmanifest` + `sw.js`), browser Push Notifications for wickets, Voice "Ask the match" (Web Speech API) | ✅ |

---

## Seeded Demo Accounts

| Role | Email | Password |
|---|---|---|
| **Admin** (can simulate balls & auto-feed) | `admin@cricketlive.local` | `Admin@123` |
| **Fan** | `fan@cricketlive.local` | `Fan@123` |

> Public `POST /api/auth/signup` **always** assigns `role: "fan"` regardless of payload.

---

## Quick Start (Local Development)

### 1. Backend (Java 21 + Spring Boot)
Uses an embedded file-backed H2 database by default — **zero external services required**.

```bash
cd cricket-live/backend
mvn spring-boot:run
```
Backend runs at `http://localhost:8080` and WebSocket at `ws://localhost:8080/ws`.

### 2. Frontend (React + Vite PWA)
```bash
cd cricket-live/frontend
npm install
npm run dev
```
Open `http://localhost:5173`. Vite proxies `/api` and `/ws` directly to `http://localhost:8080`.

### 3. Production Multi-Instance Scaling (G1: 2 Backend Instances + Postgres + Redis + Nginx)
```bash
cd cricket-live
docker compose up --build
```
- Frontend + Nginx load balancer: `http://localhost`
- Backend instance 1: `http://localhost:8081` (`INSTANCE_ID=node-1`, `REDIS_ENABLED=true`)
- Backend instance 2: `http://localhost:8082` (`INSTANCE_ID=node-2`, `REDIS_ENABLED=true`)

---

## API & WebSocket Contract

| Method / Protocol | Endpoint | Auth | Notes |
|---|---|---|---|
| `GET` | `/api/health` | Public | Returns `{ "status": "ok", ... }` |
| `POST` | `/api/auth/signup` | Public | `{ email, password, name }` → `201 { token, user }` (role always `fan`) |
| `POST` | `/api/auth/login` | Public | `{ email, password }` → `200 { token, user }` |
| `GET` | `/api/matches` | Public | List of matches with live summary |
| `GET` | `/api/matches/:id` | Public | Full match detail, scorecard, recent balls, crease state |
| `GET` | `/api/matches/:id/balls?since=<seq>` | Public | `{ "balls": [...] }` every ball strictly after `seq`, ordered asc |
| `WS` | `/ws?matchId=<id>&since=<seq>` | Public | JSON messages with `"type": "ball"` and increasing `"seq"` (plus `commentary`, `wicket`, `chat`, `leaderboard`, `innings_summary`, `match_update`) |
| `POST` | `/api/matches/:id/predictions` | Bearer | `{ innings, over, bucket }` where `bucket ∈ {0-5, 6-10, 11+}` |
| `GET` | `/api/matches/:id/leaderboard` | Public | Ranked fan leaderboard |
| `GET` / `POST` | `/api/matches/:id/chat` | Public / Bearer | `{ text }` — rate limit 5/10s (`429`), AI moderation (`422`) |
| `POST` | `/api/matches/:id/ask` | Public | `{ question }` → `{ answer, grounded, intent, sources }` |
| `POST` | `/api/matches/:id/simulate` | **Admin only** | Optional `{ count, event }` (`401` unauth, `403` fan) |
| `POST` | `/api/matches/:id/auto-simulate` | **Admin only** | `{ enabled, intervalMs }` |

---

## Running Tests & Load Verification

### Unit & Contract Integration Tests (includes 50-client WS fan-out + reconnect replay!)
```bash
cd cricket-live/backend
mvn test
```

### Live 50-Client WebSocket Load Test (against a running server)
```bash
node cricket-live/scripts/load-test.mjs http://localhost:8080 1
```

### Architecture & Walkthrough Answers
See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for the replay-before-live sequence diagram, anti-hallucination AI guardrails, and 100,000-fan scaling bottleneck analysis.
