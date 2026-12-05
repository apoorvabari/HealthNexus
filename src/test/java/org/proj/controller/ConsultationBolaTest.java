package org.proj.controller;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.proj.entity.*;
import org.proj.repository.ConsultationRepo;
import org.proj.service.*;
import org.proj.service.impl.ConsultationServiceImpl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;

import java.util.Collections;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
public class ConsultationBolaTest {

    private MockMvc mockMvc;

    @Mock
    private ConsultationRepo consultationRepo;

    @Mock
    private MedicalRecordService medicalRecordService;

    @Mock
    private AppointmentService appointmentService;

    @Mock
    private NotificationService notificationService;

    @Mock
    private TenantContextService tenantContextService;

    @InjectMocks
    private ConsultationServiceImpl consultationService;

    private ConsultationController consultationController;

    private UUID apptBId = UUID.randomUUID();
    private UUID consultationBId = UUID.randomUUID();

    private UserEntity accPatientA;
    private UserEntity accDoctorA;
    
    private UserEntity accPatientB;
    private UserEntity accDoctorB;

    private ConsultationEntity consultationB;
    private AppointmentEntity apptB;
    private HospitalEntity hospitalB;

    @ControllerAdvice
    static class GlobalExceptionHandler {
        @ExceptionHandler(AccessDeniedException.class)
        public ResponseEntity<String> handleAccessDenied(AccessDeniedException ex) {
            return new ResponseEntity<>(ex.getMessage(), HttpStatus.FORBIDDEN);
        }
        @ExceptionHandler(IllegalArgumentException.class)
        public ResponseEntity<String> handleIllegalArgument(IllegalArgumentException ex) {
            return new ResponseEntity<>(ex.getMessage(), HttpStatus.NOT_FOUND);
        }
    }

    @BeforeEach
    public void setup() {
        consultationController = new ConsultationController();
        ReflectionTestUtils.setField(consultationController, "consultationService", consultationService);

        mockMvc = MockMvcBuilders.standaloneSetup(consultationController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        RoleEntity rolePatient = RoleEntity.builder().roleName("PATIENT").build();
        RoleEntity roleDoctor = RoleEntity.builder().roleName("DOCTOR").build();

        accPatientA = UserEntity.builder().id(UUID.randomUUID()).email("pata@test.com").role(rolePatient).build();
        accDoctorA = UserEntity.builder().id(UUID.randomUUID()).email("doca@test.com").role(roleDoctor).build();

        accPatientB = UserEntity.builder().id(UUID.randomUUID()).email("patb@test.com").role(rolePatient).build();
        accDoctorB = UserEntity.builder().id(UUID.randomUUID()).email("docb@test.com").role(roleDoctor).build();

        hospitalB = HospitalEntity.builder().id(UUID.randomUUID()).hospitalName("Hospital B").build();
        DepartmentEntity deptB = DepartmentEntity.builder().id(UUID.randomUUID()).hospital(hospitalB).build();

        PatientEntity patB = PatientEntity.builder().id(UUID.randomUUID()).account(accPatientB).hospital(hospitalB).build();
        DoctorEntity docB = DoctorEntity.builder().id(UUID.randomUUID()).account(accDoctorB).hospital(hospitalB).build();

        apptB = AppointmentEntity.builder()
                .id(apptBId)
                .patient(patB)
                .doctor(docB)
                .hospital(hospitalB)
                .department(deptB)
                .appointmentType(AppointmentEntity.AppointmentType.ONLINE)
                .appointmentStatus(AppointmentEntity.AppointmentStatus.SCHEDULED)
                .build();

        consultationB = ConsultationEntity.builder()
                .id(consultationBId)
                .patient(patB)
                .doctor(docB)
                .appointment(apptB)
                .status(ConsultationEntity.ConsultationStatus.STARTED)
                .build();
    }

    @AfterEach
    public void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private void setSecurityContext(UserEntity user, String role) {
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                user, null, Collections.singletonList(new SimpleGrantedAuthority(role)));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @Test
    @DisplayName("Patient A -> GET Consultation B (Expected: 403)")
    public void testPatientA_GetConsultationB() throws Exception {
        setSecurityContext(accPatientA, "ROLE_PATIENT");
        when(tenantContextService.getCurrentUserHospitalId()).thenReturn(hospitalB.getId());
        when(consultationRepo.findByIdAndAppointmentHospitalId(consultationBId, hospitalB.getId()))
                .thenReturn(Optional.of(consultationB));

        mockMvc.perform(get("/api/consultations/{id}", consultationBId))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Doctor A -> GET Consultation B (Expected: 403)")
    public void testDoctorA_GetConsultationB() throws Exception {
        setSecurityContext(accDoctorA, "ROLE_DOCTOR");
        when(tenantContextService.getCurrentUserHospitalId()).thenReturn(hospitalB.getId());
        when(consultationRepo.findByIdAndAppointmentHospitalId(consultationBId, hospitalB.getId()))
                .thenReturn(Optional.of(consultationB));

        mockMvc.perform(get("/api/consultations/{id}", consultationBId))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Doctor A -> START Consultation for Appointment B (Expected: 403)")
    public void testDoctorA_StartConsultationB() throws Exception {
        setSecurityContext(accDoctorA, "ROLE_DOCTOR");
        when(tenantContextService.getCurrentUserHospitalId()).thenReturn(hospitalB.getId());
        when(appointmentService.findAppointmentById(apptBId)).thenReturn(apptB);

        String json = "{\"appointmentId\": \"" + apptBId + "\", \"remarks\": \"Test\"}";

        mockMvc.perform(post("/api/consultations/start")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Doctor A -> SAVE VISIT for Consultation B (Expected: 403)")
    public void testDoctorA_SaveVisitConsultationB() throws Exception {
        setSecurityContext(accDoctorA, "ROLE_DOCTOR");
        when(tenantContextService.getCurrentUserHospitalId()).thenReturn(hospitalB.getId());
        when(consultationRepo.findByIdAndAppointmentHospitalId(consultationBId, hospitalB.getId()))
                .thenReturn(Optional.of(consultationB));

        String json = "{\"remarks\": \"Updated remarks\"}";

        mockMvc.perform(put("/api/consultations/{id}/visit", consultationBId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Doctor A -> COMPLETE Consultation B (Expected: 403)")
    public void testDoctorA_CompleteConsultationB() throws Exception {
        setSecurityContext(accDoctorA, "ROLE_DOCTOR");
        when(tenantContextService.getCurrentUserHospitalId()).thenReturn(hospitalB.getId());
        when(consultationRepo.findByIdAndAppointmentHospitalId(consultationBId, hospitalB.getId()))
                .thenReturn(Optional.of(consultationB));

        mockMvc.perform(post("/api/consultations/{id}/complete", consultationBId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
    }
}
