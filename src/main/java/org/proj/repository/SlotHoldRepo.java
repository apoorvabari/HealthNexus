package org.proj.repository;

import org.proj.entity.SlotHoldEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SlotHoldRepo extends JpaRepository<SlotHoldEntity, UUID> {

    List<SlotHoldEntity> findByDoctorIdAndSlotDateAndExpiresAtAfter(
            UUID doctorId, LocalDate slotDate, LocalDateTime now);

    Optional<SlotHoldEntity> findByDoctorIdAndSlotDateAndSlotTime(
            UUID doctorId, LocalDate slotDate, LocalTime slotTime);

    @Modifying
    @Query("DELETE FROM SlotHoldEntity h WHERE h.doctorId = :doctorId AND h.slotDate = :slotDate AND h.slotTime = :slotTime AND h.patientId = :patientId")
    int deleteByDoctorAndSlotAndPatient(
            @Param("doctorId") UUID doctorId,
            @Param("slotDate") LocalDate slotDate,
            @Param("slotTime") LocalTime slotTime,
            @Param("patientId") UUID patientId);

    @Modifying
    @Query("DELETE FROM SlotHoldEntity h WHERE h.expiresAt <= :now")
    int deleteExpiredHolds(@Param("now") LocalDateTime now);
}
