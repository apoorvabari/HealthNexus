package org.proj.service.impl;

import lombok.RequiredArgsConstructor;
import org.proj.dto.DoctorRequest;
import org.proj.dto.DoctorResponse;
import org.proj.dto.PageResponse;
import org.proj.entity.DepartmentEntity;
import org.proj.entity.DoctorEntity;
import org.proj.entity.HospitalEntity;
import org.proj.entity.UserEntity;
import org.proj.mapper.DoctorMapper;
import org.proj.repository.DoctorRepo;
import org.proj.security.SecurityUtils;
import org.proj.repository.DepartmentRepo;
import org.proj.repository.HospitalRepo;
import org.proj.service.DoctorService;
import org.proj.service.HospitalService;
import org.proj.service.TenantContextService;
import org.proj.service.UserService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class DoctorServiceImpl implements DoctorService {

        private final DoctorRepo doctorRepo;
        private final UserService userService;
        private final HospitalRepo hospitalRepo;
        private final DepartmentRepo departmentRepo;
        private final HospitalService hospitalService;
        private final DoctorMapper doctorMapper;
        private final TenantContextService tenantContextService;
        private final org.proj.repository.DoctorHospitalAffiliationRepo affiliationRepo;
        @org.springframework.beans.factory.annotation.Autowired
        private org.proj.repository.UserRepo userRepo;

        @Override
        @Transactional
        public DoctorResponse createDoctor(DoctorRequest request) {

                try {
                        if (request == null) {
                                throw new IllegalArgumentException(
                                                "Doctor request is required");
                        }

                        UserEntity currentUser = requireCurrentUser();

                        String currentRole = getRole(currentUser);

                        if (!"ADMIN".equals(currentRole)
                                        && !"DOCTOR".equals(currentRole)) {

                                throw new AccessDeniedException(
                                                "You are not authorized to create a doctor profile");
                        }

                        if (request.getAccountId() == null) {
                                throw new IllegalArgumentException(
                                                "Account ID is required");
                        }

                        if (!"DOCTOR".equals(currentRole) && request.getHospitalId() == null) {
                                throw new IllegalArgumentException(
                                                "Hospital ID is required");
                        }

                        /*
                         * ==========================================================
                         * ACCOUNT OWNERSHIP
                         * ==========================================================
                         *
                         * A doctor creating their own first profile can only create
                         * a profile for their authenticated account.
                         */
                        if ("DOCTOR".equals(currentRole)
                                        && !currentUser.getId()
                                                        .equals(request.getAccountId())) {

                                throw new AccessDeniedException(
                                                "Doctors can create only their own doctor profile");
                        }

                        /*
                         * ==========================================================
                         * LOAD ACCOUNT
                         * ==========================================================
                         */
                        UserEntity account = userService.findUserById(
                                        request.getAccountId());

                        if (account == null
                                        || account.getRole() == null) {

                                throw new IllegalArgumentException(
                                                "Account or account role is invalid");
                        }

                        String accountRole = getRole(account);

                        if (!"DOCTOR".equals(accountRole)) {

                                throw new IllegalArgumentException(
                                                "Account is not assigned DOCTOR role");
                        }

                        /*
                         * ==========================================================
                         * EXISTING / PRELIMINARY PROFILE CHECK
                         * ==========================================================
                         */
                        DoctorEntity existingDoctor = doctorRepo.findByAccountId(request.getAccountId()).orElse(null);
                        if (existingDoctor != null && Boolean.TRUE.equals(existingDoctor.getProfileCompleted())) {
                                throw new IllegalArgumentException(
                                                "Doctor profile already exists for this account");
                        }

                        /*
                         * ==========================================================
                         * HOSPITAL & DEPARTMENT VALIDATION (NON-CIRCULAR FLOW)
                         * ==========================================================
                         *
                         * DOCTOR:
                         * - Can save professional details as a draft at any time when
                         *   hospitalId and departmentId are omitted (profileCompleted stays false).
                         * - Cannot self-assign a hospital or department not assigned by Admin.
                         * - Once Admin assigns hospital + department(s), selecting an assigned
                         *   department submits the profile for approval (profileCompleted = true).
                         *
                         * ADMIN:
                         * - Must use their currently selected authorized hospital.
                         */
                        HospitalEntity hospital = null;
                        DepartmentEntity department = null;
                        boolean isDraftSave = false;

                        if ("DOCTOR".equals(currentRole)) {
                                List<DepartmentEntity> activeAssigned = (existingDoctor != null
                                                && existingDoctor.getAssignedDepartments() != null)
                                                                ? existingDoctor.getAssignedDepartments().stream()
                                                                                .filter(d -> d != null
                                                                                                && d.getStatus() == DepartmentEntity.DepartmentStatus.ACTIVE
                                                                                                && d.getHospital() != null
                                                                                                && existingDoctor.getHospital() != null
                                                                                                && d.getHospital().getId().equals(existingDoctor.getHospital().getId()))
                                                                                .toList()
                                                                : List.of();

                                boolean hasAdminAssignment = existingDoctor != null
                                                && existingDoctor.getHospital() != null
                                                && !activeAssigned.isEmpty();

                                if (!hasAdminAssignment) {
                                        // Draft save allowed when hospital/department are not provided
                                        if (request.getHospitalId() != null || request.getDepartmentId() != null) {
                                                throw new IllegalArgumentException(
                                                                "Your department has not yet been assigned by the hospital administrator. Please contact the Admin.");
                                        }
                                        isDraftSave = true;
                                } else {
                                        if (request.getHospitalId() != null
                                                        && !existingDoctor.getHospital().getId().equals(request.getHospitalId())) {
                                                throw new AccessDeniedException(
                                                                "You can only complete your profile for the hospital assigned by Admin");
                                        }

                                        hospital = existingDoctor.getHospital();
                                        if (hospital.getStatus() != HospitalEntity.HospitalStatus.ACTIVE) {
                                                throw new AccessDeniedException(
                                                                "Assigned hospital is not currently active");
                                        }

                                        if (request.getDepartmentId() == null) {
                                                // Allow saving draft updates even after hospital assignment until primary dept is submitted
                                                isDraftSave = true;
                                                department = existingDoctor.getDepartment();
                                        } else {
                                                final HospitalEntity resolvedHospital = hospital;
                                                department = existingDoctor.getAssignedDepartments().stream()
                                                                .filter(d -> d != null
                                                                                && d.getStatus() == DepartmentEntity.DepartmentStatus.ACTIVE
                                                                                && d.getHospital() != null
                                                                                && d.getHospital().getId().equals(resolvedHospital.getId())
                                                                                && d.getId().equals(request.getDepartmentId()))
                                                                .findFirst()
                                                                .orElseThrow(() -> new AccessDeniedException(
                                                                                "Selected department is not assigned to you by the hospital administrator"));
                                        }
                                }
                        } else {
                                if (!tenantContextService.hasCurrentUserHospitalAccess(request.getHospitalId())) {
                                        throw new AccessDeniedException(
                                                        "You cannot create a doctor for another hospital");
                                }

                                hospital = hospitalService.findHospitalById(
                                                request.getHospitalId());

                                if (existingDoctor != null && existingDoctor.getHospital() != null
                                                && !tenantContextService.hasCurrentUserHospitalAccess(
                                                                existingDoctor.getHospital().getId())) {
                                        throw new AccessDeniedException(
                                                        "You cannot modify a doctor belonging to another hospital");
                                }

                                if (request.getDepartmentId() != null) {
                                        department = departmentRepo
                                                        .findByIdAndHospitalId(
                                                                        request.getDepartmentId(),
                                                                        request.getHospitalId())
                                                        .orElseThrow(() -> new AccessDeniedException(
                                                                        "Selected department does not belong to the selected hospital"));
                                        if (department.getStatus() != DepartmentEntity.DepartmentStatus.ACTIVE) {
                                                throw new IllegalArgumentException(
                                                                "Inactive or deleted department cannot be assigned");
                                        }
                                }
                        }

                        /*
                         * ==========================================================
                         * DOCTOR DETAILS VALIDATION
                         * ==========================================================
                         */
                        if (request.getLicenseNumber() == null
                                        || request.getLicenseNumber().isBlank()) {

                                throw new IllegalArgumentException(
                                                "License number is required");
                        }

                        String normalizedLicense = request.getLicenseNumber().trim();
                        String normalizedSpecialization = request.getSpecialization() != null
                                        ? request.getSpecialization().trim()
                                        : null;
                        String normalizedQualification = request.getQualification() != null
                                        ? request.getQualification().trim()
                                        : null;

                        boolean licenseExists = existingDoctor != null
                                        ? doctorRepo.existsByLicenseNumberAndIdNot(
                                                        normalizedLicense,
                                                        existingDoctor.getId())
                                        : doctorRepo.existsByLicenseNumber(normalizedLicense);
                        if (licenseExists) {

                                throw new IllegalArgumentException(
                                                "Doctor with this license number already exists");
                        }

                        /*
                         * ==========================================================
                         * CREATE OR COMPLETE DOCTOR PROFILE
                         * ==========================================================
                         */
                        boolean shouldMarkCompleted = !isDraftSave && hospital != null && department != null;

                        DoctorEntity doctor;
                        if (existingDoctor != null) {
                                doctor = existingDoctor;
                                if (hospital != null) {
                                        doctor.setHospital(hospital);
                                }
                                if (department != null) {
                                        doctor.setDepartment(department);
                                        if (doctor.getAssignedDepartments() == null) {
                                                doctor.setAssignedDepartments(new java.util.LinkedHashSet<>());
                                        }
                                        final DepartmentEntity resolvedDepartment = department;
                                        if (doctor.getAssignedDepartments().stream()
                                                        .noneMatch(d -> d != null && d.getId().equals(resolvedDepartment.getId()))) {
                                                doctor.getAssignedDepartments().add(resolvedDepartment);
                                        }
                                }
                                doctor.setSpecialization(normalizedSpecialization);
                                doctor.setQualification(normalizedQualification);
                                doctor.setExperience(request.getExperience());
                                doctor.setConsultationFee(request.getConsultationFee());
                                doctor.setLicenseNumber(normalizedLicense);
                                doctor.setProfileCompleted(shouldMarkCompleted);
                                doctor.setVerificationStatus(DoctorEntity.VerificationStatus.PENDING);
                                doctor.setLicenseVerified(false);
                                doctor.setDegreeVerified(false);
                                doctor.setSpecializationVerified(false);
                                if ("DOCTOR".equals(currentRole)) {
                                        doctor.setStatus(DoctorEntity.DoctorStatus.INACTIVE);
                                } else if (request.getStatus() != null) {
                                        doctor.setStatus(request.getStatus());
                                }
                        } else {
                                doctor = doctorMapper.toEntity(
                                                request,
                                                account,
                                                hospital,
                                                department);
                                doctor.setSpecialization(normalizedSpecialization);
                                doctor.setQualification(normalizedQualification);
                                doctor.setLicenseNumber(normalizedLicense);
                                doctor.setProfileCompleted(shouldMarkCompleted);
                                doctor.setVerificationStatus(DoctorEntity.VerificationStatus.PENDING);
                                if ("DOCTOR".equals(currentRole)) {
                                        doctor.setStatus(DoctorEntity.DoctorStatus.INACTIVE);
                                }
                                if (department != null) {
                                        java.util.Set<DepartmentEntity> assigned = new java.util.LinkedHashSet<>();
                                        assigned.add(department);
                                        doctor.setAssignedDepartments(assigned);
                                }
                        }

                        DoctorEntity savedDoctor = doctorRepo.save(doctor);

                        DoctorResponse response = doctorMapper.toResponse(savedDoctor);

                        if (shouldMarkCompleted) {
                                response.setMessage(
                                                "Doctor profile submitted for admin approval");
                        } else if (hospital == null) {
                                response.setMessage(
                                                "Professional details saved as draft. Once the hospital administrator assigns your hospital and department, refresh and submit for approval.");
                        } else {
                                response.setMessage(
                                                "Professional details saved as draft. Select your primary department to submit for approval.");
                        }

                        return response;

                } catch (AccessDeniedException
                                | IllegalArgumentException e) {

                        throw e;

                } catch (Exception e) {

                        throw new RuntimeException(
                                        "Unable to create doctor profile.",
                                        e);
                }
        
        }

        @Override
        @Transactional(readOnly = true)
        public PageResponse<DoctorResponse> searchDoctorsForPatient(
                        String search,
                        String specialization,
                        UUID hospitalId,
                        UUID departmentId,
                        BigDecimal maxFee,
                        Integer minExperience,
                        int page,
                        int size) {

                try {

                        if (page < 0) {
                                throw new IllegalArgumentException(
                                                "Page cannot be negative");
                        }

                        if (size < 1 || size > 50) {
                                throw new IllegalArgumentException(
                                                "Page size must be between 1 and 50");
                        }

                        if (maxFee != null
                                        && maxFee.compareTo(BigDecimal.ZERO) < 0) {

                                throw new IllegalArgumentException(
                                                "Maximum fee cannot be negative");
                        }

                        if (minExperience != null
                                        && minExperience < 0) {

                                throw new IllegalArgumentException(
                                                "Minimum experience cannot be negative");
                        }

                        UUID targetHospitalId = hospitalId;

                        Page<DoctorEntity> doctorPage = doctorRepo.searchDoctorsForPatient(
                                        search,
                                        specialization,
                                        targetHospitalId,
                                        departmentId,
                                        maxFee,
                                        minExperience,
                                        PageRequest.of(page, size));

                        List<DoctorResponse> content = doctorPage.getContent()
                                        .stream()
                                        .map(doctorMapper::toResponse)
                                        .toList();

                        return new PageResponse<>(
                                        content,
                                        doctorPage.getNumber(),
                                        doctorPage.getSize(),
                                        doctorPage.getTotalElements(),
                                        doctorPage.getTotalPages(),
                                        doctorPage.isLast());

                } catch (AccessDeniedException e) {

                        throw e;

                } catch (IllegalArgumentException e) {

                        throw e;

                } catch (Exception e) {

                        throw new RuntimeException(
                                        "Unable to search doctors.",
                                        e);
                }
        }

        @Override
        @Transactional(readOnly = true)
        public PageResponse<DoctorResponse> getNearbyDoctors(
                        double latitude,
                        double longitude,
                        double radiusKm,
                        String specialization,
                        BigDecimal maxFee,
                        Integer minExperience,
                        int page,
                        int size) {
                try {
                        if (page < 0) {
                                throw new IllegalArgumentException("Page cannot be negative");
                        }
                        if (size < 1 || size > 50) {
                                throw new IllegalArgumentException("Page size must be between 1 and 50");
                        }
                        if (radiusKm <= 0) {
                                throw new IllegalArgumentException("Radius must be greater than zero");
                        }

                        // 1. Fetch all approved active doctors across all public hospitals (no
                        // single-tenant restriction)
                        List<DoctorEntity> allApprovedDoctors = doctorRepo.searchDoctorsForPatient(
                                        null,
                                        specialization,
                                        null,
                                        null,
                                        maxFee,
                                        minExperience,
                                        PageRequest.of(0, 1000)).getContent();

                        // 2. Compute individual per-doctor distance based on their respective hospital
                        // coordinates
                        record DoctorDistancePair(DoctorEntity doctor, double distanceKm) {
                        }

                        List<DoctorDistancePair> nearbyPairs = allApprovedDoctors.stream()
                                        .filter(doc -> doc.getHospital() != null
                                                        && doc.getHospital().getLatitude() != null
                                                        && doc.getHospital().getLongitude() != null)
                                        .map(doc -> {
                                                double dist = calculateHaversineDistanceKm(
                                                                latitude, longitude,
                                                                doc.getHospital().getLatitude(),
                                                                doc.getHospital().getLongitude());
                                                return new DoctorDistancePair(doc, dist);
                                        })
                                        .filter(pair -> pair.distanceKm() <= radiusKm)
                                        .sorted(Comparator.comparingDouble(pair -> pair.distanceKm()))
                                        .toList();

                        // 3. Paginate the filtered nearby doctor pairs
                        int total = nearbyPairs.size();
                        int fromIndex = Math.min(page * size, total);
                        int toIndex = Math.min(fromIndex + size, total);
                        List<DoctorDistancePair> pageSublist = nearbyPairs.subList(fromIndex, toIndex);

                        List<DoctorResponse> content = pageSublist.stream()
                                        .map(pair -> {
                                                DoctorResponse resp = doctorMapper.toResponse(pair.doctor());
                                                resp.setDistanceKm(Math.round(pair.distanceKm() * 100.0) / 100.0);
                                                return resp;
                                        })
                                        .toList();

                        int totalPages = (int) Math.ceil((double) total / size);
                        boolean isLast = (page + 1) >= totalPages || totalPages == 0;

                        return new PageResponse<>(
                                        content,
                                        page,
                                        size,
                                        total,
                                        totalPages,
                                        isLast);
                } catch (IllegalArgumentException e) {
                        throw e;
                } catch (Exception e) {
                        throw new RuntimeException("Unable to search nearby doctors.", e);
                }
        }

        private double calculateHaversineDistanceKm(double lat1, double lon1, double lat2, double lon2) {
                final int EARTH_RADIUS_KM = 6371;
                double dLat = Math.toRadians(lat2 - lat1);
                double dLon = Math.toRadians(lon2 - lon1);
                double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                                                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
                double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
                return EARTH_RADIUS_KM * c;
        }

        @Override
        @Transactional(readOnly = true)
        public DoctorResponse getDoctorById(UUID id) {

                try {

                        if (id == null) {
                                throw new IllegalArgumentException(
                                                "Doctor Id is required");
                        }

                        UserEntity currentUser = requireCurrentUser();
                        String roleName = currentUser.getRole() != null ? currentUser.getRole().getRoleName() : "";

                        DoctorEntity doctor;
                        if ("PATIENT".equalsIgnoreCase(roleName)) {
                                // Patients may only see publicly listable doctors (same rule as patient search)
                                doctor = doctorRepo.findById(id)
                                                .filter(d -> d.getVerificationStatus() == DoctorEntity.VerificationStatus.APPROVED
                                                                && d.getStatus() == DoctorEntity.DoctorStatus.ACTIVE
                                                                && Boolean.TRUE.equals(d.getProfileCompleted())
                                                                && d.getAccount() != null
                                                                && Boolean.TRUE.equals(d.getAccount().getIsActive())
                                                                && !Boolean.TRUE.equals(d.getAccount().getIsDeleted()))
                                                .orElseThrow(() -> new IllegalArgumentException(
                                                                "Doctor not found with id: " + id));
                        } else if ("ADMIN".equalsIgnoreCase(roleName)) {
                                doctor = doctorRepo.findById(id)
                                                .orElseThrow(() -> new IllegalArgumentException(
                                                                "Doctor not found with id: " + id));
                                if (doctor.getHospital() != null && !tenantContextService.hasCurrentUserHospitalAccess(doctor.getHospital().getId())) {
                                        throw new AccessDeniedException(
                                                        "You are not authorized to view a doctor from another hospital");
                                }
                        } else if ("DOCTOR".equalsIgnoreCase(roleName)) {
                                doctor = doctorRepo.findById(id)
                                                .orElseThrow(() -> new IllegalArgumentException(
                                                                "Doctor not found with id: " + id));
                                boolean isOwn = doctor.getAccount() != null
                                                && currentUser.getId().equals(doctor.getAccount().getId());
                                if (!isOwn) {
                                        UUID currentHospitalId = requireCurrentHospital();
                                        if (doctor.getHospital() == null
                                                        || !currentHospitalId.equals(doctor.getHospital().getId())) {
                                                throw new AccessDeniedException(
                                                                "You are not authorized to view a doctor from another hospital");
                                        }
                                }
                        } else {
                                UUID currentHospitalId = requireCurrentHospital();
                                doctor = doctorRepo.findByIdAndHospitalId(
                                                id,
                                                currentHospitalId)
                                                .orElseThrow(() -> new AccessDeniedException(
                                                                "You are not authorized to view a doctor from another hospital"));
                        }

                        return doctorMapper.toResponse(doctor);

                } catch (AccessDeniedException
                                | IllegalArgumentException e) {

                        throw e;

                } catch (Exception e) {

                        throw new RuntimeException(
                                        "Unable to fetch doctor profile.",
                                        e);
                }
        }

        @Override
        @Transactional(readOnly = true)
        public PageResponse<DoctorResponse> getAllDoctors(
                        String search,
                        int page,
                        int size,
                        boolean isAdmin) {

                try {

                        if (page < 0) {
                                throw new IllegalArgumentException(
                                                "Page number cannot be negative");
                        }

                        if (size < 1 || size > 50) {
                                throw new IllegalArgumentException(
                                                "Page size must be between 1 and 50");
                        }

                        UserEntity currentUser = requireCurrentUser();
                        String roleName = currentUser.getRole() != null ? currentUser.getRole().getRoleName() : "";

                        Page<DoctorEntity> doctorPage;

                        if ("ADMIN".equalsIgnoreCase(roleName)) {
                                List<UUID> authorizedHospitalIds = tenantContextService.getCurrentUserHospitalIds();
                                if (authorizedHospitalIds == null || authorizedHospitalIds.isEmpty()) {
                                        doctorPage = doctorRepo.searchDoctors(
                                                        search,
                                                        PageRequest.of(page, size));
                                } else {
                                        UUID activeHospitalId = null;
                                        if (authorizedHospitalIds.size() == 1) {
                                                activeHospitalId = authorizedHospitalIds.get(0);
                                        } else {
                                                try {
                                                        activeHospitalId = tenantContextService.getCurrentUserHospitalId();
                                                } catch (AccessDeniedException ignored) {
                                                        // Multi-hospital System Admin without explicit X-Hospital-Id views all authorized hospitals
                                                }
                                        }

                                        if (activeHospitalId != null) {
                                                doctorPage = doctorRepo.searchDoctorsByHospital(
                                                                search,
                                                                activeHospitalId,
                                                                PageRequest.of(page, size));
                                        } else {
                                                doctorPage = doctorRepo.searchDoctorsByHospitals(
                                                                search,
                                                                authorizedHospitalIds,
                                                                PageRequest.of(page, size));
                                        }
                                }
                        } else {
                                UUID hospitalId = tenantContextService.getCurrentUserHospitalId();

                                if (hospitalId == null) {
                                        throw new AccessDeniedException(
                                                        "Tenant hospital context is required to list doctors");
                                }

                                if (isAdmin) {

                                        doctorPage = doctorRepo.searchAssignedDoctorsByHospital(
                                                        search,
                                                        hospitalId,
                                                        PageRequest.of(page, size));

                                } else {

                                        doctorPage = doctorRepo.searchApprovedAndActiveDoctorsByHospital(
                                                        search,
                                                        hospitalId,
                                                        PageRequest.of(page, size));
                                }
                        }

                        List<DoctorResponse> content = new java.util.ArrayList<>(doctorPage.getContent()
                                        .stream()
                                        .map(doctorMapper::toResponse)
                                        .toList());

                        long totalElements = doctorPage.getTotalElements();
                        if ("ADMIN".equalsIgnoreCase(roleName) && page == 0 && userRepo != null) {
                                List<UserEntity> unprofiledDoctors = userRepo.findDoctorUsersWithoutDoctorEntity(search);
                                for (UserEntity u : unprofiledDoctors) {
                                        String first = u.getFirstName() != null ? u.getFirstName() : "";
                                        String last = u.getLastName() != null ? u.getLastName() : "";
                                        String fullName = (first + " " + last).trim();
                                        content.add(DoctorResponse.builder()
                                                        .id(u.getId())
                                                        .accountId(u.getId())
                                                        .accountName(fullName.isEmpty() ? u.getEmail() : fullName)
                                                        .accountEmail(u.getEmail())
                                                        .accountBlocked(Boolean.FALSE.equals(u.getIsActive()))
                                                        .status(DoctorEntity.DoctorStatus.INACTIVE)
                                                        .profileCompleted(false)
                                                        .onboardingStatus("PROFILE_INCOMPLETE")
                                                        .verificationStatus(DoctorEntity.VerificationStatus.PENDING)
                                                        .assignedDepartments(List.of())
                                                        .licenseVerified(false)
                                                        .degreeVerified(false)
                                                        .specializationVerified(false)
                                                        .message("Success")
                                                        .build());
                                }
                                totalElements += unprofiledDoctors.size();
                        }

                        return new PageResponse<>(
                                        content,
                                        doctorPage.getNumber(),
                                        doctorPage.getSize(),
                                        totalElements,
                                        doctorPage.getTotalPages(),
                                        doctorPage.isLast());

                } catch (AccessDeniedException
                                | IllegalArgumentException e) {

                        throw e;

                } catch (Exception e) {

                        throw new RuntimeException(
                                        "Unable to fetch doctor list.",
                                        e);
                }
        }

        @Override
        @Transactional
        public DoctorResponse updateDoctor(
                        UUID id,
                        DoctorRequest request) {

                try {

                        if (id == null) {
                                throw new IllegalArgumentException(
                                                "Doctor Id is required");
                        }

                        if (request == null) {
                                throw new IllegalArgumentException(
                                                "Doctor request is required");
                        }

                        UserEntity currentUser = requireCurrentUser();

                        String role = getRole(currentUser);

                        if (!"ADMIN".equals(role)
                                        && !"DOCTOR".equals(role)) {

                                throw new AccessDeniedException(
                                                "You are not authorized to update a doctor profile");
                        }

                        DoctorEntity doctor;
                        UUID effectiveHospitalId;
                        if ("ADMIN".equals(role)) {
                                doctor = doctorRepo.findById(id)
                                                .orElseThrow(() -> new IllegalArgumentException(
                                                                "Doctor profile not found"));
                                if (doctor.getHospital() == null
                                                || !tenantContextService.hasCurrentUserHospitalAccess(doctor.getHospital().getId())) {
                                        throw new AccessDeniedException(
                                                        "You are not authorized to update a doctor from another hospital");
                                }
                                effectiveHospitalId = doctor.getHospital().getId();
                        } else {
                                doctor = doctorRepo.findById(id)
                                                .orElseThrow(() -> new IllegalArgumentException(
                                                                "Doctor profile not found"));

                                if (doctor.getAccount() == null
                                                || !doctor.getAccount().getId().equals(currentUser.getId())) {
                                        throw new AccessDeniedException(
                                                        "You are not authorized to update another doctor's profile");
                                }
                                if (doctor.getHospital() == null || doctor.getHospital().getId() == null) {
                                        throw new IllegalArgumentException(
                                                        "Your department has not yet been assigned by the hospital administrator. Please contact the Admin.");
                                }
                                effectiveHospitalId = doctor.getHospital().getId();
                        }

                        if (request.getHospitalId() != null
                                        && !effectiveHospitalId.equals(request.getHospitalId())) {

                                throw new AccessDeniedException(
                                                "Doctor hospital cannot be changed");
                        }

                        UserEntity account = doctor.getAccount();

                        if (account == null) {
                                throw new IllegalArgumentException(
                                                "Doctor account is not configured");
                        }

                        if (request.getAccountId() != null
                                        && !request.getAccountId()
                                                        .equals(account.getId())) {

                                if ("DOCTOR".equals(role)) {

                                        throw new AccessDeniedException(
                                                        "Doctors cannot change doctor account ownership");
                                }

                                UserEntity replacementAccount = userService.findUserById(
                                                request.getAccountId());

                                if (replacementAccount == null
                                                || replacementAccount.getRole() == null
                                                || !"DOCTOR".equalsIgnoreCase(
                                                                replacementAccount
                                                                                .getRole()
                                                                                .getRoleName())) {

                                        throw new IllegalArgumentException(
                                                        "Account is not assigned DOCTOR role.");
                                }

                                if (doctorRepo.existsByAccountIdAndIdNot(
                                                request.getAccountId(),
                                                id)) {

                                        throw new IllegalArgumentException(
                                                        "Doctor profile already exists for this account");
                                }

                                account = replacementAccount;
                        }

                        HospitalEntity hospital = doctor.getHospital();

                        if (hospital == null
                                        || !effectiveHospitalId.equals(
                                                        hospital.getId())) {

                                throw new AccessDeniedException(
                                                "Doctor does not belong to the current hospital");
                        }

                        DepartmentEntity department = doctor.getDepartment();

                        if (request.getDepartmentId() != null
                                        && (department == null
                                                        || !request.getDepartmentId()
                                                                        .equals(department.getId()))) {

                                if ("DOCTOR".equals(role)) {
                                        List<DepartmentEntity> activeAssigned = doctor.getAssignedDepartments() != null
                                                        ? doctor.getAssignedDepartments().stream()
                                                                        .filter(d -> d != null
                                                                                        && d.getStatus() == DepartmentEntity.DepartmentStatus.ACTIVE
                                                                                        && d.getHospital() != null
                                                                                        && d.getHospital().getId().equals(effectiveHospitalId))
                                                                        .toList()
                                                        : List.of();
                                        if (activeAssigned.isEmpty()) {
                                                throw new AccessDeniedException(
                                                                "Selected department is not assigned to you by the hospital administrator");
                                        }
                                        department = activeAssigned.stream()
                                                        .filter(d -> d.getId().equals(request.getDepartmentId()))
                                                        .findFirst()
                                                        .orElseThrow(() -> new AccessDeniedException(
                                                                        "Selected department is not assigned to you by the hospital administrator"));
                                } else {
                                        department = departmentRepo.findByIdAndHospitalId(
                                                        request.getDepartmentId(),
                                                        effectiveHospitalId)
                                                        .orElseThrow(() -> new AccessDeniedException(
                                                                        "Department does not belong to the current hospital"));
                                        if (department.getStatus() != DepartmentEntity.DepartmentStatus.ACTIVE) {
                                                throw new IllegalArgumentException(
                                                                "Inactive or deleted department cannot be assigned");
                                        }
                                        if (doctor.getAssignedDepartments() == null) {
                                                doctor.setAssignedDepartments(new java.util.LinkedHashSet<>());
                                        }
                                        final DepartmentEntity resolvedDept = department;
                                        if (doctor.getAssignedDepartments().stream()
                                                        .noneMatch(d -> d != null && d.getId().equals(resolvedDept.getId()))) {
                                                doctor.getAssignedDepartments().add(resolvedDept);
                                        }
                                }
                        }

                        if (request.getLicenseNumber() != null
                                        && !request.getLicenseNumber()
                                                        .equals(doctor.getLicenseNumber())
                                        && doctorRepo.existsByLicenseNumberAndIdNot(
                                                        request.getLicenseNumber(),
                                                        id)) {

                                throw new IllegalArgumentException(
                                                "Doctor with this license number already exists");
                        }

                        DoctorEntity.DoctorStatus previousStatus = doctor.getStatus();
                        doctorMapper.updateEntity(
                                        doctor,
                                        request,
                                        account,
                                        hospital,
                                        department);
                        if ("DOCTOR".equals(role)) {
                                doctor.setStatus(previousStatus);
                        }
                        if (!Boolean.TRUE.equals(doctor.getProfileCompleted())
                                        && doctor.getSpecialization() != null && !doctor.getSpecialization().isBlank()
                                        && doctor.getQualification() != null && !doctor.getQualification().isBlank()
                                        && doctor.getLicenseNumber() != null && !doctor.getLicenseNumber().isBlank()
                                        && doctor.getDepartment() != null) {
                                doctor.setProfileCompleted(true);
                        }

                        DoctorEntity updatedDoctor = doctorRepo.save(doctor);

                        DoctorResponse response = doctorMapper.toResponse(updatedDoctor);

                        response.setMessage(
                                        "Doctor profile updated successfully");

                        return response;

                } catch (AccessDeniedException
                                | IllegalArgumentException e) {

                        throw e;

                } catch (Exception e) {

                        throw new RuntimeException(
                                        "Unable to update doctor profile.",
                                        e);
                }
        }

        @Override
        @Transactional
        public void deleteDoctor(UUID id) {

                try {

                        if (id == null) {
                                throw new IllegalArgumentException(
                                                "Doctor Id is required");
                        }

                        UUID currentHospitalId = requireCurrentHospital();

                        DoctorEntity doctor = doctorRepo.findByIdAndHospitalId(
                                        id,
                                        currentHospitalId)
                                        .orElseThrow(() -> new AccessDeniedException(
                                                        "You are not authorized to delete a doctor from another hospital"));

                        doctor.setStatus(
                                        DoctorEntity.DoctorStatus.INACTIVE);

                        doctorRepo.save(doctor);

                } catch (AccessDeniedException
                                | IllegalArgumentException e) {

                        throw e;

                } catch (Exception e) {

                        throw new RuntimeException(
                                        "Unable to delete doctor profile.",
                                        e);
                }
        }

        @Override
        @Transactional(readOnly = true)
        public DoctorEntity findDoctorById(UUID doctorId) {

                if (doctorId == null) {
                        throw new IllegalArgumentException(
                                        "Doctor Id is required");
                }

                return doctorRepo.findById(doctorId)
                                .orElseThrow(() -> new IllegalArgumentException(
                                                "Doctor not found"));
        }

        @Override
        @Transactional(readOnly = true)
        public java.util.Optional<DoctorEntity> findDoctorByIdOrAccountId(UUID id) {
                if (id == null) {
                        return java.util.Optional.empty();
                }
                return doctorRepo.findById(id).or(() -> doctorRepo.findByAccountId(id));
        }

        @Override
        @Transactional(readOnly = true)
        public DoctorEntity findDoctorByIdAndHospitalId(UUID doctorId, UUID hospitalId) {

                if (doctorId == null) {
                        throw new IllegalArgumentException(
                                        "Doctor Id is required");
                }

                if (hospitalId == null) {
                        throw new IllegalArgumentException(
                                        "Hospital Id is required");
                }

                return doctorRepo.findByIdAndHospitalId(doctorId, hospitalId)
                                .orElseThrow(() -> new IllegalArgumentException(
                                                "Doctor not found for this hospital"));
        }

        @Override
        @Transactional
        public Optional<DoctorEntity> findLockedByIdAndHospitalId(UUID doctorId, UUID hospitalId) {
                if (doctorId == null || hospitalId == null) {
                        return Optional.empty();
                }
                return doctorRepo.findLockedByIdAndHospitalId(doctorId, hospitalId);
        }

        @Override
        @Transactional(readOnly = true)
        public DoctorResponse getDoctorByAccountId(
                        UUID accountId) {

                if (accountId == null) {
                        throw new IllegalArgumentException(
                                        "Account Id is required");
                }

                UserEntity currentUser = requireCurrentUser();
                String currentRole = getRole(currentUser);

                if ("DOCTOR".equals(currentRole)) {
                        if (!currentUser.getId().equals(accountId)) {
                                throw new AccessDeniedException(
                                                "Doctors can access only their own profile");
                        }

                        DoctorEntity ownDoctor = doctorRepo.findByAccountId(accountId)
                                        .orElseThrow(() -> new IllegalArgumentException(
                                                        "Doctor profile not found for this account"));

                        return doctorMapper.toResponse(ownDoctor);
                }

                if ("ADMIN".equals(currentRole)) {
                        DoctorEntity doctor = doctorRepo.findByAccountId(accountId)
                                        .orElseThrow(() -> new IllegalArgumentException(
                                                        "Doctor profile not found for this account"));

                        if (doctor.getHospital() != null
                                        && !tenantContextService.hasCurrentUserHospitalAccess(
                                                        doctor.getHospital().getId())) {
                                throw new AccessDeniedException(
                                                "You are not authorized to view a doctor from another hospital");
                        }

                        return doctorMapper.toResponse(doctor);
                }

                UUID currentHospitalId = requireCurrentHospital();

                DoctorEntity doctor = doctorRepo.findByAccountId(accountId)
                                .orElseThrow(() -> new IllegalArgumentException(
                                                "Doctor profile not found for this account"));

                if (doctor.getHospital() == null
                                || !currentHospitalId.equals(
                                                doctor.getHospital().getId())) {

                        throw new AccessDeniedException(
                                        "You are not authorized to view a doctor from another hospital");
                }

                return doctorMapper.toResponse(doctor);
        }

        @Override
        @Transactional(readOnly = true)
        public java.util.Optional<DoctorEntity> findDoctorEntityByAccountId(UUID accountId) {

                return doctorRepo.findByAccountId(accountId);
        }

        @Override
        @Transactional(readOnly = true)
        public java.util.Optional<DoctorEntity> findDoctorByAccountUsername(String username) {

                return doctorRepo.findByAccountEmail(username);
        }

        @Override
        public void save(DoctorEntity doctor) {
                doctorRepo.save(doctor);
        }

        @Override
        public long count() {
                return doctorRepo.count();
        }

        @Override
        public long countByVerificationStatus(
                        DoctorEntity.VerificationStatus verificationStatus) {

                return doctorRepo.countByVerificationStatus(
                                verificationStatus);
        }

        @Override
        @Transactional(readOnly = true)
        public Page<DoctorEntity> getDoctorsByDepartment(
                        UUID departmentId,
                        int page,
                        int size) {

                return doctorRepo.findByDepartmentMembership(
                                departmentId,
                                PageRequest.of(page, size));
        }

        @Override
        @Transactional(readOnly = true)
        public long countDoctorsByDepartment(
                        UUID departmentId) {

                return doctorRepo.countDepartmentMembership(
                                departmentId);
        }

        @Override
        @Transactional(readOnly = true)
        public long countDoctorsByDepartmentAndStatus(
                        UUID departmentId,
                        DoctorEntity.DoctorStatus status) {

                return doctorRepo.countDepartmentMembershipAndStatus(
                                departmentId,
                                status);
        }

        @Override
        @Transactional(readOnly = true)
        public long countByHospitalId(UUID hospitalId) {
                return doctorRepo.countByHospitalId(hospitalId);
        }

        @Override
        @Transactional(readOnly = true)
        public long countByHospitalIdAndVerificationStatus(UUID hospitalId, DoctorEntity.VerificationStatus verificationStatus) {
                return doctorRepo.countByHospitalIdAndVerificationStatus(hospitalId, verificationStatus);
        }

        private UserEntity requireCurrentUser() {

                UserEntity currentUser = SecurityUtils.getCurrentUser();

                if (currentUser == null
                                || currentUser.getId() == null) {

                        throw new AccessDeniedException(
                                        "Authenticated user not found");
                }

                return currentUser;
        }

        private boolean isPatientCaller() {
                try {
                        return "PATIENT".equalsIgnoreCase(getRole(requireCurrentUser()));
                } catch (RuntimeException e) {
                        return false;
                }
        }

        private String getRole(UserEntity user) {
                if (user == null
                                || user.getRole() == null
                                || user.getRole().getRoleName() == null) {

                        throw new AccessDeniedException(
                                        "Authenticated user role is missing");
                }

                String roleName = user.getRole()
                                .getRoleName()
                                .trim()
                                .toUpperCase();

                if (roleName.startsWith("ROLE_")) {
                        roleName = roleName.substring(5);
                }

                return roleName;
        }

        private UUID requireCurrentHospital() {

                UUID hospitalId = tenantContextService
                                .getCurrentUserHospitalId();

                if (hospitalId == null) {

                        throw new AccessDeniedException(
                                        "Hospital context is required");
                }

                return hospitalId;
        }

        @Override
        @Transactional(readOnly = true)
        public java.util.List<DoctorResponse> getDoctorsByDepartment(UUID departmentId) {
                if (departmentId == null) {
                        throw new IllegalArgumentException("Department ID is required");
                }
                boolean patientView = isPatientCaller();
                return doctorRepo.findAllByDepartmentMembership(departmentId)
                                .stream()
                                .filter(d -> d.getAccount() == null || (Boolean.TRUE.equals(d.getAccount().getIsActive()) && !Boolean.TRUE.equals(d.getAccount().getIsDeleted())))
                                .filter(d -> d.getStatus() == DoctorEntity.DoctorStatus.ACTIVE)
                                .filter(d -> !patientView || d.getVerificationStatus() == DoctorEntity.VerificationStatus.APPROVED)
                                .map(doctorMapper::toResponse)
                                .toList();
        }

        @Override
        @Transactional(readOnly = true)
        public java.util.List<DoctorResponse> getDoctorsByHospital(UUID hospitalId) {
                if (hospitalId == null) {
                        throw new IllegalArgumentException("Hospital ID is required");
                }
                boolean patientView = isPatientCaller();
                return doctorRepo.findByHospitalId(hospitalId)
                                .stream()
                                .filter(d -> d.getAccount() == null || (Boolean.TRUE.equals(d.getAccount().getIsActive()) && !Boolean.TRUE.equals(d.getAccount().getIsDeleted())))
                                .filter(d -> d.getStatus() == DoctorEntity.DoctorStatus.ACTIVE)
                                .filter(d -> !patientView || d.getVerificationStatus() == DoctorEntity.VerificationStatus.APPROVED)
                                .map(doctorMapper::toResponse)
                                .toList();
        
        }

        @Override
        @Transactional
        public void switchActiveHospital(UUID doctorId, UUID targetHospitalId) {
                if (doctorId == null || targetHospitalId == null) {
                        throw new IllegalArgumentException("Doctor ID and Target Hospital ID are required");
                }

                UserEntity currentUser = requireCurrentUser();
                String role = getRole(currentUser);

                DoctorEntity doctor = doctorRepo.findById(doctorId)
                                .orElseThrow(() -> new jakarta.persistence.EntityNotFoundException("Doctor not found"));

                if ("DOCTOR".equals(role)) {
                        if (doctor.getAccount() == null || !doctor.getAccount().getId().equals(currentUser.getId())) {
                                throw new AccessDeniedException("You are only authorized to switch your own active hospital");
                        }
                } else if ("ADMIN".equals(role)) {
                        if (!tenantContextService.hasCurrentUserHospitalAccess(targetHospitalId)) {
                                throw new AccessDeniedException("You are not authorized to switch a doctor to this hospital");
                        }
                        if (doctor.getHospital() != null
                                        && !tenantContextService.hasCurrentUserHospitalAccess(doctor.getHospital().getId())) {
                                throw new AccessDeniedException("You are not authorized to manage a doctor from another hospital");
                        }
                } else {
                        throw new AccessDeniedException("You are not authorized to switch active hospital");
                }

                // Administrative Domain / Affiliation Security Boundary Check
                if (doctor.getAccount() != null) {
                        boolean isSameAdmin = affiliationRepo.isDoctorAndHospitalUnderSameAdmin(doctor.getAccount().getId(), targetHospitalId);
                        if (!isSameAdmin) {
                                throw new AccessDeniedException("Security Violation: Target hospital does not belong to your administrative domain.");
                        }
                }

                org.proj.entity.DoctorHospitalAffiliationEntity targetAffiliation = affiliationRepo
                                .findByDoctorIdAndHospitalId(doctorId, targetHospitalId)
                                .orElseThrow(() -> new IllegalArgumentException("Doctor is not affiliated with this hospital"));

                if (targetAffiliation.getStatus() != org.proj.entity.DoctorHospitalAffiliationEntity.AffiliationStatus.ACTIVE) {
                        throw new IllegalStateException("Cannot switch active duty: Affiliation status is " + targetAffiliation.getStatus());
                }

                // Atomically clear activeDuty for other hospitals and activate the target
                affiliationRepo.resetActiveDutyForDoctor(doctorId);
                targetAffiliation.setActiveDuty(true);
                affiliationRepo.save(targetAffiliation);

                // Update doctor core pointers for seamless backward compatibility
                doctor.setHospital(targetAffiliation.getHospital());
                doctor.setDepartment(targetAffiliation.getDepartment());
                doctorRepo.save(doctor);
        }

        @Override
        @Transactional(readOnly = true)
        public java.util.List<org.proj.dto.DoctorAffiliationResponse> getDoctorAffiliations(UUID doctorId) {
                if (doctorId == null) {
                        throw new IllegalArgumentException("Doctor ID is required");
                }
                return affiliationRepo.findByDoctorId(doctorId).stream()
                                .map(this::mapToAffiliationResponse)
                                .toList();
        }

        @Override
        @Transactional
        public org.proj.dto.DoctorAffiliationResponse addOrUpdateAffiliation(UUID doctorId, org.proj.dto.DoctorAffiliationRequest request) {
                if (doctorId == null || request == null) {
                        throw new IllegalArgumentException("Doctor ID and request are required");
                }

                if (!tenantContextService.hasCurrentUserHospitalAccess(request.getHospitalId())) {
                        throw new AccessDeniedException("You are not authorized to manage affiliations for this hospital");
                }

                DoctorEntity doctor = doctorRepo.findById(doctorId)
                                .orElseThrow(() -> new jakarta.persistence.EntityNotFoundException("Doctor not found"));

                HospitalEntity hospital = hospitalRepo.findById(request.getHospitalId())
                                .orElseThrow(() -> new jakarta.persistence.EntityNotFoundException("Hospital not found"));

                DepartmentEntity department = departmentRepo.findById(request.getDepartmentId())
                                .orElseThrow(() -> new jakarta.persistence.EntityNotFoundException("Department not found"));

                if (!hospital.getId().equals(department.getHospital().getId())) {
                        throw new IllegalArgumentException("Department does not belong to the selected hospital");
                }
                if (department.getStatus() != DepartmentEntity.DepartmentStatus.ACTIVE) {
                        throw new IllegalArgumentException("Inactive or deleted department cannot be assigned");
                }

                org.proj.entity.DoctorHospitalAffiliationEntity affiliation = affiliationRepo
                                .findByDoctorIdAndHospitalId(doctorId, hospital.getId())
                                .orElse(org.proj.entity.DoctorHospitalAffiliationEntity.builder()
                                                .doctor(doctor)
                                                .hospital(hospital)
                                                .build());

                affiliation.setDepartment(department);
                if (request.getConsultationFee() != null) {
                        affiliation.setConsultationFee(request.getConsultationFee());
                }
                if (request.getStatus() != null) {
                        affiliation.setStatus(request.getStatus());
                }
                if (Boolean.TRUE.equals(request.getActiveDuty())) {
                        affiliationRepo.resetActiveDutyForDoctor(doctorId);
                        affiliation.setActiveDuty(true);
                        doctor.setHospital(hospital);
                        doctor.setDepartment(department);
                        doctorRepo.save(doctor);
                }

                org.proj.entity.DoctorHospitalAffiliationEntity saved = affiliationRepo.save(affiliation);
                return mapToAffiliationResponse(saved);
        }

        @Override
        @Transactional
        public void removeAffiliation(UUID affiliationId) {
                if (affiliationId == null) {
                        throw new IllegalArgumentException("Affiliation ID is required");
                }
                org.proj.entity.DoctorHospitalAffiliationEntity affiliation = affiliationRepo.findById(affiliationId)
                                .orElseThrow(() -> new jakarta.persistence.EntityNotFoundException("Affiliation not found"));
                if (affiliation.getHospital() == null
                                || !tenantContextService.hasCurrentUserHospitalAccess(affiliation.getHospital().getId())) {
                        throw new AccessDeniedException("You are not authorized to remove this affiliation");
                }
                affiliationRepo.delete(affiliation);
        }

        @Override
        @Transactional
        public DoctorResponse assignDoctorDepartments(
                        UUID doctorId,
                        org.proj.dto.AssignDoctorDepartmentsRequest request) {
                if (doctorId == null || request == null) {
                        throw new IllegalArgumentException("Doctor ID and request are required");
                }
                UserEntity currentUser = requireCurrentUser();
                if (!"ADMIN".equals(getRole(currentUser))) {
                        throw new AccessDeniedException("Only Admin is authorized to assign departments to doctors");
                }
                if (request.getHospitalId() == null) {
                        throw new IllegalArgumentException("Hospital ID is required");
                }
                if (request.getDepartmentIds() == null || request.getDepartmentIds().isEmpty()) {
                        throw new IllegalArgumentException("At least one department ID is required");
                }

                if (!tenantContextService.hasCurrentUserHospitalAccess(request.getHospitalId())) {
                        throw new AccessDeniedException(
                                        "You are not authorized to assign departments for this hospital");
                }

                DoctorEntity doctor = doctorRepo.findById(doctorId)
                                .orElseThrow(() -> new jakarta.persistence.EntityNotFoundException("Doctor not found"));

                if (doctor.getVerificationStatus() != DoctorEntity.VerificationStatus.APPROVED) {
                        throw new IllegalArgumentException(
                                        "Doctor must be verified and approved by Admin before assigning hospital and department(s)");
                }

                if (doctor.getHospital() != null
                                && !tenantContextService.hasCurrentUserHospitalAccess(doctor.getHospital().getId())) {
                        throw new AccessDeniedException(
                                        "You are not authorized to assign departments to a doctor from another hospital");
                }

                HospitalEntity hospital = hospitalRepo.findById(request.getHospitalId())
                                .orElseThrow(() -> new jakarta.persistence.EntityNotFoundException("Hospital not found"));

                if (hospital.getStatus() != HospitalEntity.HospitalStatus.ACTIVE) {
                        throw new IllegalArgumentException(
                                        "Cannot assign departments for an inactive or suspended hospital");
                }

                java.util.Set<UUID> uniqueDeptIds = new java.util.LinkedHashSet<>();
                for (UUID deptId : request.getDepartmentIds()) {
                        if (deptId == null) {
                                throw new IllegalArgumentException("Department ID cannot be null");
                        }
                        uniqueDeptIds.add(deptId);
                }

                java.util.List<DepartmentEntity> departments = new java.util.ArrayList<>();
                for (UUID deptId : uniqueDeptIds) {
                        DepartmentEntity dept = departmentRepo.findByIdAndHospitalId(deptId, hospital.getId())
                                        .orElseThrow(() -> new IllegalArgumentException(
                                                        "Selected department does not belong to the selected hospital"));
                        if (dept.getStatus() != DepartmentEntity.DepartmentStatus.ACTIVE) {
                                throw new IllegalArgumentException(
                                                "Inactive or deleted department cannot be assigned: " + dept.getDepartmentName());
                        }
                        departments.add(dept);
                }

                doctor.setHospital(hospital);
                // Replace only this hospital's departments; keep assignments at other hospitals
                java.util.Set<DepartmentEntity> merged = new java.util.LinkedHashSet<>();
                if (doctor.getAssignedDepartments() != null) {
                        for (DepartmentEntity existing : doctor.getAssignedDepartments()) {
                                if (existing.getHospital() == null
                                                || !hospital.getId().equals(existing.getHospital().getId())) {
                                        merged.add(existing);
                                }
                        }
                }
                merged.addAll(departments);
                doctor.setAssignedDepartments(merged);
                if (doctor.getDepartment() == null
                                || departments.stream().noneMatch(d -> d.getId().equals(doctor.getDepartment().getId()))) {
                        doctor.setDepartment(departments.get(0));
                }

                boolean hasProfessionalDetails = doctor.getSpecialization() != null
                                && !doctor.getSpecialization().isBlank()
                                && doctor.getLicenseNumber() != null
                                && !doctor.getLicenseNumber().isBlank();
                if (doctor.getVerificationStatus() == DoctorEntity.VerificationStatus.APPROVED && hasProfessionalDetails) {
                        doctor.setProfileCompleted(true);
                        doctor.setStatus(DoctorEntity.DoctorStatus.ACTIVE);
                }

                DoctorEntity saved = doctorRepo.save(doctor);

                DepartmentEntity primaryDepartment = saved.getDepartment() != null
                                ? saved.getDepartment()
                                : departments.get(0);
                if (primaryDepartment == null) {
                        throw new IllegalStateException("Primary department is required to create hospital affiliation");
                }

                // Keep DoctorHospitalAffiliationEntity and activeDuty consistent with the primary hospital/department
                affiliationRepo.resetActiveDutyForDoctor(saved.getId());
                org.proj.entity.DoctorHospitalAffiliationEntity affiliation = affiliationRepo
                                .findByDoctorIdAndHospitalId(saved.getId(), hospital.getId())
                                .orElseGet(() -> org.proj.entity.DoctorHospitalAffiliationEntity.builder()
                                                .doctor(saved)
                                                .hospital(hospital)
                                                .department(primaryDepartment)
                                                .consultationFee(saved.getConsultationFee())
                                                .build());

                UUID affDeptId = affiliation.getDepartment() != null ? affiliation.getDepartment().getId() : null;
                boolean deptStillAssigned = affDeptId != null
                                && departments.stream().anyMatch(d -> d.getId().equals(affDeptId));
                if (!deptStillAssigned || affiliation.getDepartment() == null) {
                        affiliation.setDepartment(primaryDepartment);
                }
                affiliation.setStatus(org.proj.entity.DoctorHospitalAffiliationEntity.AffiliationStatus.ACTIVE);
                affiliation.setActiveDuty(true);
                affiliationRepo.save(affiliation);

                DoctorResponse response = doctorMapper.toResponse(saved);
                response.setMessage("Departments assigned successfully");
                return response;
        }

        @Override
        @Transactional
        public DoctorResponse unassignDoctorFromHospital(UUID doctorId, UUID hospitalId) {
                if (doctorId == null || hospitalId == null) {
                        throw new IllegalArgumentException("Doctor ID and Hospital ID are required");
                }
                UserEntity currentUser = requireCurrentUser();
                if (!"ADMIN".equals(getRole(currentUser))) {
                        throw new AccessDeniedException("Only Admin is authorized to unassign doctors");
                }
                if (!tenantContextService.hasCurrentUserHospitalAccess(hospitalId)) {
                        throw new AccessDeniedException("You are not authorized to manage this hospital");
                }

                DoctorEntity doctor = doctorRepo.findById(doctorId)
                                .orElseThrow(() -> new jakarta.persistence.EntityNotFoundException("Doctor not found"));

                // 1. Drop departments belonging to this hospital
                if (doctor.getAssignedDepartments() != null) {
                        doctor.getAssignedDepartments().removeIf(d -> d.getHospital() != null
                                        && hospitalId.equals(d.getHospital().getId()));
                }

                // 2. Delete the affiliation for this hospital
                affiliationRepo.findByDoctorIdAndHospitalId(doctorId, hospitalId)
                                .ifPresent(affiliationRepo::delete);

                // 3. Re-point primary hospital/department if it was the removed hospital
                boolean primaryRemoved = doctor.getHospital() != null
                                && hospitalId.equals(doctor.getHospital().getId());
                if (primaryRemoved) {
                        DepartmentEntity next = doctor.getAssignedDepartments() == null ? null
                                        : doctor.getAssignedDepartments().stream()
                                                        .filter(d -> d.getHospital() != null)
                                                        .findFirst().orElse(null);
                        if (next != null) {
                                doctor.setHospital(next.getHospital());
                                doctor.setDepartment(next);
                                affiliationRepo.resetActiveDutyForDoctor(doctorId);
                                affiliationRepo.findByDoctorIdAndHospitalId(doctorId, next.getHospital().getId())
                                                .ifPresent(a -> {
                                                        a.setActiveDuty(true);
                                                        affiliationRepo.save(a);
                                                });
                        } else {
                                doctor.setHospital(null);
                                doctor.setDepartment(null);
                        }
                }

                // 4. No assignments left -> doctor cannot practise until re-assigned
                if (doctor.getAssignedDepartments() == null || doctor.getAssignedDepartments().isEmpty()) {
                        doctor.setHospital(null);
                        doctor.setDepartment(null);
                        doctor.setStatus(DoctorEntity.DoctorStatus.INACTIVE);
                }

                DoctorEntity saved = doctorRepo.save(doctor);
                DoctorResponse response = doctorMapper.toResponse(saved);
                response.setMessage("Doctor unassigned from hospital successfully");
                return response;
        }

        private org.proj.dto.DoctorAffiliationResponse mapToAffiliationResponse(org.proj.entity.DoctorHospitalAffiliationEntity aff) {
                return org.proj.dto.DoctorAffiliationResponse.builder()
                                .id(aff.getId())
                                .doctorId(aff.getDoctor().getId())
                                .doctorName(aff.getDoctor().getAccount() != null ? aff.getDoctor().getAccount().getFullName() : null)
                                .hospitalId(aff.getHospital().getId())
                                .hospitalName(aff.getHospital().getHospitalName())
                                .hospitalAddress(aff.getHospital().getAddress())
                                .hospitalCity(aff.getHospital().getCity())
                                .departmentId(aff.getDepartment().getId())
                                .departmentName(aff.getDepartment().getDepartmentName())
                                .consultationFee(aff.getConsultationFee())
                                .activeDuty(aff.isActiveDuty())
                                .status(aff.getStatus())
                                .createdAt(aff.getCreatedAt())
                                .build();
        }
}

