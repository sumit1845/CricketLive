package com.cricketlive.repository;

import com.cricketlive.model.Ball;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface BallRepository extends JpaRepository<Ball, Long> {
    List<Ball> findByMatchIdAndSeqGreaterThanOrderBySeqAsc(Long matchId, int since);
    List<Ball> findByMatchIdOrderBySeqAsc(Long matchId);
    List<Ball> findByMatchIdAndInningsOrderBySeqAsc(Long matchId, int innings);
    List<Ball> findByMatchIdAndInningsAndOverNumberOrderBySeqAsc(Long matchId, int innings, int overNumber);
    boolean existsByMatchIdAndInningsAndOverNumber(Long matchId, int innings, int overNumber);
    long countByMatchIdAndInningsAndLegalTrue(Long matchId, int innings);
    long countByMatchIdAndInningsAndWicketTrue(Long matchId, int innings);
}
