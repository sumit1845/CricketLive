package com.cricketlive.service;

import com.cricketlive.dto.FeatureDtos.AskResponse;
import com.cricketlive.dto.MatchDtos.*;
import com.cricketlive.exception.ApiException;
import com.cricketlive.model.Ball;
import com.cricketlive.model.MatchEntity;
import com.cricketlive.repository.BallRepository;
import com.cricketlive.repository.MatchRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Grounded Q&A engine ("Ask the match").
 * Every stat is computed deterministically in Java from stored ball-by-ball records.
 * Questions that cannot be answered from stored match data are explicitly refused
 * rather than guessing or inventing numbers.
 */
@Service
public class AskMatchService {

    private static final String REFUSAL =
        "I can only answer questions using the stored ball-by-ball data for this match, "
            + "and that information is not available in the match record.";

    private static final Pattern OVER_NUMBER_PATTERN = Pattern.compile("\\bover\\s*(\\d+)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern LAST_BALLS_PATTERN = Pattern.compile("\\blast\\s+(\\d+)\\s+balls?\\b", Pattern.CASE_INSENSITIVE);

    private static final List<String> UNSUPPORTED_TOPICS = List.of(
        "weather", "rain", "temperature", "humidity", "forecast",
        "career", "overall career", "test match", "world cup", "odi career",
        "salary", "auction", "contract", "net worth", "age", "birthday", "wife", "height",
        "ticket", "tickets", "price", "stadium capacity", "broadcast", "channel", "tv",
        "umpire", "referee", "coach", "owner", "sponsor",
        "pitch report", "toss", "dew", "injury", "injured",
        "who will win", "predict who", "odds", "betting", "chance of winning", "win probability",
        "next match", "schedule", "points table", "ranking", "rankings", "history",
        "capital of", "president", "stock", "bitcoin", "recipe", "joke", "poem"
    );

    private final MatchRepository matchRepository;
    private final BallRepository ballRepository;
    private final ScorecardService scorecardService;

    public AskMatchService(
            MatchRepository matchRepository,
            BallRepository ballRepository,
            ScorecardService scorecardService) {
        this.matchRepository = matchRepository;
        this.ballRepository = ballRepository;
        this.scorecardService = scorecardService;
    }

    public AskResponse answer(Long matchId, String rawQuestion) {
        MatchEntity match = matchRepository.findById(matchId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Not Found", "Match not found"));

        String question = rawQuestion == null ? "" : rawQuestion.trim();
        if (question.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Bad Request", "Question cannot be blank");
        }
        String q = question.toLowerCase(Locale.ROOT);

        // 1) Refuse out-of-scope questions immediately so we never invent unavailable facts.
        for (String banned : UNSUPPORTED_TOPICS) {
            if (q.contains(banned)) {
                return new AskResponse(REFUSAL, false, "refused_out_of_scope", List.of());
            }
        }

        List<Ball> allBalls = ballRepository.findByMatchIdOrderBySeqAsc(matchId);
        List<Ball> inn1 = allBalls.stream().filter(b -> b.getInnings() == 1).toList();
        List<Ball> inn2 = allBalls.stream().filter(b -> b.getInnings() == 2).toList();
        InningsScorecard sc1 = scorecardService.computeInningsScorecard(match, 1, inn1);
        InningsScorecard sc2 = scorecardService.computeInningsScorecard(match, 2, inn2);
        List<InningsScorecard> activeCards = inn2.isEmpty() ? List.of(sc1) : List.of(sc1, sc2);
        InningsScorecard currentCard = match.getCurrentInnings() == 2 && !inn2.isEmpty() ? sc2 : sc1;

        // 2) Match metadata queries (allowed even before first ball).
        if (containsAny(q, "venue", "where is the match", "played at", "which ground", "which stadium")) {
            return new AskResponse(
                match.getTitle() + " is being played at " + match.getVenue() + " (" + match.getOversLimit() + " overs per side).",
                true, "venue", List.of("matches.venue")
            );
        }
        if (containsAny(q, "who won", "result", "winner")) {
            if (match.getStatus() == MatchEntity.Status.COMPLETED && match.getResultText() != null) {
                return new AskResponse(match.getResultText(), true, "result", List.of("matches.result_text"));
            }
            return new AskResponse(
                "The match is not finished yet (status: " + match.getStatus().name() + "). I cannot tell who will win from stored data.",
                false, "match_not_completed", List.of("matches.status")
            );
        }

        // If no balls have been bowled yet, refuse any stat-based question cleanly without inventing numbers.
        if (allBalls.isEmpty()) {
            return new AskResponse(
                "No deliveries have been bowled yet in " + match.getTitle() + ", so there are no ball-by-ball stats to report yet.",
                true, "no_balls_yet", List.of("balls (0 records)")
            );
        }

        // 3) Check if asking about a specific player by full name or last/first name.
        AskResponse playerAnswer = tryAnswerPlayerQuestion(q, activeCards);
        if (playerAnswer != null) return playerAnswer;

        // 4) Specific over query: e.g. "runs in over 2"
        Matcher overMatcher = OVER_NUMBER_PATTERN.matcher(q);
        if (overMatcher.find()) {
            int overNum = Integer.parseInt(overMatcher.group(1));
            Optional<OverSummary> matchOver = currentCard.oversList().stream()
                .filter(o -> o.over() == overNum)
                .findFirst();
            if (matchOver.isEmpty()) {
                return new AskResponse(
                    "Over " + overNum + " has not been bowled yet in innings " + currentCard.innings() + ".",
                    true, "over_not_started", List.of("balls")
                );
            }
            OverSummary os = matchOver.get();
            String statusNote = os.completed() ? "completed" : "in progress (" + os.legalBalls() + " legal balls)";
            return new AskResponse(
                "Innings " + os.innings() + " Over " + os.over() + " (" + statusNote + "): "
                    + os.runs() + " runs, " + os.wickets() + " wicket" + (os.wickets() == 1 ? "" : "s")
                    + ". Ball-by-ball: " + String.join(", ", os.balls()) + ".",
                true, "over_summary", List.of("balls (innings=" + os.innings() + ", over=" + os.over() + ")")
            );
        }

        // 5) Last N balls / last ball
        Matcher lastMatcher = LAST_BALLS_PATTERN.matcher(q);
        if (lastMatcher.find()) {
            int n = Math.min(Integer.parseInt(lastMatcher.group(1)), 12);
            if (n <= 0) n = 1;
            List<Ball> tail = allBalls.subList(Math.max(0, allBalls.size() - n), allBalls.size());
            int sum = tail.stream().mapToInt(Ball::getTotalRuns).sum();
            long wkts = tail.stream().filter(Ball::isWicket).count();
            String seqTokens = String.join(", ", tail.stream().map(ScorecardService::ballToken).toList());
            return new AskResponse(
                "Last " + tail.size() + " deliveries: " + sum + " runs and " + wkts + " wicket"
                    + (wkts == 1 ? "" : "s") + " (" + seqTokens + ").",
                true, "last_n_balls", List.of("balls (seq " + tail.get(0).getSeq() + ".." + tail.get(tail.size() - 1).getSeq() + ")")
            );
        }
        if (containsAny(q, "last ball", "latest ball", "previous ball", "most recent ball")) {
            Ball last = allBalls.get(allBalls.size() - 1);
            String desc = last.getCommentary() != null && !last.getCommentary().isBlank()
                ? last.getCommentary()
                : (last.getBowler() + " to " + last.getBatsman() + ": " + last.getTotalRuns() + " run(s)"
                    + (last.isWicket() ? " WICKET (" + last.getWicketType() + ")" : ""));
            return new AskResponse(desc, true, "last_ball", List.of("balls (seq=" + last.getSeq() + ")"));
        }

        // 6) Top scorer / highest run scorer / leading batter
        if (containsAny(q, "top scorer", "highest scorer", "most runs", "leading scorer", "top batter", "top batsman", "best batter", "best batsman", "orange cap", "who scored the most")) {
            List<BatterStat> allBatters = activeCards.stream().flatMap(c -> c.batting().stream()).toList();
            BatterStat top = allBatters.stream()
                .max(Comparator.comparingInt(BatterStat::runs)
                    .thenComparing(Comparator.comparingInt(BatterStat::balls).reversed()))
                .orElse(null);
            if (top == null) {
                return new AskResponse(REFUSAL, false, "no_batting_data", List.of());
            }
            return new AskResponse(
                "The top scorer so far is " + top.name() + " with " + top.runs() + " runs off " + top.balls()
                    + " balls (" + top.fours() + " fours, " + top.sixes() + " sixes, SR " + top.strikeRate()
                    + ", " + top.dismissal() + ").",
                true, "top_scorer", List.of("balls -> scorecard.batting")
            );
        }

        // 7) Top wicket-taker / best bowler
        if (containsAny(q, "top wicket", "most wickets", "best bowler", "leading wicket", "wicket taker", "top bowler", "purple cap", "who took the most wickets")) {
            List<BowlerStat> allBowlers = activeCards.stream().flatMap(c -> c.bowling().stream()).toList();
            BowlerStat top = allBowlers.stream()
                .max(Comparator.comparingInt(BowlerStat::wickets).thenComparing(Comparator.comparingInt(BowlerStat::runsConceded).reversed()))
                .orElse(null);
            if (top == null || top.wickets() == 0) {
                return new AskResponse(
                    "No wickets have fallen yet in this match across " + allBalls.size() + " recorded deliveries.",
                    true, "no_wickets_yet", List.of("balls -> scorecard.bowling")
                );
            }
            return new AskResponse(
                "The leading wicket-taker is " + top.name() + " with " + top.wickets() + " wicket"
                    + (top.wickets() == 1 ? "" : "s") + " for " + top.runsConceded() + " runs in " + top.overs()
                    + " overs (economy " + top.economy() + ").",
                true, "top_bowler", List.of("balls -> scorecard.bowling")
            );
        }

        // 8) Extras
        if (containsAny(q, "extras", "wide", "wides", "no ball", "no-ball", "bye", "byes", "leg bye")) {
            int extras = currentCard.extras();
            return new AskResponse(
                currentCard.battingTeam() + " (innings " + currentCard.innings() + ") have received " + extras
                    + " extras: " + currentCard.wides() + " wides, " + currentCard.noBalls() + " no-balls, "
                    + currentCard.byes() + " byes, " + currentCard.legByes() + " leg-byes.",
                true, "extras", List.of("balls -> scorecard.extras")
            );
        }

        // 9) Boundaries / fours / sixes
        if (containsAny(q, "six", "sixes", "four", "fours", "boundar")) {
            int fours = activeCards.stream().mapToInt(InningsScorecard::fours).sum();
            int sixes = activeCards.stream().mapToInt(InningsScorecard::sixes).sum();
            return new AskResponse(
                "Match boundaries so far: " + fours + " fours and " + sixes + " sixes ("
                    + (fours + sixes) + " total boundaries). In the current innings (" + currentCard.battingTeam()
                    + "): " + currentCard.fours() + " fours and " + currentCard.sixes() + " sixes.",
                true, "boundaries", List.of("balls -> runs_off_bat")
            );
        }

        // 10) Fall of wickets / who got out
        if (containsAny(q, "who got out", "fall of wickets", "dismissals", "wickets fallen", "which wickets")) {
            List<FallOfWicket> fow = currentCard.fallOfWickets();
            if (fow.isEmpty()) {
                return new AskResponse(
                    "No wickets have fallen yet in innings " + currentCard.innings() + " (" + currentCard.battingTeam() + ").",
                    true, "fall_of_wickets", List.of("balls -> is_wicket")
                );
            }
            String summary = String.join("; ", fow.stream()
                .map(f -> f.wicketNumber() + "-" + f.score() + " " + f.batsman() + " (" + f.wicketType() + " b " + f.bowler() + ", " + f.overs() + " ov)")
                .toList());
            return new AskResponse(
                "Fall of wickets for " + currentCard.battingTeam() + ": " + summary + ".",
                true, "fall_of_wickets", List.of("balls -> scorecard.fallOfWickets")
            );
        }

        // 11) Run rate / target / required runs / current score
        if (containsAny(q, "target", "needed", "required", "to win", "chase")) {
            if (match.getTargetRuns() == null) {
                return new AskResponse(
                    "No target has been set yet because innings 1 is still in progress ("
                        + sc1.battingTeam() + " " + sc1.runs() + "/" + sc1.wickets() + " in " + sc1.overs() + " overs).",
                    true, "target", List.of("matches.target_runs", "balls")
                );
            }
            int needed = Math.max(0, match.getTargetRuns() - sc2.runs());
            int ballsLeft = Math.max(0, (match.getOversLimit() * 6) - sc2.legalBalls());
            double rrr = ballsLeft > 0 ? ScorecardService.calculateRunRate(needed, ballsLeft) : 0.0;
            return new AskResponse(
                "Target is " + match.getTargetRuns() + ". " + sc2.battingTeam() + " need " + needed
                    + " more runs from " + ballsLeft + " legal balls (required run rate: " + rrr + ").",
                true, "target", List.of("matches.target_runs", "balls")
            );
        }

        if (containsAny(q, "score", "run rate", "current", "overs", "how many runs", "wickets", "summary", "status", "batting", "bowling")) {
            StringBuilder sb = new StringBuilder();
            sb.append(currentCard.battingTeam()).append(" are ")
              .append(currentCard.runs()).append("/").append(currentCard.wickets())
              .append(" in ").append(currentCard.overs()).append(" overs")
              .append(" (run rate ").append(currentCard.runRate()).append(")");
            if (match.getTargetRuns() != null && currentCard.innings() == 2) {
                int needed = Math.max(0, match.getTargetRuns() - currentCard.runs());
                sb.append(", target ").append(match.getTargetRuns()).append(" (need ").append(needed).append(")");
            }
            sb.append(". Recorded deliveries: ").append(allBalls.size()).append(".");
            return new AskResponse(sb.toString(), true, "scoreboard", List.of("balls -> scorecard"));
        }

        // 12) Default refusal: never guess or hallucinate what we cannot verify.
        return new AskResponse(REFUSAL, false, "refused_unknown_intent", List.of());
    }

    private AskResponse tryAnswerPlayerQuestion(String q, List<InningsScorecard> cards) {
        List<BatterStat> batters = cards.stream().flatMap(c -> c.batting().stream()).toList();
        List<BowlerStat> bowlers = cards.stream().flatMap(c -> c.bowling().stream()).toList();

        for (BatterStat b : batters) {
            if (matchesPlayerName(q, b.name())) {
                StringBuilder sb = new StringBuilder();
                sb.append(b.name()).append(" has scored ").append(b.runs()).append(" runs off ")
                  .append(b.balls()).append(" balls (").append(b.fours()).append(" fours, ")
                  .append(b.sixes()).append(" sixes, strike rate ").append(b.strikeRate())
                  .append(", ").append(b.dismissal()).append(").");
                bowlers.stream().filter(bo -> bo.name().equalsIgnoreCase(b.name())).findFirst().ifPresent(bo ->
                    sb.append(" Bowling: ").append(bo.wickets()).append("/").append(bo.runsConceded())
                      .append(" in ").append(bo.overs()).append(" overs (econ ").append(bo.economy()).append(").")
                );
                return new AskResponse(sb.toString(), true, "player_stats", List.of("balls -> player=" + b.name()));
            }
        }
        for (BowlerStat bo : bowlers) {
            if (matchesPlayerName(q, bo.name())) {
                return new AskResponse(
                    bo.name() + " has bowling figures of " + bo.wickets() + "/" + bo.runsConceded()
                        + " in " + bo.overs() + " overs (economy " + bo.economy()
                        + ", wides " + bo.wides() + ", no-balls " + bo.noBalls() + ").",
                    true, "bowler_stats", List.of("balls -> bowler=" + bo.name())
                );
            }
        }
        return null;
    }

    private boolean matchesPlayerName(String queryLower, String fullName) {
        String full = fullName.toLowerCase(Locale.ROOT);
        if (queryLower.contains(full)) return true;
        String[] parts = full.split("\\s+");
        if (parts.length > 0 && parts[0].length() >= 4 && containsWord(queryLower, parts[0])) return true;
        if (parts.length > 1 && parts[parts.length - 1].length() >= 5 && containsWord(queryLower, parts[parts.length - 1])) return true;
        return false;
    }

    private boolean containsWord(String text, String word) {
        return Pattern.compile("\\b" + Pattern.quote(word) + "\\b").matcher(text).find();
    }

    private boolean containsAny(String text, String... phrases) {
        for (String p : phrases) {
            if (text.contains(p)) return true;
        }
        return false;
    }
}
