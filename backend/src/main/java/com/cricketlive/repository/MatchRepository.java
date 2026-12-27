package com.cricketlive.repository;

import com.cricketlive.model.MatchEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface MatchRepository extends JpaRepository<MatchEntity, Long> {
    List<MatchEntity> findAllByOrderByIdAsc();
}
