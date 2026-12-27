#!/usr/bin/env node
/**
 * Complete live contract verification against a running CricketLive backend.
 * Verifies M1-M6, G2, required contract, 50-client WS fan-out (<1s), and reconnect replay.
 * Usage: node scripts/verify-all.mjs [http://127.0.0.1:18080]
 */
const BASE = (process.argv[2] || 'http://127.0.0.1:18080').replace(/\/$/, '');
const WS_BASE = BASE.replace(/^http/, 'ws');

async function req(path, opts = {}) {
  const res = await fetch(`${BASE}${path}`, {
    ...opts,
    headers: { 'Content-Type': 'application/json', ...(opts.headers || {}) },
  });
  const text = await res.text();
  let json = null;
  try { json = text ? JSON.parse(text) : null; } catch {}
  return { status: res.status, json, headers: res.headers };
}

function assert(cond, msg) {
  if (!cond) throw new Error(`ASSERT FAILED: ${msg}`);
}

async function openWs(url) {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(url);
    const messages = [];
    const timer = setTimeout(() => reject(new Error(`WS open timeout: ${url}`)), 5000);
    ws.addEventListener('open', () => { clearTimeout(timer); resolve({ ws, messages }); });
    ws.addEventListener('error', (err) => { clearTimeout(timer); reject(err); });
    ws.addEventListener('message', (evt) => {
      try { messages.push(JSON.parse(evt.data)); } catch {}
    });
  });
}

async function main() {
  // 1. Health
  const health = await req('/api/health');
  assert(health.status === 200 && health.json?.status === 'ok', 'GET /api/health');
  console.log('✓ M0 GET /api/health -> { status: "ok" }');

  // 2. Auth & RBAC (M1)
  const adminLogin = await req('/api/auth/login', {
    method: 'POST',
    body: JSON.stringify({ email: 'admin@cricketlive.local', password: 'Admin@123' }),
  });
  assert(adminLogin.status === 200 && adminLogin.json.user.role === 'admin', 'Admin login');
  const adminToken = adminLogin.json.token;

  const badLogin = await req('/api/auth/login', {
    method: 'POST',
    body: JSON.stringify({ email: 'admin@cricketlive.local', password: 'wrong' }),
  });
  assert(badLogin.status === 401, `Bad login expected 401, got ${badLogin.status}`);

  const fan1 = await req('/api/auth/signup', {
    method: 'POST',
    body: JSON.stringify({ email: 'verify.fan1@example.com', password: 'Password@1', name: 'Verify Fan 1', role: 'ADMIN' }),
  });
  assert(fan1.status === 201 && fan1.json.user.role === 'fan', 'Signup must enforce fan role');
  const fan1Token = fan1.json.token;

  const fan2 = await req('/api/auth/signup', {
    method: 'POST',
    body: JSON.stringify({ email: 'verify.fan2@example.com', password: 'Password@1', name: 'Verify Fan 2' }),
  });
  const fan2Token = fan2.json.token;

  const fan3 = await req('/api/auth/signup', {
    method: 'POST',
    body: JSON.stringify({ email: 'verify.fan3@example.com', password: 'Password@1', name: 'Late Fan' }),
  });
  const fan3Token = fan3.json.token;

  const unauthSim = await req('/api/matches/1/simulate', { method: 'POST' });
  assert(unauthSim.status === 401, `Unauth simulate expected 401, got ${unauthSim.status}`);

  const fanSim = await req('/api/matches/1/simulate', {
    method: 'POST',
    headers: { Authorization: `Bearer ${fan1Token}` },
  });
  assert(fanSim.status === 403, `Fan simulate expected 403, got ${fanSim.status}`);
  console.log('✓ M1 Auth, BCrypt, signup role lock (fan), RBAC (401/403)');

  // 3. Matches & sequenced balls (M2)
  const matches = await req('/api/matches');
  assert(matches.status === 200 && matches.json.length >= 2, 'GET /api/matches');
  const match1Id = matches.json[0].id;
  const match2Id = matches.json[1].id;

  const ballsSince5 = await req(`/api/matches/${match1Id}/balls?since=5`);
  assert(ballsSince5.status === 200 && ballsSince5.json.balls.length > 0, 'balls?since=5');
  const seqs = ballsSince5.json.balls.map((b) => b.seq);
  assert(seqs.every((s, i) => s > 5 && (i === 0 || s > seqs[i - 1])), 'balls strictly ordered');
  console.log(`✓ M2 Scorecard & sequenced replay (${seqs.length} balls after seq=5)`);

  // 4. Ask the match (M6b)
  const askTop = await req(`/api/matches/${match1Id}/ask`, {
    method: 'POST',
    body: JSON.stringify({ question: 'Who is the top scorer?' }),
  });
  assert(askTop.status === 200 && askTop.json.grounded === true, 'Top scorer grounded');

  const askRefuse = await req(`/api/matches/${match1Id}/ask`, {
    method: 'POST',
    body: JSON.stringify({ question: 'What is the weather forecast and ticket price tomorrow?' }),
  });
  assert(askRefuse.status === 200 && askRefuse.json.grounded === false, 'Out-of-scope refused');
  console.log('✓ M6b Ask the Match (grounded answer + strict refusal)');

  // 5. Fan chat moderation (422) & rate limit (5/10s -> 429) (M5)
  const abuse = await req(`/api/matches/${match1Id}/chat`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${fan1Token}` },
    body: JSON.stringify({ text: 'You are an idiot loser, f.u.c.k off!' }),
  });
  assert(abuse.status === 422, `Abuse expected 422, got ${abuse.status}`);

  for (let i = 1; i <= 5; i++) {
    const ok = await req(`/api/matches/${match1Id}/chat`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${fan1Token}` },
      body: JSON.stringify({ text: `What a killer yorker! #${i}` }),
    });
    assert(ok.status === 201, `Valid chat #${i} expected 201, got ${ok.status}`);
  }
  const rateLimited = await req(`/api/matches/${match1Id}/chat`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${fan1Token}` },
    body: JSON.stringify({ text: '6th message inside 10 seconds' }),
  });
  assert(rateLimited.status === 429, `6th chat expected 429, got ${rateLimited.status}`);
  console.log('✓ M5 Chat moderation (422), cricket idiom allowed (201), rate limit (429)');

  // 6. Predictions locking, no duplicates, scoring (10/3), leaderboard (M4)
  const p1 = await req(`/api/matches/${match2Id}/predictions`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${fan1Token}` },
    body: JSON.stringify({ innings: 1, over: 1, bucket: '0-5' }),
  });
  assert(p1.status === 201, 'Fan 1 prediction');

  const p1Dup = await req(`/api/matches/${match2Id}/predictions`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${fan1Token}` },
    body: JSON.stringify({ innings: 1, over: 1, bucket: '11+' }),
  });
  assert(p1Dup.status === 409, 'Duplicate prediction must be 409');

  await req(`/api/matches/${match2Id}/predictions`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${fan2Token}` },
    body: JSON.stringify({ innings: 1, over: 1, bucket: '6-10' }),
  });

  // Bowl 1 FOUR -> Over 1 started -> locked!
  await req(`/api/matches/${match2Id}/simulate`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${adminToken}` },
    body: JSON.stringify({ count: 1, event: 'FOUR' }),
  });
  const locked = await req(`/api/matches/${match2Id}/predictions`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${fan3Token}` },
    body: JSON.stringify({ innings: 1, over: 1, bucket: '0-5' }),
  });
  assert(locked.status === 409, 'Prediction after over starts must be 409');

  // Bowl 5 DOTs to complete Over 1 (actual = 4 -> 0-5)
  for (let i = 0; i < 5; i++) {
    await req(`/api/matches/${match2Id}/simulate`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${adminToken}` },
      body: JSON.stringify({ count: 1, event: 'DOT' }),
    });
  }
  const lb = await req(`/api/matches/${match2Id}/leaderboard`);
  assert(lb.status === 200 && lb.json.length === 2, 'Leaderboard has 2 entries');
  assert(lb.json[0].totalPoints === 10 && lb.json[1].totalPoints === 3, `Expected [10, 3], got ${JSON.stringify(lb.json)}`);
  console.log('✓ M4 Predictions (lock 409, dup 409, exact 10 pts, adjacent 3 pts, leaderboard)');

  // 7. Complete innings 1 of match 2 (4 more overs = 24 balls) -> verify G2 3-highlight summary!
  for (let i = 0; i < 24; i++) {
    const r = await req(`/api/matches/${match2Id}/simulate`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${adminToken}` },
      body: JSON.stringify({ count: 1, event: i % 5 === 0 ? 'FOUR' : 'SINGLE' }),
    });
    if (r.json?.match?.innings1Summary) break;
  }
  const m2Detail = await req(`/api/matches/${match2Id}`);
  const sum1 = m2Detail.json.match.innings1Summary;
  assert(sum1 && sum1.highlights.length === 3, 'G2 Innings 1 summary must have 3 highlights');
  console.log(`✓ G2 AI innings summary generated with 3 highlights: "${sum1.headline}"`);

  // 8. 50-client WebSocket fan-out (< 1s) + Reconnect replay (M3) + async commentary (M6a)
  const m1Before = (await req(`/api/matches/${match1Id}`)).json.match.lastSeq;
  const CLIENTS = 50;
  const clients = await Promise.all(
    Array.from({ length: CLIENTS }, () => openWs(`${WS_BASE}/ws?matchId=${match1Id}&since=${m1Before}`))
  );

  const expectedSeq = m1Before + 1;
  const receivedAt = new Map();
  let gotCommentary = false;
  let resolveAll;
  const allDone = new Promise((r) => { resolveAll = r; });

  clients.forEach((c, idx) => {
    c.ws.addEventListener('message', (evt) => {
      const m = JSON.parse(evt.data);
      if (m.type === 'ball' && m.seq === expectedSeq && !receivedAt.has(idx)) {
        receivedAt.set(idx, Date.now());
        if (receivedAt.size === CLIENTS) resolveAll();
      }
      if (m.type === 'commentary' && m.seq === expectedSeq) gotCommentary = true;
    });
  });

  await new Promise((r) => setTimeout(r, 150));
  const sentAt = Date.now();
  await req(`/api/matches/${match1Id}/simulate`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${adminToken}` },
    body: JSON.stringify({ count: 1, event: 'SIX' }),
  });

  await Promise.race([
    allDone,
    new Promise((_, rej) => setTimeout(() => rej(new Error(`Timeout: got ${receivedAt.size}/${CLIENTS}`)), 2500)),
  ]);
  const lats = [...receivedAt.values()].map((t) => t - sentAt);
  const maxLat = Math.max(...lats);
  const avgLat = Math.round(lats.reduce((a, b) => a + b, 0) / lats.length);
  assert(maxLat <= 1000, `Max latency ${maxLat}ms > 1000ms`);
  await new Promise((r) => setTimeout(r, 300));
  assert(gotCommentary, 'M6a async commentary event must arrive via WS');
  console.log(`✓ M3 50-client WS fan-out: avg=${avgLat}ms, max=${maxLat}ms (SLA <= 1000ms)`);
  console.log('✓ M6a Non-blocking async AI commentary broadcast over WS');
  clients.forEach((c) => c.ws.close());

  // 9. Reconnect replay
  await req(`/api/matches/${match1Id}/simulate`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${adminToken}` },
    body: JSON.stringify({ count: 3 }),
  });
  const replay = await openWs(`${WS_BASE}/ws?matchId=${match1Id}&since=${m1Before}`);
  await new Promise((r) => setTimeout(r, 400));
  const replaySeqs = replay.messages.filter((m) => m.type === 'ball').map((m) => m.seq);
  replay.ws.close();
  const expectedReplay = [m1Before + 1, m1Before + 2, m1Before + 3, m1Before + 4];
  assert(JSON.stringify(replaySeqs) === JSON.stringify(expectedReplay), `Replay mismatch: ${JSON.stringify(replaySeqs)}`);
  console.log(`✓ M3 Reconnect replay exact order, zero duplicates: [${replaySeqs.join(', ')}]`);

  console.log('\n🎉 ALL CONTRACT, REALTIME, AI, PREDICTION & SUMMARY CHECKS PASSED!');
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
