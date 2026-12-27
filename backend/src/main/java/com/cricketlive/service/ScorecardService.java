package com.cricketlive.service;

import com.cricketlive.dto.MatchDtos.*;
import com.cricketlive.model.Ball;
import com.cricketlive.model.MatchEntity;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

@Service
public class ScorecardService {

    public static String formatOvers(int legalBalls) {
        int completed = legalBalls / 6;
        int rem = legalBalls % 6;
        return completed + "." + rem;
    }

    public static double round2(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) return 0.0;
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    public static double calculateRunRate(int runs, int legalBalls) {
        if (legalBalls <= 0) return 0.0;
        return round2((runs * 6.0) / legalBalls);
    }

    public static String ballToken(Ball b) {
        if (b.isWicket()) return b.getTotalRuns() > 0 ? "W+" + b.getTotalRuns() : "W";
        if (b.getExtraType() == Ball.ExtraType.WIDE) {
            return b.getExtras() > 1 ? b.getExtras() + "wd" : "wd";
        }
        if (b.getExtraType() == Ball.ExtraType.NO_BALL) {
            return b.getRunsOffBat() > 0 ? "nb+" + b.getRunsOffBat() : "nb";
        }
        if (b.getExtraType() == Ball.ExtraType.BYE) return b.getExtras() + "b";
        if (b.getExtraType() == Ball.ExtraType.LEG_BYE) return b.getExtras() + "lb";
        return String.valueOf(b.getRunsOffBat());
    }

    public InningsScorecard computeInningsScorecard(MatchEntity match, int innings, List<Ball> inningsBalls) {
        String battingTeam = innings == 1 ? match.getTeamA() : match.getTeamB();
        String bowlingTeam = innings == 1 ? match.getTeamB() : match.getTeamA();

        int totalRuns = 0;
        int wickets = 0;
        int legalBalls = 0;
        int totalExtras = 0;
        int wides = 0;
        int noBalls = 0;
        int byes = 0;
        int legByes = 0;
        int fours = 0;
        int sixes = 0;

        LinkedHashMap<String, BatterAcc> batters = new LinkedHashMap<>();
        LinkedHashMap<String, BowlerAcc> bowlers = new LinkedHashMap<>();
        TreeMap<Integer, OverAcc> oversMap = new TreeMap<>();
        List<FallOfWicket> fow = new ArrayList<>();

        for (Ball b : inningsBalls) {
            totalRuns += b.getTotalRuns();
            totalExtras += b.getExtras();
            if (b.getExtraType() == Ball.ExtraType.WIDE) wides += b.getExtras();
            if (b.getExtraType() == Ball.ExtraType.NO_BALL) noBalls += b.getExtras();
            if (b.getExtraType() == Ball.ExtraType.BYE) byes += b.getExtras();
            if (b.getExtraType() == Ball.ExtraType.LEG_BYE) legByes += b.getExtras();
            if (b.isLegal()) legalBalls++;

            if (b.getRunsOffBat() == 4) fours++;
            if (b.getRunsOffBat() == 6) sixes++;

            BatterAcc bat = batters.computeIfAbsent(b.getBatsman(), BatterAcc::new);
            batters.computeIfAbsent(b.getNonStriker(), BatterAcc::new);

            if (b.getExtraType() != Ball.ExtraType.WIDE) {
                bat.balls++;
            }
            bat.runs += b.getRunsOffBat();
            if (b.getRunsOffBat() == 4) bat.fours++;
            if (b.getRunsOffBat() == 6) bat.sixes++;

            BowlerAcc bowl = bowlers.computeIfAbsent(b.getBowler(), BowlerAcc::new);
            if (b.isLegal()) bowl.legalBalls++;
            if (b.getExtraType() == Ball.ExtraType.WIDE) bowl.wides += b.getExtras();
            if (b.getExtraType() == Ball.ExtraType.NO_BALL) bowl.noBalls += b.getExtras();
            // Byes and leg-byes are not charged to the bowler.
            int bowlerRuns = b.getRunsOffBat()
                + (b.getExtraType() == Ball.ExtraType.WIDE || b.getExtraType() == Ball.ExtraType.NO_BALL ? b.getExtras() : 0);
            bowl.runsConceded += bowlerRuns;

            if (b.isWicket()) {
                wickets++;
                String dismissed = b.getDismissedBatsman() != null ? b.getDismissedBatsman() : b.getBatsman();
                BatterAcc outBat = batters.computeIfAbsent(dismissed, BatterAcc::new);
                outBat.out = true;
                String wType = b.getWicketType() != null ? b.getWicketType() : "out";
                outBat.dismissal = "run out".equalsIgnoreCase(wType)
                    ? "run out"
                    : wType.toLowerCase() + " b " + b.getBowler();
                if (!"run out".equalsIgnoreCase(wType)) {
                    bowl.wickets++;
                }
                fow.add(new FallOfWicket(
                    wickets,
                    totalRuns,
                    formatOvers(legalBalls),
                    dismissed,
                    b.getBowler(),
                    wType
                ));
            }

            OverAcc overAcc = oversMap.computeIfAbsent(b.getOverNumber(), o -> new OverAcc(innings, o));
            overAcc.runs += b.getTotalRuns();
            if (b.isWicket()) overAcc.wickets++;
            if (b.isLegal()) overAcc.legalBalls++;
            overAcc.balls.add(ballToken(b));
        }

        List<BatterStat> battingStats = batters.values().stream()
            .map(ba -> new BatterStat(
                ba.name,
                ba.runs,
                ba.balls,
                ba.fours,
                ba.sixes,
                ba.balls > 0 ? round2((ba.runs * 100.0) / ba.balls) : 0.0,
                ba.out,
                ba.out ? ba.dismissal : "not out"
            ))
            .toList();

        List<BowlerStat> bowlingStats = bowlers.values().stream()
            .map(bo -> new BowlerStat(
                bo.name,
                bo.legalBalls,
                formatOvers(bo.legalBalls),
                bo.runsConceded,
                bo.wickets,
                bo.wides,
                bo.noBalls,
                calculateRunRate(bo.runsConceded, bo.legalBalls)
            ))
            .toList();

        List<OverSummary> overSummaries = oversMap.values().stream()
            .map(oa -> new OverSummary(
                oa.innings,
                oa.over,
                oa.runs,
                oa.wickets,
                oa.legalBalls,
                oa.legalBalls >= 6,
                oa.balls
            ))
            .toList();

        return new InningsScorecard(
            innings,
            battingTeam,
            bowlingTeam,
            totalRuns,
            wickets,
            legalBalls,
            formatOvers(legalBalls),
            calculateRunRate(totalRuns, legalBalls),
            totalExtras,
            wides,
            noBalls,
            byes,
            legByes,
            fours,
            sixes,
            battingStats,
            bowlingStats,
            overSummaries,
            fow
        );
    }

    public int getNextPredictableOver(MatchEntity match, List<Ball> allBalls) {
        if (match.getStatus() == MatchEntity.Status.COMPLETED) {
            return match.getOversLimit();
        }
        int innings = match.getCurrentInnings();
        int maxStartedOver = allBalls.stream()
            .filter(b -> b.getInnings() == innings)
            .mapToInt(Ball::getOverNumber)
            .max()
            .orElse(0);
        return Math.min(maxStartedOver + 1, match.getOversLimit());
    }

    public record LiveCreaseState(String batsman, String nonStriker, String bowler, int nextOver, int legalBallsInCurrentOver) {}

    public LiveCreaseState computeCreaseState(MatchEntity match, int innings, List<Ball> inningsBalls) {
        String battingTeam = innings == 1 ? match.getTeamA() : match.getTeamB();
        String bowlingTeam = innings == 1 ? match.getTeamB() : match.getTeamA();
        List<String> order = TeamRoster.getBattingOrder(battingTeam);
        List<String> bowlers = TeamRoster.getBowlers(bowlingTeam);

        String striker = order.get(0);
        String nonStriker = order.get(1);
        int nextBatterIdx = 2;
        int legalBalls = 0;

        for (Ball b : inningsBalls) {
            boolean wasLegal = b.isLegal();
            if (wasLegal) legalBalls++;

            if (b.isWicket()) {
                String dismissed = b.getDismissedBatsman() != null ? b.getDismissedBatsman() : striker;
                String incoming = nextBatterIdx < order.size() ? order.get(nextBatterIdx++) : null;
                if (incoming != null) {
                    if (dismissed.equals(striker)) {
                        striker = incoming;
                    } else {
                        nonStriker = incoming;
                    }
                }
            } else {
                // Swap on odd runs (runs off bat or bye/leg-bye)
                int runningRuns = b.getRunsOffBat();
                if (b.getExtraType() == Ball.ExtraType.BYE || b.getExtraType() == Ball.ExtraType.LEG_BYE) {
                    runningRuns += b.getExtras();
                }
                if (runningRuns % 2 == 1) {
                    String tmp = striker;
                    striker = nonStriker;
                    nonStriker = tmp;
                }
            }

            if (wasLegal && legalBalls % 6 == 0) {
                String tmp = striker;
                striker = nonStriker;
                nonStriker = tmp;
            }
        }

        int currentOver = (legalBalls / 6) + 1;
        int legalInOver = legalBalls % 6;
        String bowler = bowlers.get((currentOver - 1) % bowlers.size());
        return new LiveCreaseState(striker, nonStriker, bowler, currentOver, legalInOver);
    }

    private static final class BatterAcc {
        final String name;
        int runs, balls, fours, sixes;
        boolean out;
        String dismissal;
        BatterAcc(String name) { this.name = name; }
    }

    private static final class BowlerAcc {
        final String name;
        int legalBalls, runsConceded, wickets, wides, noBalls;
        BowlerAcc(String name) { this.name = name; }
    }

    private static final class OverAcc {
        final int innings, over;
        int runs, wickets, legalBalls;
        final List<String> balls = new ArrayList<>();
        OverAcc(int innings, int over) { this.innings = innings; this.over = over; }
    }
}
