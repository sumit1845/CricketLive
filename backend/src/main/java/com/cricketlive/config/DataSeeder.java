package com.cricketlive.config;

import com.cricketlive.model.Ball;
import com.cricketlive.model.MatchEntity;
import com.cricketlive.model.User;
import com.cricketlive.repository.BallRepository;
import com.cricketlive.repository.MatchRepository;
import com.cricketlive.repository.UserRepository;
import com.cricketlive.service.CommentaryService;
import com.cricketlive.service.ScorecardService;
import com.cricketlive.service.TeamRoster;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class DataSeeder implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DataSeeder.class);

    private final UserRepository userRepository;
    private final MatchRepository matchRepository;
    private final BallRepository ballRepository;
    private final PasswordEncoder passwordEncoder;
    private final CommentaryService commentaryService;
    private final boolean seedEnabled;

    public DataSeeder(
            UserRepository userRepository,
            MatchRepository matchRepository,
            BallRepository ballRepository,
            PasswordEncoder passwordEncoder,
            CommentaryService commentaryService,
            @Value("${app.seed.enabled:true}") boolean seedEnabled) {
        this.userRepository = userRepository;
        this.matchRepository = matchRepository;
        this.ballRepository = ballRepository;
        this.passwordEncoder = passwordEncoder;
        this.commentaryService = commentaryService;
        this.seedEnabled = seedEnabled;
    }

    @Override
    public void run(String... args) {
        if (!seedEnabled) return;

        // Seed default admin & fan users idempotently.
        if (!userRepository.existsByEmailIgnoreCase("admin@cricketlive.local")) {
            userRepository.save(new User(
                "admin@cricketlive.local",
                passwordEncoder.encode("Admin@123"),
                "Match Admin",
                User.Role.ADMIN
            ));
            log.info("Seeded admin user: admin@cricketlive.local / Admin@123");
        }
        if (!userRepository.existsByEmailIgnoreCase("fan@cricketlive.local")) {
            userRepository.save(new User(
                "fan@cricketlive.local",
                passwordEncoder.encode("Fan@123"),
                "Priya Sharma",
                User.Role.FAN
            ));
            log.info("Seeded fan user: fan@cricketlive.local / Fan@123");
        }

        if (matchRepository.count() > 0) return;

        // Match 1: LIVE thriller with 12 legal balls + 1 wide (13 sequenced deliveries) ready immediately.
        MatchEntity liveMatch = new MatchEntity();
        liveMatch.setTitle("Mumbai Mavericks vs Chennai Royals");
        liveMatch.setTeamA("Mumbai Mavericks");
        liveMatch.setTeamB("Chennai Royals");
        liveMatch.setTeamAShort("MUM");
        liveMatch.setTeamBShort("CHE");
        liveMatch.setVenue("Wankhede Arena, Mumbai");
        liveMatch.setOversLimit(10);
        liveMatch.setStatus(MatchEntity.Status.LIVE);
        liveMatch.setCurrentInnings(1);
        liveMatch.setBattingTeam("Mumbai Mavericks");
        liveMatch.setBowlingTeam("Chennai Royals");
        liveMatch = matchRepository.save(liveMatch);

        seedOpeningOvers(liveMatch);

        // Match 2: UPCOMING blitz match (0 balls bowled — ideal for predicting Over 1 right away).
        MatchEntity upcoming = new MatchEntity();
        upcoming.setTitle("Bengaluru Strikers vs Delhi Falcons");
        upcoming.setTeamA("Bengaluru Strikers");
        upcoming.setTeamB("Delhi Falcons");
        upcoming.setTeamAShort("BLR");
        upcoming.setTeamBShort("DEL");
        upcoming.setVenue("Chinnaswamy Bowl, Bengaluru");
        upcoming.setOversLimit(5);
        upcoming.setStatus(MatchEntity.Status.UPCOMING);
        upcoming.setCurrentInnings(1);
        upcoming.setBattingTeam("Bengaluru Strikers");
        upcoming.setBowlingTeam("Delhi Falcons");
        matchRepository.save(upcoming);

        log.info("Seeded 2 cricket matches (Match #{} LIVE with {} deliveries, Match #2 UPCOMING).",
            liveMatch.getId(), liveMatch.getLastSeq());
    }

    private void seedOpeningOvers(MatchEntity match) {
        List<String> batters = TeamRoster.getBattingOrder(match.getTeamA());
        List<String> bowlers = TeamRoster.getBowlers(match.getTeamB());

        // (runsOffBat, extras, extraType, legal, wicket, wicketType)
        Object[][] script = {
            // Over 1 (9 runs + 1 wicket, includes 1 wide = 7 deliveries for 6 legal balls!)
            {0, 0, Ball.ExtraType.NONE, true, false, null},
            {4, 0, Ball.ExtraType.NONE, true, false, null},
            {0, 1, Ball.ExtraType.WIDE, false, false, null},
            {1, 0, Ball.ExtraType.NONE, true, false, null},
            {2, 0, Ball.ExtraType.NONE, true, false, null},
            {0, 0, Ball.ExtraType.NONE, true, true, "caught"},
            {1, 0, Ball.ExtraType.NONE, true, false, null},
            // Over 2 (13 runs, 6 legal balls)
            {6, 0, Ball.ExtraType.NONE, true, false, null},
            {1, 0, Ball.ExtraType.NONE, true, false, null},
            {0, 0, Ball.ExtraType.NONE, true, false, null},
            {4, 0, Ball.ExtraType.NONE, true, false, null},
            {2, 0, Ball.ExtraType.NONE, true, false, null},
            {0, 0, Ball.ExtraType.NONE, true, false, null}
        };

        String striker = batters.get(0);
        String nonStriker = batters.get(1);
        int nextBatIdx = 2;
        int runs = 0, wickets = 0, legal = 0, seq = 0;

        for (Object[] row : script) {
            int batRuns = (int) row[0];
            int extras = (int) row[1];
            Ball.ExtraType extraType = (Ball.ExtraType) row[2];
            boolean isLegal = (boolean) row[3];
            boolean isWicket = (boolean) row[4];
            String wType = (String) row[5];

            int overNum = (legal / 6) + 1;
            int ballInOver = isLegal ? (legal % 6) + 1 : (legal % 6);
            String bowler = bowlers.get((overNum - 1) % bowlers.size());

            seq++;
            runs += batRuns + extras;
            if (isWicket) wickets++;
            if (isLegal) legal++;

            Ball b = new Ball();
            b.setMatchId(match.getId());
            b.setSeq(seq);
            b.setInnings(1);
            b.setOverNumber(overNum);
            b.setBallInOver(ballInOver);
            b.setLegal(isLegal);
            b.setBatsman(striker);
            b.setNonStriker(nonStriker);
            b.setBowler(bowler);
            b.setRunsOffBat(batRuns);
            b.setExtras(extras);
            b.setExtraType(extraType);
            b.setTotalRuns(batRuns + extras);
            b.setWicket(isWicket);
            b.setWicketType(wType);
            b.setDismissedBatsman(isWicket ? striker : null);
            b.setInningsRunsAfter(runs);
            b.setInningsWicketsAfter(wickets);
            b.setOversDisplayAfter(ScorecardService.formatOvers(legal));
            b.setCommentary(commentaryService.generateGroundedLine(b));
            ballRepository.save(b);

            if (isWicket) {
                striker = batters.get(nextBatIdx++);
            } else if (batRuns % 2 == 1) {
                String tmp = striker;
                striker = nonStriker;
                nonStriker = tmp;
            }
            if (isLegal && legal % 6 == 0) {
                String tmp = striker;
                striker = nonStriker;
                nonStriker = tmp;
            }
        }

        match.setLastSeq(seq);
        matchRepository.save(match);
    }
}
