package org.proj.entity;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

@Entity
@Table(name = "doctor")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DoctorEntity {

    public enum DoctorStatus {
        ACTIVE,
        INACTIVE,
        SUSPENDED
    }

    public enum VerificationStatus {
        PENDING,
        APPROVED,
        REJECTED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", updatable = false, nullable = false, length = 36)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    private UUID id;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "account_id", nullable = false, unique = true)
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    private UserEntity account;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "hospital_id", nullable = true)
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    private HospitalEntity hospital;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "department_id", nullable = true)
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    private DepartmentEntity department;

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(
            name = "doctor_assigned_departments",
            joinColumns = @JoinColumn(name = "doctor_id"),
            inverseJoinColumns = @JoinColumn(name = "department_id")
    )
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    @Builder.Default
    private Set<DepartmentEntity> assignedDepartments = new HashSet<>();

    @Column(nullable = true)
    private String specialization;

    @Column(nullable = true)
    private String qualification;

    @Column(nullable = true)
    private Integer experience;

    @Column(nullable = true)
    private BigDecimal consultationFee;

    @Column(nullable = true, unique = true)
    private String licenseNumber;

    @Column(name = "profile_completed")
    @Builder.Default
    private Boolean profileCompleted = false;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    @Builder.Default
    private DoctorStatus status = DoctorStatus.INACTIVE;

    @Enumerated(EnumType.STRING)
    @Column(name = "verification_status")
    @Builder.Default
    private VerificationStatus verificationStatus = VerificationStatus.PENDING;

     @Column(name = "license_verified")
    @Builder.Default
    private Boolean licenseVerified = false;

    @Column(name = "degree_verified")
    @Builder.Default
    private Boolean degreeVerified = false;

    @Column(name = "specialization_verified")
    @Builder.Default
    private Boolean specializationVerified = false;

    @Column(name = "verification_remarks", length = 500)
    private String verificationRemarks;

    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "verified_by", length = 36)
    private UUID verifiedBy;

    @Column(name = "verified_at")
    private LocalDateTime verifiedAt;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
        this.updatedAt = LocalDateTime.now();
        if (this.status == null) {
            this.status = DoctorStatus.INACTIVE;
        }

        if (this.verificationStatus == null) {
            this.verificationStatus = VerificationStatus.PENDING;
        }

        if (this.licenseVerified == null) {
            this.licenseVerified = false;
        }

        if (this.degreeVerified == null) {
            this.degreeVerified = false;
        }

        if (this.specializationVerified == null) {
            this.specializationVerified = false;
        }

        if (this.profileCompleted == null) {
            this.profileCompleted = false;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = LocalDateTime.now();
    }
}
