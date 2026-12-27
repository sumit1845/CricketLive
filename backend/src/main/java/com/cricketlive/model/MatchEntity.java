package com.cricketlive.model;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "matches")
public class MatchEntity {

    public enum Status {
        UPCOMING, LIVE, INNINGS_BREAK, COMPLETED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 160)
    private String title;

    @Column(nullable = false, length = 80)
    private String teamA;

    @Column(nullable = false, length = 80)
    private String teamB;

    @Column(nullable = false, length = 12)
    private String teamAShort;

    @Column(nullable = false, length = 12)
    private String teamBShort;

    @Column(nullable = false, length = 160)
    private String venue;

    @Column(nullable = false)
    private int oversLimit;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private Status status = Status.UPCOMING;

    @Column(nullable = false)
    private int currentInnings = 1;

    @Column(nullable = false, length = 80)
    private String battingTeam;

    @Column(nullable = false, length = 80)
    private String bowlingTeam;

    private Integer targetRuns;

    @Column(nullable = false)
    private int lastSeq = 0;

    @Column(length = 2000)
    private String innings1SummaryJson;

    @Column(length = 2000)
    private String innings2SummaryJson;

    @Column(length = 300)
    private String resultText;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    public MatchEntity() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getTeamA() { return teamA; }
    public void setTeamA(String teamA) { this.teamA = teamA; }
    public String getTeamB() { return teamB; }
    public void setTeamB(String teamB) { this.teamB = teamB; }
    public String getTeamAShort() { return teamAShort; }
    public void setTeamAShort(String teamAShort) { this.teamAShort = teamAShort; }
    public String getTeamBShort() { return teamBShort; }
    public void setTeamBShort(String teamBShort) { this.teamBShort = teamBShort; }
    public String getVenue() { return venue; }
    public void setVenue(String venue) { this.venue = venue; }
    public int getOversLimit() { return oversLimit; }
    public void setOversLimit(int oversLimit) { this.oversLimit = oversLimit; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public int getCurrentInnings() { return currentInnings; }
    public void setCurrentInnings(int currentInnings) { this.currentInnings = currentInnings; }
    public String getBattingTeam() { return battingTeam; }
    public void setBattingTeam(String battingTeam) { this.battingTeam = battingTeam; }
    public String getBowlingTeam() { return bowlingTeam; }
    public void setBowlingTeam(String bowlingTeam) { this.bowlingTeam = bowlingTeam; }
    public Integer getTargetRuns() { return targetRuns; }
    public void setTargetRuns(Integer targetRuns) { this.targetRuns = targetRuns; }
    public int getLastSeq() { return lastSeq; }
    public void setLastSeq(int lastSeq) { this.lastSeq = lastSeq; }
    public String getInnings1SummaryJson() { return innings1SummaryJson; }
    public void setInnings1SummaryJson(String innings1SummaryJson) { this.innings1SummaryJson = innings1SummaryJson; }
    public String getInnings2SummaryJson() { return innings2SummaryJson; }
    public void setInnings2SummaryJson(String innings2SummaryJson) { this.innings2SummaryJson = innings2SummaryJson; }
    public String getResultText() { return resultText; }
    public void setResultText(String resultText) { this.resultText = resultText; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
