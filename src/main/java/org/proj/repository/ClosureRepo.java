package org.proj.repository;

import org.proj.entity.ClosureEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Repository
public interface ClosureRepo extends JpaRepository<ClosureEntity, UUID> {

    @Query("""
            SELECT c FROM ClosureEntity c
            WHERE c.active = true
              AND c.hospitalId = :hospitalId
              AND (c.departmentId IS NULL OR c.departmentId = :departmentId)
              AND :date BETWEEN c.startDate AND c.endDate
            """)
    List<ClosureEntity> findActiveClosuresForDate(
            @Param("hospitalId") UUID hospitalId,
            @Param("departmentId") UUID departmentId,
            @Param("date") LocalDate date);
}
