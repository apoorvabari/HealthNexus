package org.proj.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.proj.dto.AssignDoctorDepartmentsRequest;
import org.proj.dto.DoctorAffiliationApplicationRequest;
import org.proj.dto.DoctorRequest;
import org.proj.dto.DoctorVerificationRequest;
import org.proj.dto.RegisterRequest;
import org.proj.dto.RegisterResponse;
import org.proj.dto.ReviewAffiliationRequest;
import org.proj.entity.DepartmentEntity;
import org.proj.entity.DoctorAffiliationRequestEntity;
import org.proj.entity.DoctorEntity;
import org.proj.entity.DoctorHospitalAffiliationEntity;
import org.proj.entity.HospitalEntity;
import org.proj.entity.RoleEntity;
import org.proj.entity.UserEntity;
import org.proj.exception.GlobalExceptionHandler;
import org.proj.mapper.DepartmentMapper;
import org.proj.mapper.DoctorMapper;
import org.proj.mapper.HospitalMapper;
import org.proj.mapper.QueueMapper;
import org.proj.mapper.UserMapper;
import org.proj.repository.AdminRepo;
import org.proj.repository.ConsultationRepo;
import org.proj.repository.DepartmentRepo;
import org.proj.repository.DoctorHospitalAffiliationRepo;
import org.proj.repository.DoctorRepo;
import org.proj.repository.EmailVerificationTokenRepo;
import org.proj.repository.HospitalRepo;
import org.proj.repository.PasswordResetTokenRepo;
import org.proj.repository.QueueRepo;
import org.proj.repository.RoleRepo;
import org.proj.repository.UserRepo;
import org.proj.security.JwtUtil;
import org.proj.service.AdminAuditLogService;
import org.proj.service.AdminSystemSettingsService;
import org.proj.service.AppointmentService;
import org.proj.service.DoctorAffiliationRequestService;
import org.proj.service.DoctorHospitalAffiliationService;
import org.proj.service.EmailService;
import org.proj.service.HospitalService;
import org.proj.service.NotificationService;
import org.proj.service.PatientService;
import org.proj.service.ReceptionistService;
import org.proj.service.TenantContextService;
import org.proj.service.UserService;
import org.proj.service.impl.AdminServiceImpl;
import org.proj.service.impl.DepartmentServiceImpl;
import org.proj.service.impl.DoctorHospitalAffiliationServiceImpl;
import org.proj.service.impl.DoctorServiceImpl;
import org.proj.service.impl.QueueServiceImpl;
import org.proj.service.impl.UserServiceImpl;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(MockitoExtension.class)
public class DoctorOnboardingWorkflowTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Mock private DoctorRepo doctorRepo;
    @Mock private UserRepo userRepo;
    @Mock private RoleRepo roleRepo;
    @Mock private HospitalRepo hospitalRepo;
    @Mock private DepartmentRepo departmentRepo;
    @Mock private AdminRepo adminRepo;
    @Mock private DoctorHospitalAffiliationRepo affiliationRepo;
    @Mock private PasswordResetTokenRepo passwordResetTokenRepo;
    @Mock private EmailVerificationTokenRepo emailVerificationTokenRepo;
    @Mock private QueueRepo queueRepo;
    @Mock private ConsultationRepo consultationRepo;

    @Mock private UserService userService;
    @Mock private HospitalService hospitalService;
    @Mock private TenantContextService tenantContextService;
    @Mock private EmailService emailService;
    @Mock private AuthenticationManager authenticationManager;
    @Mock private JwtUtil jwtUtil;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private DoctorHospitalAffiliationService affiliationService;
    @Mock private DoctorAffiliationRequestService affiliationRequestService;
    @Mock private AdminSystemSettingsService systemSettingsService;
    @Mock private PatientService patientService;
    @Mock private AppointmentService appointmentService;
    @Mock private AdminAuditLogService auditLogService;
    @Mock private NotificationService notificationService;
    @Mock private ReceptionistService receptionistService;
    @Mock private QueueMapper queueMapper;

    private DoctorMapper doctorMapper;
    private DepartmentMapper departmentMapper;
    private HospitalMapper hospitalMapper;
    private UserMapper userMapper;

    private DepartmentServiceImpl departmentService;
    private DoctorServiceImpl doctorService;
    private AdminServiceImpl adminService;
    private UserServiceImpl userServiceImpl;
    private QueueServiceImpl queueService;
    private DoctorHospitalAffiliationServiceImpl realAffiliationService;

    private MockMvc doctorMockMvc;
    private MockMvc adminMockMvc;
    private MockMvc departmentMockMvc;

    private UserEntity adminUserA;
    private UserEntity doctorUserA;
    private UserEntity doctorUserB;

    private HospitalEntity hospitalA;
    private HospitalEntity hospitalB;

    private DepartmentEntity deptCardiologyA;
    private DepartmentEntity deptNeurologyA;
    private DepartmentEntity deptInactiveA;
    private DepartmentEntity deptOrthopedicsB;

    private DoctorEntity preliminaryDoctorA;
    private DoctorEntity doctorB;

    @BeforeEach
    void setUp() {
        doctorMapper = new DoctorMapper();
        departmentMapper = new DepartmentMapper();
        hospitalMapper = new HospitalMapper();
        userMapper = new UserMapper();

        departmentService = new DepartmentServiceImpl(
                departmentRepo,
                doctorRepo,
                hospitalRepo,
                hospitalService,
                departmentMapper,
                tenantContextService
        );

        doctorService = new DoctorServiceImpl(
                doctorRepo,
                userService,
                hospitalRepo,
                departmentRepo,
                hospitalService,
                doctorMapper,
                tenantContextService,
                affiliationRepo
        );

        adminService = new AdminServiceImpl();
        ReflectionTestUtils.setField(adminService, "adminRepo", adminRepo);
        ReflectionTestUtils.setField(adminService, "doctorService", doctorService);
        ReflectionTestUtils.setField(adminService, "hospitalService", hospitalService);
        ReflectionTestUtils.setField(adminService, "userService", userService);
        ReflectionTestUtils.setField(adminService, "systemSettingsService", systemSettingsService);
        ReflectionTestUtils.setField(adminService, "patientService", patientService);
        ReflectionTestUtils.setField(adminService, "appointmentService", appointmentService);
        ReflectionTestUtils.setField(adminService, "auditLogService", auditLogService);
        ReflectionTestUtils.setField(adminService, "tenantContextService", tenantContextService);
        ReflectionTestUtils.setField(adminService, "notificationService", notificationService);
        ReflectionTestUtils.setField(adminService, "objectMapper", objectMapper);
        ReflectionTestUtils.setField(adminService, "doctorMapper", doctorMapper);
        ReflectionTestUtils.setField(adminService, "hospitalMapper", hospitalMapper);
        ReflectionTestUtils.setField(adminService, "userMapper", userMapper);

        userServiceImpl = new UserServiceImpl();
        ReflectionTestUtils.setField(userServiceImpl, "userRepository", userRepo);
        ReflectionTestUtils.setField(userServiceImpl, "roleRepository", roleRepo);
        ReflectionTestUtils.setField(userServiceImpl, "userMapper", userMapper);
        ReflectionTestUtils.setField(userServiceImpl, "authenticationManager", authenticationManager);
        ReflectionTestUtils.setField(userServiceImpl, "jwtUtil", jwtUtil);
        ReflectionTestUtils.setField(userServiceImpl, "passwordEncoder", passwordEncoder);
        ReflectionTestUtils.setField(userServiceImpl, "passwordResetTokenRepository", passwordResetTokenRepo);
        ReflectionTestUtils.setField(userServiceImpl, "emailVerificationTokenRepository", emailVerificationTokenRepo);
        ReflectionTestUtils.setField(userServiceImpl, "emailService", emailService);
        ReflectionTestUtils.setField(userServiceImpl, "tenantContextService", tenantContextService);
        ReflectionTestUtils.setField(userServiceImpl, "doctorRepository", doctorRepo);

        queueService = new QueueServiceImpl();
        ReflectionTestUtils.setField(queueService, "queueRepo", queueRepo);
        ReflectionTestUtils.setField(queueService, "appointmentService", appointmentService);
        ReflectionTestUtils.setField(queueService, "consultationRepo", consultationRepo);
        ReflectionTestUtils.setField(queueService, "queueMapper", queueMapper);
        ReflectionTestUtils.setField(queueService, "tenantContextService", tenantContextService);
        ReflectionTestUtils.setField(queueService, "notificationService", notificationService);
        ReflectionTestUtils.setField(queueService, "receptionistService", receptionistService);
        ReflectionTestUtils.setField(queueService, "doctorService", doctorService);

        realAffiliationService = new DoctorHospitalAffiliationServiceImpl(
                affiliationRepo,
                affiliationRequestService,
                doctorService,
                hospitalService,
                departmentService,
                adminService,
                notificationService
        );

        DoctorController doctorController = new DoctorController();
        ReflectionTestUtils.setField(doctorController, "doctorService", doctorService);
        ReflectionTestUtils.setField(doctorController, "affiliationService", affiliationService);

        AdminController adminController = new AdminController();
        ReflectionTestUtils.setField(adminController, "adminService", adminService);
        ReflectionTestUtils.setField(adminController, "doctorService", doctorService);

        DepartmentController departmentController = new DepartmentController();
        ReflectionTestUtils.setField(departmentController, "departmentService", departmentService);

        objectMapper.registerModule(new JavaTimeModule());
        objectMapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        MappingJackson2HttpMessageConverter jsonConverter = new MappingJackson2HttpMessageConverter(objectMapper);

        GlobalExceptionHandler exceptionHandler = new GlobalExceptionHandler();
        doctorMockMvc = MockMvcBuilders.standaloneSetup(doctorController)
                .setControllerAdvice(exceptionHandler)
                .setMessageConverters(jsonConverter)
                .build();
        adminMockMvc = MockMvcBuilders.standaloneSetup(adminController)
                .setControllerAdvice(exceptionHandler)
                .setMessageConverters(jsonConverter)
                .build();
        departmentMockMvc = MockMvcBuilders.standaloneSetup(departmentController)
                .setControllerAdvice(exceptionHandler)
                .setMessageConverters(jsonConverter)
                .build();

        RoleEntity adminRole = RoleEntity.builder().roleName("ADMIN").build();
        RoleEntity doctorRole = RoleEntity.builder().roleName("DOCTOR").build();

        adminUserA = UserEntity.builder()
                .id(UUID.randomUUID())
                .userId(UUID.randomUUID())
                .firstName("Alice")
                .lastName("Admin")
                .email("admina@hospital.com")
                .role(adminRole)
                .isActive(true)
                .isDeleted(false)
                .build();

        doctorUserA = UserEntity.builder()
                .id(UUID.randomUUID())
                .userId(UUID.randomUUID())
                .firstName("John")
                .lastName("Doe")
                .email("johndoe@doctor.com")
                .role(doctorRole)
                .isActive(true)
                .isDeleted(false)
                .build();

        doctorUserB = UserEntity.builder()
                .id(UUID.randomUUID())
                .userId(UUID.randomUUID())
                .firstName("Jane")
                .lastName("Smith")
                .email("janesmith@doctor.com")
                .role(doctorRole)
                .isActive(true)
                .isDeleted(false)
                .build();

        hospitalA = HospitalEntity.builder()
                .id(UUID.randomUUID())
                .hospitalName("City General Hospital")
                .hospitalCode("HN001")
                .status(HospitalEntity.HospitalStatus.ACTIVE)
                .verificationStatus(HospitalEntity.VerificationStatus.APPROVED)
                .build();

        hospitalB = HospitalEntity.builder()
                .id(UUID.randomUUID())
                .hospitalName("Metro Care Hospital")
                .hospitalCode("HN002")
                .status(HospitalEntity.HospitalStatus.ACTIVE)
                .verificationStatus(HospitalEntity.VerificationStatus.APPROVED)
                .build();

        deptCardiologyA = DepartmentEntity.builder()
                .id(UUID.randomUUID())
                .departmentCode("CARD")
                .departmentName("Cardiology")
                .hospital(hospitalA)
                .status(DepartmentEntity.DepartmentStatus.ACTIVE)
                .build();

        deptNeurologyA = DepartmentEntity.builder()
                .id(UUID.randomUUID())
                .departmentCode("NEUR")
                .departmentName("Neurology")
                .hospital(hospitalA)
                .status(DepartmentEntity.DepartmentStatus.ACTIVE)
                .build();

        deptInactiveA = DepartmentEntity.builder()
                .id(UUID.randomUUID())
                .departmentCode("OLD")
                .departmentName("Legacy Ward")
                .hospital(hospitalA)
                .status(DepartmentEntity.DepartmentStatus.INACTIVE)
                .build();

        deptOrthopedicsB = DepartmentEntity.builder()
                .id(UUID.randomUUID())
                .departmentCode("ORTHO")
                .departmentName("Orthopedics")
                .hospital(hospitalB)
                .status(DepartmentEntity.DepartmentStatus.ACTIVE)
                .build();

        preliminaryDoctorA = DoctorEntity.builder()
                .id(UUID.randomUUID())
                .account(doctorUserA)
                .status(DoctorEntity.DoctorStatus.INACTIVE)
                .verificationStatus(DoctorEntity.VerificationStatus.PENDING)
                .profileCompleted(false)
                .assignedDepartments(new LinkedHashSet<>())
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();

        doctorB = DoctorEntity.builder()
                .id(UUID.randomUUID())
                .account(doctorUserB)
                .hospital(hospitalB)
                .department(deptOrthopedicsB)
                .assignedDepartments(new LinkedHashSet<>(Set.of(deptOrthopedicsB)))
                .specialization("Orthopedics")
                .qualification("MS Ortho")
                .experience(8)
                .consultationFee(new BigDecimal("700.00"))
                .licenseNumber("LIC-ORTHO-999")
                .profileCompleted(true)
                .status(DoctorEntity.DoctorStatus.ACTIVE)
                .verificationStatus(DoctorEntity.VerificationStatus.APPROVED)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private void setAuth(UserEntity user, String role) {
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                user, null, Collections.singletonList(new SimpleGrantedAuthority(role)));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @Test
    @DisplayName("1. Doctor Registration creates User and preliminary DoctorEntity with profileCompleted=false")
    void testDoctorRegistrationCreatesPreliminaryDoctor() {
        RegisterRequest req = RegisterRequest.builder()
                .firstName("John")
                .lastName("Doe")
                .email("johndoe@doctor.com")
                .password("Pass@123")
                .phoneNumber("9876543210")
                .role("DOCTOR")
                .build();

        RoleEntity doctorRole = RoleEntity.builder().roleName("doctor").build();
        when(userRepo.existsByEmail("johndoe@doctor.com")).thenReturn(false);
        when(userRepo.existsByPhoneNumber("9876543210")).thenReturn(false);
        when(roleRepo.findByRoleName("doctor")).thenReturn(Optional.of(doctorRole));
        when(passwordEncoder.encode("Pass@123")).thenReturn("ENCODED_PW");
        when(userRepo.saveAndFlush(any(UserEntity.class))).thenAnswer(inv -> {
            UserEntity u = inv.getArgument(0);
            u.setId(doctorUserA.getId());
            return u;
        });
        when(doctorRepo.existsByAccountId(doctorUserA.getId())).thenReturn(false);
        when(doctorRepo.save(any(DoctorEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(emailVerificationTokenRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        RegisterResponse res = userServiceImpl.register(req);

        assertEquals("User registered successfully", res.getMessage());
        ArgumentCaptor<DoctorEntity> docCaptor = ArgumentCaptor.forClass(DoctorEntity.class);
        verify(doctorRepo).save(docCaptor.capture());
        DoctorEntity created = docCaptor.getValue();
        assertEquals(doctorUserA.getId(), created.getAccount().getId());
        assertEquals(Boolean.FALSE, created.getProfileCompleted());
        assertEquals(DoctorEntity.DoctorStatus.INACTIVE, created.getStatus());
        assertEquals(DoctorEntity.VerificationStatus.PENDING, created.getVerificationStatus());
        assertNull(created.getHospital());
        assertNull(created.getDepartment());
    }

    @Test
    @DisplayName("2. Doctor retrieves own incomplete profile without hospital assigned; blocked from viewing another doctor's account")
    void testDoctorRetrievesIncompleteProfile() throws Exception {
        setAuth(doctorUserA, "ROLE_DOCTOR");
        when(doctorRepo.findByAccountId(doctorUserA.getId())).thenReturn(Optional.of(preliminaryDoctorA));

        doctorMockMvc.perform(get("/api/doctors/by-account/{accountId}", doctorUserA.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(preliminaryDoctorA.getId().toString()))
                .andExpect(jsonPath("$.accountEmail").value("johndoe@doctor.com"))
                .andExpect(jsonPath("$.profileCompleted").value(false))
                .andExpect(jsonPath("$.onboardingStatus").value("PROFILE_INCOMPLETE"))
                .andExpect(jsonPath("$.assignedDepartments").isEmpty());

        doctorMockMvc.perform(get("/api/doctors/by-account/{accountId}", doctorUserB.getId()))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("3. Admin listing shows incomplete doctor with email, registration date, and PROFILE_INCOMPLETE; isolates other hospitals")
    void testAdminDoctorListingAndIsolation() throws Exception {
        setAuth(adminUserA, "ROLE_ADMIN");
        when(tenantContextService.getCurrentUserHospitalIds()).thenReturn(List.of(hospitalA.getId()));
        when(doctorRepo.searchDoctorsByHospital(eq(null), eq(hospitalA.getId()), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(preliminaryDoctorA)));

        UsernamePasswordAuthenticationToken adminAuth = new UsernamePasswordAuthenticationToken(
                adminUserA, null, Collections.singletonList(new SimpleGrantedAuthority("ROLE_ADMIN")));

        doctorMockMvc.perform(get("/api/doctors").principal(adminAuth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].accountEmail").value("johndoe@doctor.com"))
                .andExpect(jsonPath("$.content[0].profileCompleted").value(false))
                .andExpect(jsonPath("$.content[0].onboardingStatus").value("PROFILE_INCOMPLETE"))
                .andExpect(jsonPath("$.content[0].createdAt").isNotEmpty());

        when(doctorRepo.findById(doctorB.getId())).thenReturn(Optional.of(doctorB));
        when(tenantContextService.hasCurrentUserHospitalAccess(hospitalB.getId())).thenReturn(false);

        doctorMockMvc.perform(get("/api/doctors/{id}", doctorB.getId()))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("4. Admin assigns multiple active departments from authorized hospital to verified doctor")
    void testAdminAssignsDepartmentsSuccessfully() throws Exception {
        setAuth(adminUserA, "ROLE_ADMIN");
        preliminaryDoctorA.setVerificationStatus(DoctorEntity.VerificationStatus.APPROVED);
        when(tenantContextService.hasCurrentUserHospitalAccess(hospitalA.getId())).thenReturn(true);
        when(doctorRepo.findById(preliminaryDoctorA.getId())).thenReturn(Optional.of(preliminaryDoctorA));
        when(hospitalRepo.findById(hospitalA.getId())).thenReturn(Optional.of(hospitalA));
        when(departmentRepo.findByIdAndHospitalId(deptCardiologyA.getId(), hospitalA.getId()))
                .thenReturn(Optional.of(deptCardiologyA));
        when(departmentRepo.findByIdAndHospitalId(deptNeurologyA.getId(), hospitalA.getId()))
                .thenReturn(Optional.of(deptNeurologyA));
        when(doctorRepo.save(any(DoctorEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        AssignDoctorDepartmentsRequest req = AssignDoctorDepartmentsRequest.builder()
                .hospitalId(hospitalA.getId())
                .departmentIds(List.of(deptCardiologyA.getId(), deptNeurologyA.getId()))
                .build();

        adminMockMvc.perform(put("/api/admin/doctors/{id}/assign-departments", preliminaryDoctorA.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hospitalId").value(hospitalA.getId().toString()))
                .andExpect(jsonPath("$.hospitalName").value("City General Hospital"))
                .andExpect(jsonPath("$.profileCompleted").value(false))
                .andExpect(jsonPath("$.assignedDepartments.length()").value(2));
    }

    @Test
    @DisplayName("5. Invalid department assignment rejected: cross-hospital department and inactive department")
    void testInvalidDepartmentAssignmentRejected() throws Exception {
        setAuth(adminUserA, "ROLE_ADMIN");
        preliminaryDoctorA.setVerificationStatus(DoctorEntity.VerificationStatus.APPROVED);
        when(tenantContextService.hasCurrentUserHospitalAccess(hospitalA.getId())).thenReturn(true);
        when(doctorRepo.findById(preliminaryDoctorA.getId())).thenReturn(Optional.of(preliminaryDoctorA));
        when(hospitalRepo.findById(hospitalA.getId())).thenReturn(Optional.of(hospitalA));

        // Cross-hospital department
        when(departmentRepo.findByIdAndHospitalId(deptOrthopedicsB.getId(), hospitalA.getId()))
                .thenReturn(Optional.empty());

        AssignDoctorDepartmentsRequest crossHospitalDeptReq = AssignDoctorDepartmentsRequest.builder()
                .hospitalId(hospitalA.getId())
                .departmentIds(List.of(deptOrthopedicsB.getId()))
                .build();

        adminMockMvc.perform(put("/api/admin/doctors/{id}/assign-departments", preliminaryDoctorA.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(crossHospitalDeptReq)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Selected department does not belong to the selected hospital"));

        // Inactive department
        when(departmentRepo.findByIdAndHospitalId(deptInactiveA.getId(), hospitalA.getId()))
                .thenReturn(Optional.of(deptInactiveA));

        AssignDoctorDepartmentsRequest inactiveDeptReq = AssignDoctorDepartmentsRequest.builder()
                .hospitalId(hospitalA.getId())
                .departmentIds(List.of(deptInactiveA.getId()))
                .build();

        adminMockMvc.perform(put("/api/admin/doctors/{id}/assign-departments", preliminaryDoctorA.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(inactiveDeptReq)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Inactive or deleted department cannot be assigned: Legacy Ward"));
    }

    @Test
    @DisplayName("6. Doctor retrieves only active Admin-assigned departments after assignment; DepartmentController enforces hospital access")
    void testDoctorLoginAfterAssignmentAndDepartmentSecurity() throws Exception {
        preliminaryDoctorA.setHospital(hospitalA);
        preliminaryDoctorA.setAssignedDepartments(new LinkedHashSet<>(Set.of(deptCardiologyA, deptInactiveA)));

        setAuth(doctorUserA, "ROLE_DOCTOR");
        when(doctorRepo.findByAccountId(doctorUserA.getId())).thenReturn(Optional.of(preliminaryDoctorA));

        doctorMockMvc.perform(get("/api/doctors/by-account/{accountId}", doctorUserA.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hospitalId").value(hospitalA.getId().toString()))
                .andExpect(jsonPath("$.assignedDepartments.length()").value(1))
                .andExpect(jsonPath("$.assignedDepartments[0].id").value(deptCardiologyA.getId().toString()));

        // Admin unauthorized for hospital B departments -> 403
        setAuth(adminUserA, "ROLE_ADMIN");
        when(hospitalRepo.existsById(hospitalB.getId())).thenReturn(true);
        when(tenantContextService.hasCurrentUserHospitalAccess(hospitalB.getId())).thenReturn(false);

        departmentMockMvc.perform(get("/api/departments/hospital/{hospitalId}", hospitalB.getId()))
                .andExpect(status().isForbidden());

        // Admin authorized for hospital A gets only active departments
        when(hospitalRepo.existsById(hospitalA.getId())).thenReturn(true);
        when(tenantContextService.hasCurrentUserHospitalAccess(hospitalA.getId())).thenReturn(true);
        when(departmentRepo.findByHospitalIdAndStatus(hospitalA.getId(), DepartmentEntity.DepartmentStatus.ACTIVE))
                .thenReturn(List.of(deptCardiologyA, deptNeurologyA));

        departmentMockMvc.perform(get("/api/departments/hospital/{hospitalId}", hospitalA.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    @DisplayName("7 & 8. Doctor blocked from submitting profile without Admin assignment or with unassigned department")
    void testDoctorBlockedWhenUnassignedOrChoosingUnassignedDepartment() throws Exception {
        setAuth(doctorUserA, "ROLE_DOCTOR");
        when(userService.findUserById(doctorUserA.getId())).thenReturn(doctorUserA);

        // Case A: No department assigned yet
        when(doctorRepo.findByAccountId(doctorUserA.getId())).thenReturn(Optional.of(preliminaryDoctorA));

        DoctorRequest reqNoAssignment = DoctorRequest.builder()
                .accountId(doctorUserA.getId())
                .hospitalId(hospitalA.getId())
                .departmentId(deptCardiologyA.getId())
                .specialization("Cardiology")
                .qualification("MD")
                .experience(5)
                .consultationFee(new BigDecimal("500"))
                .licenseNumber("LIC-12345")
                .build();

        doctorMockMvc.perform(post("/api/doctors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(reqNoAssignment)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message")
                        .value("Your department has not yet been assigned by the hospital administrator. Please contact the Admin."));

        // Case B: Assigned Cardiology, tries to submit Neurology (unassigned)
        preliminaryDoctorA.setHospital(hospitalA);
        preliminaryDoctorA.setAssignedDepartments(new LinkedHashSet<>(Set.of(deptCardiologyA)));

        DoctorRequest reqWrongDept = DoctorRequest.builder()
                .accountId(doctorUserA.getId())
                .hospitalId(hospitalA.getId())
                .departmentId(deptNeurologyA.getId())
                .specialization("Neurology")
                .qualification("DM")
                .experience(5)
                .consultationFee(new BigDecimal("600"))
                .licenseNumber("LIC-12345")
                .build();

        doctorMockMvc.perform(post("/api/doctors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(reqWrongDept)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message")
                        .value("Selected department is not assigned to you by the hospital administrator"));
    }

    @Test
    @DisplayName("9 & 10. Profile completion updates existing preliminary record without duplication; duplicate submission fails with 409")
    void testProfileCompletionUpdatesExistingAndPreventsDuplicate() throws Exception {
        preliminaryDoctorA.setHospital(hospitalA);
        preliminaryDoctorA.setAssignedDepartments(new LinkedHashSet<>(Set.of(deptCardiologyA)));

        setAuth(doctorUserA, "ROLE_DOCTOR");
        when(userService.findUserById(doctorUserA.getId())).thenReturn(doctorUserA);
        when(doctorRepo.findByAccountId(doctorUserA.getId())).thenReturn(Optional.of(preliminaryDoctorA));
        when(doctorRepo.existsByLicenseNumberAndIdNot("LIC-CARD-001", preliminaryDoctorA.getId())).thenReturn(false);
        when(doctorRepo.save(any(DoctorEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        DoctorRequest completionReq = DoctorRequest.builder()
                .accountId(doctorUserA.getId())
                .hospitalId(hospitalA.getId())
                .departmentId(deptCardiologyA.getId())
                .specialization("Cardiology")
                .qualification("MD, DM Cardiology")
                .experience(6)
                .consultationFee(new BigDecimal("800"))
                .licenseNumber("LIC-CARD-001")
                .build();

        doctorMockMvc.perform(post("/api/doctors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(completionReq)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(preliminaryDoctorA.getId().toString()))
                .andExpect(jsonPath("$.profileCompleted").value(true))
                .andExpect(jsonPath("$.onboardingStatus").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$.status").value("INACTIVE"))
                .andExpect(jsonPath("$.verificationStatus").value("PENDING"));

        // Duplicate submission should now be rejected with 409 Conflict
        doctorMockMvc.perform(post("/api/doctors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(completionReq)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Doctor profile already exists for this account"));
    }

    @Test
    @DisplayName("11. Unauthorized department assignment rejected for non-Admin, other-hospital Admin, and cross-hospital Doctor")
    void testUnauthorizedDepartmentAssignmentRejected() throws Exception {
        // Non-Admin (Doctor) calling service directly
        setAuth(doctorUserA, "ROLE_DOCTOR");
        AssignDoctorDepartmentsRequest req = AssignDoctorDepartmentsRequest.builder()
                .hospitalId(hospitalA.getId())
                .departmentIds(List.of(deptCardiologyA.getId()))
                .build();

        assertThrows(AccessDeniedException.class,
                () -> doctorService.assignDoctorDepartments(preliminaryDoctorA.getId(), req));

        // Admin A trying to assign Hospital B departments
        setAuth(adminUserA, "ROLE_ADMIN");
        when(tenantContextService.hasCurrentUserHospitalAccess(hospitalB.getId())).thenReturn(false);
        AssignDoctorDepartmentsRequest hospitalBReq = AssignDoctorDepartmentsRequest.builder()
                .hospitalId(hospitalB.getId())
                .departmentIds(List.of(deptOrthopedicsB.getId()))
                .build();

        adminMockMvc.perform(put("/api/admin/doctors/{id}/assign-departments", preliminaryDoctorA.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(hospitalBReq)))
                .andExpect(status().isForbidden());

        // Admin A trying to hijack doctorB who belongs to Hospital B
        when(tenantContextService.hasCurrentUserHospitalAccess(hospitalA.getId())).thenReturn(true);
        when(doctorRepo.findById(doctorB.getId())).thenReturn(Optional.of(doctorB));

        adminMockMvc.perform(put("/api/admin/doctors/{id}/assign-departments", doctorB.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("12. Admin approval requires completed profile; unapproved doctor blocked from clinical queue; doctor cannot self-activate")
    void testApprovalWorkflowAndRestrictedOperations() throws Exception {
        // Cannot approve incomplete doctor
        setAuth(adminUserA, "ROLE_ADMIN");
        preliminaryDoctorA.setHospital(hospitalA);
        preliminaryDoctorA.setDepartment(deptCardiologyA);
        preliminaryDoctorA.setProfileCompleted(false);

        when(doctorRepo.findById(preliminaryDoctorA.getId())).thenReturn(Optional.of(preliminaryDoctorA));
        when(tenantContextService.hasCurrentUserHospitalAccess(hospitalA.getId())).thenReturn(true);

        DoctorVerificationRequest approveReq = DoctorVerificationRequest.builder()
                .verificationStatus(DoctorEntity.VerificationStatus.APPROVED)
                .licenseVerified(true)
                .degreeVerified(true)
                .specializationVerified(true)
                .build();

        adminMockMvc.perform(put("/api/admin/doctors/{id}/verification", preliminaryDoctorA.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(approveReq)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message")
                        .value("Doctor cannot be verified/approved until their professional details (specialization and license) are saved"));

        // Unapproved doctor blocked from restricted clinical queue operations
        preliminaryDoctorA.setProfileCompleted(true);
        preliminaryDoctorA.setSpecialization("Cardiology");
        preliminaryDoctorA.setQualification("MD");
        preliminaryDoctorA.setLicenseNumber("LIC-CARD-001");
        preliminaryDoctorA.setVerificationStatus(DoctorEntity.VerificationStatus.PENDING);
        preliminaryDoctorA.setStatus(DoctorEntity.DoctorStatus.INACTIVE);

        setAuth(doctorUserA, "ROLE_DOCTOR");
        when(doctorRepo.findByAccountId(doctorUserA.getId())).thenReturn(Optional.of(preliminaryDoctorA));
        assertThrows(AccessDeniedException.class, () -> queueService.callNext(preliminaryDoctorA.getId()));

        // Doctor cannot self-activate via updateDoctor or switch to unassigned department
        preliminaryDoctorA.setAssignedDepartments(new LinkedHashSet<>(Set.of(deptCardiologyA)));
        when(doctorRepo.save(any(DoctorEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        DoctorRequest selfUpdateReq = DoctorRequest.builder()
                .accountId(doctorUserA.getId())
                .hospitalId(hospitalA.getId())
                .departmentId(deptCardiologyA.getId())
                .specialization("Cardiology")
                .qualification("MD")
                .experience(7)
                .consultationFee(new BigDecimal("900"))
                .licenseNumber("LIC-CARD-001")
                .status(DoctorEntity.DoctorStatus.ACTIVE)
                .build();

        doctorMockMvc.perform(put("/api/doctors/{id}", preliminaryDoctorA.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(selfUpdateReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INACTIVE"));

        // Admin approves completed doctor -> ACTIVE & APPROVED
        setAuth(adminUserA, "ROLE_ADMIN");
        adminMockMvc.perform(put("/api/admin/doctors/{id}/verification", preliminaryDoctorA.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(approveReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verificationStatus").value("APPROVED"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.onboardingStatus").value("APPROVED"));
    }

    @Test
    @DisplayName("13. Non-existent doctor verification returns 400 without fabrication; unblocking incomplete doctor keeps INACTIVE")
    void testNoFakeDoctorFabricationAndUnblockPreservesInactive() throws Exception {
        setAuth(adminUserA, "ROLE_ADMIN");
        UUID missingDoctorId = UUID.randomUUID();
        when(doctorRepo.findById(missingDoctorId)).thenReturn(Optional.empty());
        when(doctorRepo.findByAccountId(missingDoctorId)).thenReturn(Optional.empty());

        DoctorVerificationRequest approveReq = DoctorVerificationRequest.builder()
                .verificationStatus(DoctorEntity.VerificationStatus.APPROVED)
                .licenseVerified(true)
                .degreeVerified(true)
                .specializationVerified(true)
                .build();

        adminMockMvc.perform(put("/api/admin/doctors/{id}/verification", missingDoctorId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(approveReq)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Doctor not found"));
        verify(doctorRepo, never()).save(any(DoctorEntity.class));

        // Unblocking an incomplete/unapproved doctor must keep DoctorStatus.INACTIVE
        preliminaryDoctorA.setHospital(hospitalA);
        preliminaryDoctorA.setProfileCompleted(false);
        preliminaryDoctorA.setVerificationStatus(DoctorEntity.VerificationStatus.PENDING);
        preliminaryDoctorA.setStatus(DoctorEntity.DoctorStatus.SUSPENDED);

        when(tenantContextService.getCurrentUserHospitalIds()).thenReturn(List.of(hospitalA.getId()));
        when(userService.existsByIdAndHospitalId(doctorUserA.getId(), hospitalA.getId())).thenReturn(true);
        when(hospitalService.findHospitalById(hospitalA.getId())).thenReturn(hospitalA);
        when(userService.findUserById(doctorUserA.getId())).thenReturn(doctorUserA);
        when(doctorRepo.findByAccountId(doctorUserA.getId())).thenReturn(Optional.of(preliminaryDoctorA));

        adminService.toggleUserBlock(doctorUserA.getId(), false, adminUserA.getId());
        assertEquals(DoctorEntity.DoctorStatus.INACTIVE, preliminaryDoctorA.getStatus());
    }

    @Test
    @DisplayName("14. Affiliation rules: incomplete/unapproved doctors and inactive departments rejected; approval avoids duplicate affiliation")
    void testAffiliationOnboardingGuardsAndNoDuplicates() {
        // Incomplete/unapproved doctor cannot submit affiliation request
        setAuth(doctorUserA, "ROLE_DOCTOR");
        preliminaryDoctorA.setHospital(hospitalA);
        preliminaryDoctorA.setProfileCompleted(false);
        preliminaryDoctorA.setVerificationStatus(DoctorEntity.VerificationStatus.PENDING);
        preliminaryDoctorA.setStatus(DoctorEntity.DoctorStatus.INACTIVE);
        when(doctorRepo.findByAccountId(doctorUserA.getId())).thenReturn(Optional.of(preliminaryDoctorA));

        DoctorAffiliationApplicationRequest incompleteReq = DoctorAffiliationApplicationRequest.builder()
                .hospitalId(hospitalB.getId())
                .departmentId(deptOrthopedicsB.getId())
                .reason("Cross coverage")
                .build();

        assertThrows(AccessDeniedException.class,
                () -> realAffiliationService.submitAffiliationRequest(incompleteReq));

        // Approved active doctor cannot request an inactive department
        preliminaryDoctorA.setProfileCompleted(true);
        preliminaryDoctorA.setVerificationStatus(DoctorEntity.VerificationStatus.APPROVED);
        preliminaryDoctorA.setStatus(DoctorEntity.DoctorStatus.ACTIVE);
        when(hospitalService.findHospitalById(hospitalA.getId())).thenReturn(hospitalA);
        when(tenantContextService.hasCurrentUserHospitalAccess(hospitalA.getId())).thenReturn(true);
        when(departmentRepo.findById(deptInactiveA.getId())).thenReturn(Optional.of(deptInactiveA));

        DoctorAffiliationApplicationRequest inactiveDeptReq = DoctorAffiliationApplicationRequest.builder()
                .hospitalId(hospitalA.getId())
                .departmentId(deptInactiveA.getId())
                .reason("Extra clinic")
                .build();

        assertThrows(IllegalArgumentException.class,
                () -> realAffiliationService.submitAffiliationRequest(inactiveDeptReq));

        // Approving affiliation request updates existing affiliation instead of creating duplicate
        setAuth(adminUserA, "ROLE_ADMIN");
        DoctorAffiliationRequestEntity pendingReq = DoctorAffiliationRequestEntity.builder()
                .id(UUID.randomUUID())
                .doctor(preliminaryDoctorA)
                .targetHospital(hospitalA)
                .targetDepartment(deptNeurologyA)
                .status(DoctorAffiliationRequestEntity.RequestStatus.PENDING)
                .build();
        DoctorHospitalAffiliationEntity existingAff = DoctorHospitalAffiliationEntity.builder()
                .id(UUID.randomUUID())
                .doctor(preliminaryDoctorA)
                .hospital(hospitalA)
                .department(deptCardiologyA)
                .status(DoctorHospitalAffiliationEntity.AffiliationStatus.INACTIVE)
                .activeDuty(false)
                .build();

        when(affiliationRequestService.findById(pendingReq.getId())).thenReturn(Optional.of(pendingReq));
        when(adminRepo.existsByAccountIdAndHospitalId(adminUserA.getId(), hospitalA.getId())).thenReturn(true);
        when(affiliationRepo.findByDoctorIdAndHospitalId(preliminaryDoctorA.getId(), hospitalA.getId()))
                .thenReturn(Optional.of(existingAff));
        when(affiliationRepo.save(any(DoctorHospitalAffiliationEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(affiliationRequestService.save(any(DoctorAffiliationRequestEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        ReviewAffiliationRequest approveAff = ReviewAffiliationRequest.builder()
                .approved(true)
                .adminNotes("Approved")
                .build();

        realAffiliationService.reviewAffiliationRequest(pendingReq.getId(), approveAff);

        ArgumentCaptor<DoctorHospitalAffiliationEntity> affCaptor =
                ArgumentCaptor.forClass(DoctorHospitalAffiliationEntity.class);
        verify(affiliationRepo).save(affCaptor.capture());
        assertEquals(existingAff.getId(), affCaptor.getValue().getId());
        assertEquals(deptNeurologyA.getId(), affCaptor.getValue().getDepartment().getId());
        assertEquals(DoctorHospitalAffiliationEntity.AffiliationStatus.ACTIVE, affCaptor.getValue().getStatus());
    }
}
