package com.cricketlive.realtime;

import com.cricketlive.dto.FeatureDtos.ChatMessageDto;
import com.cricketlive.dto.FeatureDtos.LeaderboardEntry;
import com.cricketlive.dto.MatchDtos.BallDto;
import com.cricketlive.dto.MatchDtos.InningsSummaryDto;
import com.cricketlive.model.Ball;
import com.cricketlive.repository.BallRepository;
import com.cricketlive.repository.MatchRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.net.URI;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;

@Component
public class MatchWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(MatchWebSocketHandler.class);

    private final BallRepository ballRepository;
    private final MatchRepository matchRepository;
    private final ObjectMapper objectMapper;

    private final ConcurrentHashMap<Long, CopyOnWriteArraySet<ClientSubscription>> rooms = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ClientSubscription> sessionIndex = new ConcurrentHashMap<>();

    public MatchWebSocketHandler(
            BallRepository ballRepository,
            MatchRepository matchRepository,
            ObjectMapper objectMapper) {
        this.ballRepository = ballRepository;
        this.matchRepository = matchRepository;
        this.objectMapper = objectMapper;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession rawSession) throws Exception {
        Map<String, String> params = parseQueryParams(rawSession.getUri());
        Long matchId = parseLong(params.get("matchId"));
        if (matchId == null) {
            rawSession.close(CloseStatus.BAD_DATA.withReason("matchId query parameter is required"));
            return;
        }
        if (!matchRepository.existsById(matchId)) {
            rawSession.close(CloseStatus.BAD_DATA.withReason("Match not found: " + matchId));
            return;
        }
        int since = parseInt(params.get("since"), 0);
        if (since < 0) since = 0;

        WebSocketSession safeSession = new ConcurrentWebSocketSessionDecorator(rawSession, 2000, 512 * 1024);
        ClientSubscription sub = new ClientSubscription(rawSession.getId(), safeSession, matchId, since);

        // Register BEFORE reading DB snapshot so no live ball can slip through between DB read & subscribe.
        sessionIndex.put(rawSession.getId(), sub);
        rooms.computeIfAbsent(matchId, k -> new CopyOnWriteArraySet<>()).add(sub);

        try {
            List<Ball> missed = ballRepository.findByMatchIdAndSeqGreaterThanOrderBySeqAsc(matchId, since);
            for (Ball ball : missed) {
                BallDto dto = BallDto.from(ball);
                String payload = serialize(dto);
                synchronized (sub) {
                    if (dto.seq() > sub.lastSentSeq) {
                        sendRaw(sub, payload);
                        sub.lastSentSeq = dto.seq();
                    }
                }
            }

            // Atomically drain buffered live events strictly after lastSentSeq, then switch to live mode.
            synchronized (sub) {
                sub.ballBuffer.sort(Comparator.comparingInt(QueuedBall::seq));
                for (QueuedBall qb : sub.ballBuffer) {
                    if (qb.seq() > sub.lastSentSeq) {
                        sendRaw(sub, qb.json());
                        sub.lastSentSeq = qb.seq();
                    }
                }
                sub.ballBuffer.clear();

                for (String eventJson : sub.eventBuffer) {
                    sendRaw(sub, eventJson);
                }
                sub.eventBuffer.clear();
                sub.replaying = false;
            }
        } catch (Exception ex) {
            log.warn("WebSocket replay failed for session {} match {}: {}", rawSession.getId(), matchId, ex.getMessage());
            cleanup(rawSession.getId());
            if (safeSession.isOpen()) {
                safeSession.close(CloseStatus.SERVER_ERROR.withReason("Replay failed"));
            }
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        String payload = message.getPayload();
        if ("ping".equalsIgnoreCase(payload.trim())) {
            ClientSubscription sub = sessionIndex.get(session.getId());
            if (sub != null) {
                synchronized (sub) {
                    sendRaw(sub, "{\"type\":\"pong\"}");
                }
            }
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        cleanup(session.getId());
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        cleanup(session.getId());
    }

    public void deliverBallLocal(Long matchId, int seq, String jsonPayload) {
        CopyOnWriteArraySet<ClientSubscription> room = rooms.get(matchId);
        if (room == null || room.isEmpty()) return;
        for (ClientSubscription sub : room) {
            synchronized (sub) {
                if (sub.replaying) {
                    sub.ballBuffer.add(new QueuedBall(seq, jsonPayload));
                } else if (seq > sub.lastSentSeq) {
                    sendRaw(sub, jsonPayload);
                    sub.lastSentSeq = seq;
                }
            }
        }
    }

    public void deliverEventLocal(Long matchId, String jsonPayload) {
        CopyOnWriteArraySet<ClientSubscription> room = rooms.get(matchId);
        if (room == null || room.isEmpty()) return;
        for (ClientSubscription sub : room) {
            synchronized (sub) {
                if (sub.replaying) {
                    sub.eventBuffer.add(jsonPayload);
                } else {
                    sendRaw(sub, jsonPayload);
                }
            }
        }
    }

    public String serializeBall(BallDto dto) {
        return serialize(dto);
    }

    public String serializeEvent(String type, Map<String, Object> fields) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", type);
        payload.putAll(fields);
        return serialize(payload);
    }

    public String serializeCommentary(Long matchId, int seq, String commentary) {
        return serializeEvent("commentary", Map.of(
            "matchId", matchId,
            "seq", seq,
            "commentary", commentary
        ));
    }

    public String serializeWicket(BallDto ball) {
        return serializeEvent("wicket", Map.of(
            "matchId", ball.matchId(),
            "seq", ball.seq(),
            "innings", ball.innings(),
            "overLabel", ball.overLabel(),
            "batsman", ball.dismissedBatsman() != null ? ball.dismissedBatsman() : ball.batsman(),
            "bowler", ball.bowler(),
            "wicketType", ball.wicketType() != null ? ball.wicketType() : "OUT",
            "score", ball.inningsRunsAfter() + "/" + ball.inningsWicketsAfter(),
            "overs", ball.oversDisplayAfter()
        ));
    }

    public String serializeChat(ChatMessageDto chat) {
        return serialize(chat);
    }

    public String serializeLeaderboard(Long matchId, List<LeaderboardEntry> entries) {
        return serializeEvent("leaderboard", Map.of(
            "matchId", matchId,
            "leaderboard", entries
        ));
    }

    public String serializeInningsSummary(Long matchId, InningsSummaryDto summary) {
        return serializeEvent("innings_summary", Map.of(
            "matchId", matchId,
            "summary", summary
        ));
    }

    public String serializeMatchUpdate(Long matchId, Object matchSummary) {
        return serializeEvent("match_update", Map.of(
            "matchId", matchId,
            "match", matchSummary
        ));
    }

    public int getActiveConnections(Long matchId) {
        CopyOnWriteArraySet<ClientSubscription> room = rooms.get(matchId);
        return room == null ? 0 : room.size();
    }

    public int getTotalActiveConnections() {
        return sessionIndex.size();
    }

    private void sendRaw(ClientSubscription sub, String json) {
        if (!sub.session.isOpen()) {
            cleanup(sub.sessionId);
            return;
        }
        try {
            sub.session.sendMessage(new TextMessage(json));
        } catch (IOException | IllegalStateException ex) {
            cleanup(sub.sessionId);
        }
    }

    private void cleanup(String sessionId) {
        ClientSubscription sub = sessionIndex.remove(sessionId);
        if (sub != null) {
            CopyOnWriteArraySet<ClientSubscription> room = rooms.get(sub.matchId);
            if (room != null) {
                room.remove(sub);
                if (room.isEmpty()) {
                    rooms.remove(sub.matchId, room);
                }
            }
        }
    }

    private String serialize(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (JsonProcessingException ex) {
            throw new RuntimeException("Failed to serialize WebSocket event", ex);
        }
    }

    private Map<String, String> parseQueryParams(URI uri) {
        Map<String, String> map = new HashMap<>();
        if (uri == null || uri.getRawQuery() == null) return map;
        for (String pair : uri.getRawQuery().split("&")) {
            int idx = pair.indexOf('=');
            if (idx > 0 && idx < pair.length() - 1) {
                map.put(pair.substring(0, idx), pair.substring(idx + 1));
            }
        }
        return map;
    }

    private Long parseLong(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private int parseInt(String value, int fallback) {
        if (value == null || value.isBlank()) return fallback;
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private record QueuedBall(int seq, String json) {}

    private static final class ClientSubscription {
        final String sessionId;
        final WebSocketSession session;
        final Long matchId;
        int lastSentSeq;
        boolean replaying = true;
        final List<QueuedBall> ballBuffer = new ArrayList<>();
        final List<String> eventBuffer = new ArrayList<>();

        ClientSubscription(String sessionId, WebSocketSession session, Long matchId, int since) {
            this.sessionId = sessionId;
            this.session = session;
            this.matchId = matchId;
            this.lastSentSeq = since;
        }
    }
}
