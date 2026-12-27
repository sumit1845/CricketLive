package com.cricketlive.service;

import com.cricketlive.dto.MatchDtos.*;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Good-to-have G2: generates a grounded innings summary with exactly 3 highlights
 * strictly from stored innings scorecard facts.
 */
@Service
public class InningsSummaryService {

    public InningsSummaryDto generateSummary(InningsScorecard sc) {
        String headline = sc.battingTeam() + " finished on " + sc.runs() + "/" + sc.wickets()
            + " in " + sc.overs() + " overs (run rate " + sc.runRate() + ").";

        List<String> highlights = new ArrayList<>();

        // Highlight 1: Top batter
        BatterStat topBat = sc.batting().stream()
            .max(Comparator.comparingInt(BatterStat::runs).thenComparing(Comparator.comparingInt(BatterStat::balls).reversed()))
            .orElse(null);
        if (topBat != null) {
            highlights.add("Top batter: " + topBat.name() + " scored " + topBat.runs() + " off " + topBat.balls()
                + " balls (" + topBat.fours() + "x4, " + topBat.sixes() + "x6, SR " + topBat.strikeRate() + ").");
        } else {
            highlights.add("Run rate highlight: " + sc.battingTeam() + " scored at " + sc.runRate() + " runs per over.");
        }

        // Highlight 2: Best bowler
        BowlerStat bestBowl = sc.bowling().stream()
            .max(Comparator.comparingInt(BowlerStat::wickets)
                .thenComparing(Comparator.comparingDouble(BowlerStat::economy).reversed()))
            .orElse(null);
        if (bestBowl != null) {
            highlights.add("Pick of the bowlers: " + bestBowl.name() + " returned " + bestBowl.wickets()
                + "/" + bestBowl.runsConceded() + " in " + bestBowl.overs() + " overs (econ " + bestBowl.economy() + ").");
        } else {
            highlights.add("Extras conceded: " + sc.extras() + " (" + sc.wides() + " wides, " + sc.noBalls() + " no-balls).");
        }

        // Highlight 3: Biggest over & boundary count
        OverSummary bigOver = sc.oversList().stream()
            .max(Comparator.comparingInt(OverSummary::runs))
            .orElse(null);
        if (bigOver != null) {
            highlights.add("Biggest over: Over " + bigOver.over() + " produced " + bigOver.runs()
                + " runs (" + sc.fours() + " fours and " + sc.sixes() + " sixes across the innings).");
        } else {
            highlights.add("Boundary tally: " + sc.fours() + " fours and " + sc.sixes() + " sixes.");
        }

        return new InningsSummaryDto(sc.innings(), sc.battingTeam(), headline, highlights, Instant.now());
    }
}
