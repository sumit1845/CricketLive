package com.cricketlive.controller;

import com.cricketlive.dto.FeatureDtos.*;
import com.cricketlive.dto.MatchDtos.*;
import com.cricketlive.security.AuthPrincipal;
import com.cricketlive.service.AskMatchService;
import com.cricketlive.service.ChatService;
import com.cricketlive.service.MatchService;
import com.cricketlive.service.PredictionService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/matches")
public class MatchController {

    private final MatchService matchService;
    private final PredictionService predictionService;
    private final ChatService chatService;
    private final AskMatchService askMatchService;

    public MatchController(
            MatchService matchService,
            PredictionService predictionService,
            ChatService chatService,
            AskMatchService askMatchService) {
        this.matchService = matchService;
        this.predictionService = predictionService;
        this.chatService = chatService;
        this.askMatchService = askMatchService;
    }

    @GetMapping
    public List<MatchSummaryDto> listMatches() {
        return matchService.listMatches();
    }

    @GetMapping("/{id}")
    public MatchDetailDto getMatch(@PathVariable Long id) {
        return matchService.getMatchDetail(id);
    }

    @GetMapping("/{id}/balls")
    public BallsResponse getBalls(
            @PathVariable Long id,
            @RequestParam(name = "since", defaultValue = "0") int since) {
        return matchService.getBallsSince(id, since);
    }

    @PostMapping("/{id}/predictions")
    public ResponseEntity<PredictionDto> placePrediction(
            @PathVariable Long id,
            @AuthenticationPrincipal AuthPrincipal principal,
            @Valid @RequestBody PredictionRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(predictionService.placePrediction(id, principal, req));
    }

    @GetMapping("/{id}/predictions/me")
    public List<PredictionDto> getMyPredictions(
            @PathVariable Long id,
            @AuthenticationPrincipal AuthPrincipal principal) {
        return predictionService.getMyPredictions(id, principal);
    }

    @GetMapping("/{id}/leaderboard")
    public List<LeaderboardEntry> getLeaderboard(@PathVariable Long id) {
        return predictionService.getLeaderboard(id);
    }

    @GetMapping("/{id}/chat")
    public List<ChatMessageDto> getChat(@PathVariable Long id) {
        return chatService.getRecentMessages(id);
    }

    @PostMapping("/{id}/chat")
    public ResponseEntity<ChatMessageDto> postChat(
            @PathVariable Long id,
            @AuthenticationPrincipal AuthPrincipal principal,
            @Valid @RequestBody ChatRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(chatService.postMessage(id, principal, req));
    }

    @PostMapping("/{id}/ask")
    public AskResponse askMatch(
            @PathVariable Long id,
            @Valid @RequestBody AskRequest req) {
        return askMatchService.answer(id, req.question());
    }

    @PostMapping("/{id}/simulate")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Map<String, Object>> simulate(
            @PathVariable Long id,
            @RequestBody(required = false) SimulateRequest req) {
        List<BallDto> balls = matchService.simulate(id, req);
        return ResponseEntity.ok(Map.of(
            "simulated", balls.size(),
            "balls", balls,
            "match", matchService.getMatchDetail(id).match()
        ));
    }

    @PostMapping("/{id}/auto-simulate")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Map<String, Object>> autoSimulate(
            @PathVariable Long id,
            @RequestBody AutoSimulateRequest req) {
        boolean running = matchService.toggleAutoSimulate(id, Boolean.TRUE.equals(req.enabled()), req.intervalMs());
        return ResponseEntity.ok(Map.of(
            "matchId", id,
            "autoSimulating", running
        ));
    }
}
