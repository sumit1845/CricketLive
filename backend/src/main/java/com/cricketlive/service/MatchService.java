package com.cricketlive.service;

import com.cricketlive.dto.MatchDtos.*;
import com.cricketlive.exception.ApiException;
import com.cricketlive.model.Ball;
import com.cricketlive.model.MatchEntity;
import com.cricketlive.realtime.MatchEventPublisher;
import com.cricketlive.repository.BallRepository;
import com.cricketlive.repository.ChatMessageRepository;
import com.cricketlive.repository.MatchRepository;
import com.cricketlive.repository.PredictionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.concurrent.*;

@Service
public class MatchService {

    private static final Logger log = LoggerFactory.getLogger(MatchService.class);

    private final MatchRepository matchRepository;
    private final BallRepository ballRepository;
    private final PredictionRepository predictionRepository;
    private final ChatMessageRepository chatRepository;
    private final ScorecardService scorecardService;
    private final PredictionService predictionService;
    private final CommentaryService commentaryService;
    private final InningsSummaryService inningsSummaryService;
    private final MatchEventPublisher eventPublisher;
    private final ObjectMapper objectMapper;

    // Per-match monitor locks guarantee strictly increasing seq numbers under concurrent simulate calls.
    private final ConcurrentHashMap<Long, Object> matchLocks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, ScheduledFuture<?>> autoSimTasks = new ConcurrentHashMap<>();
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2, r -> {
        Thread t = new Thread(r, "auto-simulator");
        t.setDaemon(true);
        return t;
    });
    private final Random random = new Random();

    public MatchService(
            MatchRepository matchRepository,
            BallRepository ballRepository,
            PredictionRepository predictionRepository,
            ChatMessageRepository chatRepository,
            ScorecardService scorecardService,
            PredictionService predictionService,
            CommentaryService commentaryService,
            InningsSummaryService inningsSummaryService,
            MatchEventPublisher eventPublisher,
            ObjectMapper objectMapper) {
        this.matchRepository = matchRepository;
        this.ballRepository = ballRepository;
        this.predictionRepository = predictionRepository;
        this.chatRepository = chatRepository;
        this.scorecardService = scorecardService;
        this.predictionService = predictionService;
        this.commentaryService = commentaryService;
        this.inningsSummaryService = inningsSummaryService;
        this.eventPublisher = eventPublisher;
        this.objectMapper = objectMapper;
    }

    @PreDestroy
    public void shutdown() {
        autoSimTasks.values().forEach(f -> f.cancel(false));
        scheduler.shutdownNow();
    }

    public List<MatchSummaryDto> listMatches() {
        return matchRepository.findAllByOrderByIdAsc().stream()
            .map(this::buildSummary)
            .toList();
    }

    public MatchDetailDto getMatchDetail(Long matchId) {
        MatchEntity match = findMatch(matchId);
        List<Ball> allBalls = ballRepository.findByMatchIdOrderBySeqAsc(matchId);
        List<Ball> inn1 = allBalls.stream().filter(b -> b.getInnings() == 1).toList();
        List<Ball> inn2 = allBalls.stream().filter(b -> b.getInnings() == 2).toList();

        InningsScorecard sc1 = scorecardService.computeInningsScorecard(match, 1, inn1);
        List<InningsScorecard> cards = new ArrayList<>();
        cards.add(sc1);
        if (!inn2.isEmpty() || match.getCurrentInnings() == 2) {
            cards.add(scorecardService.computeInningsScorecard(match, 2, inn2));
        }

        List<Ball> currentInningsBalls = match.getCurrentInnings() == 2 ? inn2 : inn1;
        ScorecardService.LiveCreaseState crease = scorecardService.computeCreaseState(match, match.getCurrentInnings(), currentInningsBalls);

        List<BallDto> recent = allBalls.stream()
            .skip(Math.max(0, allBalls.size() - 40))
            .map(BallDto::from)
            .toList();

        return new MatchDetailDto(
            buildSummary(match, allBalls, sc1, inn2.isEmpty() ? null : cards.get(1)),
            cards,
            recent,
            crease.batsman(),
            crease.nonStriker(),
            crease.bowler()
        );
    }

    public BallsResponse getBallsSince(Long matchId, int since) {
        if (!matchRepository.existsById(matchId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Not Found", "Match not found");
        }
        int safeSince = Math.max(0, since);
        List<BallDto> balls = ballRepository.findByMatchIdAndSeqGreaterThanOrderBySeqAsc(matchId, safeSince)
            .stream()
            .map(BallDto::from)
            .toList();
        return new BallsResponse(balls);
    }

    public List<BallDto> simulate(Long matchId, SimulateRequest request) {
        int count = (request != null && request.count() != null)
            ? Math.min(Math.max(request.count(), 1), 30)
            : 1;
        String forcedEvent = (request != null && request.event() != null && !request.event().isBlank())
            ? request.event().trim().toUpperCase(Locale.ROOT)
            : null;

        List<BallDto> created = new ArrayList<>();
        Object lock = matchLocks.computeIfAbsent(matchId, k -> new Object());
        synchronized (lock) {
            for (int i = 0; i < count; i++) {
                BallDto ball = simulateSingleBall(matchId, i == 0 ? forcedEvent : null);
                if (ball == null) break;
                created.add(ball);
            }
        }
        return created;
    }

    @Transactional
    public BallDto simulateSingleBall(Long matchId, String forcedEvent) {
        MatchEntity match = findMatch(matchId);
        if (match.getStatus() == MatchEntity.Status.COMPLETED) {
            stopAutoSimulate(matchId);
            throw new ApiException(HttpStatus.CONFLICT, "Match Completed", "This match is already completed.");
        }

        if (match.getStatus() == MatchEntity.Status.UPCOMING || match.getStatus() == MatchEntity.Status.INNINGS_BREAK) {
            match.setStatus(MatchEntity.Status.LIVE);
        }

        int innings = match.getCurrentInnings();
        List<Ball> inningsBalls = ballRepository.findByMatchIdAndInningsOrderBySeqAsc(matchId, innings);
        ScorecardService.LiveCreaseState crease = scorecardService.computeCreaseState(match, innings, inningsBalls);

        int prevRuns = inningsBalls.stream().mapToInt(Ball::getTotalRuns).sum();
        int prevWickets = (int) inningsBalls.stream().filter(Ball::isWicket).count();
        int prevLegal = (int) inningsBalls.stream().filter(Ball::isLegal).count();

        Outcome outcome = forcedEvent != null ? outcomeFromEvent(forcedEvent) : rollRandomOutcome();

        int nextSeq = match.getLastSeq() + 1;
        int overNumber = (prevLegal / 6) + 1;
        int legalAfter = prevLegal + (outcome.legal() ? 1 : 0);
        int ballInOver = outcome.legal() ? ((prevLegal % 6) + 1) : (prevLegal % 6);
        int totalRuns = outcome.runsOffBat() + outcome.extras();
        int runsAfter = prevRuns + totalRuns;
        int wicketsAfter = prevWickets + (outcome.wicket() ? 1 : 0);

        Ball ball = new Ball();
        ball.setMatchId(matchId);
        ball.setSeq(nextSeq);
        ball.setInnings(innings);
        ball.setOverNumber(overNumber);
        ball.setBallInOver(ballInOver);
        ball.setLegal(outcome.legal());
        ball.setBatsman(crease.batsman());
        ball.setNonStriker(crease.nonStriker());
        ball.setBowler(crease.bowler());
        ball.setRunsOffBat(outcome.runsOffBat());
        ball.setExtras(outcome.extras());
        ball.setExtraType(outcome.extraType());
        ball.setTotalRuns(totalRuns);
        ball.setWicket(outcome.wicket());
        ball.setWicketType(outcome.wicketType());
        ball.setDismissedBatsman(outcome.wicket() ? crease.batsman() : null);
        ball.setInningsRunsAfter(runsAfter);
        ball.setInningsWicketsAfter(wicketsAfter);
        ball.setOversDisplayAfter(ScorecardService.formatOvers(legalAfter));
        // Commentary is deliberately left empty and generated asynchronously (M6a non-blocking).
        ball.setCommentary("");

        ball = ballRepository.save(ball);
        match.setLastSeq(nextSeq);

        boolean overCompleted = outcome.legal() && legalAfter % 6 == 0;
        boolean maxOversReached = legalAfter >= match.getOversLimit() * 6;
        boolean allOut = wicketsAfter >= 10;
        boolean targetChased = innings == 2 && match.getTargetRuns() != null && runsAfter >= match.getTargetRuns();
        boolean inningsEnded = maxOversReached || allOut || targetChased;

        BallDto dto = BallDto.from(ball);

        // Broadcast the live ball IMMEDIATELY before any AI commentary work (M3 + M6a).
        eventPublisher.publishBall(matchId, dto);
        if (ball.isWicket()) {
            eventPublisher.publishWicket(matchId, dto);
        }

        // Kick off non-blocking async AI commentary generation (M6a).
        commentaryService.generateAndBroadcastAsync(ball.getId(), matchId, nextSeq);

        // Score predictions if the over ended or the innings finished early (M4).
        if (overCompleted || inningsEnded) {
            predictionService.scoreOverPredictions(matchId, innings, overNumber);
        }

        if (inningsEnded) {
            List<Ball> updatedInningsBalls = new ArrayList<>(inningsBalls);
            updatedInningsBalls.add(ball);
            InningsScorecard sc = scorecardService.computeInningsScorecard(match, innings, updatedInningsBalls);
            InningsSummaryDto summary = inningsSummaryService.generateSummary(sc);
            try {
                String json = objectMapper.writeValueAsString(summary);
                if (innings == 1) {
                    match.setInnings1SummaryJson(json);
                    match.setTargetRuns(runsAfter + 1);
                    match.setCurrentInnings(2);
                    match.setBattingTeam(match.getTeamB());
                    match.setBowlingTeam(match.getTeamA());
                    match.setStatus(MatchEntity.Status.INNINGS_BREAK);
                } else {
                    match.setInnings2SummaryJson(json);
                    match.setStatus(MatchEntity.Status.COMPLETED);
                    int target = match.getTargetRuns() != null ? match.getTargetRuns() : 0;
                    int inn1Runs = Math.max(0, target - 1);
                    if (runsAfter >= target) {
                        int wicketsLeft = Math.max(0, 10 - wicketsAfter);
                        match.setResultText(match.getTeamB() + " won by " + wicketsLeft + " wicket" + (wicketsLeft == 1 ? "" : "s"));
                    } else if (runsAfter == inn1Runs) {
                        match.setResultText("Match tied!");
                    } else {
                        int margin = inn1Runs - runsAfter;
                        match.setResultText(match.getTeamA() + " won by " + margin + " run" + (margin == 1 ? "" : "s"));
                    }
                    stopAutoSimulate(matchId);
                }
                eventPublisher.publishInningsSummary(matchId, summary);
            } catch (Exception ex) {
                log.warn("Could not serialize innings summary for match {}: {}", matchId, ex.getMessage());
            }
        }

        matchRepository.save(match);
        eventPublisher.publishMatchUpdate(matchId, buildSummary(match));
        return dto;
    }

    public boolean toggleAutoSimulate(Long matchId, boolean enabled, Integer intervalMs) {
        findMatch(matchId);
        if (!enabled) {
            stopAutoSimulate(matchId);
            return false;
        }
        stopAutoSimulate(matchId);
        int delay = intervalMs != null ? Math.min(Math.max(intervalMs, 500), 10000) : 1800;
        ScheduledFuture<?> task = scheduler.scheduleAtFixedRate(() -> {
            try {
                simulate(matchId, new SimulateRequest(1, null));
            } catch (ApiException ex) {
                if (ex.getStatus() == HttpStatus.CONFLICT) {
                    stopAutoSimulate(matchId);
                }
            } catch (Exception ex) {
                log.warn("Auto-simulation tick failed for match {}: {}", matchId, ex.getMessage());
            }
        }, 200, delay, TimeUnit.MILLISECONDS);
        autoSimTasks.put(matchId, task);
        return true;
    }

    public boolean isAutoSimulating(Long matchId) {
        ScheduledFuture<?> f = autoSimTasks.get(matchId);
        return f != null && !f.isCancelled() && !f.isDone();
    }

    private void stopAutoSimulate(Long matchId) {
        ScheduledFuture<?> f = autoSimTasks.remove(matchId);
        if (f != null) f.cancel(false);
    }

    public MatchSummaryDto buildSummary(MatchEntity match) {
        List<Ball> allBalls = ballRepository.findByMatchIdOrderBySeqAsc(match.getId());
        List<Ball> inn1 = allBalls.stream().filter(b -> b.getInnings() == 1).toList();
        List<Ball> inn2 = allBalls.stream().filter(b -> b.getInnings() == 2).toList();
        InningsScorecard sc1 = scorecardService.computeInningsScorecard(match, 1, inn1);
        InningsScorecard sc2 = inn2.isEmpty() ? null : scorecardService.computeInningsScorecard(match, 2, inn2);
        return buildSummary(match, allBalls, sc1, sc2);
    }

    private MatchSummaryDto buildSummary(MatchEntity match, List<Ball> allBalls, InningsScorecard sc1, InningsScorecard sc2) {
        InningsScorecard active = (match.getCurrentInnings() == 2 && sc2 != null) ? sc2 : sc1;
        int runs = (match.getCurrentInnings() == 2 && sc2 == null) ? 0 : active.runs();
        int wickets = (match.getCurrentInnings() == 2 && sc2 == null) ? 0 : active.wickets();
        int legalBalls = (match.getCurrentInnings() == 2 && sc2 == null) ? 0 : active.legalBalls();
        String overs = (match.getCurrentInnings() == 2 && sc2 == null) ? "0.0" : active.overs();
        double runRate = (match.getCurrentInnings() == 2 && sc2 == null) ? 0.0 : active.runRate();

        Integer runsNeeded = null;
        Integer ballsRemaining = null;
        Double rrr = null;
        if (match.getTargetRuns() != null && match.getCurrentInnings() == 2) {
            runsNeeded = Math.max(0, match.getTargetRuns() - runs);
            ballsRemaining = Math.max(0, match.getOversLimit() * 6 - legalBalls);
            rrr = ballsRemaining > 0 ? ScorecardService.calculateRunRate(runsNeeded, ballsRemaining) : 0.0;
        }

        return new MatchSummaryDto(
            match.getId(),
            match.getTitle(),
            match.getTeamA(),
            match.getTeamB(),
            match.getTeamAShort(),
            match.getTeamBShort(),
            match.getVenue(),
            match.getOversLimit(),
            match.getStatus().name(),
            match.getCurrentInnings(),
            match.getBattingTeam(),
            match.getBowlingTeam(),
            match.getTargetRuns(),
            match.getLastSeq(),
            runs,
            wickets,
            overs,
            legalBalls,
            runRate,
            rrr,
            runsNeeded,
            ballsRemaining,
            scorecardService.getNextPredictableOver(match, allBalls),
            match.getResultText(),
            parseSummary(match.getInnings1SummaryJson()),
            parseSummary(match.getInnings2SummaryJson()),
            isAutoSimulating(match.getId())
        );
    }

    private InningsSummaryDto parseSummary(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            return objectMapper.readValue(json, InningsSummaryDto.class);
        } catch (Exception ex) {
            return null;
        }
    }

    private MatchEntity findMatch(Long matchId) {
        return matchRepository.findById(matchId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Not Found", "Match not found: " + matchId));
    }

    private record Outcome(int runsOffBat, int extras, Ball.ExtraType extraType, boolean legal, boolean wicket, String wicketType) {}

    private Outcome rollRandomOutcome() {
        int roll = random.nextInt(100);
        if (roll < 28) return new Outcome(0, 0, Ball.ExtraType.NONE, true, false, null);
        if (roll < 56) return new Outcome(1, 0, Ball.ExtraType.NONE, true, false, null);
        if (roll < 68) return new Outcome(2, 0, Ball.ExtraType.NONE, true, false, null);
        if (roll < 71) return new Outcome(3, 0, Ball.ExtraType.NONE, true, false, null);
        if (roll < 82) return new Outcome(4, 0, Ball.ExtraType.NONE, true, false, null);
        if (roll < 89) return new Outcome(6, 0, Ball.ExtraType.NONE, true, false, null);
        if (roll < 93) {
            String[] types = {"caught", "bowled", "lbw", "run out"};
            return new Outcome(0, 0, Ball.ExtraType.NONE, true, true, types[random.nextInt(types.length)]);
        }
        if (roll < 97) return new Outcome(0, 1, Ball.ExtraType.WIDE, false, false, null);
        return new Outcome(0, 1, Ball.ExtraType.NO_BALL, false, false, null);
    }

    private Outcome outcomeFromEvent(String event) {
        return switch (event) {
            case "DOT", "0" -> new Outcome(0, 0, Ball.ExtraType.NONE, true, false, null);
            case "1", "SINGLE" -> new Outcome(1, 0, Ball.ExtraType.NONE, true, false, null);
            case "2", "DOUBLE" -> new Outcome(2, 0, Ball.ExtraType.NONE, true, false, null);
            case "3" -> new Outcome(3, 0, Ball.ExtraType.NONE, true, false, null);
            case "4", "FOUR" -> new Outcome(4, 0, Ball.ExtraType.NONE, true, false, null);
            case "6", "SIX" -> new Outcome(6, 0, Ball.ExtraType.NONE, true, false, null);
            case "W", "WICKET" -> new Outcome(0, 0, Ball.ExtraType.NONE, true, true, "caught");
            case "WIDE", "WD" -> new Outcome(0, 1, Ball.ExtraType.WIDE, false, false, null);
            case "NO_BALL", "NB" -> new Outcome(0, 1, Ball.ExtraType.NO_BALL, false, false, null);
            case "BYE" -> new Outcome(0, 1, Ball.ExtraType.BYE, true, false, null);
            case "LEG_BYE", "LB" -> new Outcome(0, 1, Ball.ExtraType.LEG_BYE, true, false, null);
            default -> rollRandomOutcome();
        };
    }
}
