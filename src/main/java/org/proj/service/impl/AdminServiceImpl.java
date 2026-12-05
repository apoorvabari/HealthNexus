package org.proj.service.impl;

import org.proj.dto.*;
import org.proj.entity.*;
import org.proj.mapper.DoctorMapper;
import org.proj.mapper.HospitalMapper;
import org.proj.mapper.UserMapper;
import org.proj.service.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.proj.repository.AdminRepo;
import org.proj.repository.UserRepo;

import java.util.UUID;
import java.util.stream.Collectors;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.regex.Pattern;

import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

@Service
public class AdminServiceImpl implements AdminService {

    @Autowired
    private AdminRepo adminRepo;

    @Autowired
    private DoctorService doctorService;

    @Autowired
    private HospitalService hospitalService;

    @Autowired
    private UserService userService;

    @Autowired
    private AdminSystemSettingsService systemSettingsService;

    @Autowired
    private PatientService patientService;

    @Autowired
    @Lazy
    private AppointmentService appointmentService;

    @Autowired
    private AdminAuditLogService auditLogService;

    @Autowired
    private TenantContextService tenantContextService;

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private DoctorMapper doctorMapper;

    @Autowired
    private HospitalMapper hospitalMapper;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private UserRepo userRepository;

    @Autowired
    private org.proj.repository.DoctorHospitalAffiliationRepo doctorHospitalAffiliationRepo;

    // =========================================================
    // PRIVATE HELPERS
    // =========================================================

    /**
     * Returns the HospitalEntity the current admin is authorized for.
     * Throws AccessDeniedException if no hospital context can be resolved
     * (e.g. admin has no assignment or the X-Hospital-Id header is missing/wrong).
     */
    private HospitalEntity requireAdminHospital() {
        UUID hospitalId = tenantContextService.getCurrentUserHospitalId();
        if (hospitalId == null) {
            throw new AccessDeniedException(
                    "No authorized hospital context found for the current admin");
        }
        return hospitalService.findHospitalById(hospitalId);
    }

    /**
     * Asserts that the current admin is authorized for the given hospitalId.
     * Throws AccessDeniedException otherwise.
     */
    private void assertHospitalAccess(UUID hospitalId) {
        if (!tenantContextService.hasCurrentUserHospitalAccess(hospitalId)) {
            throw new AccessDeniedException(
                    "You are not authorized to manage this hospital");
        }
    }

    // =========================================================

    @Override
    @Transactional(readOnly = true)
    public AdminDashboardStatsResponse getDashboardStats() {
        List<UUID> hospitalIds = tenantContextService.getCurrentUserHospitalIds();
        if (hospitalIds == null || hospitalIds.isEmpty()) {
            return AdminDashboardStatsResponse.builder().build();
        }

        long totalDoctors = 0;
        long pendingDoctors = 0;
        long approvedDoctors = 0;
        long rejectedDoctors = 0;
        long pendingHospitals = 0;
        long approvedHospitals = 0;
        long rejectedHospitals = 0;
        long activeUsers = 0;
        long deletedUsers = 0;

        for (UUID hospitalId : hospitalIds) {
            totalDoctors += doctorService.countByHospitalId(hospitalId);
            pendingDoctors += doctorService.countByHospitalIdAndVerificationStatus(hospitalId, DoctorEntity.VerificationStatus.PENDING);
            approvedDoctors += doctorService.countByHospitalIdAndVerificationStatus(hospitalId, DoctorEntity.VerificationStatus.APPROVED);
            rejectedDoctors += doctorService.countByHospitalIdAndVerificationStatus(hospitalId, DoctorEntity.VerificationStatus.REJECTED);

            pendingHospitals += hospitalService.countByIdAndVerificationStatus(hospitalId, HospitalEntity.VerificationStatus.PENDING);
            approvedHospitals += hospitalService.countByIdAndVerificationStatus(hospitalId, HospitalEntity.VerificationStatus.APPROVED);
            rejectedHospitals += hospitalService.countByIdAndVerificationStatus(hospitalId, HospitalEntity.VerificationStatus.REJECTED);

            activeUsers += userService.countActiveByHospitalId(hospitalId);
            deletedUsers += userService.countDeletedByHospitalId(hospitalId);
        }

        long totalPatients = userRepository.countPatientsByHospitalIds(hospitalIds);
        long totalDoctorUsers = userRepository.countDoctorsByHospitalIds(hospitalIds);
        long totalReceptionists = userRepository.countReceptionistsByHospitalIds(hospitalIds);

        return AdminDashboardStatsResponse.builder()
                .totalDoctors(totalDoctors)
                .pendingDoctors(pendingDoctors)
                .approvedDoctors(approvedDoctors)
                .rejectedDoctors(rejectedDoctors)
                .totalHospitals(hospitalIds.size())
                .pendingHospitals(pendingHospitals)
                .approvedHospitals(approvedHospitals)
                .rejectedHospitals(rejectedHospitals)
                .totalUsers(totalPatients + totalDoctorUsers + totalReceptionists)
                .activeUsers(activeUsers)
                .deletedUsers(deletedUsers)
                .totalPatients(totalPatients)
                .totalDoctorUsers(totalDoctorUsers)
                .totalReceptionists(totalReceptionists)
                .build();
    }

    @Override
    @Transactional
    public HospitalResponse updateHospitalVerification(
            UUID hospitalId,
            HospitalVerificationRequest request,
            UUID adminId) {

        // Fix 4: enforce tenant scope — 403 if admin doesn't own this hospital
        assertHospitalAccess(hospitalId);

        HospitalEntity hospital =
                hospitalService.findHospitalById(hospitalId);

    if (request == null || request.getVerificationStatus() == null) {
        throw new IllegalArgumentException(
                "Verification status is required"
        );
    }

    boolean detailsVerified =
            Boolean.TRUE.equals(request.getDetailsVerified());

    boolean locationVerified =
            Boolean.TRUE.equals(request.getLocationVerified());

    hospital.setDetailsVerified(detailsVerified);
    hospital.setLocationVerified(locationVerified);

    if (request.getVerificationStatus()
            == HospitalEntity.VerificationStatus.APPROVED) {

        if (!detailsVerified || !locationVerified) {

            throw new IllegalArgumentException(
                    "Clinic cannot be approved until clinic details and location are verified"
            );
        }

        hospital.setVerificationStatus(
                HospitalEntity.VerificationStatus.APPROVED
        );

        hospital.setVerificationRemarks(
                request.getVerificationRemarks()
        );

        hospital.setVerifiedBy(adminId);
        hospital.setVerifiedAt(java.time.LocalDateTime.now());

        hospitalService.save(hospital);

        logAuditAction(
                "APPROVE_CLINIC",
                "HospitalEntity",
                hospitalId,
                adminId,
                "Clinic approved after details and location verification",
                hospital
        );

    } else if (
            request.getVerificationStatus()
                    == HospitalEntity.VerificationStatus.REJECTED) {

        if (request.getVerificationRemarks() == null
                || request.getVerificationRemarks().trim().isEmpty()) {

            throw new IllegalArgumentException(
                    "Verification remarks are required when rejecting a clinic"
            );
        }

        hospital.setVerificationStatus(
                HospitalEntity.VerificationStatus.REJECTED
        );

        hospital.setVerificationRemarks(
                request.getVerificationRemarks().trim()
        );

        hospital.setVerifiedBy(adminId);
        hospital.setVerifiedAt(
                java.time.LocalDateTime.now()
        );

        hospitalService.save(hospital);

        logAuditAction(
                "REJECT_CLINIC",
                "HospitalEntity",
                hospitalId,
                adminId,
                "Clinic rejected: "
                        + request.getVerificationRemarks().trim(),
                hospital
        );

    } else {

        hospital.setVerificationStatus(
                HospitalEntity.VerificationStatus.PENDING
        );

        hospital.setVerificationRemarks(
                request.getVerificationRemarks()
        );

        hospital.setVerifiedBy(null);
        hospital.setVerifiedAt(null);

        hospitalService.save(hospital);

        logAuditAction(
                "VERIFY_CLINIC",
                "HospitalEntity",
                hospitalId,
                adminId,
                "Clinic verification progress updated",
                hospital
        );
    }

    return hospitalMapper.toResponse(hospital);
}

    @Override
    @Transactional
    public DoctorResponse updateDoctorVerification(
            UUID doctorId,
            DoctorVerificationRequest request,
            UUID adminId) {

        DoctorEntity doctor = doctorService.findDoctorByIdOrAccountId(doctorId)
                .orElseThrow(() -> new IllegalArgumentException("Doctor not found"));

        HospitalEntity adminHospital;
        if (doctor.getHospital() != null) {
            if (!tenantContextService.hasCurrentUserHospitalAccess(doctor.getHospital().getId())) {
                throw new AccessDeniedException("You are not authorized to manage this doctor");
            }
            adminHospital = doctor.getHospital();
        } else {
            adminHospital = requireAdminHospital();
        }

        if (request == null || request.getVerificationStatus() == null) {
            throw new IllegalArgumentException(
                    "Verification status is required");
        }

        boolean licenseVerified = Boolean.TRUE.equals(request.getLicenseVerified());

        boolean degreeVerified = Boolean.TRUE.equals(request.getDegreeVerified());

        boolean specializationVerified = Boolean.TRUE.equals(request.getSpecializationVerified());

        doctor.setLicenseVerified(licenseVerified);
        doctor.setDegreeVerified(degreeVerified);
        doctor.setSpecializationVerified(specializationVerified);

        if (request.getVerificationStatus() == DoctorEntity.VerificationStatus.APPROVED) {

            boolean hasProfessionalDetails = Boolean.TRUE.equals(doctor.getProfileCompleted())
                    || (doctor.getSpecialization() != null && !doctor.getSpecialization().isBlank()
                            && doctor.getLicenseNumber() != null && !doctor.getLicenseNumber().isBlank());
            if (!hasProfessionalDetails) {
                throw new IllegalArgumentException(
                        "Doctor cannot be verified/approved until their professional details (specialization and license) are saved");
            }
            if (doctor.getDepartment() != null) {
                if (doctor.getDepartment().getStatus() != DepartmentEntity.DepartmentStatus.ACTIVE
                        || doctor.getDepartment().getHospital() == null
                        || (doctor.getHospital() != null
                                && !doctor.getHospital().getId().equals(doctor.getDepartment().getHospital().getId()))) {
                    throw new IllegalArgumentException(
                            "Doctor's assigned department must be active and belong to the doctor's hospital");
                }
            }

            if (!licenseVerified
                    || !degreeVerified
                    || !specializationVerified) {

                throw new IllegalArgumentException(
                        "Doctor cannot be approved until license, degree and specialization are verified");
            }

            doctor.setVerificationStatus(
                    DoctorEntity.VerificationStatus.APPROVED);

            if (doctor.getHospital() != null && doctor.getDepartment() != null) {
                doctor.setProfileCompleted(true);
                doctor.setStatus(DoctorEntity.DoctorStatus.ACTIVE);
            } else {
                doctor.setStatus(DoctorEntity.DoctorStatus.INACTIVE);
            }

            doctor.setVerificationRemarks(
                    request.getVerificationRemarks());

            doctor.setVerifiedBy(adminId);
            doctor.setVerifiedAt(java.time.LocalDateTime.now());

            doctorService.save(doctor);

            logAuditAction(
                    "APPROVE_DOCTOR",
                    "DoctorEntity",
                    doctorId,
                    adminId,
                    "Doctor approved after license, degree and specialization verification",
                    adminHospital);
        }

        else if (request.getVerificationStatus() == DoctorEntity.VerificationStatus.REJECTED) {

            if (request.getVerificationRemarks() == null
                    || request.getVerificationRemarks().trim().isEmpty()) {

                throw new IllegalArgumentException(
                        "Verification remarks are required when rejecting a doctor");
            }

            doctor.setVerificationStatus(
                    DoctorEntity.VerificationStatus.REJECTED);

            doctor.setStatus(DoctorEntity.DoctorStatus.INACTIVE);

            doctor.setVerificationRemarks(
                    request.getVerificationRemarks().trim());

            doctor.setVerifiedBy(adminId);
            doctor.setVerifiedAt(java.time.LocalDateTime.now());

            doctorService.save(doctor);

            logAuditAction(
                    "REJECT_DOCTOR",
                    "DoctorEntity",
                    doctorId,
                    adminId,
                    "Doctor rejected: "
                            + request.getVerificationRemarks().trim(),
                    adminHospital);
        }

        else {

            doctor.setVerificationStatus(
                    DoctorEntity.VerificationStatus.PENDING);

            doctor.setVerificationRemarks(
                    request.getVerificationRemarks());

            doctor.setVerifiedBy(null);
            doctor.setVerifiedAt(null);

            doctorService.save(doctor);

            logAuditAction(
                    "VERIFY_DOCTOR",
                    "DoctorEntity",
                    doctorId,
                    adminId,
                    "Doctor verification progress updated",
                    adminHospital);
        }

        return doctorMapper.toResponse(doctor);
    }

    @Override
    @Transactional
    public DoctorResponse updateDoctorStatus(UUID doctorId, StatusUpdateRequest request, UUID adminId) {
        DoctorEntity doctor = doctorService.findDoctorByIdOrAccountId(doctorId)
                .orElseThrow(() -> new IllegalArgumentException("Doctor not found"));

        HospitalEntity adminHospital;
        if (doctor.getHospital() != null) {
            if (!tenantContextService.hasCurrentUserHospitalAccess(doctor.getHospital().getId())) {
                throw new AccessDeniedException("You are not authorized to manage this doctor");
            }
            adminHospital = doctor.getHospital();
        } else {
            adminHospital = requireAdminHospital();
            doctor.setHospital(adminHospital);
        }

        try {
            DoctorEntity.DoctorStatus newStatus = DoctorEntity.DoctorStatus.valueOf(request.getStatus().toUpperCase());
            
            if (newStatus == DoctorEntity.DoctorStatus.ACTIVE) {
                if (doctor.getVerificationStatus() == DoctorEntity.VerificationStatus.PENDING) {
                    throw new IllegalArgumentException("Cannot activate a doctor whose verification status is PENDING.");
                }
                if (doctor.getVerificationStatus() == DoctorEntity.VerificationStatus.REJECTED) {
                    throw new IllegalArgumentException("Cannot activate a doctor whose verification status is REJECTED.");
                }
            } else if (newStatus == DoctorEntity.DoctorStatus.SUSPENDED) {
                if (doctor.getVerificationStatus() != DoctorEntity.VerificationStatus.APPROVED) {
                    throw new IllegalArgumentException("Cannot suspend a doctor who is not APPROVED.");
                }
            }
            
            doctor.setStatus(newStatus);
            doctorService.save(doctor);

            logAuditAction("UPDATE_DOCTOR_STATUS", "DoctorEntity", doctorId, adminId, "Status updated to " + newStatus, adminHospital);

            return doctorMapper.toResponse(doctor);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(e.getMessage() != null && e.getMessage().contains("Cannot") ? e.getMessage() : "Invalid status provided for doctor");
        }
    }

    @Override
    @Transactional
    public HospitalResponse updateHospitalStatus(UUID hospitalId, StatusUpdateRequest request, UUID adminId) {
        // Fix 4: enforce tenant scope — 403 if admin doesn't own this hospital
        assertHospitalAccess(hospitalId);
        HospitalEntity hospital = hospitalService.findHospitalById(hospitalId);

        try {
            HospitalEntity.HospitalStatus newStatus = HospitalEntity.HospitalStatus
                    .valueOf(request.getStatus().toUpperCase());
            hospital.setStatus(newStatus);
            hospitalService.save(hospital);

            logAuditAction("UPDATE_HOSPITAL_STATUS", "HospitalEntity", hospitalId, adminId,
                    "Status updated to " + newStatus, hospital);

            return hospitalMapper.toResponse(hospital);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid status provided for hospital");
        }
    }

    @Override
    @Transactional
    public RegisterResponse toggleUserBlock(UUID userId, boolean block, UUID adminId) {
        List<UUID> authorizedHospitalIds = tenantContextService.getCurrentUserHospitalIds();
        if (authorizedHospitalIds == null || authorizedHospitalIds.isEmpty()) {
            throw new AccessDeniedException("No authorized hospital context found for the current admin");
        }

        UUID matchedHospitalId = authorizedHospitalIds.stream()
                .filter(hId -> userService.existsByIdAndHospitalId(userId, hId))
                .findFirst()
                .orElseThrow(() -> new AccessDeniedException("User does not belong to your authorized hospitals"));

        HospitalEntity adminHospital = hospitalService.findHospitalById(matchedHospitalId);
        UserEntity user = userService.findUserById(userId);

        user.setIsActive(!block);
        if (block) {
            Long currentVersion = user.getTokenVersion();
            user.setTokenVersion((currentVersion == null ? 0L : currentVersion) + 1L);
        }
        userService.save(user);

        // If the blocked/unblocked user is a doctor, synchronize doctor status and notify them immediately
        if (user.getRole() != null && "DOCTOR".equalsIgnoreCase(user.getRole().getRoleName())) {
            doctorService.findDoctorEntityByAccountId(user.getId()).ifPresent(doc -> {
                if (block) {
                    doc.setStatus(DoctorEntity.DoctorStatus.SUSPENDED);
                } else {
                    boolean approvedAndCompleted = doc.getVerificationStatus() == DoctorEntity.VerificationStatus.APPROVED
                            && Boolean.TRUE.equals(doc.getProfileCompleted());
                    doc.setStatus(approvedAndCompleted
                            ? DoctorEntity.DoctorStatus.ACTIVE
                            : DoctorEntity.DoctorStatus.INACTIVE);
                }
                doctorService.save(doc);
            });

            String title = block ? "Account Blocked Alert" : "Account Unblocked";
            String message = block
                    ? "Your doctor account has been blocked by the hospital administration. You cannot accept new patient consultations or appointments until further notice."
                    : "Your doctor account has been unblocked by the administration. You may now resume consultations and appointments.";

            notificationService.createNotification(
                    user,
                    title,
                    message,
                    NotificationEntity.NotificationType.GENERAL
            );
        }

        String action = block ? "BLOCK_USER" : "UNBLOCK_USER";
        logAuditAction(action, "UserEntity", userId, adminId, "User account " + (block ? "blocked" : "unblocked"), adminHospital);

        return userMapper.toResponse(user);
    }

    @Override
    @Transactional
    public DoctorResponse toggleDoctorBlock(UUID doctorId, boolean block, UUID adminId) {
        Optional<DoctorEntity> doctorOpt = doctorService.findDoctorByIdOrAccountId(doctorId);
        if (doctorOpt.isEmpty()) {
            return toggleUnprofiledDoctorBlock(doctorId, block, adminId);
        }
        DoctorEntity doctor = doctorOpt.get();

        // Tenant scope: the admin must manage the doctor's current hospital (if any)
        HospitalEntity adminHospital;
        if (doctor.getHospital() != null) {
            if (!tenantContextService.hasCurrentUserHospitalAccess(doctor.getHospital().getId())) {
                throw new AccessDeniedException("You are not authorized to manage this doctor");
            }
            adminHospital = doctor.getHospital();
        } else {
            adminHospital = requireAdminHospital();
        }

        UserEntity account = doctor.getAccount();
        if (account == null) {
            throw new IllegalArgumentException("Doctor has no linked user account");
        }

        if (block) {
            // 1. Disable login and invalidate existing sessions
            account.setIsActive(false);
            Long currentVersion = account.getTokenVersion();
            account.setTokenVersion((currentVersion == null ? 0L : currentVersion) + 1L);

            // 2. Revoke verification
            doctor.setVerificationStatus(DoctorEntity.VerificationStatus.PENDING);
            doctor.setLicenseVerified(false);
            doctor.setDegreeVerified(false);
            doctor.setSpecializationVerified(false);
            doctor.setVerifiedBy(null);
            doctor.setVerifiedAt(null);
            doctor.setVerificationRemarks("Blocked by admin — verification revoked");

            // 3. Remove hospital & department assignments
            doctor.setHospital(null);
            doctor.setDepartment(null);
            if (doctor.getAssignedDepartments() != null) {
                doctor.getAssignedDepartments().clear();
            }

            // 4. Deactivate all hospital affiliations
            List<DoctorHospitalAffiliationEntity> affiliations =
                    doctorHospitalAffiliationRepo.findByDoctorId(doctor.getId());
            for (DoctorHospitalAffiliationEntity aff : affiliations) {
                aff.setStatus(DoctorHospitalAffiliationEntity.AffiliationStatus.INACTIVE);
                aff.setActiveDuty(false);
            }
            doctorHospitalAffiliationRepo.saveAll(affiliations);

            doctor.setStatus(DoctorEntity.DoctorStatus.SUSPENDED);
        } else {
            // Unblock: restore login only. Verification and assignment must be redone.
            account.setIsActive(true);
            doctor.setStatus(DoctorEntity.DoctorStatus.INACTIVE);
            doctor.setVerificationRemarks("Unblocked by admin — pending re-verification");
        }

        userService.save(account);
        doctorService.save(doctor);

        notificationService.createNotification(
                account,
                block ? "Account Blocked" : "Account Unblocked",
                block
                        ? "Your doctor account has been blocked by the hospital administration. Your verification and hospital/department assignments have been removed."
                        : "Your doctor account has been unblocked. An administrator must re-verify your profile and re-assign your hospital and department before you can resume practice.",
                NotificationEntity.NotificationType.GENERAL);

        logAuditAction(block ? "BLOCK_DOCTOR" : "UNBLOCK_DOCTOR", "DoctorEntity", doctor.getId(), adminId,
                block ? "Doctor blocked; verification and assignments removed" : "Doctor unblocked; pending re-verification",
                adminHospital);

        return doctorMapper.toResponse(doctor);
    }

    /**
     * Handles block/unblock for a DOCTOR-role user who has not yet created a
     * doctor profile (no DoctorEntity row). Only the login account is toggled.
     */
    private DoctorResponse toggleUnprofiledDoctorBlock(UUID userId, boolean block, UUID adminId) {
        HospitalEntity adminHospital = requireAdminHospital();
        UserEntity user = userService.findUserById(userId);
        if (user == null || user.getRole() == null
                || !user.getRole().getRoleName().toUpperCase().replace("ROLE_", "").equals("DOCTOR")) {
            throw new IllegalArgumentException("Doctor not found");
        }

        user.setIsActive(!block);
        if (block) {
            Long currentVersion = user.getTokenVersion();
            user.setTokenVersion((currentVersion == null ? 0L : currentVersion) + 1L);
        }
        userService.save(user);

        logAuditAction(block ? "BLOCK_DOCTOR" : "UNBLOCK_DOCTOR", "UserEntity", userId, adminId,
                "Doctor account (no profile) " + (block ? "blocked" : "unblocked"), adminHospital);

        String first = user.getFirstName() != null ? user.getFirstName() : "";
        String last = user.getLastName() != null ? user.getLastName() : "";
        return DoctorResponse.builder()
                .id(user.getId())
                .accountId(user.getId())
                .accountName((first + " " + last).trim())
                .accountEmail(user.getEmail())
                .accountBlocked(block)
                .status(DoctorEntity.DoctorStatus.INACTIVE)
                .verificationStatus(DoctorEntity.VerificationStatus.PENDING)
                .profileCompleted(false)
                .onboardingStatus("PROFILE_INCOMPLETE")
                .assignedDepartments(List.of())
                .build();
    }

    @Override
    public AnalyticsResponse getPlatformAnalytics() {
        UUID hospitalId = tenantContextService.getCurrentUserHospitalId();
        if (hospitalId == null) {
            return AnalyticsResponse.builder().build();
        }
        return AnalyticsResponse.builder()
                .totalDoctors(doctorService.countByHospitalId(hospitalId))
                .totalPatients(patientService.countByHospitalId(hospitalId))
                .totalHospitals(1)
                .totalAppointments(appointmentService.countByHospitalId(hospitalId))
                .appointmentsToday(appointmentService.countByAppointmentDateAndHospitalId(LocalDate.now(), hospitalId))
                .build();
    }

    @Override
    @Transactional
    public SystemSettingsResponse updateSystemSetting(SystemSettingsRequest request, UUID adminId) {
        if (request == null) {
            throw new IllegalArgumentException("Setting request cannot be null");
        }

        if (request.getSettingKey() == null || request.getSettingKey().trim().isEmpty()) {
            throw new IllegalArgumentException("Setting key cannot be empty");
        }

        if (request.getSettingValue() == null || request.getSettingValue().trim().isEmpty()) {
            throw new IllegalArgumentException("Setting value cannot be empty");
        }

        String settingKey = request.getSettingKey().trim();
        String settingValue = request.getSettingValue().trim();

        JsonNode settingsJson;
        try {
            settingsJson = objectMapper.readTree(settingValue);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Setting value must contain valid JSON");
        }

        switch (settingKey) {
            case "GENERAL_SETTINGS":
                validateGeneralSettings(settingsJson);
                break;
            case "USER_ACCOUNT_SETTINGS":
                
                break;
            case "ROLE_SETTINGS":
                break;
            
        }

        HospitalEntity adminHospital = requireAdminHospital();
        AdminSystemSettingsEntity setting = systemSettingsService.findByHospitalIdAndSettingKey(adminHospital.getId(), settingKey)
                .orElseGet(() -> {
                    AdminSystemSettingsEntity s = new AdminSystemSettingsEntity();
                    s.setHospital(adminHospital);
                    return s;
                });

        setting.setSettingKey(settingKey);
        setting.setSettingValue(settingValue);
        setting.setHospital(adminHospital);

        String desc = request.getDescription();
        if (desc == null || desc.isBlank()) {
            desc = "Managed by Admin Portal Settings";
        }
        setting.setDescription(desc);

        AdminSystemSettingsEntity savedSetting = systemSettingsService.save(setting);
        logAuditAction("UPDATE_SETTING", "AdminSystemSettingsEntity", savedSetting.getId(), adminId,
                "Updated setting: " + request.getSettingKey(), adminHospital);

        return SystemSettingsResponse.builder()
                .id(savedSetting.getId())
                .settingKey(savedSetting.getSettingKey())
                .settingValue(savedSetting.getSettingValue())
                .description(savedSetting.getDescription())
                .updatedAt(savedSetting.getUpdatedAt())
                .build();
    }

    private void validateGeneralSettings(JsonNode json) {
        if (!json.hasNonNull("appName") || json.get("appName").asText().trim().isEmpty()) {
            throw new IllegalArgumentException("Application name is required");
        }
        String appName = json.get("appName").asText().trim();
        if (appName.length() > 100) {
            throw new IllegalArgumentException("Application name cannot exceed 100 characters");
        }

        if (!json.hasNonNull("supportEmail") || json.get("supportEmail").asText().trim().isEmpty()) {
            throw new IllegalArgumentException("Support email is required");
        }
        String email = json.get("supportEmail").asText().trim();
        if (!isValidEmail(email)) {
            throw new IllegalArgumentException("Support email must be a valid email address");
        }

        if (json.hasNonNull("supportPhone")) {
            String phone = json.get("supportPhone").asText().trim();
            if (!phone.isEmpty() && !phone.matches("^[0-9+()\\\\-\\\\s]{7,20}$")) {
                throw new IllegalArgumentException("Support phone number is invalid");
            }
        }

        if (!json.hasNonNull("language") || json.get("language").asText().trim().isEmpty()) {
            throw new IllegalArgumentException("Language is required");
        }
    }

    private boolean isValidEmail(String email) {
        return Pattern.compile("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+$").matcher(email).matches();
    }

    @Override
    @Transactional(readOnly = true)
    public List<SystemSettingsResponse> getAllSystemSettings() {
        List<UUID> authorizedHospitalIds = tenantContextService.getCurrentUserHospitalIds();
        if (authorizedHospitalIds == null || authorizedHospitalIds.isEmpty()) {
            return List.of();
        }
        UUID hospitalId = authorizedHospitalIds.size() == 1
                ? authorizedHospitalIds.get(0)
                : tenantContextService.getCurrentUserHospitalId();
        return systemSettingsService.findAllByHospitalId(hospitalId).stream()
                .map(setting -> SystemSettingsResponse.builder()
                        .id(setting.getId())
                        .settingKey(setting.getSettingKey())
                        .settingValue(setting.getSettingValue())
                        .description(setting.getDescription())
                        .updatedAt(setting.getUpdatedAt())
                        .build())
                .collect(Collectors.toList());
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<AuditLogResponse> getAuditLogs(String search, int page, int size) {
        List<UUID> authorizedHospitalIds = tenantContextService.getCurrentUserHospitalIds();
        if (authorizedHospitalIds == null || authorizedHospitalIds.isEmpty()) {
            return new PageResponse<>(List.of(), page, size, 0L, 0, true);
        }
        UUID hospitalId = authorizedHospitalIds.size() == 1
                ? authorizedHospitalIds.get(0)
                : tenantContextService.getCurrentUserHospitalId();
        Page<AdminAuditLogEntity> logPage = auditLogService.searchLogs(hospitalId, search,
                PageRequest.of(page, size, Sort.by("timestamp").descending()));

        List<AuditLogResponse> content = logPage.getContent().stream()
                .map(log -> new AuditLogResponse(
                        log.getId(),
                        log.getAction(),
                        log.getEntityName(),
                        log.getEntityId(),
                        log.getPerformedBy(),
                        log.getDetails(),
                        log.getTimestamp()))
                .toList();
        return new PageResponse<>(content, logPage.getNumber(), logPage.getSize(), logPage.getTotalElements(),
                logPage.getTotalPages(), logPage.isLast());
    }

    /**
     * Fix 2: hospital is now required so the DB NOT NULL constraint is satisfied.
     * Every mutation that creates an audit entry must resolve and pass the admin's hospital.
     */
    private void logAuditAction(
            String action,
            String entityName,
            UUID entityId,
            UUID adminId,
            String details,
            HospitalEntity hospital) {

        AdminAuditLogEntity auditLog = AdminAuditLogEntity.builder()
                .action(action)
                .entityName(entityName)
                .entityId(entityId)
                .performedBy(adminId)
                .details(details)
                .hospital(hospital)
                .build();
        auditLogService.save(auditLog);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AdminEntity> findAdminEntityByAccountId(UUID accountId) {
        if (accountId == null) {
            return Optional.empty();
        }
        return adminRepo.findFirstByAccountIdOrderByCreatedAtAsc(accountId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<AdminEntity> findAdminsByHospitalId(UUID hospitalId) {
        if (hospitalId == null) {
            return List.of();
        }
        return adminRepo.findByHospitalId(hospitalId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> getActiveHospitalIdsForAdmin(UUID accountId) {
        if (accountId == null) {
            return List.of();
        }
        return adminRepo.findAllByAccountId(accountId).stream()
                .filter(admin -> admin.getStatus() == AdminEntity.AdminStatus.ACTIVE)
                .map(admin -> admin.getHospital().getId())
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean existsByAccountIdAndHospitalId(UUID accountId, UUID hospitalId) {
        if (accountId == null || hospitalId == null) {
            return false;
        }
        return adminRepo.existsByAccountIdAndHospitalId(accountId, hospitalId);
    }

    @Override
    @Transactional
    public HospitalResponse linkHospitalToAdmin(UUID hospitalId, UUID adminId) {
        if (hospitalId == null || adminId == null) {
            throw new IllegalArgumentException("Hospital ID and Admin ID are required");
        }

        HospitalEntity hospital = hospitalService.findHospitalById(hospitalId);
        UserEntity adminUser = userService.findUserById(adminId);

        AdminEntity assignment = adminRepo.findByAccountIdAndHospitalId(adminId, hospitalId)
                .map(existing -> {
                    existing.setStatus(AdminEntity.AdminStatus.ACTIVE);
                    return existing;
                })
                .orElseGet(() -> AdminEntity.builder()
                        .account(adminUser)
                        .hospital(hospital)
                        .status(AdminEntity.AdminStatus.ACTIVE)
                        .build());

        adminRepo.save(assignment);
        logAuditAction("LINK_ADMIN_HOSPITAL", "HospitalEntity", hospitalId, adminId,
                "Admin linked to hospital: " + hospital.getHospitalName(), hospital);

        return hospitalMapper.toResponse(hospital);
    }
}
