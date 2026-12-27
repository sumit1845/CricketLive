package com.cricketlive.realtime;

import com.cricketlive.dto.MatchDtos.BallDto;
import com.cricketlive.dto.MatchDtos.InningsSummaryDto;
import com.cricketlive.dto.FeatureDtos.ChatMessageDto;
import com.cricketlive.dto.FeatureDtos.LeaderboardEntry;
import java.util.List;

public interface MatchEventPublisher {
    void publishBall(Long matchId, BallDto ball);
    void publishCommentary(Long matchId, int seq, String commentary);
    void publishWicket(Long matchId, BallDto ball);
    void publishChat(Long matchId, ChatMessageDto chat);
    void publishLeaderboard(Long matchId, List<LeaderboardEntry> leaderboard);
    void publishInningsSummary(Long matchId, InningsSummaryDto summary);
    void publishMatchUpdate(Long matchId, Object matchSummary);
}
