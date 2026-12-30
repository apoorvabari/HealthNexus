package org.proj.repository;

import org.proj.entity.DoctorEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;
import java.math.BigDecimal;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface DoctorRepo extends JpaRepository<DoctorEntity, UUID> {

        List<DoctorEntity> findByHospitalId(UUID hospitalId);

        List<DoctorEntity> findByDepartmentId(UUID departmentId);

        Optional<DoctorEntity> findByIdAndHospitalId(UUID id, UUID hospitalId);

        @Lock(LockModeType.PESSIMISTIC_WRITE)
        @Query("SELECT d FROM DoctorEntity d WHERE d.id = :id AND d.hospital.id = :hospitalId")
        Optional<DoctorEntity> findLockedByIdAndHospitalId(@Param("id") UUID id, @Param("hospitalId") UUID hospitalId);

        boolean existsByLicenseNumber(String licenseNumber);

        boolean existsByLicenseNumberAndIdNot(String licenseNumber, UUID id);

        boolean existsByAccountId(UUID accountId);

        boolean existsByAccountIdAndIdNot(UUID accountId, UUID id);

        Optional<DoctorEntity> findByAccountId(UUID accountId);

        Optional<DoctorEntity> findByAccountEmail(String email);

        long countByVerificationStatus(
                        DoctorEntity.VerificationStatus verificationStatus);

        long countByHospitalId(UUID hospitalId);

        long countByHospitalIdAndVerificationStatus(
                        UUID hospitalId,
                        DoctorEntity.VerificationStatus verificationStatus);

        @Query("""
                        SELECT COUNT(DISTINCT d.id)
                        FROM DoctorEntity d
                        WHERE d.account.isDeleted = false
                        AND d.account.isActive = true
                        AND (d.hospital.id IN :hospitalIds OR d.hospital IS NULL)
                        """)
        long countActiveDoctorsByHospitalIds(@Param("hospitalIds") List<UUID> hospitalIds);

        @Query("""
                        SELECT COUNT(DISTINCT d.id)
                        FROM DoctorEntity d
                        WHERE d.account.isDeleted = false
                        AND d.account.isActive = true
                        AND d.verificationStatus = :verificationStatus
                        AND (d.hospital.id IN :hospitalIds OR d.hospital IS NULL)
                        """)
        long countActiveDoctorsByHospitalIdsAndVerificationStatus(
                        @Param("hospitalIds") List<UUID> hospitalIds,
                        @Param("verificationStatus") DoctorEntity.VerificationStatus verificationStatus);

        long countByDepartmentId(UUID departmentId);

        long countByDepartmentIdAndStatus(
                        UUID departmentId,
                        DoctorEntity.DoctorStatus status);

        Page<DoctorEntity> findByDepartmentId(
                        UUID departmentId,
                        Pageable pageable);

        Page<DoctorEntity> findByDepartmentIdAndHospitalId(
                        UUID departmentId,
                        UUID hospitalId,
                        Pageable pageable);

        long countByDepartmentIdAndHospitalId(
                        UUID departmentId,
                        UUID hospitalId);

        long countByDepartmentIdAndHospitalIdAndStatus(
                        UUID departmentId,
        UUID hospitalId,
        DoctorEntity.DoctorStatus status);

        // Department membership = primary department OR any entry in assignedDepartments.
        // Keeps the department modal, analytics, and patient filter consistent with the Doctors tab.
        String DEPARTMENT_MEMBERSHIP = "(d.department.id = :departmentId OR EXISTS (SELECT ad.id FROM d.assignedDepartments ad WHERE ad.id = :departmentId))";

        @Query("SELECT d FROM DoctorEntity d WHERE " + DEPARTMENT_MEMBERSHIP)
        List<DoctorEntity> findAllByDepartmentMembership(@Param("departmentId") UUID departmentId);

        @Query("SELECT d FROM DoctorEntity d WHERE " + DEPARTMENT_MEMBERSHIP)
        Page<DoctorEntity> findByDepartmentMembership(@Param("departmentId") UUID departmentId, Pageable pageable);

        @Query("SELECT COUNT(d) FROM DoctorEntity d WHERE " + DEPARTMENT_MEMBERSHIP)
        long countDepartmentMembership(@Param("departmentId") UUID departmentId);

        @Query("SELECT COUNT(d) FROM DoctorEntity d WHERE " + DEPARTMENT_MEMBERSHIP + " AND d.status = :status")
        long countDepartmentMembershipAndStatus(@Param("departmentId") UUID departmentId, @Param("status") DoctorEntity.DoctorStatus status);

        @Query("SELECT d FROM DoctorEntity d WHERE " + DEPARTMENT_MEMBERSHIP + " AND d.hospital.id = :hospitalId AND d.account.isDeleted = false")
        Page<DoctorEntity> findByDepartmentMembershipAndHospital(@Param("departmentId") UUID departmentId, @Param("hospitalId") UUID hospitalId, Pageable pageable);

        @Query("SELECT COUNT(d) FROM DoctorEntity d WHERE " + DEPARTMENT_MEMBERSHIP + " AND d.hospital.id = :hospitalId AND d.account.isDeleted = false")
        long countDepartmentMembershipAndHospital(@Param("departmentId") UUID departmentId, @Param("hospitalId") UUID hospitalId);

        @Query("SELECT COUNT(d) FROM DoctorEntity d WHERE " + DEPARTMENT_MEMBERSHIP + " AND d.hospital.id = :hospitalId AND d.account.isDeleted = false AND d.status = :status")
        long countDepartmentMembershipAndHospitalAndStatus(@Param("departmentId") UUID departmentId, @Param("hospitalId") UUID hospitalId, @Param("status") DoctorEntity.DoctorStatus status);

        @Query("SELECT d FROM DoctorEntity d LEFT JOIN d.account a WHERE " +
                        "(:search IS NULL OR :search = '' OR LOWER(a.firstName) LIKE LOWER(CONCAT('%', :search, '%')) " +
                        "OR LOWER(a.lastName) LIKE LOWER(CONCAT('%', :search, '%')) " +
                        "OR LOWER(a.email) LIKE LOWER(CONCAT('%', :search, '%')) " +
                        "OR LOWER(d.specialization) LIKE LOWER(CONCAT('%', :search, '%')) " +
                        "OR LOWER(d.licenseNumber) LIKE LOWER(CONCAT('%', :search, '%'))) " +
                        "ORDER BY d.createdAt DESC")
        Page<DoctorEntity> searchDoctors(@Param("search") String search, Pageable pageable);

        @Query("SELECT d FROM DoctorEntity d LEFT JOIN d.hospital h LEFT JOIN d.account a WHERE " +
                        "(h.id = :hospitalId OR h IS NULL " +
                        " OR EXISTS (SELECT 1 FROM DoctorEntity d2 JOIN d2.assignedDepartments ad WHERE d2.id = d.id AND ad.hospital.id = :hospitalId) " +
                        " OR EXISTS (SELECT 1 FROM DoctorHospitalAffiliationEntity af WHERE af.doctor.id = d.id AND af.hospital.id = :hospitalId)) AND " +
                        "(:search IS NULL OR :search = '' OR LOWER(a.firstName) LIKE LOWER(CONCAT('%', :search, '%')) " +
                        "OR LOWER(a.lastName) LIKE LOWER(CONCAT('%', :search, '%')) " +
                        "OR LOWER(a.email) LIKE LOWER(CONCAT('%', :search, '%')) " +
                        "OR LOWER(d.specialization) LIKE LOWER(CONCAT('%', :search, '%')) " +
                        "OR LOWER(d.licenseNumber) LIKE LOWER(CONCAT('%', :search, '%'))) " +
                        "ORDER BY d.createdAt DESC")
        Page<DoctorEntity> searchDoctorsByHospital(@Param("search") String search, @Param("hospitalId") UUID hospitalId, Pageable pageable);

        @Query("SELECT d FROM DoctorEntity d LEFT JOIN d.hospital h LEFT JOIN d.account a WHERE " +
                        "(h.id IN :hospitalIds OR h IS NULL " +
                        " OR EXISTS (SELECT 1 FROM DoctorEntity d2 JOIN d2.assignedDepartments ad WHERE d2.id = d.id AND ad.hospital.id IN :hospitalIds) " +
                        " OR EXISTS (SELECT 1 FROM DoctorHospitalAffiliationEntity af WHERE af.doctor.id = d.id AND af.hospital.id IN :hospitalIds)) AND " +
                        "(:search IS NULL OR :search = '' OR LOWER(a.firstName) LIKE LOWER(CONCAT('%', :search, '%')) " +
                        "OR LOWER(a.lastName) LIKE LOWER(CONCAT('%', :search, '%')) " +
                        "OR LOWER(a.email) LIKE LOWER(CONCAT('%', :search, '%')) " +
                        "OR LOWER(d.specialization) LIKE LOWER(CONCAT('%', :search, '%')) " +
                        "OR LOWER(d.licenseNumber) LIKE LOWER(CONCAT('%', :search, '%'))) " +
                        "ORDER BY d.createdAt DESC")
        Page<DoctorEntity> searchDoctorsByHospitals(@Param("search") String search, @Param("hospitalIds") List<UUID> hospitalIds, Pageable pageable);

        @Query("SELECT d FROM DoctorEntity d LEFT JOIN d.hospital h LEFT JOIN d.account a WHERE " +
                        "h.id = :hospitalId AND " +
                        "(:search IS NULL OR :search = '' OR LOWER(a.firstName) LIKE LOWER(CONCAT('%', :search, '%')) " +
                        "OR LOWER(a.lastName) LIKE LOWER(CONCAT('%', :search, '%')) " +
                        "OR LOWER(a.email) LIKE LOWER(CONCAT('%', :search, '%')) " +
                        "OR LOWER(d.specialization) LIKE LOWER(CONCAT('%', :search, '%')) " +
                        "OR LOWER(d.licenseNumber) LIKE LOWER(CONCAT('%', :search, '%'))) " +
                        "ORDER BY d.createdAt DESC")
        Page<DoctorEntity> searchAssignedDoctorsByHospital(@Param("search") String search, @Param("hospitalId") UUID hospitalId, Pageable pageable);

        @Query("SELECT d FROM DoctorEntity d WHERE " +
                        "d.hospital.id = :hospitalId AND " +
                        "d.verificationStatus = 'APPROVED' AND d.status = 'ACTIVE' AND " +
                        "d.account.isActive = true AND d.account.isDeleted = false AND " +
                        "(:search IS NULL OR :search = '' OR LOWER(d.account.firstName) LIKE LOWER(CONCAT('%', :search, '%')) " +
                        "OR LOWER(d.account.lastName) LIKE LOWER(CONCAT('%', :search, '%')) " +
                        "OR LOWER(d.specialization) LIKE LOWER(CONCAT('%', :search, '%')) " +
                        "OR LOWER(d.licenseNumber) LIKE LOWER(CONCAT('%', :search, '%')))")
        Page<DoctorEntity> searchApprovedAndActiveDoctorsByHospital(@Param("search") String search, @Param("hospitalId") UUID hospitalId, Pageable pageable);

        @Query("SELECT d FROM DoctorEntity d WHERE " +
                        "d.verificationStatus = 'APPROVED' AND d.status = 'ACTIVE' AND " +
                        "d.account.isActive = true AND d.account.isDeleted = false AND " +
                        "(:search IS NULL OR :search = '' OR LOWER(d.account.firstName) LIKE LOWER(CONCAT('%', :search, '%')) "
                        +
                        "OR LOWER(d.account.lastName) LIKE LOWER(CONCAT('%', :search, '%')) " +
                        "OR LOWER(d.specialization) LIKE LOWER(CONCAT('%', :search, '%')) " +
                        "OR LOWER(d.licenseNumber) LIKE LOWER(CONCAT('%', :search, '%')))")
        Page<DoctorEntity> searchApprovedAndActiveDoctors(@Param("search") String search, Pageable pageable);

        @Query("""
                        SELECT d
                        FROM DoctorEntity d
                        WHERE d.verificationStatus = 'APPROVED'
                          AND d.status = 'ACTIVE'
                          AND d.profileCompleted = true
                          AND d.account.isActive = true
                          AND d.account.isDeleted = false

                          AND (
                              :search IS NULL
                              OR :search = ''
                              OR LOWER(d.account.firstName) LIKE LOWER(CONCAT('%', :search, '%'))
                              OR LOWER(d.account.lastName) LIKE LOWER(CONCAT('%', :search, '%'))
                              OR LOWER(d.specialization) LIKE LOWER(CONCAT('%', :search, '%'))
                              OR LOWER(d.qualification) LIKE LOWER(CONCAT('%', :search, '%'))
                          )

                          AND (
                              :specialization IS NULL
                              OR :specialization = ''
                              OR LOWER(d.specialization) = LOWER(:specialization)
                          )

                          AND (
                              :hospitalId IS NULL
                              OR d.hospital.id = :hospitalId
                          )

                          AND (
                              :departmentId IS NULL
                              OR d.department.id = :departmentId
                              OR EXISTS (SELECT ad.id FROM d.assignedDepartments ad WHERE ad.id = :departmentId)
                          )

                          AND (
                              :maxFee IS NULL
                              OR d.consultationFee <= :maxFee
                          )

                          AND (
                              :minExperience IS NULL
                              OR d.experience >= :minExperience
                          )
                        """)
        Page<DoctorEntity> searchDoctorsForPatient(
                        @Param("search") String search,
                        @Param("specialization") String specialization,
                        @Param("hospitalId") UUID hospitalId,
                        @Param("departmentId") UUID departmentId,
                        @Param("maxFee") BigDecimal maxFee,
                        @Param("minExperience") Integer minExperience,
                        Pageable pageable);

}
