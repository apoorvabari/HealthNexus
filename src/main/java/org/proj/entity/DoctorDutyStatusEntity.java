package org.proj.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "doctor_duty_status")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DoctorDutyStatusEntity {

    public enum DutyStatus {
        ONLINE,
        IN_CONSULTATION,
        OFFLINE
    }

    @Id
    @Column(name = "doctor_id", updatable = false, nullable = false, length = 36)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    private UUID doctorId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    @Builder.Default
    private DutyStatus status = DutyStatus.OFFLINE;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
