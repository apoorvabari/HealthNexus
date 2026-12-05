package org.proj.service.impl;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;

import org.proj.entity.UserEntity;
import org.proj.repository.AdminRepo;
import org.proj.repository.DoctorHospitalAffiliationRepo;
import org.proj.repository.DoctorRepo;
import org.proj.repository.PatientRepo;
import org.proj.repository.ReceptionistRepo;
import org.proj.security.SecurityUtils;
import org.proj.service.TenantContextService;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.proj.entity.AdminEntity;
import org.proj.entity.DoctorEntity;
import org.proj.entity.DoctorHospitalAffiliationEntity;
import org.proj.entity.PatientEntity;
import org.proj.entity.ReceptionistEntity;

@Service
@RequiredArgsConstructor
public class TenantContextServiceImpl implements TenantContextService {

    public static final String HOSPITAL_HEADER = "X-Hospital-Id";

    private final AdminRepo adminRepo;
    private final DoctorRepo doctorRepo;
    private final DoctorHospitalAffiliationRepo affiliationRepo;
    private final ReceptionistRepo receptionistRepo;
    private final PatientRepo patientRepo;
    private final HttpServletRequest request;

    @Override
    public UUID getCurrentUserHospitalId() {
        try {
            UserEntity currentUser = SecurityUtils.getCurrentUser();
            if (currentUser == null || currentUser.getId() == null || currentUser.getRole() == null || currentUser.getRole().getRoleName() == null) {
                return null;
            }

            String roleName = currentUser.getRole().getRoleName().trim().toUpperCase(Locale.ROOT);

            if ("ADMIN".equals(roleName)) {
                return resolveAdminActiveHospital(currentUser.getId());
            }

            String selectedHospital = request.getHeader(HOSPITAL_HEADER);
            if (selectedHospital == null || selectedHospital.isBlank()) {
                selectedHospital = request.getParameter("hospitalId");
            }

            UUID requestedHospitalId = null;
            if (selectedHospital != null && !selectedHospital.trim().isBlank()) {
                try {
                    requestedHospitalId = UUID.fromString(selectedHospital.trim());
                } catch (IllegalArgumentException ignored) {
                }
            }

            UUID defaultHospitalId = getHospitalIdForUser(currentUser);

            // Security Hardening: Reject unauthorized X-Hospital-Id / hospitalId overrides explicitly with 403 Forbidden
            // instead of silently falling back to defaultHospitalId.
            if (requestedHospitalId != null) {
                if ("PATIENT".equals(roleName)) {
                    boolean hasAccess = patientRepo.findByAccountId(currentUser.getId()).stream()
                            .map(p -> p != null ? p.getHospital() : null)
                            .filter(Objects::nonNull)
                            .map(h -> h != null ? h.getId() : null)
                            .anyMatch(requestedHospitalId::equals);
                    if (!hasAccess) {
                        throw new AccessDeniedException("You do not have access to the selected hospital.");
                    }
                    return requestedHospitalId;
                } else if ("DOCTOR".equals(roleName)) {
                    DoctorEntity doctor = doctorRepo.findByAccountId(currentUser.getId()).orElse(null);
                    boolean hasAccess = hasDoctorHospitalAccess(doctor, requestedHospitalId);
                    if (!hasAccess) {
                        throw new AccessDeniedException("You do not have access to the selected hospital.");
                    }
                    return requestedHospitalId;
                } else if ("RECEPTIONIST".equals(roleName)) {
                    ReceptionistEntity receptionist = receptionistRepo.findByAccountId(currentUser.getId()).orElse(null);
                    boolean hasAccess = receptionist != null && receptionist.getHospital() != null && requestedHospitalId.equals(receptionist.getHospital().getId());
                    if (!hasAccess) {
                        throw new AccessDeniedException("You do not have access to the selected hospital.");
                    }
                    return requestedHospitalId;
                }
            }

            return defaultHospitalId;
        } catch (AccessDeniedException e) {
            throw e;
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public UUID getHospitalIdForUser(UserEntity user) {
        if (user == null || user.getId() == null || user.getRole() == null || user.getRole().getRoleName() == null || user.getRole().getRoleName().isBlank()) {
            return null;
        }

        UUID accountId = user.getId();
        String roleName = user.getRole().getRoleName().trim().toUpperCase(Locale.ROOT);

        return switch (roleName) {
            case "ADMIN" -> {
                AdminEntity admin = adminRepo.findFirstByAccountIdOrderByCreatedAtAsc(accountId).orElse(null);
                yield (admin != null && admin.getHospital() != null) ? admin.getHospital().getId() : null;
            }
            case "DOCTOR" -> {
                DoctorEntity doctor = doctorRepo.findByAccountId(accountId).orElse(null);
                yield resolveDoctorDefaultHospitalId(doctor);
            }
            case "RECEPTIONIST" -> {
                ReceptionistEntity receptionist = receptionistRepo.findByAccountId(accountId).orElse(null);
                yield (receptionist != null && receptionist.getHospital() != null) ? receptionist.getHospital().getId() : null;
            }
            case "PATIENT" -> {
                PatientEntity patient = patientRepo.findByAccountId(accountId).orElse(null);
                yield (patient != null && patient.getHospital() != null) ? patient.getHospital().getId() : null;
            }
            default -> null;
        };
    }

    @Override
    public List<UUID> getCurrentUserHospitalIds() {
        try {
            UserEntity currentUser = SecurityUtils.getCurrentUser();
            if (currentUser == null || currentUser.getId() == null || currentUser.getRole() == null || currentUser.getRole().getRoleName() == null) {
                return List.of();
            }

            String roleName = currentUser.getRole().getRoleName().trim().toUpperCase(Locale.ROOT);

            if ("ADMIN".equals(roleName)) {
                return adminRepo.findAllByAccountId(currentUser.getId()).stream()
                        .filter(admin -> admin.getStatus() == AdminEntity.AdminStatus.ACTIVE)
                        .map(admin -> admin != null ? admin.getHospital() : null)
                        .filter(Objects::nonNull)
                        .map(h -> h != null ? h.getId() : null)
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList();
            }

            if ("DOCTOR".equals(roleName)) {
                DoctorEntity doctor = doctorRepo.findByAccountId(currentUser.getId()).orElse(null);
                return resolveDoctorHospitalIds(doctor);
            }

            if ("PATIENT".equals(roleName)) {
                UUID id = getCurrentUserHospitalId();
                return id != null ? List.of(id) : List.of();
            }

            UUID id = getHospitalIdForUser(currentUser);
            return id != null ? List.of(id) : List.of();
        } catch (Exception e) {
            return List.of();
        }
    }

    private boolean hasDoctorHospitalAccess(DoctorEntity doctor, UUID hospitalId) {
        if (doctor == null || hospitalId == null) {
            return false;
        }
        if (doctor.getHospital() != null && hospitalId.equals(doctor.getHospital().getId())) {
            return true;
        }
        if (doctor.getId() == null) {
            return false;
        }
        return affiliationRepo.existsByDoctorIdAndHospitalIdAndStatus(
                doctor.getId(),
                hospitalId,
                DoctorHospitalAffiliationEntity.AffiliationStatus.ACTIVE);
    }

    private UUID resolveDoctorDefaultHospitalId(DoctorEntity doctor) {
        if (doctor == null) {
            return null;
        }
        if (doctor.getId() != null) {
            DoctorHospitalAffiliationEntity activeDuty = affiliationRepo
                    .findByDoctorIdAndActiveDutyTrue(doctor.getId())
                    .orElse(null);
            if (activeDuty != null
                    && activeDuty.getStatus() == DoctorHospitalAffiliationEntity.AffiliationStatus.ACTIVE
                    && activeDuty.getHospital() != null
                    && activeDuty.getHospital().getId() != null) {
                return activeDuty.getHospital().getId();
            }
        }
        return doctor.getHospital() != null ? doctor.getHospital().getId() : null;
    }

    private List<UUID> resolveDoctorHospitalIds(DoctorEntity doctor) {
        if (doctor == null) {
            return List.of();
        }
        Set<UUID> hospitalIds = new LinkedHashSet<>();
        if (doctor.getId() != null) {
            List<DoctorHospitalAffiliationEntity> activeAffiliations = affiliationRepo.findByDoctorIdAndStatus(
                    doctor.getId(),
                    DoctorHospitalAffiliationEntity.AffiliationStatus.ACTIVE);
            if (activeAffiliations != null) {
                for (DoctorHospitalAffiliationEntity aff : activeAffiliations) {
                    if (aff != null && aff.getHospital() != null && aff.getHospital().getId() != null) {
                        hospitalIds.add(aff.getHospital().getId());
                    }
                }
            }
        }
        if (doctor.getHospital() != null && doctor.getHospital().getId() != null) {
            hospitalIds.add(doctor.getHospital().getId());
        }
        return List.copyOf(hospitalIds);
    }

    @Override
    public boolean hasCurrentUserHospitalAccess(UUID hospitalId) {
        return hospitalId != null && getCurrentUserHospitalIds().contains(hospitalId);
    }

    private UUID resolveAdminActiveHospital(UUID accountId) {
        if (accountId == null) {
            return null;
        }

        List<UUID> hospitalIds = adminRepo.findAllByAccountId(accountId).stream()
                .filter(admin -> admin.getStatus() == AdminEntity.AdminStatus.ACTIVE)
                .map(admin -> admin != null ? admin.getHospital() : null)
                .filter(Objects::nonNull)
                .map(h -> h != null ? h.getId() : null)
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        if (hospitalIds.isEmpty()) {
            return null;
        }

        String selectedHospital = request.getHeader(HOSPITAL_HEADER);
        if (selectedHospital == null || selectedHospital.isBlank()) {
            selectedHospital = request.getParameter("hospitalId");
        }

        if (selectedHospital == null || selectedHospital.trim().isBlank()) {
            if (hospitalIds.size() == 1) {
                return hospitalIds.get(0);
            }
            throw new AccessDeniedException("Multi-hospital admin must explicitly provide a valid X-Hospital-Id header");
        }

        try {
            UUID requestedHospitalId = UUID.fromString(selectedHospital.trim());
            if (hospitalIds.contains(requestedHospitalId)) {
                return requestedHospitalId;
            }
        } catch (IllegalArgumentException ignored) {
        }

        throw new AccessDeniedException("Multi-hospital admin must explicitly provide a valid X-Hospital-Id header");
    }
}
