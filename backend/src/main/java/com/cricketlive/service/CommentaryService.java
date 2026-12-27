package com.cricketlive.service;

import com.cricketlive.model.Ball;
import com.cricketlive.realtime.MatchEventPublisher;
import com.cricketlive.repository.BallRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Generates grounded one-line AI commentary strictly from stored ball attributes.
 * Runs asynchronously so commentary generation never blocks the live ball WebSocket feed.
 */
@Service
public class CommentaryService {

    private static final Logger log = LoggerFactory.getLogger(CommentaryService.class);

    private final BallRepository ballRepository;
    private final MatchEventPublisher eventPublisher;

    public CommentaryService(BallRepository ballRepository, MatchEventPublisher eventPublisher) {
        this.ballRepository = ballRepository;
        this.eventPublisher = eventPublisher;
    }

    public String generateGroundedLine(Ball ball) {
        String overLabel = ball.isLegal()
            ? (ball.getOverNumber() - 1) + "." + ball.getBallInOver()
            : (ball.getOverNumber() - 1) + "." + ball.getBallInOver() + "+";
        String score = ball.getInningsRunsAfter() + "/" + ball.getInningsWicketsAfter();
        String bat = ball.getBatsman();
        String bowl = ball.getBowler();
        int idx = Math.floorMod(ball.getSeq() + ball.getOverNumber() * 3, 3);

        if (ball.isWicket()) {
            String dismissed = ball.getDismissedBatsman() != null ? ball.getDismissedBatsman() : bat;
            String wt = ball.getWicketType() != null ? ball.getWicketType() : "out";
            List<String> lines = List.of(
                overLabel + " WICKET! " + bowl + " strikes — " + dismissed + " is " + wt + " (" + score + ").",
                overLabel + " Breakthrough for " + bowl + "! " + dismissed + " departs (" + wt + "), score now " + score + ".",
                overLabel + " Huge moment: " + dismissed + " falls " + wt + " off " + bowl + "; innings stands at " + score + "."
            );
            return lines.get(idx);
        }

        if (ball.getExtraType() == Ball.ExtraType.WIDE) {
            return overLabel + " Wide from " + bowl + " — " + ball.getExtras() + " extra run"
                + (ball.getExtras() > 1 ? "s" : "") + " added (" + score + ").";
        }
        if (ball.getExtraType() == Ball.ExtraType.NO_BALL) {
            if (ball.getRunsOffBat() >= 4) {
                return overLabel + " No-ball punished! " + bat + " hits " + ball.getRunsOffBat()
                    + " off " + bowl + " for " + ball.getTotalRuns() + " total runs (" + score + ").";
            }
            return overLabel + " No-ball by " + bowl + " — " + ball.getTotalRuns() + " run"
                + (ball.getTotalRuns() != 1 ? "s" : "") + " added, free hit incoming (" + score + ").";
        }
        if (ball.getExtraType() == Ball.ExtraType.BYE) {
            return overLabel + " " + ball.getExtras() + " bye" + (ball.getExtras() > 1 ? "s" : "")
                + " taken off " + bowl + " (" + score + ").";
        }
        if (ball.getExtraType() == Ball.ExtraType.LEG_BYE) {
            return overLabel + " " + ball.getExtras() + " leg-bye" + (ball.getExtras() > 1 ? "s" : "")
                + " off " + bowl + " (" + score + ").";
        }

        return switch (ball.getRunsOffBat()) {
            case 6 -> List.of(
                overLabel + " SIX! " + bat + " launches " + bowl + " clean over the rope (" + score + ").",
                overLabel + " Maximum! " + bat + " sends " + bowl + " sailing for 6 — score moves to " + score + ".",
                overLabel + " Huge strike by " + bat + " off " + bowl + " for 6 runs (" + score + ")."
            ).get(idx);
            case 4 -> List.of(
                overLabel + " FOUR! " + bat + " threads the gap off " + bowl + " (" + score + ").",
                overLabel + " Crisp boundary by " + bat + " off " + bowl + " for 4 runs (" + score + ").",
                overLabel + " Classic shot from " + bat + " racing to the rope off " + bowl + " (" + score + ")."
            ).get(idx);
            case 0 -> List.of(
                overLabel + " Dot ball — disciplined line from " + bowl + " keeps " + bat + " quiet (" + score + ").",
                overLabel + " No run. " + bat + " defends safely off " + bowl + " (" + score + ").",
                overLabel + " Tight delivery by " + bowl + " to " + bat + ", 0 runs (" + score + ")."
            ).get(idx);
            case 1 -> List.of(
                overLabel + " " + bat + " works " + bowl + " for a single (" + score + ").",
                overLabel + " Quick 1 run taken by " + bat + " off " + bowl + " (" + score + ").",
                overLabel + " Strike rotated: " + bat + " takes 1 off " + bowl + " (" + score + ")."
            ).get(idx);
            case 2 -> overLabel + " Well-run 2 for " + bat + " off " + bowl + " (" + score + ").";
            case 3 -> overLabel + " Sharp running — 3 runs for " + bat + " off " + bowl + " (" + score + ").";
            default -> overLabel + " " + bat + " scores " + ball.getRunsOffBat() + " runs off " + bowl + " (" + score + ").";
        };
    }

    @Async
    public void generateAndBroadcastAsync(Long ballId, Long matchId, int seq) {
        try {
            Ball ball = ballRepository.findById(ballId).orElse(null);
            if (ball == null) return;
            String line = generateGroundedLine(ball);
            ball.setCommentary(line);
            ballRepository.save(ball);
            eventPublisher.publishCommentary(matchId, seq, line);
        } catch (Exception ex) {
            log.warn("Async commentary generation failed for match {} seq {}: {}", matchId, seq, ex.getMessage());
        }
    }
}
