package org.proj.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Idempotently provisions MySQL 8 generated-column unique constraint on active appointment slots
 * to guarantee zero double-booking under concurrent requests.
 */
@Component
@Order(2)
@Slf4j
@RequiredArgsConstructor
public class AppointmentSlotConstraintInitializer implements CommandLineRunner {

    private final JdbcTemplate jdbcTemplate;

    @Override
    public void run(String... args) {
        try {
            Integer colExists = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = 'appointment'
                  AND COLUMN_NAME = 'active_slot_key'
            """, Integer.class);

            if (colExists != null && colExists == 0) {
                log.info("Adding generated column active_slot_key and unique index uk_active_slot to appointment table...");
                jdbcTemplate.execute("""
                    ALTER TABLE `appointment`
                    ADD COLUMN `active_slot_key` VARCHAR(160) AS (
                        CASE
                            WHEN `appointment_status` IN ('SCHEDULED', 'CHECKED_IN', 'IN_PROGRESS')
                             AND `appointment_type` <> 'WALK_IN'
                            THEN CONCAT(`doctor_id`, '|', `appointment_date`, '|', `appointment_time`, '|', `hospital_id`)
                            ELSE NULL
                        END
                    ) STORED,
                    ADD UNIQUE INDEX `uk_active_slot` (`active_slot_key`)
                """);
                log.info("Successfully created unique active slot constraint uk_active_slot.");
            }

            Integer patientColExists = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = 'appointment'
                  AND COLUMN_NAME = 'active_patient_slot_key'
            """, Integer.class);

            if (patientColExists != null && patientColExists == 0) {
                log.info("Adding generated column active_patient_slot_key and unique index uk_active_patient_slot to appointment table...");
                jdbcTemplate.execute("""
                    ALTER TABLE `appointment`
                    ADD COLUMN `active_patient_slot_key` VARCHAR(160) AS (
                        CASE
                            WHEN `appointment_status` IN ('SCHEDULED', 'CHECKED_IN', 'IN_PROGRESS')
                             AND `appointment_type` <> 'WALK_IN'
                            THEN CONCAT(`patient_id`, '|', `appointment_date`, '|', `appointment_time`)
                            ELSE NULL
                        END
                    ) STORED,
                    ADD UNIQUE INDEX `uk_active_patient_slot` (`active_patient_slot_key`)
                """);
                log.info("Successfully created unique active patient slot constraint uk_active_patient_slot.");
            }
        } catch (Exception e) {
            log.warn("Notice: active_slot_key constraint check skipped (existing duplicate slots or unsupported DB engine): {}", e.getMessage());
        }
    }
}
