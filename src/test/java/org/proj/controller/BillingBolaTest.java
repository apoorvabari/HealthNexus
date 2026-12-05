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
import org.proj.repository.BillingRepo;
import org.proj.service.*;
import org.proj.service.impl.BillingServiceImpl;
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

import java.math.BigDecimal;
import java.util.Collections;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
public class BillingBolaTest {

    private MockMvc mockMvc;

    @Mock
    private BillingRepo billingRepo;

    @Mock
    private AppointmentService appointmentService;

    @Mock
    private NotificationService notificationService;

    @Mock
    private PatientService patientService;

    @Mock
    private TenantContextService tenantContextService;

    @InjectMocks
    private BillingServiceImpl billingService;

    private BillingController billingController;

    private UUID apptBId = UUID.randomUUID();
    private UUID billingBId = UUID.randomUUID();

    private UserEntity accPatientA;
    private UserEntity accDoctorA;
    private UserEntity accAdminA;
    
    private UserEntity accPatientB;
    private UserEntity accDoctorB;
    private UserEntity accRecA;

    private BillingEntity billingB;
    private AppointmentEntity apptB;
    private HospitalEntity hospitalA;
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
        billingController = new BillingController();
        ReflectionTestUtils.setField(billingController, "billingService", billingService);

        mockMvc = MockMvcBuilders.standaloneSetup(billingController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        RoleEntity rolePatient = RoleEntity.builder().roleName("PATIENT").build();
        RoleEntity roleDoctor = RoleEntity.builder().roleName("DOCTOR").build();
        RoleEntity roleRec = RoleEntity.builder().roleName("RECEPTIONIST").build();
        RoleEntity roleAdmin = RoleEntity.builder().roleName("ADMIN").build();

        accPatientA = UserEntity.builder().id(UUID.randomUUID()).email("pata@test.com").role(rolePatient).build();
        accDoctorA = UserEntity.builder().id(UUID.randomUUID()).email("doca@test.com").role(roleDoctor).build();
        accRecA = UserEntity.builder().id(UUID.randomUUID()).email("reca@test.com").role(roleRec).build();
        accAdminA = UserEntity.builder().id(UUID.randomUUID()).email("admina@test.com").role(roleAdmin).build();

        accPatientB = UserEntity.builder().id(UUID.randomUUID()).email("patb@test.com").role(rolePatient).build();
        accDoctorB = UserEntity.builder().id(UUID.randomUUID()).email("docb@test.com").role(roleDoctor).build();

        hospitalA = HospitalEntity.builder().id(UUID.randomUUID()).hospitalName("Hospital A").build();
        hospitalB = HospitalEntity.builder().id(UUID.randomUUID()).hospitalName("Hospital B").build();

        PatientEntity patB = PatientEntity.builder().id(UUID.randomUUID()).account(accPatientB).build();
        DoctorEntity docB = DoctorEntity.builder().id(UUID.randomUUID()).account(accDoctorB).consultationFee(new BigDecimal("500.00")).build();

        apptB = AppointmentEntity.builder()
                .id(apptBId)
                .patient(patB)
                .doctor(docB)
                .hospital(hospitalB)
                .appointmentStatus(AppointmentEntity.AppointmentStatus.COMPLETED)
                .build();

        billingB = BillingEntity.builder()
                .id(billingBId)
                .patient(patB)
                .appointment(apptB)
                .amount(new BigDecimal("500.00"))
                .paymentStatus(BillingEntity.PaymentStatus.PENDING)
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
    @DisplayName("Patient A -> GET Patient B's Bill (Expected: 403)")
    public void testPatientA_GetBillingB() throws Exception {
        setSecurityContext(accPatientA, "ROLE_PATIENT");
        when(tenantContextService.getCurrentUserHospitalId()).thenReturn(hospitalB.getId());
        when(billingRepo.findByIdAndAppointmentHospitalId(billingBId, hospitalB.getId()))
                .thenReturn(Optional.of(billingB));

        mockMvc.perform(get("/api/billing/{id}", billingBId))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Patient A -> PAY Patient B's Bill (Expected: 403)")
    public void testPatientA_PayBillingB() throws Exception {
        setSecurityContext(accPatientA, "ROLE_PATIENT");
        when(tenantContextService.getCurrentUserHospitalId()).thenReturn(hospitalB.getId());
        when(billingRepo.findByIdAndAppointmentHospitalId(billingBId, hospitalB.getId()))
                .thenReturn(Optional.of(billingB));

        String json = "{\"paymentMethod\": \"CARD\"}";

        mockMvc.perform(post("/api/billing/{id}/pay", billingBId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Doctor A -> GET Doctor B's Bill (Expected: 403)")
    public void testDoctorA_GetBillingB() throws Exception {
        setSecurityContext(accDoctorA, "ROLE_DOCTOR");
        when(tenantContextService.getCurrentUserHospitalId()).thenReturn(hospitalB.getId());
        when(billingRepo.findByIdAndAppointmentHospitalId(billingBId, hospitalB.getId()))
                .thenReturn(Optional.of(billingB));

        mockMvc.perform(get("/api/billing/{id}", billingBId))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Doctor A -> GENERATE Invoice for Doctor B's Appointment (Expected: 403)")
    public void testDoctorA_GenerateInvoiceForApptB() throws Exception {
        setSecurityContext(accDoctorA, "ROLE_DOCTOR");
        when(appointmentService.findAppointmentById(apptBId)).thenReturn(apptB);

        String json = "{\"appointmentId\": \"" + apptBId + "\"}";

        mockMvc.perform(post("/api/billing/generate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Receptionist A (Hospital A) -> GET Patient B's Bill in Hospital B (Expected: 403)")
    public void testReceptionistA_GetBillingBHospitalB_403() throws Exception {
        setSecurityContext(accRecA, "ROLE_RECEPTIONIST");
        when(tenantContextService.getCurrentUserHospitalId()).thenReturn(hospitalA.getId());
        when(billingRepo.findByIdAndAppointmentHospitalId(billingBId, hospitalA.getId()))
                .thenReturn(Optional.empty());
        when(billingRepo.existsById(billingBId)).thenReturn(true);

        mockMvc.perform(get("/api/billing/{id}", billingBId))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Receptionist B (Hospital B) -> GET Patient B's Bill in Hospital B (Expected: 200)")
    public void testReceptionistB_GetBillingBHospitalB_200() throws Exception {
        setSecurityContext(accRecA, "ROLE_RECEPTIONIST"); // Re-using rec A but making them hospital B
        when(tenantContextService.getCurrentUserHospitalId()).thenReturn(hospitalB.getId());
        when(billingRepo.findByIdAndAppointmentHospitalId(billingBId, hospitalB.getId()))
                .thenReturn(Optional.of(billingB));

        mockMvc.perform(get("/api/billing/{id}", billingBId))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("Admin A (Hospital A) -> GET Patient B's Bill in Hospital B (Expected: 403)")
    public void testAdminA_GetBillingBHospitalB_403() throws Exception {
        setSecurityContext(accAdminA, "ROLE_ADMIN");
        when(tenantContextService.getCurrentUserHospitalId()).thenReturn(hospitalA.getId());
        when(billingRepo.findByIdAndAppointmentHospitalId(billingBId, hospitalA.getId()))
                .thenReturn(Optional.empty());
        when(billingRepo.existsById(billingBId)).thenReturn(true);

        mockMvc.perform(get("/api/billing/{id}", billingBId))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Admin B (Hospital B) -> GET Patient B's Bill in Hospital B (Expected: 200)")
    public void testAdminB_GetBillingBHospitalB_200() throws Exception {
        setSecurityContext(accAdminA, "ROLE_ADMIN"); // Reusing admin A but making them hospital B
        when(tenantContextService.getCurrentUserHospitalId()).thenReturn(hospitalB.getId());
        when(billingRepo.findByIdAndAppointmentHospitalId(billingBId, hospitalB.getId()))
                .thenReturn(Optional.of(billingB));

        mockMvc.perform(get("/api/billing/{id}", billingBId))
                .andExpect(status().isOk());
    }
}
