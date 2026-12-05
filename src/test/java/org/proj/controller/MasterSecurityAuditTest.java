package org.proj.controller;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.proj.dto.CaptchaResponse;
import org.proj.dto.LoginRequest;
import org.proj.entity.HospitalEntity;
import org.proj.entity.RoleEntity;
import org.proj.entity.UserEntity;
import org.proj.exception.GlobalExceptionHandler;
import org.proj.mapper.HospitalMapper;
import org.proj.mapper.UserMapper;
import org.proj.repository.AdminRepo;
import org.proj.repository.DoctorRepo;
import org.proj.repository.EmailVerificationTokenRepo;
import org.proj.repository.HospitalRepo;
import org.proj.repository.PasswordResetTokenRepo;
import org.proj.repository.RoleRepo;
import org.proj.repository.UserRepo;
import org.proj.security.JwtAuthFilter;
import org.proj.security.JwtUtil;
import org.proj.service.EmailService;
import org.proj.service.TenantContextService;
import org.proj.service.impl.HospitalServiceImpl;
import org.proj.service.impl.UserServiceImpl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class MasterSecurityAuditTest {

    @Mock private UserRepo userRepo;
    @Mock private RoleRepo roleRepo;
    @Mock private PasswordResetTokenRepo passwordResetTokenRepo;
    @Mock private EmailVerificationTokenRepo emailVerificationTokenRepo;
    @Mock private EmailService emailService;
    @Mock private TenantContextService tenantContextService;
    @Mock private DoctorRepo doctorRepo;
    @Mock private AuthenticationManager authenticationManager;
    @Mock private JwtUtil jwtUtil;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private HospitalRepo hospitalRepo;
    @Mock private AdminRepo adminRepo;
    @Mock private UserDetailsService userDetailsService;
    @Mock private FilterChain filterChain;

    private UserServiceImpl userService;
    private HospitalServiceImpl hospitalService;
    private JwtAuthFilter jwtAuthFilter;
    private GlobalExceptionHandler exceptionHandler;

    @BeforeEach
    void setUp() {
        userService = new UserServiceImpl();
        ReflectionTestUtils.setField(userService, "userRepository", userRepo);
        ReflectionTestUtils.setField(userService, "roleRepository", roleRepo);
        ReflectionTestUtils.setField(userService, "userMapper", new UserMapper());
        ReflectionTestUtils.setField(userService, "authenticationManager", authenticationManager);
        ReflectionTestUtils.setField(userService, "jwtUtil", jwtUtil);
        ReflectionTestUtils.setField(userService, "passwordEncoder", passwordEncoder);
        ReflectionTestUtils.setField(userService, "passwordResetTokenRepository", passwordResetTokenRepo);
        ReflectionTestUtils.setField(userService, "emailVerificationTokenRepository", emailVerificationTokenRepo);
        ReflectionTestUtils.setField(userService, "emailService", emailService);
        ReflectionTestUtils.setField(userService, "tenantContextService", tenantContextService);
        ReflectionTestUtils.setField(userService, "doctorRepository", doctorRepo);

        hospitalService = new HospitalServiceImpl(
                hospitalRepo,
                new HospitalMapper(),
                tenantContextService,
                adminRepo
        );

        jwtAuthFilter = new JwtAuthFilter();
        ReflectionTestUtils.setField(jwtAuthFilter, "jwtUtil", jwtUtil);
        ReflectionTestUtils.setField(jwtAuthFilter, "userDetailsService", userDetailsService);

        exceptionHandler = new GlobalExceptionHandler();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("1. Login strictly rejects unverified accounts with DisabledException (no CAPTCHA bypass) and register rejects invalid CAPTCHA")
    void testCaptchaBypassBlocked() {
        RoleEntity doctorRole = RoleEntity.builder().roleName("DOCTOR").build();
        UserEntity unverifiedDoctor = UserEntity.builder()
                .id(UUID.randomUUID())
                .email("unverified@doctor.com")
                .password("HASHED")
                .role(doctorRole)
                .isActive(true)
                .isDeleted(false)
                .isEmailVerified(false)
                .build();

        when(userRepo.findByEmail("unverified@doctor.com")).thenReturn(Optional.of(unverifiedDoctor));
        when(authenticationManager.authenticate(any()))
                .thenReturn(new UsernamePasswordAuthenticationToken(
                        unverifiedDoctor, null, unverifiedDoctor.getAuthorities()));

        CaptchaResponse challenge = userService.generateCaptcha();
        int correct = "+".equals(challenge.getOperator())
                ? challenge.getNum1() + challenge.getNum2()
                : challenge.getNum1() - challenge.getNum2();

        // Even with a valid solved CAPTCHA, login MUST NOT bypass email verification
        LoginRequest bypassAttempt = LoginRequest.builder()
                .email("unverified@doctor.com")
                .password("Pass@123")
                .captchaChallengeId(challenge.getCaptchaChallengeId())
                .captchaAnswer(String.valueOf(correct))
                .build();

        assertThrows(org.springframework.security.authentication.DisabledException.class,
                () -> userService.login(bypassAttempt));
        assertFalse(Boolean.TRUE.equals(unverifiedDoctor.getIsEmailVerified()));

        // Registration with fabricated or wrong CAPTCHA must also fail
        org.proj.dto.RegisterRequest badCaptchaReg = org.proj.dto.RegisterRequest.builder()
                .firstName("Test")
                .lastName("Doc")
                .email("new@doctor.com")
                .password("Valid@1234")
                .phoneNumber("9999999999")
                .role("DOCTOR")
                .captchaChallengeId("local-override")
                .captchaAnswer("42")
                .build();
        assertThrows(IllegalArgumentException.class, () -> userService.register(badCaptchaReg));
    }

    @Test
    @DisplayName("2. HospitalService.deleteHospital rejects Admin who does not manage target hospital")
    void testCrossHospitalDeleteRejectedForAdmin() {
        RoleEntity adminRole = RoleEntity.builder().roleName("ADMIN").build();
        UserEntity adminA = UserEntity.builder()
                .id(UUID.randomUUID())
                .email("admina@hospital.com")
                .role(adminRole)
                .isActive(true)
                .isDeleted(false)
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        adminA, null, Collections.singletonList(new SimpleGrantedAuthority("ROLE_ADMIN"))));

        UUID otherHospitalId = UUID.randomUUID();
        when(tenantContextService.hasCurrentUserHospitalAccess(otherHospitalId)).thenReturn(false);

        assertThrows(AccessDeniedException.class, () -> hospitalService.deleteHospital(otherHospitalId));
        verify(hospitalRepo, never()).save(any(HospitalEntity.class));
    }

    @Test
    @DisplayName("3. JwtAuthFilter rejects disabled/blocked user even if JWT signature is valid")
    void testJwtAuthFilterBlocksDisabledUser() throws Exception {
        RoleEntity doctorRole = RoleEntity.builder().roleName("DOCTOR").build();
        UserEntity blockedUser = UserEntity.builder()
                .id(UUID.randomUUID())
                .email("blocked@doctor.com")
                .role(doctorRole)
                .isActive(false)
                .isDeleted(false)
                .tokenVersion(0L)
                .build();

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer valid-jwt-token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        when(jwtUtil.extractUsername("valid-jwt-token")).thenReturn("blocked@doctor.com");
        when(userDetailsService.loadUserByUsername("blocked@doctor.com")).thenReturn(blockedUser);

        jwtAuthFilter.doFilter(request, response, filterChain);

        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verify(filterChain).doFilter(request, response);
    }

    @Test
    @DisplayName("4. Logout increments tokenVersion; resendTwoFactorOtp rejects blocked users")
    void testLogoutRevokesTokenAndResendOtpRejectsBlockedUser() {
        RoleEntity patientRole = RoleEntity.builder().roleName("PATIENT").build();
        UserEntity activeUser = UserEntity.builder()
                .id(UUID.randomUUID())
                .email("patient@health.com")
                .role(patientRole)
                .isActive(true)
                .isDeleted(false)
                .tokenVersion(2L)
                .build();

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        activeUser, null, Collections.singletonList(new SimpleGrantedAuthority("ROLE_PATIENT"))));
        when(userRepo.findById(activeUser.getId())).thenReturn(Optional.of(activeUser));

        userService.logout();
        assertEquals(3L, activeUser.getTokenVersion());
        verify(userRepo).save(activeUser);

        UserEntity blockedUser = UserEntity.builder()
                .id(UUID.randomUUID())
                .email("blocked@health.com")
                .role(patientRole)
                .isActive(false)
                .isDeleted(false)
                .twoFactorEnabled(true)
                .build();
        when(userRepo.findByEmail("blocked@health.com")).thenReturn(Optional.of(blockedUser));

        assertThrows(IllegalArgumentException.class, () -> userService.resendTwoFactorOtp("blocked@health.com"));
        verify(emailService, never()).sendTwoFactorOtpEmail(any(), any());
    }

    @Test
    @DisplayName("5. GlobalExceptionHandler hides raw RuntimeException details from client")
    void testGlobalExceptionHandlerHidesInternalErrorDetails() {
        RuntimeException internalEx = new RuntimeException("SQL syntax error near table users_secret_col");
        ResponseEntity<Map<String, Object>> res = exceptionHandler.handleRuntimeException(internalEx);

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, res.getStatusCode());
        assertNotNull(res.getBody());
        assertEquals("An internal server error occurred", res.getBody().get("message"));
    }

    @Test
    @DisplayName("6. deleteMyProfile soft-deletes user, revokes JWT tokenVersion, and deactivates doctor profile")
    void testDeleteMyProfileSoftDeletesAndRevokesToken() {
        RoleEntity doctorRole = RoleEntity.builder().roleName("DOCTOR").build();
        UUID userId = UUID.randomUUID();
        UserEntity doctorUser = UserEntity.builder()
                .id(userId)
                .email("selfdelete@doctor.com")
                .role(doctorRole)
                .isActive(true)
                .isDeleted(false)
                .tokenVersion(1L)
                .build();
        org.proj.entity.DoctorEntity doctorEntity = org.proj.entity.DoctorEntity.builder()
                .id(UUID.randomUUID())
                .account(doctorUser)
                .status(org.proj.entity.DoctorEntity.DoctorStatus.ACTIVE)
                .build();

        when(userRepo.findByEmail("selfdelete@doctor.com")).thenReturn(Optional.of(doctorUser));
        when(doctorRepo.findByAccountId(userId)).thenReturn(Optional.of(doctorEntity));

        userService.deleteMyProfile("selfdelete@doctor.com");

        assertTrue(Boolean.TRUE.equals(doctorUser.getIsDeleted()));
        assertFalse(Boolean.TRUE.equals(doctorUser.getIsActive()));
        assertEquals(2L, doctorUser.getTokenVersion());
        assertEquals(org.proj.entity.DoctorEntity.DoctorStatus.INACTIVE, doctorEntity.getStatus());
        verify(userRepo).save(doctorUser);
        verify(doctorRepo).save(doctorEntity);
    }

    @Test
    @DisplayName("7. Login returns generic BadCredentialsException message for both unknown email and wrong password")
    void testUserEnumerationPrevented() {
        when(userRepo.findByEmail("unknown@health.com")).thenReturn(Optional.empty());
        LoginRequest reqUnknown = LoginRequest.builder()
                .email("unknown@health.com")
                .password("AnyPass@123")
                .build();
        var ex1 = assertThrows(org.springframework.security.authentication.BadCredentialsException.class,
                () -> userService.login(reqUnknown));

        RoleEntity patientRole = RoleEntity.builder().roleName("PATIENT").build();
        UserEntity knownUser = UserEntity.builder()
                .id(UUID.randomUUID())
                .email("known@health.com")
                .password("HASHED")
                .role(patientRole)
                .isActive(true)
                .isDeleted(false)
                .isEmailVerified(true)
                .build();
        when(userRepo.findByEmail("known@health.com")).thenReturn(Optional.of(knownUser));
        when(authenticationManager.authenticate(any()))
                .thenThrow(new org.springframework.security.authentication.BadCredentialsException("Bad credentials"));

        LoginRequest reqWrongPw = LoginRequest.builder()
                .email("known@health.com")
                .password("WrongPass@123")
                .build();
        var ex2 = assertThrows(org.springframework.security.authentication.BadCredentialsException.class,
                () -> userService.login(reqWrongPw));

        assertEquals("Invalid email or password.", ex1.getMessage());
        assertEquals(ex1.getMessage(), ex2.getMessage());
    }

    @Test
    @DisplayName("8. Account locks after 5 consecutive failed logins; OTP locks after 5 wrong attempts")
    void testRateLimitLockoutAndOtpAttemptCap() {
        org.proj.security.AuthRateLimitService rateLimiter = new org.proj.security.AuthRateLimitService();
        ReflectionTestUtils.setField(userService, "authRateLimitService", rateLimiter);

        when(userRepo.findByEmail("target@health.com")).thenReturn(Optional.empty());
        LoginRequest attempt = LoginRequest.builder()
                .email("target@health.com")
                .password("Guess@123")
                .build();

        for (int i = 0; i < 5; i++) {
            assertThrows(org.springframework.security.authentication.BadCredentialsException.class,
                    () -> userService.login(attempt));
        }
        assertThrows(org.springframework.security.authentication.LockedException.class,
                () -> userService.login(attempt));

        // OTP attempt cap (max 5)
        RoleEntity patientRole = RoleEntity.builder().roleName("PATIENT").build();
        UserEntity otpUser = UserEntity.builder()
                .id(UUID.randomUUID())
                .email("otp@health.com")
                .role(patientRole)
                .isActive(true)
                .isDeleted(false)
                .twoFactorEnabled(true)
                .twoFactorOtp("0000000000000000000000000000000000000000000000000000000000000000")
                .twoFactorOtpExpiry(java.time.LocalDateTime.now().plusMinutes(5))
                .twoFactorAttempts(0)
                .build();
        when(userRepo.findByEmail("otp@health.com")).thenReturn(Optional.of(otpUser));

        org.proj.dto.TwoFactorVerifyRequest badOtp = org.proj.dto.TwoFactorVerifyRequest.builder()
                .email("otp@health.com")
                .otp("999999")
                .build();

        for (int i = 0; i < 5; i++) {
            assertThrows(IllegalArgumentException.class, () -> userService.verifyTwoFactor(badOtp));
        }
        assertNull(otpUser.getTwoFactorOtp(), "OTP must be invalidated after reaching max attempts");
    }

    @Test
    @DisplayName("9. TwilioSignatureFilter rejects unsigned/forged webhooks and accepts valid HMAC-SHA1 signatures")
    void testTwilioSignatureVerification() throws Exception {
        org.proj.security.TwilioSignatureFilter twilioFilter = new org.proj.security.TwilioSignatureFilter();
        ReflectionTestUtils.setField(twilioFilter, "twilioEnabled", true);
        ReflectionTestUtils.setField(twilioFilter, "authToken", "test_twilio_secret_token");
        ReflectionTestUtils.setField(twilioFilter, "callbackBaseUrl", "https://api.healthnexus.example");

        MockHttpServletRequest unsignedReq = new MockHttpServletRequest("POST", "/api/public/twilio/status-callback");
        MockHttpServletResponse unsignedRes = new MockHttpServletResponse();
        twilioFilter.doFilter(unsignedReq, unsignedRes, filterChain);
        assertEquals(403, unsignedRes.getStatus());

        // Compute genuine Twilio HMAC-SHA1 signature for valid request (URL + sorted key+value pairs)
        String url = "https://api.healthnexus.example/api/public/twilio/status-callback";
        String dataToSign = url + "MessageSidSM123" + "MessageStatusdelivered";
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA1");
        mac.init(new javax.crypto.spec.SecretKeySpec(
                "test_twilio_secret_token".getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA1"));
        String validSig = java.util.Base64.getEncoder().encodeToString(
                mac.doFinal(dataToSign.getBytes(java.nio.charset.StandardCharsets.UTF_8)));

        MockHttpServletRequest signedReq = new MockHttpServletRequest("POST", "/api/public/twilio/status-callback");
        signedReq.setParameter("MessageSid", "SM123");
        signedReq.setParameter("MessageStatus", "delivered");
        signedReq.addHeader("X-Twilio-Signature", validSig);
        MockHttpServletResponse signedRes = new MockHttpServletResponse();

        twilioFilter.doFilter(signedReq, signedRes, filterChain);
        assertEquals(200, signedRes.getStatus());
    }
}
