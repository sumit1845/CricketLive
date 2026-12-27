package com.cricketlive.service;

import com.cricketlive.dto.FeatureDtos.LeaderboardEntry;
import com.cricketlive.dto.FeatureDtos.PredictionDto;
import com.cricketlive.dto.FeatureDtos.PredictionRequest;
import com.cricketlive.exception.ApiException;
import com.cricketlive.model.Ball;
import com.cricketlive.model.MatchEntity;
import com.cricketlive.model.Prediction;
import com.cricketlive.realtime.MatchEventPublisher;
import com.cricketlive.repository.BallRepository;
import com.cricketlive.repository.MatchRepository;
import com.cricketlive.repository.PredictionRepository;
import com.cricketlive.security.AuthPrincipal;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
public class PredictionService {

    public static final List<String> VALID_BUCKETS = List.of("0-5", "6-10", "11+");

    private final PredictionRepository predictionRepository;
    private final MatchRepository matchRepository;
    private final BallRepository ballRepository;
    private final MatchEventPublisher eventPublisher;

    public PredictionService(
            PredictionRepository predictionRepository,
            MatchRepository matchRepository,
            BallRepository ballRepository,
            MatchEventPublisher eventPublisher) {
        this.predictionRepository = predictionRepository;
        this.matchRepository = matchRepository;
        this.ballRepository = ballRepository;
        this.eventPublisher = eventPublisher;
    }

    public static int bucketIndex(String bucket) {
        return switch (bucket) {
            case "0-5" -> 0;
            case "6-10" -> 1;
            case "11+" -> 2;
            default -> -1;
        };
    }

    public static String bucketForRuns(int runs) {
        if (runs <= 5) return "0-5";
        if (runs <= 10) return "6-10";
        return "11+";
    }

    public static int calculatePoints(String predictedBucket, int actualRuns) {
        int predIdx = bucketIndex(predictedBucket);
        int actualIdx = bucketIndex(bucketForRuns(actualRuns));
        if (predIdx < 0 || actualIdx < 0) return 0;
        int diff = Math.abs(predIdx - actualIdx);
        if (diff == 0) return 10;
        if (diff == 1) return 3;
        return 0;
    }

    @Transactional
    public PredictionDto placePrediction(Long matchId, AuthPrincipal principal, PredictionRequest req) {
        MatchEntity match = matchRepository.findById(matchId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Not Found", "Match not found"));

        if (req.innings() == null || req.over() == null || req.bucket() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Bad Request", "innings, over, and bucket are required");
        }

        String bucket = req.bucket().trim();
        if (!VALID_BUCKETS.contains(bucket)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid Bucket", "bucket must be one of: 0-5, 6-10, 11+");
        }

        if (req.over() < 1 || req.over() > match.getOversLimit()) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "Invalid Over",
                "over must be between 1 and " + match.getOversLimit()
            );
        }

        if (match.getStatus() == MatchEntity.Status.COMPLETED) {
            throw new ApiException(HttpStatus.CONFLICT, "Match Completed", "Predictions are closed because the match has ended");
        }

        if (req.innings() < match.getCurrentInnings()) {
            throw new ApiException(HttpStatus.CONFLICT, "Innings Locked", "Predictions are locked for completed innings");
        }

        if (ballRepository.existsByMatchIdAndInningsAndOverNumber(matchId, req.innings(), req.over())) {
            throw new ApiException(
                HttpStatus.CONFLICT,
                "Over Locked",
                "Predictions are locked because innings " + req.innings() + " over " + req.over() + " has already started"
            );
        }

        if (predictionRepository.existsByMatchIdAndUserIdAndInningsAndOverNumber(
                matchId, principal.userId(), req.innings(), req.over())) {
            throw new ApiException(
                HttpStatus.CONFLICT,
                "Duplicate Prediction",
                "You have already placed a prediction for innings " + req.innings() + " over " + req.over()
            );
        }

        Prediction pred = new Prediction();
        pred.setMatchId(matchId);
        pred.setUserId(principal.userId());
        pred.setUserName(principal.name());
        pred.setInnings(req.innings());
        pred.setOverNumber(req.over());
        pred.setBucket(bucket);
        pred.setStatus(Prediction.Status.PENDING);

        try {
            pred = predictionRepository.saveAndFlush(pred);
        } catch (DataIntegrityViolationException ex) {
            throw new ApiException(
                HttpStatus.CONFLICT,
                "Duplicate Prediction",
                "You have already placed a prediction for innings " + req.innings() + " over " + req.over()
            );
        }

        return toDto(pred);
    }

    @Transactional
    public int scoreOverPredictions(Long matchId, int innings, int overNumber) {
        List<Prediction> pending = predictionRepository.findByMatchIdAndInningsAndOverNumberAndStatus(
            matchId, innings, overNumber, Prediction.Status.PENDING
        );
        if (pending.isEmpty()) return 0;

        List<Ball> overBalls = ballRepository.findByMatchIdAndInningsAndOverNumberOrderBySeqAsc(matchId, innings, overNumber);
        int actualRuns = overBalls.stream().mapToInt(Ball::getTotalRuns).sum();
        String actualBucket = bucketForRuns(actualRuns);

        for (Prediction pred : pending) {
            pred.setActualRuns(actualRuns);
            pred.setActualBucket(actualBucket);
            pred.setPointsAwarded(calculatePoints(pred.getBucket(), actualRuns));
            pred.setStatus(Prediction.Status.SCORED);
        }
        predictionRepository.saveAll(pending);

        List<LeaderboardEntry> leaderboard = getLeaderboard(matchId);
        eventPublisher.publishLeaderboard(matchId, leaderboard);
        return pending.size();
    }

    public List<LeaderboardEntry> getLeaderboard(Long matchId) {
        if (!matchRepository.existsById(matchId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Not Found", "Match not found");
        }
        List<Prediction> all = predictionRepository.findByMatchIdOrderByCreatedAtDesc(matchId);
        Map<Long, LeaderAcc> map = new HashMap<>();
        for (Prediction p : all) {
            LeaderAcc acc = map.computeIfAbsent(p.getUserId(), id -> new LeaderAcc(id, p.getUserName()));
            acc.totalPredictions++;
            if (p.getStatus() == Prediction.Status.SCORED && p.getPointsAwarded() != null) {
                acc.totalPoints += p.getPointsAwarded();
                if (p.getPointsAwarded() == 10) acc.exactHits++;
                else if (p.getPointsAwarded() == 3) acc.adjacentHits++;
            }
        }

        List<LeaderAcc> sorted = map.values().stream()
            .sorted(Comparator
                .comparingInt((LeaderAcc a) -> a.totalPoints).reversed()
                .thenComparing(Comparator.comparingInt((LeaderAcc a) -> a.exactHits).reversed())
                .thenComparing(a -> a.name, String.CASE_INSENSITIVE_ORDER))
            .toList();

        List<LeaderboardEntry> result = new ArrayList<>();
        int rank = 1;
        for (LeaderAcc acc : sorted) {
            result.add(new LeaderboardEntry(
                rank++,
                acc.userId,
                acc.name,
                acc.totalPoints,
                acc.exactHits,
                acc.adjacentHits,
                acc.totalPredictions
            ));
        }
        return result;
    }

    public List<PredictionDto> getMyPredictions(Long matchId, AuthPrincipal principal) {
        return predictionRepository.findByMatchIdAndUserIdOrderByInningsDescOverNumberDesc(matchId, principal.userId())
            .stream()
            .map(this::toDto)
            .toList();
    }

    private PredictionDto toDto(Prediction p) {
        return new PredictionDto(
            p.getId(),
            p.getMatchId(),
            p.getUserId(),
            p.getUserName(),
            p.getInnings(),
            p.getOverNumber(),
            p.getBucket(),
            p.getActualRuns(),
            p.getActualBucket(),
            p.getPointsAwarded(),
            p.getStatus().name(),
            p.getCreatedAt()
        );
    }

    private static final class LeaderAcc {
        final Long userId;
        final String name;
        int totalPoints, exactHits, adjacentHits, totalPredictions;
        LeaderAcc(Long userId, String name) {
            this.userId = userId;
            this.name = name;
        }
    }
}
