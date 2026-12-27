#!/usr/bin/env node
/**
 * End-to-end verification script for evaluators / demos:
 *  - Verifies required REST contract endpoints
 *  - Connects 50 concurrent WebSocket clients to /ws?matchId=<id>&since=<seq>
 *  - Admin simulates live deliveries and asserts ALL 50 clients receive every ball within 1,000 ms
 *  - Verifies reconnect replay delivers missed balls in exact ascending order with zero duplicates
 *
 * Requires Node 22+ (built-in WebSocket & fetch) — zero npm dependencies!
 * Usage:
 *   node scripts/load-test.mjs [http://localhost:8080] [matchId]
 */

const BASE = (process.argv[2] || 'http://localhost:8080').replace(/\/$/, '');
const WS_BASE = BASE.replace(/^http/, 'ws');
const MATCH_ID = Number(process.argv[3] || 1);
const ADMIN_EMAIL = process.env.ADMIN_EMAIL || 'admin@cricketlive.local';
const ADMIN_PASSWORD = process.env.ADMIN_PASSWORD || 'Admin@123';
const CLIENT_COUNT = Number(process.env.CLIENTS || 50);

async function req(path, opts = {}) {
  const res = await fetch(`${BASE}${path}`, {
    headers: { 'Content-Type': 'application/json', ...(opts.headers || {}) },
    ...opts,
  });
  const text = await res.text();
  let json = null;
  try { json = text ? JSON.parse(text) : null; } catch {}
  return { status: res.status, json };
}

function assert(cond, msg) {
  if (!cond) {
    console.error(`FAIL: ${msg}`);
    process.exit(1);
  }
}

async function openClient(url) {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(url);
    const messages = [];
    ws.addEventListener('open', () => resolve({ ws, messages }));
    ws.addEventListener('error', (err) => reject(err));
    ws.addEventListener('message', (evt) => {
      try { messages.push(JSON.parse(evt.data)); } catch {}
    });
  });
}

async function main() {
  console.log(`Testing ${BASE} (matchId=${MATCH_ID}, clients=${CLIENT_COUNT})...`);

  const health = await req('/api/health');
  assert(health.status === 200 && health.json?.status === 'ok', 'GET /api/health failed');
  console.log('✓ GET /api/health -> { status: "ok" }');

  const login = await req('/api/auth/login', {
    method: 'POST',
    body: JSON.stringify({ email: ADMIN_EMAIL, password: ADMIN_PASSWORD }),
  });
  assert(login.status === 200 && login.json?.token, 'Admin login failed');
  const token = login.json.token;
  console.log('✓ POST /api/auth/login (admin)');

  const matchRes = await req(`/api/matches/${MATCH_ID}`);
  assert(matchRes.status === 200, `GET /api/matches/${MATCH_ID} failed`);
  const startSeq = matchRes.json.match.lastSeq;
  console.log(`✓ Match #${MATCH_ID} current lastSeq=${startSeq}`);

  // Connect 50 concurrent WS clients
  const clients = await Promise.all(
    Array.from({ length: CLIENT_COUNT }, () =>
      openClient(`${WS_BASE}/ws?matchId=${MATCH_ID}&since=${startSeq}`)
    )
  );
  console.log(`✓ Connected ${clients.length} WebSocket clients`);

  const expectedSeq = startSeq + 1;
  const receivedAt = new Map();
  let resolveAll;
  const allReceived = new Promise((r) => { resolveAll = r; });

  clients.forEach((c, idx) => {
    c.ws.addEventListener('message', (evt) => {
      const data = JSON.parse(evt.data);
      if (data.type === 'ball' && data.seq === expectedSeq && !receivedAt.has(idx)) {
        receivedAt.set(idx, Date.now());
        if (receivedAt.size === CLIENT_COUNT) resolveAll();
      }
    });
  });

  await new Promise((r) => setTimeout(r, 150));
  const sentAt = Date.now();
  const sim = await req(`/api/matches/${MATCH_ID}/simulate`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}` },
    body: JSON.stringify({ count: 1, event: 'SIX' }),
  });
  assert(sim.status === 200, `POST /api/matches/${MATCH_ID}/simulate failed (${sim.status})`);

  await Promise.race([
    allReceived,
    new Promise((_, rej) => setTimeout(() => rej(new Error(`Timeout waiting for ${CLIENT_COUNT} clients (got ${receivedAt.size})`)), 2500)),
  ]);

  const latencies = [...receivedAt.values()].map((t) => t - sentAt);
  const maxLatency = Math.max(...latencies);
  const avgLatency = Math.round(latencies.reduce((a, b) => a + b, 0) / latencies.length);
  console.log(`✓ All ${CLIENT_COUNT} clients received seq=${expectedSeq} (avg=${avgLatency}ms, max=${maxLatency}ms)`);
  assert(maxLatency <= 1000, `Max latency ${maxLatency}ms exceeded 1000ms SLA`);

  clients.forEach((c) => c.ws.close());

  // Reconnect replay: simulate 3 more balls while offline
  await req(`/api/matches/${MATCH_ID}/simulate`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}` },
    body: JSON.stringify({ count: 3 }),
  });

  const replayClient = await openClient(`${WS_BASE}/ws?matchId=${MATCH_ID}&since=${startSeq}`);
  await new Promise((r) => setTimeout(r, 500));
  const ballSeqs = replayClient.messages
    .filter((m) => m.type === 'ball')
    .map((m) => m.seq);
  replayClient.ws.close();

  const expectedReplay = [startSeq + 1, startSeq + 2, startSeq + 3, startSeq + 4];
  assert(
    JSON.stringify(ballSeqs) === JSON.stringify(expectedReplay),
    `Expected replay ${JSON.stringify(expectedReplay)}, got ${JSON.stringify(ballSeqs)}`
  );
  console.log(`✓ Reconnect replay verified exact ordered sequence: [${ballSeqs.join(', ')}]`);
  console.log('\nALL LOAD & REPLAY CHECKS PASSED!');
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
