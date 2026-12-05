package org.proj.service.impl;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.proj.dto.AssignDoctorDepartmentsRequest;
import org.proj.dto.DoctorRequest;
import org.proj.dto.DoctorResponse;
import org.proj.dto.PageResponse;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.proj.entity.DepartmentEntity;
import org.proj.entity.DoctorEntity;
import org.proj.entity.DoctorHospitalAffiliationEntity;
import org.proj.entity.HospitalEntity;
import org.proj.entity.RoleEntity;
import org.proj.entity.UserEntity;
import org.proj.mapper.DoctorMapper;
import org.proj.repository.AdminRepo;
import org.proj.repository.DepartmentRepo;
import org.proj.repository.DoctorHospitalAffiliationRepo;
import org.proj.repository.DoctorRepo;
import org.proj.repository.HospitalRepo;
import org.proj.repository.PatientRepo;
import org.proj.repository.ReceptionistRepo;
import org.proj.service.HospitalService;
import org.proj.service.TenantContextService;
import org.proj.service.UserService;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MultiTenantDoctorConnectivityTest {

    @Mock private AdminRepo adminRepo;
    @Mock private DoctorRepo doctorRepo;
    @Mock private DoctorHospitalAffiliationRepo affiliationRepo;
    @Mock private ReceptionistRepo receptionistRepo;
    @Mock private PatientRepo patientRepo;
    @Mock private HttpServletRequest httpServletRequest;

    @Mock private UserService userService;
    @Mock private DepartmentRepo departmentRepo;
    @Mock private HospitalRepo hospitalRepo;
    @Mock private HospitalService hospitalService;
    @Mock private DoctorMapper doctorMapper;
    @Mock private TenantContextService tenantContextService;

    private TenantContextServiceImpl tenantContextServiceImpl;
    private DoctorServiceImpl doctorService;

    private UUID hospitalAId;
    private UUID hospitalBId;
    private UUID unauthorizedHospitalId;
    private HospitalEntity hospitalA;
    private HospitalEntity hospitalB;
    private DepartmentEntity deptA;
    private DepartmentEntity deptB;
    private UserEntity doctorUser;
    private UserEntity adminUser;
    private DoctorEntity doctor;

    @BeforeEach
    void setUp() {
        tenantContextServiceImpl = new TenantContextServiceImpl(
                adminRepo, doctorRepo, affiliationRepo, receptionistRepo, patientRepo, httpServletRequest);
        doctorService = new DoctorServiceImpl(
                doctorRepo, userService, hospitalRepo, departmentRepo, hospitalService,
                doctorMapper, tenantContextService, affiliationRepo);

        hospitalAId = UUID.randomUUID();
        hospitalBId = UUID.randomUUID();
        unauthorizedHospitalId = UUID.randomUUID();

        hospitalA = HospitalEntity.builder()
                .id(hospitalAId)
                .hospitalName("Hospital A")
                .status(HospitalEntity.HospitalStatus.ACTIVE)
                .build();
        hospitalB = HospitalEntity.builder()
                .id(hospitalBId)
                .hospitalName("Hospital B")
                .status(HospitalEntity.HospitalStatus.ACTIVE)
                .build();

        deptA = DepartmentEntity.builder()
                .id(UUID.randomUUID())
                .departmentName("Cardiology")
                .hospital(hospitalA)
                .status(DepartmentEntity.DepartmentStatus.ACTIVE)
                .build();
        deptB = DepartmentEntity.builder()
                .id(UUID.randomUUID())
                .departmentName("Neurology")
                .hospital(hospitalB)
                .status(DepartmentEntity.DepartmentStatus.ACTIVE)
                .build();

        RoleEntity doctorRole = RoleEntity.builder().id(UUID.randomUUID()).roleName("DOCTOR").build();
        RoleEntity adminRole = RoleEntity.builder().id(UUID.randomUUID()).roleName("ADMIN").build();

        doctorUser = UserEntity.builder()
                .id(UUID.randomUUID())
                .email("doc@test.com")
                .role(doctorRole)
                .build();
        adminUser = UserEntity.builder()
                .id(UUID.randomUUID())
                .email("admin@test.com")
                .role(adminRole)
                .build();

        doctor = DoctorEntity.builder()
                .id(UUID.randomUUID())
                .account(doctorUser)
                .hospital(hospitalA)
                .department(deptA)
                .consultationFee(BigDecimal.valueOf(500))
                .status(DoctorEntity.DoctorStatus.ACTIVE)
                .verificationStatus(DoctorEntity.VerificationStatus.APPROVED)
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authenticateAs(UserEntity user) {
        var auth = new UsernamePasswordAuthenticationToken(
                user, null, List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().getRoleName())));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @Test
    @DisplayName("TenantContext respects X-Hospital-Id for DOCTOR when an ACTIVE affiliation exists")
    void tenantContext_doctorHeaderWithActiveAffiliation_returnsRequestedHospital() {
        authenticateAs(doctorUser);
        when(httpServletRequest.getHeader(TenantContextServiceImpl.HOSPITAL_HEADER))
                .thenReturn(hospitalBId.toString());
        when(doctorRepo.findByAccountId(doctorUser.getId())).thenReturn(Optional.of(doctor));
        when(affiliationRepo.existsByDoctorIdAndHospitalIdAndStatus(
                doctor.getId(), hospitalBId, DoctorHospitalAffiliationEntity.AffiliationStatus.ACTIVE))
                .thenReturn(true);

        UUID resolved = tenantContextServiceImpl.getCurrentUserHospitalId();
        assertEquals(hospitalBId, resolved);
    }

    @Test
    @DisplayName("TenantContext strictly rejects unauthorized X-Hospital-Id for DOCTOR with AccessDeniedException (403)")
    void tenantContext_doctorUnauthorizedHeader_throwsAccessDenied() {
        authenticateAs(doctorUser);

        when(httpServletRequest.getHeader(TenantContextServiceImpl.HOSPITAL_HEADER))
                .thenReturn(unauthorizedHospitalId.toString());
        when(doctorRepo.findByAccountId(doctorUser.getId())).thenReturn(Optional.of(doctor));
        when(affiliationRepo.existsByDoctorIdAndHospitalIdAndStatus(
                doctor.getId(), unauthorizedHospitalId, DoctorHospitalAffiliationEntity.AffiliationStatus.ACTIVE))
                .thenReturn(false);

        assertThrows(AccessDeniedException.class,
                () -> tenantContextServiceImpl.getCurrentUserHospitalId());
    }

    @Test
    @DisplayName("TenantContext falls back to primary doctor.getHospital() when no activeDuty affiliation exists")
    void tenantContext_doctorNoActiveDuty_fallsBackToPrimaryHospital() {
        authenticateAs(doctorUser);
        when(httpServletRequest.getHeader(TenantContextServiceImpl.HOSPITAL_HEADER)).thenReturn(null);
        when(httpServletRequest.getParameter("hospitalId")).thenReturn(null);
        when(doctorRepo.findByAccountId(doctorUser.getId())).thenReturn(Optional.of(doctor));
        when(affiliationRepo.findByDoctorIdAndActiveDutyTrue(doctor.getId())).thenReturn(Optional.empty());

        UUID resolved = tenantContextServiceImpl.getCurrentUserHospitalId();
        assertEquals(hospitalAId, resolved);
    }

    @Test
    @DisplayName("TenantContext getCurrentUserHospitalIds returns union of active affiliations and primary hospital")
    void tenantContext_doctorHospitalIds_returnsUnion() {
        authenticateAs(doctorUser);
        DoctorHospitalAffiliationEntity affB = DoctorHospitalAffiliationEntity.builder()
                .id(UUID.randomUUID())
                .doctor(doctor)
                .hospital(hospitalB)
                .status(DoctorHospitalAffiliationEntity.AffiliationStatus.ACTIVE)
                .build();

        when(doctorRepo.findByAccountId(doctorUser.getId())).thenReturn(Optional.of(doctor));
        when(affiliationRepo.findByDoctorIdAndStatus(
                doctor.getId(), DoctorHospitalAffiliationEntity.AffiliationStatus.ACTIVE))
                .thenReturn(List.of(affB));

        List<UUID> ids = tenantContextServiceImpl.getCurrentUserHospitalIds();
        assertEquals(2, ids.size());
        assertTrue(ids.contains(hospitalAId));
        assertTrue(ids.contains(hospitalBId));
    }

    @Test
    @DisplayName("assignDoctorDepartments requires APPROVED doctor and creates a synced ACTIVE activeDuty affiliation")
    void assignDoctorDepartments_createsSyncedAffiliation() {
        authenticateAs(adminUser);
        DoctorEntity newDoctor = DoctorEntity.builder()
                .id(UUID.randomUUID())
                .account(doctorUser)
                .specialization("Cardiology")
                .licenseNumber("LIC-VERIFIED-01")
                .verificationStatus(DoctorEntity.VerificationStatus.APPROVED)
                .consultationFee(BigDecimal.valueOf(600))
                .build();

        AssignDoctorDepartmentsRequest req = new AssignDoctorDepartmentsRequest();
        req.setHospitalId(hospitalAId);
        req.setDepartmentIds(List.of(deptA.getId()));

        when(tenantContextService.hasCurrentUserHospitalAccess(hospitalAId)).thenReturn(true);
        when(doctorRepo.findById(newDoctor.getId())).thenReturn(Optional.of(newDoctor));
        when(hospitalRepo.findById(hospitalAId)).thenReturn(Optional.of(hospitalA));
        when(departmentRepo.findByIdAndHospitalId(deptA.getId(), hospitalAId)).thenReturn(Optional.of(deptA));
        when(doctorRepo.save(any(DoctorEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(affiliationRepo.findByDoctorIdAndHospitalId(newDoctor.getId(), hospitalAId)).thenReturn(Optional.empty());
        when(doctorMapper.toResponse(any(DoctorEntity.class))).thenReturn(new DoctorResponse());

        DoctorResponse resp = doctorService.assignDoctorDepartments(newDoctor.getId(), req);
        assertNotNull(resp);
        assertEquals("Departments assigned successfully", resp.getMessage());

        verify(affiliationRepo).resetActiveDutyForDoctor(newDoctor.getId());
        ArgumentCaptor<DoctorHospitalAffiliationEntity> captor =
                ArgumentCaptor.forClass(DoctorHospitalAffiliationEntity.class);
        verify(affiliationRepo).save(captor.capture());

        DoctorHospitalAffiliationEntity savedAff = captor.getValue();
        assertEquals(hospitalAId, savedAff.getHospital().getId());
        assertEquals(deptA.getId(), savedAff.getDepartment().getId());
        assertEquals(DoctorHospitalAffiliationEntity.AffiliationStatus.ACTIVE, savedAff.getStatus());
        assertTrue(savedAff.isActiveDuty());
    }

    @Test
    @DisplayName("switchActiveHospital allows doctor to switch own active hospital and rejects cross-doctor switch")
    void switchActiveHospital_enforcesOwnershipAndUpdatesPointers() {
        DoctorHospitalAffiliationEntity affB = DoctorHospitalAffiliationEntity.builder()
                .id(UUID.randomUUID())
                .doctor(doctor)
                .hospital(hospitalB)
                .department(deptB)
                .status(DoctorHospitalAffiliationEntity.AffiliationStatus.ACTIVE)
                .activeDuty(false)
                .build();

        // 1. Own doctor succeeds
        authenticateAs(doctorUser);
        when(doctorRepo.findById(doctor.getId())).thenReturn(Optional.of(doctor));
        when(affiliationRepo.isDoctorAndHospitalUnderSameAdmin(doctorUser.getId(), hospitalBId)).thenReturn(true);
        when(affiliationRepo.findByDoctorIdAndHospitalId(doctor.getId(), hospitalBId)).thenReturn(Optional.of(affB));

        doctorService.switchActiveHospital(doctor.getId(), hospitalBId);

        verify(affiliationRepo).resetActiveDutyForDoctor(doctor.getId());
        assertTrue(affB.isActiveDuty());
        assertEquals(hospitalBId, doctor.getHospital().getId());
        assertEquals(deptB.getId(), doctor.getDepartment().getId());

        // 2. Another doctor is rejected
        UserEntity otherDoctorUser = UserEntity.builder()
                .id(UUID.randomUUID())
                .email("other@test.com")
                .role(doctorUser.getRole())
                .build();
        authenticateAs(otherDoctorUser);

        assertThrows(AccessDeniedException.class,
                () -> doctorService.switchActiveHospital(doctor.getId(), hospitalBId));
    }

    @Test
    @DisplayName("createDoctor allows DOCTOR to save professional details as draft before hospital/department assignment")
    void createDoctor_draftSaveWithoutAssignment_keepsProfileIncomplete() {
        authenticateAs(doctorUser);
        DoctorEntity preliminary = DoctorEntity.builder()
                .id(UUID.randomUUID())
                .account(doctorUser)
                .profileCompleted(false)
                .status(DoctorEntity.DoctorStatus.INACTIVE)
                .verificationStatus(DoctorEntity.VerificationStatus.PENDING)
                .build();

        DoctorRequest req = DoctorRequest.builder()
                .accountId(doctorUser.getId())
                .specialization("Cardiology")
                .qualification("MD")
                .experience(8)
                .consultationFee(BigDecimal.valueOf(700))
                .licenseNumber("LIC-DRAFT-101")
                .build();

        when(userService.findUserById(doctorUser.getId())).thenReturn(doctorUser);
        when(doctorRepo.findByAccountId(doctorUser.getId())).thenReturn(Optional.of(preliminary));
        when(doctorRepo.existsByLicenseNumberAndIdNot("LIC-DRAFT-101", preliminary.getId())).thenReturn(false);
        when(doctorRepo.save(any(DoctorEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(doctorMapper.toResponse(any(DoctorEntity.class))).thenReturn(new DoctorResponse());

        DoctorResponse resp = doctorService.createDoctor(req);

        assertNotNull(resp);
        assertTrue(resp.getMessage().toLowerCase().contains("draft"));
        assertFalse(Boolean.TRUE.equals(preliminary.getProfileCompleted()));
        assertEquals("Cardiology", preliminary.getSpecialization());
        assertEquals("LIC-DRAFT-101", preliminary.getLicenseNumber());
        assertNull(preliminary.getHospital());
        assertEquals(DoctorEntity.DoctorStatus.INACTIVE, preliminary.getStatus());
    }

    @Test
    @DisplayName("createDoctor marks profileCompleted=true only after Admin assigns hospital and doctor selects assigned department")
    void createDoctor_afterAdminAssignment_submitsAndMarksProfileCompleted() {
        authenticateAs(doctorUser);
        DoctorEntity assignedPrelim = DoctorEntity.builder()
                .id(UUID.randomUUID())
                .account(doctorUser)
                .hospital(hospitalA)
                .assignedDepartments(new java.util.LinkedHashSet<>(List.of(deptA)))
                .profileCompleted(false)
                .status(DoctorEntity.DoctorStatus.INACTIVE)
                .verificationStatus(DoctorEntity.VerificationStatus.PENDING)
                .build();

        DoctorRequest req = DoctorRequest.builder()
                .accountId(doctorUser.getId())
                .hospitalId(hospitalAId)
                .departmentId(deptA.getId())
                .specialization("Cardiology")
                .qualification("MD")
                .experience(8)
                .consultationFee(BigDecimal.valueOf(700))
                .licenseNumber("LIC-SUBMIT-102")
                .build();

        when(userService.findUserById(doctorUser.getId())).thenReturn(doctorUser);
        when(doctorRepo.findByAccountId(doctorUser.getId())).thenReturn(Optional.of(assignedPrelim));
        when(doctorRepo.existsByLicenseNumberAndIdNot("LIC-SUBMIT-102", assignedPrelim.getId())).thenReturn(false);
        when(doctorRepo.save(any(DoctorEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(doctorMapper.toResponse(any(DoctorEntity.class))).thenReturn(new DoctorResponse());

        DoctorResponse resp = doctorService.createDoctor(req);

        assertNotNull(resp);
        assertEquals("Doctor profile submitted for admin approval", resp.getMessage());
        assertTrue(Boolean.TRUE.equals(assignedPrelim.getProfileCompleted()));
        assertEquals(deptA.getId(), assignedPrelim.getDepartment().getId());
        assertEquals(DoctorEntity.DoctorStatus.INACTIVE, assignedPrelim.getStatus());
    }

    @Test
    @DisplayName("End-to-end smoke test: preliminary doctor -> draft save -> Admin assign -> doctor submit -> Admin approve -> patient search")
    void fullOnboardingSmokeTest_draftToAdminAssignToSubmitToApproveToPatientSearch() throws Exception {
        DoctorEntity onboardingDoc = DoctorEntity.builder()
                .id(UUID.randomUUID())
                .account(doctorUser)
                .profileCompleted(false)
                .status(DoctorEntity.DoctorStatus.INACTIVE)
                .verificationStatus(DoctorEntity.VerificationStatus.PENDING)
                .build();

        when(userService.findUserById(doctorUser.getId())).thenReturn(doctorUser);
        when(doctorRepo.findByAccountId(doctorUser.getId())).thenReturn(Optional.of(onboardingDoc));
        when(doctorRepo.findById(onboardingDoc.getId())).thenReturn(Optional.of(onboardingDoc));
        when(doctorRepo.existsByLicenseNumberAndIdNot("LIC-E2E-999", onboardingDoc.getId())).thenReturn(false);
        when(doctorRepo.save(any(DoctorEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(doctorMapper.toResponse(any(DoctorEntity.class))).thenAnswer(inv -> {
            DoctorEntity d = inv.getArgument(0);
            DoctorResponse r = new DoctorResponse();
            r.setId(d.getId());
            r.setSpecialization(d.getSpecialization());
            r.setProfileCompleted(d.getProfileCompleted());
            r.setStatus(d.getStatus());
            r.setVerificationStatus(d.getVerificationStatus());
            return r;
        });

        // 1. Doctor saves professional details as draft (no hospital/department yet)
        authenticateAs(doctorUser);
        DoctorRequest draftReq = DoctorRequest.builder()
                .accountId(doctorUser.getId())
                .specialization("Cardiology")
                .qualification("MD, FACC")
                .experience(10)
                .consultationFee(BigDecimal.valueOf(800))
                .licenseNumber("LIC-E2E-999")
                .build();
        DoctorResponse draftResp = doctorService.createDoctor(draftReq);
        assertFalse(Boolean.TRUE.equals(onboardingDoc.getProfileCompleted()));
        assertTrue(draftResp.getMessage().toLowerCase().contains("draft"));

        // 2. Admin cannot assign hospital/department before verifying the doctor
        authenticateAs(adminUser);
        when(tenantContextService.hasCurrentUserHospitalAccess(hospitalAId)).thenReturn(true);

        AssignDoctorDepartmentsRequest assignReq = new AssignDoctorDepartmentsRequest();
        assignReq.setHospitalId(hospitalAId);
        assignReq.setDepartmentIds(List.of(deptA.getId()));
        assertThrows(IllegalArgumentException.class,
                () -> doctorService.assignDoctorDepartments(onboardingDoc.getId(), assignReq));

        // 3. Admin verifies & approves doctor first
        onboardingDoc.setVerificationStatus(DoctorEntity.VerificationStatus.APPROVED);
        onboardingDoc.setLicenseVerified(true);
        onboardingDoc.setDegreeVerified(true);
        onboardingDoc.setSpecializationVerified(true);

        // 4. Admin now assigns hospital + department -> completes profile, activates doctor, and syncs affiliation
        when(hospitalRepo.findById(hospitalAId)).thenReturn(Optional.of(hospitalA));
        when(departmentRepo.findByIdAndHospitalId(deptA.getId(), hospitalAId)).thenReturn(Optional.of(deptA));
        when(affiliationRepo.findByDoctorIdAndHospitalId(onboardingDoc.getId(), hospitalAId)).thenReturn(Optional.empty());

        doctorService.assignDoctorDepartments(onboardingDoc.getId(), assignReq);

        ArgumentCaptor<DoctorHospitalAffiliationEntity> affCaptor =
                ArgumentCaptor.forClass(DoctorHospitalAffiliationEntity.class);
        verify(affiliationRepo).save(affCaptor.capture());
        assertNotNull(affCaptor.getValue().getDepartment());
        assertEquals(deptA.getId(), affCaptor.getValue().getDepartment().getId());
        assertTrue(Boolean.TRUE.equals(onboardingDoc.getProfileCompleted()));
        assertEquals(DoctorEntity.DoctorStatus.ACTIVE, onboardingDoc.getStatus());

        // 5. Verify patient search JPQL strictly requires APPROVED + ACTIVE + profileCompleted (never PENDING)
        Query searchQuery = DoctorRepo.class
                .getMethod("searchDoctorsForPatient", String.class, String.class, UUID.class, UUID.class,
                        BigDecimal.class, Integer.class, Pageable.class)
                .getAnnotation(Query.class);
        assertNotNull(searchQuery);
        assertTrue(searchQuery.value().contains("d.verificationStatus = 'APPROVED'"));
        assertTrue(searchQuery.value().contains("d.status = 'ACTIVE'"));
        assertTrue(searchQuery.value().contains("d.profileCompleted = true"));
        assertFalse(searchQuery.value().contains("'PENDING'"));

        // 6. Patient searches for doctors and finds the verified, assigned & active doctor
        RoleEntity patientRole = RoleEntity.builder().id(UUID.randomUUID()).roleName("PATIENT").build();
        UserEntity patientUser = UserEntity.builder().id(UUID.randomUUID()).email("pat@test.com").role(patientRole).build();
        authenticateAs(patientUser);

        when(doctorRepo.searchDoctorsForPatient(
                eq("Cardiology"), isNull(), eq(hospitalAId), eq(deptA.getId()), isNull(), isNull(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(onboardingDoc)));

        PageResponse<DoctorResponse> searchResult = doctorService.searchDoctorsForPatient(
                "Cardiology", null, hospitalAId, deptA.getId(), null, null, 0, 10);
        assertEquals(1, searchResult.getContent().size());
        assertEquals(onboardingDoc.getId(), searchResult.getContent().get(0).getId());
    }
}
