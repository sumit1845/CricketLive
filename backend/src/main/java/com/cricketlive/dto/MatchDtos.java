package com.cricketlive.dto;

import com.cricketlive.model.Ball;
import java.time.Instant;
import java.util.List;

public class MatchDtos {

    public record BallDto(
        Long id,
        String type,
        Long matchId,
        int seq,
        int innings,
        int over,
        int ballInOver,
        boolean legal,
        String batsman,
        String nonStriker,
        String bowler,
        int runsOffBat,
        int extras,
        String extraType,
        int totalRuns,
        boolean wicket,
        String wicketType,
        String dismissedBatsman,
        String commentary,
        int inningsRunsAfter,
        int inningsWicketsAfter,
        String oversDisplayAfter,
        String overLabel,
        Instant createdAt
    ) {
        public static BallDto from(Ball b) {
            String overLabel = b.isLegal()
                ? (b.getOverNumber() - 1) + "." + b.getBallInOver()
                : (b.getOverNumber() - 1) + "." + b.getBallInOver() + "+";
            return new BallDto(
                b.getId(),
                "ball",
                b.getMatchId(),
                b.getSeq(),
                b.getInnings(),
                b.getOverNumber(),
                b.getBallInOver(),
                b.isLegal(),
                b.getBatsman(),
                b.getNonStriker(),
                b.getBowler(),
                b.getRunsOffBat(),
                b.getExtras(),
                b.getExtraType().name(),
                b.getTotalRuns(),
                b.isWicket(),
                b.getWicketType(),
                b.getDismissedBatsman(),
                b.getCommentary(),
                b.getInningsRunsAfter(),
                b.getInningsWicketsAfter(),
                b.getOversDisplayAfter(),
                overLabel,
                b.getCreatedAt()
            );
        }
    }

    public record BallsResponse(List<BallDto> balls) {}

    public record BatterStat(
        String name,
        int runs,
        int balls,
        int fours,
        int sixes,
        double strikeRate,
        boolean out,
        String dismissal
    ) {}

    public record BowlerStat(
        String name,
        int legalBalls,
        String overs,
        int runsConceded,
        int wickets,
        int wides,
        int noBalls,
        double economy
    ) {}

    public record OverSummary(
        int innings,
        int over,
        int runs,
        int wickets,
        int legalBalls,
        boolean completed,
        List<String> balls
    ) {}

    public record FallOfWicket(
        int wicketNumber,
        int score,
        String overs,
        String batsman,
        String bowler,
        String wicketType
    ) {}

    public record InningsScorecard(
        int innings,
        String battingTeam,
        String bowlingTeam,
        int runs,
        int wickets,
        int legalBalls,
        String overs,
        double runRate,
        int extras,
        int wides,
        int noBalls,
        int byes,
        int legByes,
        int fours,
        int sixes,
        List<BatterStat> batting,
        List<BowlerStat> bowling,
        List<OverSummary> oversList,
        List<FallOfWicket> fallOfWickets
    ) {}

    public record InningsSummaryDto(
        int innings,
        String team,
        String headline,
        List<String> highlights,
        Instant generatedAt
    ) {}

    public record MatchSummaryDto(
        Long id,
        String title,
        String teamA,
        String teamB,
        String teamAShort,
        String teamBShort,
        String venue,
        int oversLimit,
        String status,
        int currentInnings,
        String battingTeam,
        String bowlingTeam,
        Integer targetRuns,
        int lastSeq,
        int runs,
        int wickets,
        String overs,
        int legalBalls,
        double runRate,
        Double requiredRunRate,
        Integer runsNeeded,
        Integer ballsRemaining,
        int currentPredictableOver,
        String resultText,
        InningsSummaryDto innings1Summary,
        InningsSummaryDto innings2Summary,
        boolean autoSimulating
    ) {}

    public record MatchDetailDto(
        MatchSummaryDto match,
        List<InningsScorecard> innings,
        List<BallDto> recentBalls,
        String currentBatsman,
        String currentNonStriker,
        String currentBowler
    ) {}

    public record SimulateRequest(Integer count, String event) {}

    public record AutoSimulateRequest(Boolean enabled, Integer intervalMs) {}
}
