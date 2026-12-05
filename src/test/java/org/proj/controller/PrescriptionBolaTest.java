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
import org.proj.mapper.PrescriptionMapper;
import org.proj.repository.PrescriptionRepo;
import org.proj.service.*;
import org.proj.service.impl.PrescriptionServiceImpl;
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
public class PrescriptionBolaTest {

    private MockMvc mockMvc;

    @Mock
    private PrescriptionRepo prescriptionRepo;

    @Mock
    private AppointmentService appointmentService;

    @Mock
    private MedicalRecordService medicalRecordService;

    @Mock
    private PatientService patientService;

    @Mock
    private DoctorService doctorService;

    @Mock
    private PrescriptionMapper prescriptionMapper;

    @Mock
    private NotificationService notificationService;

    @Mock
    private TenantContextService tenantContextService;

    @Mock
    private PatientConsentService patientConsentService;

    @InjectMocks
    private PrescriptionServiceImpl prescriptionService;

    private PrescriptionController prescriptionController;

    private UUID patientBId = UUID.randomUUID();
    
    private UUID doctorAId = UUID.randomUUID();
    private UUID doctorBId = UUID.randomUUID();

    private UUID apptBId = UUID.randomUUID();
    private UUID prescriptionBId = UUID.randomUUID();

    private UserEntity accPatientA;
    private UserEntity accPatientB;
    private UserEntity accDoctorA;
    private UserEntity accDoctorB;

    private PatientEntity patB;

    private DoctorEntity docA;
    private DoctorEntity docB;

    private AppointmentEntity apptB;
    private PrescriptionEntity prescriptionB;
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
        prescriptionController = new PrescriptionController();
        ReflectionTestUtils.setField(prescriptionController, "prescriptionService", prescriptionService);

        mockMvc = MockMvcBuilders.standaloneSetup(prescriptionController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        RoleEntity rolePatient = RoleEntity.builder().roleName("PATIENT").build();
        RoleEntity roleDoctor = RoleEntity.builder().roleName("DOCTOR").build();

        accPatientA = UserEntity.builder().id(UUID.randomUUID()).email("pata@test.com").role(rolePatient).build();
        accPatientB = UserEntity.builder().id(UUID.randomUUID()).email("patb@test.com").role(rolePatient).build();
        accDoctorA = UserEntity.builder().id(UUID.randomUUID()).email("doca@test.com").role(roleDoctor).build();
        accDoctorB = UserEntity.builder().id(UUID.randomUUID()).email("docb@test.com").role(roleDoctor).build();

        hospitalB = HospitalEntity.builder().id(UUID.randomUUID()).hospitalName("Hospital B").build();
        DepartmentEntity deptB = DepartmentEntity.builder().id(UUID.randomUUID()).hospital(hospitalB).build();

        patB = PatientEntity.builder().id(patientBId).account(accPatientB).hospital(hospitalB).build();

        docA = DoctorEntity.builder().id(doctorAId).account(accDoctorA).hospital(hospitalB).build();
        docB = DoctorEntity.builder().id(doctorBId).account(accDoctorB).hospital(hospitalB).build();

        apptB = AppointmentEntity.builder()
                .id(apptBId)
                .patient(patB)
                .doctor(docB)
                .hospital(hospitalB)
                .department(deptB)
                .appointmentStatus(AppointmentEntity.AppointmentStatus.IN_PROGRESS)
                .build();

        prescriptionB = PrescriptionEntity.builder()
                .id(prescriptionBId)
                .patient(patB)
                .doctor(docB)
                .appointment(apptB)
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
    @DisplayName("Patient A -> GET Prescription B by ID (Expected: 403)")
    public void testPatientA_GetPrescriptionB() throws Exception {
        setSecurityContext(accPatientA, "ROLE_PATIENT");
        when(tenantContextService.getCurrentUserHospitalId()).thenReturn(hospitalB.getId());
        when(prescriptionRepo.findByIdAndAppointmentHospitalId(prescriptionBId, hospitalB.getId()))
                .thenReturn(Optional.of(prescriptionB));

        mockMvc.perform(get("/api/prescriptions/{id}", prescriptionBId))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Patient A -> GET Patient B Prescriptions List (Expected: 403)")
    public void testPatientA_GetPatientBPrescriptions() throws Exception {
        setSecurityContext(accPatientA, "ROLE_PATIENT");
        when(tenantContextService.getCurrentUserHospitalId()).thenReturn(hospitalB.getId());
        when(patientService.findPatientById(patientBId)).thenReturn(patB);

        mockMvc.perform(get("/api/prescriptions/patient/{patientId}", patientBId))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Doctor A -> GET Prescription B of Doctor B (Expected: 403)")
    public void testDoctorA_GetPrescriptionB() throws Exception {
        setSecurityContext(accDoctorA, "ROLE_DOCTOR");
        when(tenantContextService.getCurrentUserHospitalId()).thenReturn(hospitalB.getId());
        when(prescriptionRepo.findByIdAndAppointmentHospitalId(prescriptionBId, hospitalB.getId()))
                .thenReturn(Optional.of(prescriptionB));

        mockMvc.perform(get("/api/prescriptions/{id}", prescriptionBId))
                .andExpect(status().isForbidden());
    }
    
    @Test
    @DisplayName("Doctor A -> CREATE Prescription for Doctor B's Appointment (Expected: 403)")
    public void testDoctorA_CreatePrescriptionForDoctorB() throws Exception {
        setSecurityContext(accDoctorA, "ROLE_DOCTOR");
        when(tenantContextService.getCurrentUserHospitalId()).thenReturn(hospitalB.getId());
        when(appointmentService.findAppointmentById(apptBId)).thenReturn(apptB);
        when(prescriptionRepo.findByAppointmentId(apptBId)).thenReturn(Collections.emptyList());
        when(doctorService.findDoctorEntityByAccountId(accDoctorA.getId())).thenReturn(Optional.of(docA));
        
        String jsonBody = "{"
                + "\"appointmentId\":\"" + apptBId + "\","
                + "\"notes\":\"Some notes\","
                + "\"medicines\": [{\"medicineName\": \"Paracetamol\", \"dosage\": \"500mg\", \"frequency\": \"1\", \"duration\": \"1\"}]"
                + "}";

        mockMvc.perform(post("/api/prescriptions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonBody))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Patient A -> UPDATE Prescription B (Expected: 403 Forbidden)")
    public void testUpdatePrescription_ForbiddenForPatient() throws Exception {
        setSecurityContext(accPatientA, "ROLE_PATIENT");
        when(tenantContextService.getCurrentUserHospitalId()).thenReturn(hospitalB.getId());
        when(prescriptionRepo.findByIdAndAppointmentHospitalId(prescriptionBId, hospitalB.getId()))
                .thenReturn(Optional.of(prescriptionB));

        String jsonBody = "{"
                + "\"appointmentId\":\"" + apptBId + "\","
                + "\"medicines\": [{\"medicineName\": \"Paracetamol\", \"dosage\": \"500mg\", \"frequency\": \"1\", \"duration\": \"1\"}]"
                + "}";

        mockMvc.perform(put("/api/prescriptions/{id}", prescriptionBId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(jsonBody))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Patient A -> DELETE Prescription B (Expected: 405 Method Not Allowed)")
    public void testDeletePrescription_MethodNotAllowed() throws Exception {
        setSecurityContext(accPatientA, "ROLE_PATIENT");
        
        mockMvc.perform(delete("/api/prescriptions/{id}", prescriptionBId))
                .andExpect(status().isMethodNotAllowed());
    }
}
