-- ============================================================================
-- HealthNexus: Doctor Registration, Admin Department Assignment & Onboarding
-- Non-destructive, idempotent MySQL 8+ migration script
-- Preserves existing data and foreign-key constraints.
-- ============================================================================

-- 1. Ensure preliminary doctor columns allow NULL until profile completion
ALTER TABLE doctor
    MODIFY COLUMN hospital_id VARCHAR(36) NULL,
    MODIFY COLUMN department_id VARCHAR(36) NULL,
    MODIFY COLUMN specialization VARCHAR(255) NULL,
    MODIFY COLUMN qualification VARCHAR(255) NULL,
    MODIFY COLUMN experience INT NULL,
    MODIFY COLUMN consultation_fee DECIMAL(19, 2) NULL,
    MODIFY COLUMN license_number VARCHAR(255) NULL;

-- 2. Add profile_completed column if it does not already exist
SET @col_exists := (
    SELECT COUNT(*)
    FROM INFORMATION_SCHEMA.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'doctor'
      AND COLUMN_NAME = 'profile_completed'
);
SET @add_col_sql := IF(
    @col_exists = 0,
    'ALTER TABLE doctor ADD COLUMN profile_completed TINYINT(1) DEFAULT 0',
    'SELECT 1'
);
PREPARE stmt FROM @add_col_sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 3. Backfill profile_completed safely for existing doctors
UPDATE doctor
SET profile_completed = 1
WHERE (profile_completed IS NULL OR profile_completed = 0)
  AND specialization IS NOT NULL AND TRIM(specialization) <> ''
  AND license_number IS NOT NULL AND TRIM(license_number) <> '';

UPDATE doctor
SET profile_completed = 0
WHERE profile_completed IS NULL;

-- 4. Create join table for Admin-assigned doctor departments if missing
CREATE TABLE IF NOT EXISTS doctor_assigned_departments (
    doctor_id VARCHAR(36) NOT NULL,
    department_id VARCHAR(36) NOT NULL,
    PRIMARY KEY (doctor_id, department_id),
    CONSTRAINT fk_doc_assigned_dept_doctor
        FOREIGN KEY (doctor_id) REFERENCES doctor (id),
    CONSTRAINT fk_doc_assigned_dept_department
        FOREIGN KEY (department_id) REFERENCES department (id)
);

-- 5. Backfill existing primary department assignments into doctor_assigned_departments
INSERT IGNORE INTO doctor_assigned_departments (doctor_id, department_id)
SELECT id, department_id
FROM doctor
WHERE department_id IS NOT NULL;

-- 6. Backfill preliminary doctor records for any existing DOCTOR users without a doctor row
INSERT INTO doctor (
    id,
    account_id,
    status,
    verification_status,
    profile_completed,
    license_verified,
    degree_verified,
    specialization_verified,
    created_at,
    updated_at
)
SELECT
    UUID(),
    u.id,
    'INACTIVE',
    'PENDING',
    0,
    0,
    0,
    0,
    NOW(),
    NOW()
FROM users u
JOIN role r ON r.role_id = u.role_id
WHERE LOWER(r.role_name) IN ('doctor', 'role_doctor')
  AND (u.is_deleted IS NULL OR u.is_deleted = 0)
  AND NOT EXISTS (
      SELECT 1 FROM doctor d WHERE d.account_id = u.id
  );
