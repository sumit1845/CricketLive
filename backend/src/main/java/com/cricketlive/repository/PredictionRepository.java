package com.cricketlive.repository;

import com.cricketlive.model.Prediction;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface PredictionRepository extends JpaRepository<Prediction, Long> {
    boolean existsByMatchIdAndUserIdAndInningsAndOverNumber(Long matchId, Long userId, int innings, int overNumber);
    Optional<Prediction> findByMatchIdAndUserIdAndInningsAndOverNumber(Long matchId, Long userId, int innings, int overNumber);
    List<Prediction> findByMatchIdAndInningsAndOverNumberAndStatus(Long matchId, int innings, int overNumber, Prediction.Status status);
    List<Prediction> findByMatchIdOrderByCreatedAtDesc(Long matchId);
    List<Prediction> findByMatchIdAndUserIdOrderByInningsDescOverNumberDesc(Long matchId, Long userId);
}
