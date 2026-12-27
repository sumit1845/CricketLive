package com.cricketlive.realtime;

import com.cricketlive.dto.FeatureDtos.ChatMessageDto;
import com.cricketlive.dto.FeatureDtos.LeaderboardEntry;
import com.cricketlive.dto.MatchDtos.BallDto;
import com.cricketlive.dto.MatchDtos.InningsSummaryDto;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Publishes real-time match events to local WebSocket clients AND, when app.redis.enabled=true,
 * fans out across multiple backend instances using Redis Pub/Sub (zero extra jar dependency,
 * native RESP2 protocol over TCP).
 */
@Component
public class RedisPubSubEventPublisher implements MatchEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(RedisPubSubEventPublisher.class);

    private final MatchWebSocketHandler wsHandler;
    private final ObjectMapper objectMapper;
    private final boolean redisEnabled;
    private final String redisHost;
    private final int redisPort;
    private final String redisChannel;
    private final String instanceId;

    private volatile boolean running = true;
    private ExecutorService subscriberExecutor;
    private Socket subSocket;

    public RedisPubSubEventPublisher(
            MatchWebSocketHandler wsHandler,
            ObjectMapper objectMapper,
            @Value("${app.redis.enabled:false}") boolean redisEnabled,
            @Value("${app.redis.host:localhost}") String redisHost,
            @Value("${app.redis.port:6379}") int redisPort,
            @Value("${app.redis.channel:cricket:match-events}") String redisChannel,
            @Value("${app.instance-id:node-1}") String instanceId) {
        this.wsHandler = wsHandler;
        this.objectMapper = objectMapper;
        this.redisEnabled = redisEnabled;
        this.redisHost = redisHost;
        this.redisPort = redisPort;
        this.redisChannel = redisChannel;
        this.instanceId = instanceId;
    }

    @PostConstruct
    public void startSubscriber() {
        if (!redisEnabled) {
            log.info("[{}] Running in single-node WebSocket fan-out mode (app.redis.enabled=false)", instanceId);
            return;
        }
        subscriberExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "redis-pubsub-subscriber");
            t.setDaemon(true);
            return t;
        });
        subscriberExecutor.submit(this::subscribeLoop);
    }

    @PreDestroy
    public void shutdown() {
        running = false;
        closeQuietly(subSocket);
        if (subscriberExecutor != null) {
            subscriberExecutor.shutdownNow();
        }
    }

    @Override
    public void publishBall(Long matchId, BallDto ball) {
        String json = wsHandler.serializeBall(ball);
        wsHandler.deliverBallLocal(matchId, ball.seq(), json);
        publishEnvelope("ball", matchId, ball.seq(), json);
    }

    @Override
    public void publishCommentary(Long matchId, int seq, String commentary) {
        String json = wsHandler.serializeCommentary(matchId, seq, commentary);
        wsHandler.deliverEventLocal(matchId, json);
        publishEnvelope("event", matchId, null, json);
    }

    @Override
    public void publishWicket(Long matchId, BallDto ball) {
        String json = wsHandler.serializeWicket(ball);
        wsHandler.deliverEventLocal(matchId, json);
        publishEnvelope("event", matchId, null, json);
    }

    @Override
    public void publishChat(Long matchId, ChatMessageDto chat) {
        String json = wsHandler.serializeChat(chat);
        wsHandler.deliverEventLocal(matchId, json);
        publishEnvelope("event", matchId, null, json);
    }

    @Override
    public void publishLeaderboard(Long matchId, List<LeaderboardEntry> leaderboard) {
        String json = wsHandler.serializeLeaderboard(matchId, leaderboard);
        wsHandler.deliverEventLocal(matchId, json);
        publishEnvelope("event", matchId, null, json);
    }

    @Override
    public void publishInningsSummary(Long matchId, InningsSummaryDto summary) {
        String json = wsHandler.serializeInningsSummary(matchId, summary);
        wsHandler.deliverEventLocal(matchId, json);
        publishEnvelope("event", matchId, null, json);
    }

    @Override
    public void publishMatchUpdate(Long matchId, Object matchSummary) {
        String json = wsHandler.serializeMatchUpdate(matchId, matchSummary);
        wsHandler.deliverEventLocal(matchId, json);
        publishEnvelope("event", matchId, null, json);
    }

    private void publishEnvelope(String kind, Long matchId, Integer seq, String payloadJson) {
        if (!redisEnabled) return;
        try {
            Map<String, Object> env = new java.util.LinkedHashMap<>();
            env.put("origin", instanceId);
            env.put("kind", kind);
            env.put("matchId", matchId);
            if (seq != null) env.put("seq", seq);
            env.put("payload", payloadJson);
            String envJson = objectMapper.writeValueAsString(env);
            sendRedisPublish(redisHost, redisPort, redisChannel, envJson);
        } catch (Exception ex) {
            log.warn("[{}] Failed to publish event to Redis {}:{} - {}", instanceId, redisHost, redisPort, ex.getMessage());
        }
    }

    private void subscribeLoop() {
        while (running) {
            try (Socket socket = new Socket(redisHost, redisPort)) {
                this.subSocket = socket;
                socket.setSoTimeout(0);
                OutputStream out = socket.getOutputStream();
                BufferedInputStream in = new BufferedInputStream(socket.getInputStream());

                // Send RESP2 SUBSCRIBE <channel>
                out.write(encodeRespArray("SUBSCRIBE", redisChannel));
                out.flush();
                log.info("[{}] Subscribed to Redis Pub/Sub channel '{}' at {}:{}", instanceId, redisChannel, redisHost, redisPort);

                while (running) {
                    List<String> frame = readRespArray(in);
                    if (frame == null) break;
                    if (frame.size() >= 3 && "message".equals(frame.get(0))) {
                        handleIncomingEnvelope(frame.get(2));
                    }
                }
            } catch (Exception ex) {
                if (running) {
                    log.warn("[{}] Redis subscriber disconnected ({}), retrying in 2s...", instanceId, ex.getMessage());
                    try {
                        Thread.sleep(2000);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
    }

    void handleIncomingEnvelope(String envJson) {
        try {
            JsonNode node = objectMapper.readTree(envJson);
            String origin = node.path("origin").asText("");
            if (instanceId.equals(origin)) return; // Already delivered locally on publisher node.
            String kind = node.path("kind").asText();
            long matchId = node.path("matchId").asLong();
            String payload = node.path("payload").asText();
            if ("ball".equals(kind)) {
                int seq = node.path("seq").asInt();
                wsHandler.deliverBallLocal(matchId, seq, payload);
            } else {
                wsHandler.deliverEventLocal(matchId, payload);
            }
        } catch (Exception ex) {
            log.warn("Invalid Redis Pub/Sub envelope: {}", ex.getMessage());
        }
    }

    public static byte[] encodeRespArray(String... args) {
        StringBuilder sb = new StringBuilder();
        sb.append('*').append(args.length).append("\r\n");
        for (String arg : args) {
            byte[] bytes = arg.getBytes(StandardCharsets.UTF_8);
            sb.append('$').append(bytes.length).append("\r\n").append(arg).append("\r\n");
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void sendRedisPublish(String host, int port, String channel, String message) throws IOException {
        try (Socket sock = new Socket(host, port)) {
            sock.setSoTimeout(1500);
            OutputStream out = sock.getOutputStream();
            out.write(encodeRespArray("PUBLISH", channel, message));
            out.flush();
            // Read integer reply (e.g. ":1\r\n")
            BufferedReader br = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
            br.readLine();
        }
    }

    private static List<String> readRespArray(BufferedInputStream in) throws IOException {
        String header = readLine(in);
        if (header == null) return null;
        if (!header.startsWith("*")) return List.of();
        int count = Integer.parseInt(header.substring(1));
        List<String> items = new java.util.ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String lenLine = readLine(in);
            if (lenLine == null) return null;
            if (lenLine.startsWith("$")) {
                int len = Integer.parseInt(lenLine.substring(1));
                if (len < 0) {
                    items.add(null);
                } else {
                    byte[] data = in.readNBytes(len);
                    in.readNBytes(2); // CRLF
                    items.add(new String(data, StandardCharsets.UTF_8));
                }
            } else if (lenLine.startsWith(":")) {
                items.add(lenLine.substring(1));
            } else {
                items.add(lenLine);
            }
        }
        return items;
    }

    private static String readLine(BufferedInputStream in) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        int prev = -1;
        int cur;
        while ((cur = in.read()) != -1) {
            if (cur == '\n' && prev == '\r') {
                byte[] bytes = baos.toByteArray();
                return new String(bytes, 0, Math.max(0, bytes.length - 1), StandardCharsets.UTF_8);
            }
            baos.write(cur);
            prev = cur;
        }
        return baos.size() == 0 ? null : baos.toString(StandardCharsets.UTF_8);
    }

    private static void closeQuietly(Socket socket) {
        if (socket != null) {
            try { socket.close(); } catch (IOException ignored) {}
        }
    }
}
