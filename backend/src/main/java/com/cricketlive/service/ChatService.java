package com.cricketlive.service;

import com.cricketlive.dto.FeatureDtos.ChatMessageDto;
import com.cricketlive.dto.FeatureDtos.ChatRequest;
import com.cricketlive.exception.ApiException;
import com.cricketlive.model.ChatMessage;
import com.cricketlive.realtime.MatchEventPublisher;
import com.cricketlive.repository.ChatMessageRepository;
import com.cricketlive.repository.MatchRepository;
import com.cricketlive.security.AuthPrincipal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class ChatService {

    private final ChatMessageRepository chatRepository;
    private final MatchRepository matchRepository;
    private final ModerationService moderationService;
    private final MatchEventPublisher eventPublisher;
    private final int maxMessages;
    private final long windowSeconds;

    // Sliding-window rate limit buckets keyed by userId.
    private final ConcurrentHashMap<Long, ArrayDeque<Instant>> rateWindows = new ConcurrentHashMap<>();

    public ChatService(
            ChatMessageRepository chatRepository,
            MatchRepository matchRepository,
            ModerationService moderationService,
            MatchEventPublisher eventPublisher,
            @Value("${app.chat.max-messages:5}") int maxMessages,
            @Value("${app.chat.window-seconds:10}") long windowSeconds) {
        this.chatRepository = chatRepository;
        this.matchRepository = matchRepository;
        this.moderationService = moderationService;
        this.eventPublisher = eventPublisher;
        this.maxMessages = maxMessages;
        this.windowSeconds = windowSeconds;
    }

    public List<ChatMessageDto> getRecentMessages(Long matchId) {
        if (!matchRepository.existsById(matchId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Not Found", "Match not found");
        }
        List<ChatMessage> list = new ArrayList<>(chatRepository.findTop50ByMatchIdOrderByCreatedAtDesc(matchId));
        Collections.reverse(list);
        return list.stream().map(this::toDto).toList();
    }

    public ChatMessageDto postMessage(Long matchId, AuthPrincipal principal, ChatRequest req) {
        if (!matchRepository.existsById(matchId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Not Found", "Match not found");
        }
        String text = req.text() == null ? "" : req.text().trim();
        if (text.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Bad Request", "Message text cannot be blank");
        }

        // 1) Check sliding-window rate limit (5 accepted messages per 10 seconds per user).
        checkRateLimit(principal.userId());

        // 2) Run AI moderation before persisting or broadcasting (HTTP 422 on abuse).
        ModerationService.ModerationResult mod = moderationService.moderate(text);
        if (mod.flagged()) {
            throw new ApiException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "Moderation Blocked",
                mod.reason(),
                mod.categories()
            );
        }

        // 3) Atomically re-check and record the accepted message inside the sliding window.
        recordRateLimitHit(principal.userId());

        ChatMessage msg = new ChatMessage();
        msg.setMatchId(matchId);
        msg.setUserId(principal.userId());
        msg.setUserName(principal.name());
        msg.setUserRole(principal.role().name().toLowerCase());
        msg.setText(text);
        msg = chatRepository.save(msg);

        ChatMessageDto dto = toDto(msg);
        eventPublisher.publishChat(matchId, dto);
        return dto;
    }

    private void checkRateLimit(Long userId) {
        Instant now = Instant.now();
        Instant cutoff = now.minusSeconds(windowSeconds);
        ArrayDeque<Instant> bucket = rateWindows.computeIfAbsent(userId, k -> new ArrayDeque<>());
        synchronized (bucket) {
            while (!bucket.isEmpty() && !bucket.peekFirst().isAfter(cutoff)) {
                bucket.pollFirst();
            }
            if (bucket.size() >= maxMessages) {
                throwRateLimit(now, bucket.peekFirst());
            }
        }
    }

    private void recordRateLimitHit(Long userId) {
        Instant now = Instant.now();
        Instant cutoff = now.minusSeconds(windowSeconds);
        ArrayDeque<Instant> bucket = rateWindows.computeIfAbsent(userId, k -> new ArrayDeque<>());
        synchronized (bucket) {
            while (!bucket.isEmpty() && !bucket.peekFirst().isAfter(cutoff)) {
                bucket.pollFirst();
            }
            if (bucket.size() >= maxMessages) {
                throwRateLimit(now, bucket.peekFirst());
            }
            bucket.addLast(now);
        }
    }

    private void throwRateLimit(Instant now, Instant oldest) {
        long retryAfter = Math.max(1, Duration.between(now, oldest.plusSeconds(windowSeconds)).toSeconds() + 1);
        throw new ApiException(
            HttpStatus.TOO_MANY_REQUESTS,
            "Rate Limit Exceeded",
            "Too many messages: max " + maxMessages + " messages per " + windowSeconds + " seconds. Try again in " + retryAfter + "s.",
            List.of("rate_limit"),
            retryAfter
        );
    }

    private ChatMessageDto toDto(ChatMessage m) {
        return new ChatMessageDto(
            m.getId(),
            "chat",
            m.getMatchId(),
            m.getUserId(),
            m.getUserName(),
            m.getUserRole(),
            m.getText(),
            m.getCreatedAt()
        );
    }
}
