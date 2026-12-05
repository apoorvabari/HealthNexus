package org.proj.repository;

import org.proj.entity.CaptchaChallengeEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;

@Repository
public interface CaptchaChallengeRepo extends JpaRepository<CaptchaChallengeEntity, String> {

    @Modifying
    @Query("DELETE FROM CaptchaChallengeEntity c WHERE c.expiresAt < :now")
    void deleteExpired(@Param("now") LocalDateTime now);
}
