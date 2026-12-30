package org.proj.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.UUID;

@Entity
@Table(name = "operating_hours")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class OperatingHoursEntity {

    public enum OperatingMode {
        ALL_DAY_24X7,
        SET_HOURS
    }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", updatable = false, nullable = false, length = 36)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    private UUID id;

    @Column(name = "department_id", nullable = false, length = 36)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    private UUID departmentId;

    /** Optional doctor-level override; null means department-wide default. */
    @Column(name = "doctor_id", length = 36)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    private UUID doctorId;

    /** Null means applies to all weekdays unless a specific day-of-week row exists. */
    @Enumerated(EnumType.STRING)
    @Column(name = "day_of_week", length = 16)
    private DayOfWeek dayOfWeek;

    @Enumerated(EnumType.STRING)
    @Column(name = "mode", nullable = false, length = 20)
    @Builder.Default
    private OperatingMode mode = OperatingMode.SET_HOURS;

    @Column(name = "start_time")
    private LocalTime startTime;

    @Column(name = "end_time")
    private LocalTime endTime;

    @Column(name = "slot_length_minutes", nullable = false)
    @Builder.Default
    private Integer slotLengthMinutes = 15;

    @Column(name = "early_threshold_minutes", nullable = false)
    @Builder.Default
    private Integer earlyThresholdMinutes = 10;

    @Column(name = "overrun_threshold_minutes", nullable = false)
    @Builder.Default
    private Integer overrunThresholdMinutes = 15;

    @Column(name = "active", nullable = false)
    @Builder.Default
    private Boolean active = true;
}
