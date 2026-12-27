package com.cricketlive;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class CricketLiveContractIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private ObjectMapper objectMapper;

    private String url(String path) {
        return "http://127.0.0.1:" + port + path;
    }

    private String wsUrl(String query) {
        return "ws://127.0.0.1:" + port + "/ws?" + query;
    }

    private HttpHeaders bearer(String token) {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) h.setBearerAuth(token);
        return h;
    }

    private String login(String email, String password) throws Exception {
        ResponseEntity<String> resp = rest.postForEntity(
            url("/api/auth/login"),
            Map.of("email", email, "password", password),
            String.class
        );
        assertEquals(HttpStatus.OK, resp.getStatusCode());
        return objectMapper.readTree(resp.getBody()).get("token").asText();
    }

    private String signupFan(String email, String name) throws Exception {
        ResponseEntity<String> resp = rest.postForEntity(
            url("/api/auth/signup"),
            Map.of("email", email, "password", "StrongPass@1", "name", name, "role", "ADMIN"),
            String.class
        );
        assertEquals(HttpStatus.CREATED, resp.getStatusCode());
        JsonNode json = objectMapper.readTree(resp.getBody());
        // Must enforce fan role on server even if caller submits role=ADMIN.
        assertEquals("fan", json.path("user").path("role").asText());
        return json.get("token").asText();
    }

    @Test
    void fullApiContractSecurityAiChatAndRealtimeTest() throws Exception {
        // 1. Health check
        System.out.println("[TEST] 1. health");
        ResponseEntity<String> health = rest.getForEntity(url("/api/health"), String.class);
        assertEquals(HttpStatus.OK, health.getStatusCode());
        assertEquals("ok", objectMapper.readTree(health.getBody()).get("status").asText());

        // 2. Auth + RBAC enforcement
        System.out.println("[TEST] 2. auth");
        String adminToken = login("admin@cricketlive.local", "Admin@123");
        String fanToken = signupFan("contract.fan1@example.com", "Contract Fan 1");
        String fan2Token = signupFan("contract.fan2@example.com", "Contract Fan 2");

        // Wrong login -> 401
        ResponseEntity<String> badLogin = rest.postForEntity(
            url("/api/auth/login"),
            Map.of("email", "admin@cricketlive.local", "password", "wrong"),
            String.class
        );
        assertEquals(HttpStatus.UNAUTHORIZED, badLogin.getStatusCode());

        // Simulate is admin-only: unauth -> 401, fan -> 403
        ResponseEntity<String> unauthSim = rest.postForEntity(url("/api/matches/1/simulate"), null, String.class);
        assertEquals(HttpStatus.UNAUTHORIZED, unauthSim.getStatusCode());

        ResponseEntity<String> fanSim = rest.exchange(
            url("/api/matches/1/simulate"), HttpMethod.POST, new HttpEntity<>(bearer(fanToken)), String.class);
        assertEquals(HttpStatus.FORBIDDEN, fanSim.getStatusCode());

        // 3. Matches & sequenced balls replay endpoint
        ResponseEntity<String> matchesResp = rest.getForEntity(url("/api/matches"), String.class);
        assertEquals(HttpStatus.OK, matchesResp.getStatusCode());
        JsonNode matches = objectMapper.readTree(matchesResp.getBody());
        assertTrue(matches.size() >= 2);
        long match1Id = matches.get(0).get("id").asLong();
        long match2Id = matches.get(1).get("id").asLong();

        ResponseEntity<String> ballsSince5 = rest.getForEntity(url("/api/matches/" + match1Id + "/balls?since=5"), String.class);
        assertEquals(HttpStatus.OK, ballsSince5.getStatusCode());
        JsonNode ballsArray = objectMapper.readTree(ballsSince5.getBody()).get("balls");
        assertTrue(ballsArray.size() > 0);
        int prevSeq = 5;
        for (JsonNode b : ballsArray) {
            int seq = b.get("seq").asInt();
            assertTrue(seq > prevSeq, "Balls must be strictly ordered after since=5");
            prevSeq = seq;
        }

        // 4. Ask the match: grounded answers + strict refusal
        ResponseEntity<String> askTop = rest.postForEntity(
            url("/api/matches/" + match1Id + "/ask"),
            Map.of("question", "Who is the top scorer?"),
            String.class
        );
        assertEquals(HttpStatus.OK, askTop.getStatusCode());
        JsonNode askTopJson = objectMapper.readTree(askTop.getBody());
        assertTrue(askTopJson.get("grounded").asBoolean());
        assertTrue(askTopJson.get("answer").asText().contains("runs"));

        ResponseEntity<String> askRefuse = rest.postForEntity(
            url("/api/matches/" + match1Id + "/ask"),
            Map.of("question", "What is the weather forecast and ticket price tomorrow?"),
            String.class
        );
        assertEquals(HttpStatus.OK, askRefuse.getStatusCode());
        JsonNode askRefuseJson = objectMapper.readTree(askRefuse.getBody());
        assertFalse(askRefuseJson.get("grounded").asBoolean(), "Out-of-scope questions must be refused");

        // 5. Fan chat: AI moderation (422) + valid cricket banter + rate limit (5 per 10s -> 429)
        ResponseEntity<String> abuseResp = rest.exchange(
            url("/api/matches/" + match1Id + "/chat"),
            HttpMethod.POST,
            new HttpEntity<>(Map.of("text", "You are an idiot loser, f.u.c.k off!"), bearer(fanToken)),
            String.class
        );
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, abuseResp.getStatusCode());

        for (int i = 1; i <= 5; i++) {
            ResponseEntity<String> okChat = rest.exchange(
                url("/api/matches/" + match1Id + "/chat"),
                HttpMethod.POST,
                new HttpEntity<>(Map.of("text", "What a killer yorker! Message " + i), bearer(fanToken)),
                String.class
            );
            assertEquals(HttpStatus.CREATED, okChat.getStatusCode(), "Message " + i + " within limit should succeed");
        }
        ResponseEntity<String> rateLimited = rest.exchange(
            url("/api/matches/" + match1Id + "/chat"),
            HttpMethod.POST,
            new HttpEntity<>(Map.of("text", "Sixth message too fast"), bearer(fanToken)),
            String.class
        );
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, rateLimited.getStatusCode());

        // 6. Predictions on match 2 (upcoming, over 1 not started yet)
        // Fan 1 predicts 0-5 (actual will be 4 runs -> exact = 10 pts)
        // Fan 2 predicts 6-10 (actual will be 4 runs -> adjacent = 3 pts)
        ResponseEntity<String> p1 = rest.exchange(
            url("/api/matches/" + match2Id + "/predictions"),
            HttpMethod.POST,
            new HttpEntity<>(Map.of("innings", 1, "over", 1, "bucket", "0-5"), bearer(fanToken)),
            String.class
        );
        assertEquals(HttpStatus.CREATED, p1.getStatusCode());

        // Duplicate prediction rejected with 409
        ResponseEntity<String> p1Dup = rest.exchange(
            url("/api/matches/" + match2Id + "/predictions"),
            HttpMethod.POST,
            new HttpEntity<>(Map.of("innings", 1, "over", 1, "bucket", "11+"), bearer(fanToken)),
            String.class
        );
        assertEquals(HttpStatus.CONFLICT, p1Dup.getStatusCode());

        ResponseEntity<String> p2 = rest.exchange(
            url("/api/matches/" + match2Id + "/predictions"),
            HttpMethod.POST,
            new HttpEntity<>(Map.of("innings", 1, "over", 1, "bucket", "6-10"), bearer(fan2Token)),
            String.class
        );
        assertEquals(HttpStatus.CREATED, p2.getStatusCode());

        // Bowl 1 ball (4 runs) -> Over 1 is now STARTED so new prediction must be LOCKED (409)
        String fan3Token = signupFan("contract.fan3@example.com", "Late Fan");
        rest.exchange(
            url("/api/matches/" + match2Id + "/simulate"),
            HttpMethod.POST,
            new HttpEntity<>(Map.of("count", 1, "event", "FOUR"), bearer(adminToken)),
            String.class
        );
        ResponseEntity<String> lockedPred = rest.exchange(
            url("/api/matches/" + match2Id + "/predictions"),
            HttpMethod.POST,
            new HttpEntity<>(Map.of("innings", 1, "over", 1, "bucket", "0-5"), bearer(fan3Token)),
            String.class
        );
        assertEquals(HttpStatus.CONFLICT, lockedPred.getStatusCode(), "Over 1 predictions must lock once started");

        // Bowl 5 more DOT balls to complete Over 1 (total = 4 runs -> bucket 0-5)
        for (int i = 0; i < 5; i++) {
            rest.exchange(
                url("/api/matches/" + match2Id + "/simulate"),
                HttpMethod.POST,
                new HttpEntity<>(Map.of("count", 1, "event", "DOT"), bearer(adminToken)),
                String.class
            );
        }

        // Leaderboard: Fan 1 = 10 pts, Fan 2 = 3 pts
        ResponseEntity<String> lbResp = rest.getForEntity(url("/api/matches/" + match2Id + "/leaderboard"), String.class);
        assertEquals(HttpStatus.OK, lbResp.getStatusCode());
        JsonNode lb = objectMapper.readTree(lbResp.getBody());
        assertEquals(2, lb.size());
        assertEquals("Contract Fan 1", lb.get(0).get("name").asText());
        assertEquals(10, lb.get(0).get("totalPoints").asInt());
        assertEquals("Contract Fan 2", lb.get(1).get("name").asText());
        assertEquals(3, lb.get(1).get("totalPoints").asInt());

        // 7. Real 50-client WebSocket fan-out (< 1s) + Reconnect replay test
        System.out.println("[TEST] 7. 50-client websocket fanout");
        int currentLastSeq = rest.getForEntity(url("/api/matches/" + match1Id), String.class).getBody() != null
            ? objectMapper.readTree(rest.getForEntity(url("/api/matches/" + match1Id), String.class).getBody())
                .path("match").path("lastSeq").asInt()
            : 0;

        int clientCount = 50;
        HttpClient wsHttp = HttpClient.newHttpClient();
        List<WebSocket> sockets = new ArrayList<>(clientCount);
        CountDownLatch targetBallLatch = new CountDownLatch(clientCount);
        int expectedLiveSeq = currentLastSeq + 1;
        long[] receiveTimestamps = new long[clientCount];

        for (int i = 0; i < clientCount; i++) {
            final int idx = i;
            WebSocket ws = wsHttp.newWebSocketBuilder()
                .buildAsync(URI.create(wsUrl("matchId=" + match1Id + "&since=" + currentLastSeq)), new WebSocket.Listener() {
                    final StringBuilder buf = new StringBuilder();
                    @Override
                    public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                        buf.append(data);
                        if (last) {
                            try {
                                JsonNode msg = objectMapper.readTree(buf.toString());
                                if ("ball".equals(msg.path("type").asText()) && msg.path("seq").asInt() == expectedLiveSeq) {
                                    receiveTimestamps[idx] = System.currentTimeMillis();
                                    targetBallLatch.countDown();
                                }
                            } catch (Exception ignored) {}
                            buf.setLength(0);
                        }
                        return WebSocket.Listener.super.onText(webSocket, data, last);
                    }
                }).get(5, TimeUnit.SECONDS);
            sockets.add(ws);
        }

        // Small settle so all 50 WS subscriptions complete server-side registration
        Thread.sleep(150);
        long sentAt = System.currentTimeMillis();
        ResponseEntity<String> simLive = rest.exchange(
            url("/api/matches/" + match1Id + "/simulate"),
            HttpMethod.POST,
            new HttpEntity<>(Map.of("count", 1, "event", "SIX"), bearer(adminToken)),
            String.class
        );
        assertEquals(HttpStatus.OK, simLive.getStatusCode());

        assertTrue(targetBallLatch.await(1500, TimeUnit.MILLISECONDS), "All 50 WS clients must receive the ball");
        long maxLatencyMs = 0;
        for (long ts : receiveTimestamps) {
            maxLatencyMs = Math.max(maxLatencyMs, ts - sentAt);
        }
        assertTrue(maxLatencyMs <= 1000, "Max fan-out latency across 50 clients must be <= 1000ms, got " + maxLatencyMs + "ms");

        for (WebSocket ws : sockets) {
            ws.sendClose(WebSocket.NORMAL_CLOSURE, "done");
        }

        // 8. Reconnect replay: simulate 3 balls while disconnected, reconnect with since=currentLastSeq
        System.out.println("[TEST] 8. reconnect replay maxLatency=" + maxLatencyMs + "ms");
        rest.exchange(
            url("/api/matches/" + match1Id + "/simulate"),
            HttpMethod.POST,
            new HttpEntity<>(Map.of("count", 3), bearer(adminToken)),
            String.class
        );
        List<Integer> replayedSeqs = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch replayLatch = new CountDownLatch(4); // 1 from step 7 + 3 missed
        WebSocket reconnectWs = wsHttp.newWebSocketBuilder()
            .buildAsync(URI.create(wsUrl("matchId=" + match1Id + "&since=" + currentLastSeq)), new WebSocket.Listener() {
                final StringBuilder buf = new StringBuilder();
                @Override
                public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                    buf.append(data);
                    if (last) {
                        try {
                            JsonNode msg = objectMapper.readTree(buf.toString());
                            if ("ball".equals(msg.path("type").asText())) {
                                replayedSeqs.add(msg.path("seq").asInt());
                                replayLatch.countDown();
                            }
                        } catch (Exception ignored) {}
                        buf.setLength(0);
                    }
                    return WebSocket.Listener.super.onText(webSocket, data, last);
                }
            }).get(5, TimeUnit.SECONDS);

        assertTrue(replayLatch.await(3, TimeUnit.SECONDS), "Reconnecting client must receive all 4 missed balls");
        assertEquals(
            List.of(currentLastSeq + 1, currentLastSeq + 2, currentLastSeq + 3, currentLastSeq + 4),
            replayedSeqs,
            "Missed balls must arrive in exact ascending order with zero duplicates"
        );
        reconnectWs.sendClose(WebSocket.NORMAL_CLOSURE, "done");
    }
}
