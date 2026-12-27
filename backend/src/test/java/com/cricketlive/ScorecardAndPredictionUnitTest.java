package com.cricketlive;

import com.cricketlive.dto.MatchDtos.InningsScorecard;
import com.cricketlive.dto.MatchDtos.InningsSummaryDto;
import com.cricketlive.model.Ball;
import com.cricketlive.model.MatchEntity;
import com.cricketlive.realtime.RedisPubSubEventPublisher;
import com.cricketlive.service.CommentaryService;
import com.cricketlive.service.InningsSummaryService;
import com.cricketlive.service.ModerationService;
import com.cricketlive.service.PredictionService;
import com.cricketlive.service.ScorecardService;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ScorecardAndPredictionUnitTest {

    private final ScorecardService scorecardService = new ScorecardService();
    private final ModerationService moderationService = new ModerationService("", "");
    private final CommentaryService commentaryService = new CommentaryService(null, null);
    private final InningsSummaryService summaryService = new InningsSummaryService();

    @Test
    void scorecardCountsLegalBallsOnlyForOversAndRunRate() {
        MatchEntity match = new MatchEntity();
        match.setTeamA("Mumbai Mavericks");
        match.setTeamB("Chennai Royals");

        Ball b1 = makeBall(1, 1, 1, 1, true, "Rohan Verma", "Arjun Mehta", "Harishankar Iyer", 4, 0, Ball.ExtraType.NONE, false, null);
        Ball b2 = makeBall(2, 1, 1, 1, false, "Rohan Verma", "Arjun Mehta", "Harishankar Iyer", 0, 1, Ball.ExtraType.WIDE, false, null);
        Ball b3 = makeBall(3, 1, 1, 1, false, "Rohan Verma", "Arjun Mehta", "Harishankar Iyer", 2, 1, Ball.ExtraType.NO_BALL, false, null);
        Ball b4 = makeBall(4, 1, 1, 2, true, "Rohan Verma", "Arjun Mehta", "Harishankar Iyer", 1, 0, Ball.ExtraType.NONE, false, null);
        Ball b5 = makeBall(5, 1, 1, 3, true, "Arjun Mehta", "Rohan Verma", "Harishankar Iyer", 0, 0, Ball.ExtraType.NONE, true, "bowled");

        InningsScorecard sc = scorecardService.computeInningsScorecard(match, 1, List.of(b1, b2, b3, b4, b5));

        assertEquals(9, sc.runs(), "Runs include bat runs + wide + no-ball");
        assertEquals(1, sc.wickets());
        assertEquals(3, sc.legalBalls(), "Wide and no-ball must NOT count as legal balls");
        assertEquals("0.3", sc.overs());
        assertEquals(18.0, sc.runRate(), 0.01);
        assertEquals(2, sc.extras());
        assertEquals(1, sc.wides());
        assertEquals(1, sc.noBalls());
        assertEquals(1, sc.fours());
        assertEquals(1, sc.fallOfWickets().size());
    }

    @Test
    void predictionScoringMatchesExactAndAdjacentBuckets() {
        assertEquals(10, PredictionService.calculatePoints("0-5", 0));
        assertEquals(10, PredictionService.calculatePoints("0-5", 5));
        assertEquals(3, PredictionService.calculatePoints("0-5", 6));
        assertEquals(3, PredictionService.calculatePoints("0-5", 10));
        assertEquals(0, PredictionService.calculatePoints("0-5", 11));

        assertEquals(3, PredictionService.calculatePoints("6-10", 5));
        assertEquals(10, PredictionService.calculatePoints("6-10", 8));
        assertEquals(3, PredictionService.calculatePoints("6-10", 12));

        assertEquals(0, PredictionService.calculatePoints("11+", 3));
        assertEquals(3, PredictionService.calculatePoints("11+", 9));
        assertEquals(10, PredictionService.calculatePoints("11+", 15));
    }

    @Test
    void moderationBlocksAbuseAndAllowsCricketBanter() {
        assertTrue(moderationService.moderate("you are an idiot and pathetic loser").flagged());
        assertTrue(moderationService.moderate("f.u.c.k this team").flagged());
        assertTrue(moderationService.moderate("I will kill you after the match").flagged());
        assertTrue(moderationService.moderate("Join free crypto https://spam.example").flagged());
        assertTrue(moderationService.moderate("what the sh1t was that").flagged());

        // Legitimate cricket commentary / fan banter must pass cleanly.
        assertFalse(moderationService.moderate("What a killer yorker right in the blockhole!").flagged());
        assertFalse(moderationService.moderate("He smashed that ball out of the park!").flagged());
        assertFalse(moderationService.moderate("I am a die-hard Mumbai fan!").flagged());
        assertFalse(moderationService.moderate("Great over, bowled with real discipline.").flagged());
    }

    @Test
    void commentaryAndSummaryAreGroundedInBallFacts() {
        Ball six = makeBall(10, 1, 2, 4, true, "Kabir Sharma", "Rohan Verma", "Ashwin Rajan", 6, 0, Ball.ExtraType.NONE, false, null);
        six.setInningsRunsAfter(24);
        six.setInningsWicketsAfter(1);
        String line = commentaryService.generateGroundedLine(six);
        assertTrue(line.contains("Kabir Sharma"));
        assertTrue(line.contains("Ashwin Rajan"));
        assertTrue(line.contains("24/1"));
        assertTrue(line.contains("6") || line.toUpperCase().contains("SIX"));

        MatchEntity match = new MatchEntity();
        match.setTeamA("Mumbai Mavericks");
        match.setTeamB("Chennai Royals");
        InningsScorecard sc = scorecardService.computeInningsScorecard(match, 1, List.of(six));
        InningsSummaryDto summary = summaryService.generateSummary(sc);
        assertEquals(3, summary.highlights().size());
        assertTrue(summary.highlights().get(0).contains("Kabir Sharma"));
    }

    @Test
    void resp2EncoderProducesValidRedisProtocolFrames() {
        String encoded = new String(
            RedisPubSubEventPublisher.encodeRespArray("PUBLISH", "cricket:match-events", "hello"),
            StandardCharsets.UTF_8
        );
        assertEquals("*3\r\n$7\r\nPUBLISH\r\n$20\r\ncricket:match-events\r\n$5\r\nhello\r\n", encoded);
    }

    private Ball makeBall(int seq, int innings, int over, int ballInOver, boolean legal,
                          String bat, String nonStriker, String bowler, int runsOffBat, int extras,
                          Ball.ExtraType extraType, boolean wicket, String wicketType) {
        Ball b = new Ball();
        b.setSeq(seq);
        b.setInnings(innings);
        b.setOverNumber(over);
        b.setBallInOver(ballInOver);
        b.setLegal(legal);
        b.setBatsman(bat);
        b.setNonStriker(nonStriker);
        b.setBowler(bowler);
        b.setRunsOffBat(runsOffBat);
        b.setExtras(extras);
        b.setExtraType(extraType);
        b.setTotalRuns(runsOffBat + extras);
        b.setWicket(wicket);
        b.setWicketType(wicketType);
        b.setDismissedBatsman(wicket ? bat : null);
        b.setInningsRunsAfter(runsOffBat + extras);
        b.setInningsWicketsAfter(wicket ? 1 : 0);
        b.setOversDisplayAfter(ScorecardService.formatOvers(legal ? ballInOver : Math.max(0, ballInOver - 1)));
        return b;
    }
}
