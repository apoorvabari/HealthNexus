package org.proj.repository;

import org.proj.entity.DoctorHospitalAffiliationEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface DoctorHospitalAffiliationRepo extends JpaRepository<DoctorHospitalAffiliationEntity, UUID> {

    List<DoctorHospitalAffiliationEntity> findByDoctorId(UUID doctorId);

    List<DoctorHospitalAffiliationEntity> findByDoctorIdAndStatus(
            UUID doctorId,
            DoctorHospitalAffiliationEntity.AffiliationStatus status);

    boolean existsByDoctorIdAndHospitalIdAndStatus(
            UUID doctorId,
            UUID hospitalId,
            DoctorHospitalAffiliationEntity.AffiliationStatus status);

    List<DoctorHospitalAffiliationEntity> findByHospitalId(UUID hospitalId);

    Optional<DoctorHospitalAffiliationEntity> findByDoctorIdAndHospitalId(UUID doctorId, UUID hospitalId);

    Optional<DoctorHospitalAffiliationEntity> findByDoctorIdAndActiveDutyTrue(UUID doctorId);

    // Tenant boundary check: ensures Doctor is actively affiliated with the target hospital
    // or shares an active Hospital Admin network with the target hospital (without requiring the doctor to be an Admin).
    @Query("SELECT CASE WHEN COUNT(d) > 0 THEN true ELSE false END " +
           "FROM DoctorEntity d " +
           "WHERE d.account.id = :doctorAccountId " +
           "AND (" +
           "  (d.hospital IS NOT NULL AND d.hospital.id = :hospitalId) " +
           "  OR EXISTS (" +
           "    SELECT 1 FROM DoctorHospitalAffiliationEntity aff " +
           "    WHERE aff.doctor.id = d.id " +
           "      AND aff.hospital.id = :hospitalId " +
           "      AND aff.status = 'ACTIVE'" +
           "  ) " +
           "  OR EXISTS (" +
           "    SELECT 1 FROM AdminEntity aTarget, AdminEntity aCurrent " +
           "    WHERE aTarget.hospital.id = :hospitalId " +
           "      AND aTarget.status = 'ACTIVE' " +
           "      AND aCurrent.account.id = aTarget.account.id " +
           "      AND aCurrent.status = 'ACTIVE' " +
           "      AND (" +
           "        (d.hospital IS NOT NULL AND aCurrent.hospital.id = d.hospital.id) " +
           "        OR EXISTS (" +
           "          SELECT 1 FROM DoctorHospitalAffiliationEntity aff2 " +
           "          WHERE aff2.doctor.id = d.id " +
           "            AND aff2.hospital.id = aCurrent.hospital.id " +
           "            AND aff2.status = 'ACTIVE'" +
           "        )" +
           "      )" +
           "  )" +
           ")")
    boolean isDoctorAndHospitalUnderSameAdmin(@Param("doctorAccountId") UUID doctorAccountId, @Param("hospitalId") UUID hospitalId);

    @Modifying(clearAutomatically = true)
    @Query("UPDATE DoctorHospitalAffiliationEntity a SET a.activeDuty = false WHERE a.doctor.id = :doctorId")
    void resetActiveDutyForDoctor(@Param("doctorId") UUID doctorId);
}
