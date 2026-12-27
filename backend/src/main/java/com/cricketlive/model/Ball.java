package com.cricketlive.model;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(
    name = "balls",
    uniqueConstraints = {
        @UniqueConstraint(name = "uk_balls_match_seq", columnNames = {"match_id", "seq"})
    },
    indexes = {
        @Index(name = "idx_balls_match_seq", columnList = "match_id, seq"),
        @Index(name = "idx_balls_match_innings_over", columnList = "match_id, innings, over_number")
    }
)
public class Ball {

    public enum ExtraType {
        NONE, WIDE, NO_BALL, BYE, LEG_BYE
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "match_id", nullable = false)
    private Long matchId;

    @Column(name = "seq", nullable = false)
    private int seq;

    @Column(name = "innings", nullable = false)
    private int innings;

    @Column(name = "over_number", nullable = false)
    private int overNumber;

    @Column(name = "ball_in_over", nullable = false)
    private int ballInOver;

    @Column(name = "is_legal", nullable = false)
    private boolean legal;

    @Column(nullable = false, length = 100)
    private String batsman;

    @Column(nullable = false, length = 100)
    private String nonStriker;

    @Column(nullable = false, length = 100)
    private String bowler;

    @Column(nullable = false)
    private int runsOffBat;

    @Column(nullable = false)
    private int extras;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ExtraType extraType = ExtraType.NONE;

    @Column(nullable = false)
    private int totalRuns;

    @Column(name = "is_wicket", nullable = false)
    private boolean wicket;

    @Column(length = 60)
    private String wicketType;

    @Column(length = 100)
    private String dismissedBatsman;

    @Column(length = 500)
    private String commentary;

    @Column(nullable = false)
    private int inningsRunsAfter;

    @Column(nullable = false)
    private int inningsWicketsAfter;

    @Column(nullable = false, length = 16)
    private String oversDisplayAfter;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    public Ball() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getMatchId() { return matchId; }
    public void setMatchId(Long matchId) { this.matchId = matchId; }
    public int getSeq() { return seq; }
    public void setSeq(int seq) { this.seq = seq; }
    public int getInnings() { return innings; }
    public void setInnings(int innings) { this.innings = innings; }
    public int getOverNumber() { return overNumber; }
    public void setOverNumber(int overNumber) { this.overNumber = overNumber; }
    public int getBallInOver() { return ballInOver; }
    public void setBallInOver(int ballInOver) { this.ballInOver = ballInOver; }
    public boolean isLegal() { return legal; }
    public void setLegal(boolean legal) { this.legal = legal; }
    public String getBatsman() { return batsman; }
    public void setBatsman(String batsman) { this.batsman = batsman; }
    public String getNonStriker() { return nonStriker; }
    public void setNonStriker(String nonStriker) { this.nonStriker = nonStriker; }
    public String getBowler() { return bowler; }
    public void setBowler(String bowler) { this.bowler = bowler; }
    public int getRunsOffBat() { return runsOffBat; }
    public void setRunsOffBat(int runsOffBat) { this.runsOffBat = runsOffBat; }
    public int getExtras() { return extras; }
    public void setExtras(int extras) { this.extras = extras; }
    public ExtraType getExtraType() { return extraType; }
    public void setExtraType(ExtraType extraType) { this.extraType = extraType; }
    public int getTotalRuns() { return totalRuns; }
    public void setTotalRuns(int totalRuns) { this.totalRuns = totalRuns; }
    public boolean isWicket() { return wicket; }
    public void setWicket(boolean wicket) { this.wicket = wicket; }
    public String getWicketType() { return wicketType; }
    public void setWicketType(String wicketType) { this.wicketType = wicketType; }
    public String getDismissedBatsman() { return dismissedBatsman; }
    public void setDismissedBatsman(String dismissedBatsman) { this.dismissedBatsman = dismissedBatsman; }
    public String getCommentary() { return commentary; }
    public void setCommentary(String commentary) { this.commentary = commentary; }
    public int getInningsRunsAfter() { return inningsRunsAfter; }
    public void setInningsRunsAfter(int inningsRunsAfter) { this.inningsRunsAfter = inningsRunsAfter; }
    public int getInningsWicketsAfter() { return inningsWicketsAfter; }
    public void setInningsWicketsAfter(int inningsWicketsAfter) { this.inningsWicketsAfter = inningsWicketsAfter; }
    public String getOversDisplayAfter() { return oversDisplayAfter; }
    public void setOversDisplayAfter(String oversDisplayAfter) { this.oversDisplayAfter = oversDisplayAfter; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
