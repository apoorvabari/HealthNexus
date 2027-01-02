package org.proj.service.impl;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;

import org.proj.dto.LoginRequest;
import org.proj.dto.LoginResponse;
import org.proj.dto.LogoutResponse;
import org.proj.dto.PageResponse;
import org.proj.dto.PasswordResetRequest;
import org.proj.dto.RegisterRequest;
import org.proj.dto.RegisterResponse;
import org.proj.dto.TwoFactorVerifyRequest;
import org.proj.dto.UpdateProfileRequest;
import org.proj.dto.UserFilterRequest;
import org.proj.entity.PasswordResetTokenEntity;
import org.proj.entity.RoleEntity;
import org.proj.security.SecurityUtils;
import org.proj.entity.UserEntity;
import org.proj.mapper.UserMapper;
import org.proj.repository.PasswordResetTokenRepo;
import org.proj.repository.RoleRepo;
import org.proj.repository.UserRepo;
import org.proj.security.JwtUtil;
import org.proj.service.EmailService;
import org.proj.service.TenantContextService;
import org.proj.service.UserService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.proj.dto.GoogleLoginRequest;

import org.proj.entity.CaptchaChallengeEntity;
import org.proj.entity.EmailVerificationTokenEntity;
import org.proj.entity.DoctorEntity;
import org.proj.exception.TooManyRequestsException;
import org.proj.repository.CaptchaChallengeRepo;
import org.proj.repository.DoctorRepo;
import org.proj.repository.EmailVerificationTokenRepo;
import org.proj.security.AuthRateLimitService;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;

@Service
public class UserServiceImpl implements UserService, UserDetailsService {

        private static final Logger logger = LoggerFactory.getLogger(UserServiceImpl.class);

        private static final int RESET_TOKEN_BYTES = 32;
        private static final int RESET_TOKEN_EXPIRATION_MINUTES = 15;
        private static final String INVALID_CREDENTIALS_MSG = "Invalid email or password.";
        private static final String DUMMY_BCRYPT_HASH = "$2a$10$7EqJtq98hPqEX7fNZaFWoOHiH6B8tW9c9V0h1mY7wD0x2o7c9Y1eS";
        private static final Set<String> SELF_REGISTER_ALLOWED_ROLES = Set.of("PATIENT", "DOCTOR", "RECEPTIONIST");

        private static final SecureRandom SECURE_RANDOM = new SecureRandom();

        @Autowired
        private UserRepo userRepository;

        @Autowired
        private RoleRepo roleRepository;

        @Autowired
        private UserMapper userMapper;

        @Autowired
        @Lazy
        private AuthenticationManager authenticationManager;

        @Autowired
        private JwtUtil jwtUtil;

        @Autowired
        @Lazy
        private PasswordEncoder passwordEncoder;

        @Autowired
        private PasswordResetTokenRepo passwordResetTokenRepository;

        @Autowired
        private EmailVerificationTokenRepo emailVerificationTokenRepository;

        @Autowired
        private EmailService emailService;

        @Autowired
        private TenantContextService tenantContextService;

        @Autowired
        private DoctorRepo doctorRepository;

        @Autowired(required = false)
        private CaptchaChallengeRepo captchaChallengeRepository;

        @Autowired(required = false)
        private AuthRateLimitService authRateLimitService;

        @Autowired(required = false)
        private HttpServletRequest httpServletRequest;

        private static String sha256Hex(String value) {
                try {
                        MessageDigest md = MessageDigest.getInstance("SHA-256");
                        return HexFormat.of().formatHex(md.digest(value.getBytes(StandardCharsets.UTF_8)));
                } catch (NoSuchAlgorithmException e) {
                        throw new IllegalStateException("SHA-256 not available", e);
                }
        }

        private String resolveClientIp() {
                if (httpServletRequest == null) {
                        return null;
                }
                String forwarded = httpServletRequest.getHeader("X-Forwarded-For");
                if (forwarded != null && !forwarded.isBlank()) {
                        return forwarded.split(",")[0].trim();
                }
                return httpServletRequest.getRemoteAddr();
        }

        @Override
        @Transactional
        public RegisterResponse register(RegisterRequest request) {
                try {
                        String roleName = (request.getRole() != null && !request.getRole().trim().isEmpty())
                                        ? request.getRole().trim().toUpperCase()
                                        : "PATIENT";
                        if (!SELF_REGISTER_ALLOWED_ROLES.contains(roleName)) {
                                throw new IllegalArgumentException(
                                                "Public registration for role '" + roleName + "' is not allowed.");
                        }

                        if (request.getCaptchaChallengeId() != null && !request.getCaptchaChallengeId().isBlank()) {
                                verifyCaptcha(request.getCaptchaChallengeId(), request.getCaptchaAnswer());
                        }

                        if (userRepository.existsByEmail(
                                        request.getEmail().trim().toLowerCase())) {

                                throw new IllegalArgumentException(
                                                "User email already exists");
                        }

                        if (request.getPhoneNumber() != null
                                        && !request.getPhoneNumber().trim().isEmpty()
                                        && userRepository.existsByPhoneNumber(request.getPhoneNumber().trim())) {

                                throw new IllegalArgumentException(
                                                "Phone number already exists");
                        }

                        RoleEntity role = roleRepository
                                        .findByRoleName(
                                                        roleName.toLowerCase())
                                        .orElseThrow(() -> new IllegalArgumentException(
                                                        "Role not found: "
                                                                        + roleName));

                        UserEntity user = userMapper.toEntity(request);

                        user.setRole(role);
                        user.setEmail(
                                        request.getEmail().trim().toLowerCase());
                        user.setPassword(
                                        passwordEncoder.encode(request.getPassword()));
                        user.setUserId(UUID.randomUUID());

                        // All self-registered roles must verify ownership of their email address
                        user.setIsEmailVerified(false);

                        UserEntity savedUser = userRepository.saveAndFlush(user);

                        if ("DOCTOR".equalsIgnoreCase(roleName) && !doctorRepository.existsByAccountId(savedUser.getId())) {
                                DoctorEntity preliminaryDoctor = DoctorEntity.builder()
                                                .account(savedUser)
                                                .status(DoctorEntity.DoctorStatus.INACTIVE)
                                                .verificationStatus(DoctorEntity.VerificationStatus.PENDING)
                                                .profileCompleted(false)
                                                .build();
                                doctorRepository.save(preliminaryDoctor);
                        }

                        createAndSendVerificationToken(savedUser);

                        RegisterResponse response = userMapper.toResponse(savedUser);

                        response.setMessage(
                                        "User registered successfully");

                        return response;

                } catch (AccessDeniedException | IllegalArgumentException | TooManyRequestsException e) {
                        throw e;

                } catch (Exception e) {
                        throw new RuntimeException(
                                        "Unable to register user. Please try again.",
                                        e);
                }
        }

        @Override
        @Transactional
        public LoginResponse login(LoginRequest request) {
                try {
                        String normalizedEmail = request.getEmail().trim().toLowerCase();
                        String clientIp = resolveClientIp();

                        if (authRateLimitService != null) {
                                authRateLimitService.checkLoginAllowed(normalizedEmail, clientIp);
                        }

                        UserEntity user = userRepository
                                        .findByEmail(normalizedEmail)
                                        .orElse(null);

                        if (user == null) {
                                // Constant-time dummy BCrypt compare to mitigate user enumeration timing attacks
                                passwordEncoder.matches(request.getPassword(), DUMMY_BCRYPT_HASH);
                                if (authRateLimitService != null) {
                                        authRateLimitService.recordLoginFailure(normalizedEmail);
                                }
                                throw new BadCredentialsException(INVALID_CREDENTIALS_MSG);
                        }

                        if (Boolean.TRUE.equals(user.getIsDeleted())) {
                                throw new IllegalArgumentException("Profile doesn't exist");
                        }
                        if (Boolean.FALSE.equals(user.getIsActive())) {
                                throw new IllegalArgumentException("Account access blocked");
                        }

                        // Single authentication step via Spring Security AuthenticationManager
                        Authentication authentication;
                        try {
                                authentication = authenticationManager.authenticate(
                                                new UsernamePasswordAuthenticationToken(
                                                                normalizedEmail,
                                                                request.getPassword()));
                        } catch (BadCredentialsException e) {
                                if (authRateLimitService != null) {
                                        authRateLimitService.recordLoginFailure(normalizedEmail);
                                }
                                throw new BadCredentialsException(INVALID_CREDENTIALS_MSG);
                        }

                        if (authRateLimitService != null) {
                                authRateLimitService.resetLoginFailures(normalizedEmail);
                        }

                        // Strict email verification check for password-only login;
                        // if useOtp=true, completing the email OTP proves email ownership and verifies the email.
                        if (!Boolean.TRUE.equals(user.getIsEmailVerified())
                                        && !Boolean.TRUE.equals(request.getUseOtp())) {
                                throw new DisabledException("Email Verification Required. Please verify your email via the link sent to your inbox.");
                        }

                        if (!Boolean.TRUE.equals(user.getIsEmailVerified())
                                        && Boolean.TRUE.equals(request.getUseOtp())) {
                                try {
                                        resendVerification(user.getEmail());
                                } catch (Exception ignored) {
                                        // Do not block Email OTP login if verification link resend is rate-limited or fails
                                }
                        }

                        if (Boolean.TRUE.equals(user.getTwoFactorEnabled())
                                        || Boolean.TRUE.equals(request.getUseOtp())) {
                                String otp = String.format("%06d", SECURE_RANDOM.nextInt(1_000_000));
                                user.setTwoFactorOtp(sha256Hex(otp));
                                user.setTwoFactorOtpExpiry(LocalDateTime.now().plusMinutes(OTP_VALIDITY_MINUTES));
                                user.setTwoFactorAttempts(0);
                                userRepository.save(user);

                                emailService.sendTwoFactorOtpEmail(user.getEmail(), otp);

                                return LoginResponse.builder()
                                                .email(user.getEmail())
                                                .role(user.getRole() != null
                                                                ? user.getRole().getRoleName()
                                                                : null)
                                                .twoFactorRequired(true)
                                                .twoFactorEmail(user.getEmail())
                                                .message("Two-factor authentication code sent to your email.")
                                                .build();
                        }

                        UserEntity userDetails = (UserEntity) authentication.getPrincipal();

                        String jwt = jwtUtil.generateToken(userDetails);

                        user.setLastLogin(LocalDateTime.now());
                        userRepository.save(user);

                        return LoginResponse.builder()
                                        .id(user.getId())
                                        .userId(user.getUserId())
                                        .firstName(user.getFirstName())
                                        .lastName(user.getLastName())
                                        .email(user.getEmail())
                                        .phoneNumber(user.getPhoneNumber())
                                        .role(user.getRole() != null
                                                        ? user.getRole().getRoleName()
                                                        : null)
                                        .accessToken(jwt)
                                        .refreshToken(null)
                                        .lastLogin(user.getLastLogin())
                                        .message("Login successful")
                                        .build();

                } catch (IllegalArgumentException
                                | BadCredentialsException
                                | DisabledException
                                | LockedException
                                | TooManyRequestsException e) {
                        throw e;

                } catch (Exception e) {
                        throw new RuntimeException(
                                        "Unable to login. Please try again.",
                                        e);
                }
        }

        @Override
        public RegisterResponse getUserById(UUID id) {
                try {
                        validateId(id);

                        UserEntity user = userRepository.findById(id)
                                        .orElseThrow(() -> new IllegalArgumentException(
                                                        "User not found"));

                        UserEntity currentUser = SecurityUtils.getCurrentUser();
                        boolean isSelfUpdate = currentUser != null
                                        && currentUser.getId() != null
                                        && currentUser.getId().equals(user.getId());
                        if (!isSelfUpdate) {
                                assertUserInCurrentHospital(user);
                        }

                        return userMapper.toResponse(user);

                } catch (AccessDeniedException | IllegalArgumentException e) {
                        throw e;

                } catch (Exception e) {
                        throw new RuntimeException(
                                        "Unable to fetch user.");
                }
        }

        @Override
        public PageResponse<RegisterResponse> getAllUsers(
                        String search,
                        String role,
                        int page,
                        int size) {

                try {
                        UserEntity currentUser = SecurityUtils.getCurrentUser();
                        String roleName = currentUser != null && currentUser.getRole() != null
                                        && currentUser.getRole().getRoleName() != null
                                                        ? currentUser.getRole().getRoleName()
                                                        : "";

                        Page<UserEntity> userPage;

                        if ("ADMIN".equalsIgnoreCase(roleName)) {
                                List<UUID> authorizedHospitalIds = tenantContextService.getCurrentUserHospitalIds();
                                if (authorizedHospitalIds == null || authorizedHospitalIds.isEmpty()) {
                                        userPage = userRepository.searchAllNonAdminUsers(
                                                        search, role, PageRequest.of(page, size));
                                } else {
                                        userPage = userRepository.searchUsersByHospitals(
                                                        authorizedHospitalIds, search, role, PageRequest.of(page, size));
                                }
                        } else {
                                UUID hospitalId = tenantContextService.getCurrentUserHospitalId();
                                if (hospitalId == null) {
                                        throw new AccessDeniedException("Tenant hospital context is required");
                                }

                                userPage = userRepository.searchUsersByHospital(
                                                hospitalId, search, role, PageRequest.of(page, size));
                        }

                        List<RegisterResponse> content = userPage.getContent()
                                        .stream()
                                        .map(userMapper::toResponse)
                                        .toList();

                        return new PageResponse<>(
                                        content,
                                        userPage.getNumber(),
                                        userPage.getSize(),
                                        userPage.getTotalElements(),
                                        userPage.getTotalPages(),
                                        userPage.isLast());

                } catch (AccessDeniedException e) {
                        throw e;
                } catch (IllegalArgumentException e) {
                        throw e;
                } catch (Exception e) {
                        throw new RuntimeException(
                                        "Unable to fetch user list.",
                                        e);
                }
        }

        @Override
        public RegisterResponse updateUser(
                        UUID id,
                        RegisterRequest request) {

                try {
                        validateId(id);

                        UserEntity user = userRepository.findById(id)
                                        .orElseThrow(() -> new IllegalArgumentException(
                                                        "User not found"));

                        UserEntity currentUser = SecurityUtils.getCurrentUser();
                        boolean isSelfUpdate = currentUser != null
                                        && currentUser.getId() != null
                                        && currentUser.getId().equals(user.getId());
                        if (!isSelfUpdate) {
                                assertUserInCurrentHospital(user);
                        }

                        if (request.getEmail() != null) {

                                String newEmail = request.getEmail()
                                                .trim()
                                                .toLowerCase();

                                if (!user.getEmail().equals(newEmail)
                                                && userRepository.existsByEmail(newEmail)) {

                                        throw new IllegalArgumentException(
                                                        "Email already exists");
                                }

                                user.setEmail(newEmail);
                        }

                        if (request.getRole() != null) {
                                boolean isAdminCaller = currentUser != null
                                                && currentUser.getRole() != null
                                                && "ADMIN".equalsIgnoreCase(currentUser.getRole().getRoleName());
                                String targetRole = request.getRole().trim().toLowerCase();
                                String existingRole = user.getRole() != null && user.getRole().getRoleName() != null
                                                ? user.getRole().getRoleName().trim().toLowerCase()
                                                : "";
                                if (!isAdminCaller && !targetRole.equals(existingRole)) {
                                        throw new AccessDeniedException("Only an administrator can change user roles.");
                                }

                                RoleEntity role = roleRepository
                                                .findByRoleName(targetRole)
                                                .orElseThrow(() -> new IllegalArgumentException(
                                                                "Role not found: "
                                                                                + request.getRole()));

                                user.setRole(role);
                        }

                        if (request.getPhoneNumber() != null) {
                                String cleanPhone = request.getPhoneNumber().trim();
                                if (!cleanPhone.matches("^[0-9]{10}$")) {
                                        throw new IllegalArgumentException(
                                                        "Phone number must be exactly 10 digits");
                                }
                                if (userRepository.existsByPhoneNumberAndIdNot(cleanPhone, user.getId())) {
                                        throw new IllegalArgumentException(
                                                        "Phone number already exists");
                                }
                                request.setPhoneNumber(cleanPhone);
                        }

                        userMapper.updateEntity(user, request);

                        UserEntity updatedUser = userRepository.save(user);

                        RegisterResponse response = userMapper.toResponse(updatedUser);

                        response.setMessage(
                                        "User updated successfully");

                        return response;

                } catch (AccessDeniedException | IllegalArgumentException e) {
                        throw e;

                } catch (Exception e) {
                        throw new RuntimeException(
                                        "Unable to update user.",
                                        e);
                }
        }

        @Override
        @Transactional
        public RegisterResponse updateProfile(
                        String email,
                        UpdateProfileRequest request) {

                if (email == null || email.trim().isEmpty()) {
                        throw new IllegalArgumentException("Authenticated email is required");
                }

                UserEntity user = userRepository.findByEmail(email.trim().toLowerCase())
                                .orElseThrow(() -> new IllegalArgumentException("User not found"));

                if (request.getPhoneNumber() != null) {
                        String cleanPhone = request.getPhoneNumber().trim();
                        if (!cleanPhone.matches("^[0-9]{10}$")) {
                                throw new IllegalArgumentException("Phone number must be exactly 10 digits");
                        }
                        if (userRepository.existsByPhoneNumberAndIdNot(cleanPhone, user.getId())) {
                                throw new IllegalArgumentException("Phone number already exists");
                        }
                        user.setPhoneNumber(cleanPhone);
                }

                if (request.getFirstName() != null) {
                        String trimmedFirst = request.getFirstName().trim();
                        if (trimmedFirst.length() < 2) {
                                throw new IllegalArgumentException("First name must be at least 2 characters");
                        }
                        user.setFirstName(trimmedFirst);
                }

                if (request.getLastName() != null) {
                        user.setLastName(request.getLastName().trim());
                }

                if (request.getProfilePicture() != null) {
                        String picture = request.getProfilePicture().trim();
                        user.setProfilePicture(picture.isEmpty() ? null : picture);
                }

                UserEntity updatedUser = userRepository.save(user);
                RegisterResponse response = userMapper.toResponse(updatedUser);
                response.setMessage("Profile updated successfully");
                return response;
        }

        @Override
        @Transactional
        public void deleteMyProfile(String email) {
                if (email == null || email.trim().isEmpty()) {
                        throw new IllegalArgumentException("Authenticated email is required");
                }

                UserEntity user = userRepository.findByEmail(email.trim().toLowerCase())
                                .orElseThrow(() -> new IllegalArgumentException("User not found"));

                if (Boolean.TRUE.equals(user.getIsDeleted())) {
                        throw new IllegalArgumentException("Profile is already deleted.");
                }

                user.setIsDeleted(true);
                user.setIsActive(false);
                Long currentVersion = user.getTokenVersion();
                user.setTokenVersion((currentVersion == null ? 0L : currentVersion) + 1L);
                userRepository.save(user);

                doctorRepository.findByAccountId(user.getId()).ifPresent(doc -> {
                        doc.setStatus(DoctorEntity.DoctorStatus.INACTIVE);
                        doctorRepository.save(doc);
                });
        }

        @Override
        public void deleteUser(UUID id) {
                try {
                        validateId(id);

                        UserEntity user = userRepository.findById(id)
                                        .orElseThrow(() -> new IllegalArgumentException(
                                                        "User not found"));

                        UserEntity currentUser = SecurityUtils.getCurrentUser();
                        boolean isSelfUpdate = currentUser != null
                                        && currentUser.getId() != null
                                        && currentUser.getId().equals(user.getId());
                        if (!isSelfUpdate) {
                                assertUserInCurrentHospital(user);
                        }

                        if (Boolean.TRUE.equals(user.getIsDeleted())) {
                                throw new IllegalArgumentException(
                                                "User is already deleted.");
                        }

                        user.setIsDeleted(true);
                        user.setIsActive(false);
                        Long currentVersion = user.getTokenVersion();
                        user.setTokenVersion((currentVersion == null ? 0L : currentVersion) + 1L);

                        userRepository.save(user);

                } catch (AccessDeniedException | IllegalArgumentException e) {
                        throw e;

                } catch (Exception e) {
                        throw new RuntimeException(
                                        "Unable to delete user.");
                }
        }

        @Override
        @Transactional
        public LogoutResponse logout() {
                try {
                        UserEntity currentUser = SecurityUtils.getCurrentUser();
                        if (currentUser != null && currentUser.getId() != null) {
                                userRepository.findById(currentUser.getId()).ifPresent(user -> {
                                        Long currentVersion = user.getTokenVersion();
                                        user.setTokenVersion((currentVersion == null ? 0L : currentVersion) + 1L);
                                        userRepository.save(user);
                                });
                        }

                        LogoutResponse response = new LogoutResponse();

                        response.setMessage(
                                        "Logged out successfully");

                        return response;

                } catch (Exception e) {
                        throw new RuntimeException(
                                        "Unable to logout.");
                }
        }

        /**
         * Creates a secure, single-use password reset token.
         *
         * The response from the controller remains generic so that
         * the API does not reveal whether an email exists.
         */
        @Override
        @Transactional
        public void requestPasswordReset(String email) {

                if (email == null || email.trim().isEmpty()) {
                        return;
                }

                String normalizedEmail = email.trim().toLowerCase();

                if (authRateLimitService != null) {
                        authRateLimitService.assertResendAllowed("forgot-password", normalizedEmail, resolveClientIp());
                }

                UserEntity user = userRepository.findByEmail(normalizedEmail)
                                .orElse(null);

                /*
                 * Do not reveal whether the email exists.
                 */
                if (user == null) {
                        return;
                }

                /*
                 * Do not issue password-reset links to disabled/deleted
                 * accounts.
                 */
                if (Boolean.FALSE.equals(user.getIsActive())
                                || Boolean.TRUE.equals(user.getIsDeleted())) {
                        return;
                }

                /*
                 * Invalidate all previous unused reset tokens.
                 */
                List<PasswordResetTokenEntity> existingTokens = passwordResetTokenRepository
                                .findAllByUserAndUsedFalse(user);

                if (!existingTokens.isEmpty()) {
                        existingTokens.forEach(token -> token.setUsed(true));
                        passwordResetTokenRepository.saveAll(existingTokens);
                }

                /*
                 * Generate 256 bits of cryptographically secure randomness.
                 * Store only the SHA-256 hex digest in the database; send the raw token via email.
                 */
                byte[] tokenBytes = new byte[RESET_TOKEN_BYTES];

                SECURE_RANDOM.nextBytes(tokenBytes);

                String rawToken = HexFormat.of().formatHex(tokenBytes);

                PasswordResetTokenEntity resetToken = PasswordResetTokenEntity.builder()
                                .token(sha256Hex(rawToken))
                                .user(user)
                                .expiryDate(
                                                LocalDateTime.now()
                                                                .plusMinutes(
                                                                                RESET_TOKEN_EXPIRATION_MINUTES))
                                .used(false)
                                .build();

                passwordResetTokenRepository.save(resetToken);

                emailService.sendPasswordResetEmail(
                                normalizedEmail,
                                rawToken);
        }

        @Override
        @Transactional
        public void verifyEmail(String token) {
                if (token == null || token.trim().isEmpty()) {
                        throw new IllegalArgumentException("Invalid verification token.");
                }
                String cleanToken = token.trim();
                EmailVerificationTokenEntity tokenEntity = emailVerificationTokenRepository
                                .findByTokenHash(sha256Hex(cleanToken))
                                .or(() -> emailVerificationTokenRepository.findByTokenHash(cleanToken))
                                .orElseThrow(() -> new IllegalArgumentException(
                                                "Invalid or expired verification token."));

                if (tokenEntity.getUsedAt() != null) {
                        throw new IllegalArgumentException("Verification token has already been used.");
                }
                if (tokenEntity.getExpiresAt() == null || tokenEntity.getExpiresAt().isBefore(LocalDateTime.now())) {
                        throw new IllegalArgumentException("Verification token has expired.");
                }

                UserEntity user = tokenEntity.getUser();
                if (user == null) {
                        throw new IllegalArgumentException("Invalid verification token.");
                }
                user.setIsEmailVerified(true);
                userRepository.save(user);
                tokenEntity.setUsedAt(LocalDateTime.now());
                emailVerificationTokenRepository.save(tokenEntity);
        }

        @Override
        @Transactional
        public void createAndSendWalkInActivationToken(UUID userId, String hospitalName) {
                if (userId == null) {
                        return;
                }
                UserEntity user = userRepository.findById(userId)
                                .orElseThrow(() -> new IllegalArgumentException("User not found"));

                List<PasswordResetTokenEntity> existingTokens = passwordResetTokenRepository
                                .findAllByUserAndUsedFalse(user);
                if (!existingTokens.isEmpty()) {
                        existingTokens.forEach(t -> t.setUsed(true));
                        passwordResetTokenRepository.saveAll(existingTokens);
                }

                byte[] tokenBytes = new byte[RESET_TOKEN_BYTES];
                SECURE_RANDOM.nextBytes(tokenBytes);
                String rawToken = HexFormat.of().formatHex(tokenBytes);

                PasswordResetTokenEntity activationToken = PasswordResetTokenEntity.builder()
                                .token(sha256Hex(rawToken))
                                .user(user)
                                .expiryDate(LocalDateTime.now().plusHours(48))
                                .used(false)
                                .build();
                passwordResetTokenRepository.save(activationToken);

                emailService.sendWalkInActivationEmail(
                                user.getEmail(),
                                user.getFirstName(),
                                hospitalName,
                                rawToken);
        }

        @Override
        @Transactional
        public void resendVerification(String email) {
                if (email == null || email.trim().isEmpty())
                        return;
                String normalizedEmail = email.trim().toLowerCase();
                if (authRateLimitService != null) {
                        authRateLimitService.assertResendAllowed("resend-verification", normalizedEmail, resolveClientIp());
                }
                UserEntity user = userRepository.findByEmail(normalizedEmail).orElse(null);
                if (user == null || Boolean.TRUE.equals(user.getIsEmailVerified()))
                        return;

                emailVerificationTokenRepository.findByUserIdAndUsedAtIsNull(user.getId())
                                .forEach(tokenEntity -> tokenEntity.setUsedAt(LocalDateTime.now()));

                createAndSendVerificationToken(user);
        }

        private void createAndSendVerificationToken(UserEntity user) {
                byte[] tokenBytes = new byte[32];
                SECURE_RANDOM.nextBytes(tokenBytes);
                String rawToken = HexFormat.of().formatHex(tokenBytes);

                EmailVerificationTokenEntity tokenEntity = EmailVerificationTokenEntity.builder()
                                .tokenHash(sha256Hex(rawToken))
                                .user(user)
                                .expiresAt(LocalDateTime.now().plusHours(24))
                                .build();
                emailVerificationTokenRepository.save(tokenEntity);
                emailService.sendVerificationEmail(user.getEmail(), rawToken);
        }

        private void assertUserInCurrentHospital(UserEntity user) {
                if (user == null || user.getId() == null) {
                        throw new AccessDeniedException("User does not belong to the current hospital");
                }
                UserEntity currentUser = SecurityUtils.getCurrentUser();
                String roleName = currentUser != null && currentUser.getRole() != null
                                && currentUser.getRole().getRoleName() != null
                                                ? currentUser.getRole().getRoleName()
                                                : "";
                if ("ADMIN".equalsIgnoreCase(roleName)) {
                        List<UUID> authorizedHospitalIds = tenantContextService.getCurrentUserHospitalIds();
                        if (authorizedHospitalIds == null || authorizedHospitalIds.isEmpty()
                                        || !userRepository.existsByIdAndHospitalIds(user.getId(), authorizedHospitalIds)) {
                                throw new AccessDeniedException("User does not belong to your authorized hospitals");
                        }
                        return;
                }
                UUID hospitalId = tenantContextService.getCurrentUserHospitalId();
                if (hospitalId == null || !userRepository.existsByIdAndHospitalId(user.getId(), hospitalId)) {
                        throw new AccessDeniedException("User does not belong to the current hospital");
                }
        }

        @Override
        public List<RegisterResponse> filterUsers(
                        UserFilterRequest filterRequest) {

                try {
                        UUID hospitalId = tenantContextService.getCurrentUserHospitalId();
                        if (hospitalId == null) {
                                throw new AccessDeniedException("Tenant hospital context is required");
                        }

                        String firstName = filterRequest.getFirstName() != null
                                        && !filterRequest.getFirstName().trim().isEmpty()
                                                        ? filterRequest.getFirstName().trim()
                                                        : null;
                        String middleName = filterRequest.getMiddleName() != null
                                        && !filterRequest.getMiddleName().trim().isEmpty()
                                                        ? filterRequest.getMiddleName().trim()
                                                        : null;
                        String lastName = filterRequest.getLastName() != null
                                        && !filterRequest.getLastName().trim().isEmpty()
                                                        ? filterRequest.getLastName().trim()
                                                        : null;
                        String email = filterRequest.getEmail() != null && !filterRequest.getEmail().trim().isEmpty()
                                        ? filterRequest.getEmail().trim()
                                        : null;
                        String phoneNumber = filterRequest.getPhoneNumber() != null
                                        && !filterRequest.getPhoneNumber().trim().isEmpty()
                                                        ? filterRequest.getPhoneNumber().trim()
                                                        : null;

                        List<UserEntity> users = userRepository.filterUsersByHospital(
                                        hospitalId,
                                        filterRequest.getId(),
                                        firstName,
                                        middleName,
                                        lastName,
                                        email,
                                        phoneNumber,
                                        filterRequest.getStatus());

                        return users.stream()
                                        .map(userMapper::toResponse)
                                        .toList();

                } catch (AccessDeniedException | IllegalArgumentException e) {
                        throw e;

                } catch (Exception e) {
                        logger.error(
                                        "Error filtering users",
                                        e);

                        throw new RuntimeException(
                                        "Unable to filter users.",
                                        e);
                }
        }

        private void validateId(UUID id) {

                if (id == null) {
                        throw new IllegalArgumentException(
                                        "User Id is required.");
                }
        }

        @Override
        public void updateLastLogin(String email) {

                try {
                        UserEntity user = userRepository.findByEmail(
                                        email.trim().toLowerCase())
                                        .orElseThrow(() -> new IllegalArgumentException(
                                                        "User not found"));

                        user.setLastLogin(
                                        LocalDateTime.now());

                        userRepository.save(user);

                } catch (AccessDeniedException | IllegalArgumentException e) {
                        throw e;

                } catch (Exception e) {
                        throw new RuntimeException(
                                        "Unable to update last login.",
                                        e);
                }
        }

        /**
         * Secure password reset.
         *
         * The email and token must refer to the same user.
         * The token must be unused and unexpired.
         * After successful reset the token is permanently invalidated
         * and tokenVersion is incremented to invalidate existing JWTs.
         */
        @Override
        @Transactional
        public void resetPassword(
                        PasswordResetRequest request) {

                try {
                        if (request == null) {
                                throw new IllegalArgumentException(
                                                "Invalid password reset request.");
                        }

                        if (request.getEmail() == null
                                        || request.getEmail().trim().isEmpty()) {

                                throw new IllegalArgumentException(
                                                "Invalid password reset request.");
                        }

                        if (request.getToken() == null
                                        || request.getToken().trim().isEmpty()) {

                                throw new IllegalArgumentException(
                                                "Invalid or expired password reset token.");
                        }

                        if (request.getNewPassword() == null
                                        || request.getNewPassword().trim().isEmpty()) {

                                throw new IllegalArgumentException(
                                                "New password is required.");
                        }

                        if (request.getConfirmPassword() == null
                                        || !request.getNewPassword()
                                                        .equals(request.getConfirmPassword())) {

                                throw new IllegalArgumentException(
                                                "Passwords do not match");
                        }

                        String normalizedEmail = request.getEmail()
                                        .trim()
                                        .toLowerCase();

                        String suppliedToken = request.getToken().trim();

                        PasswordResetTokenEntity resetToken = passwordResetTokenRepository
                                        .findByTokenAndUsedFalse(sha256Hex(suppliedToken))
                                        .or(() -> passwordResetTokenRepository.findByTokenAndUsedFalse(suppliedToken))
                                        .orElseThrow(() -> new IllegalArgumentException(
                                                        "Invalid or expired password reset token."));

                        /*
                         * Token expiry check.
                         */
                        if (resetToken.getExpiryDate() == null
                                        || resetToken.getExpiryDate()
                                                        .isBefore(LocalDateTime.now())) {

                                resetToken.setUsed(true);
                                passwordResetTokenRepository.save(resetToken);

                                throw new IllegalArgumentException(
                                                "Invalid or expired password reset token.");
                        }

                        UserEntity tokenUser = resetToken.getUser();

                        if (tokenUser == null
                                        || tokenUser.getEmail() == null) {

                                resetToken.setUsed(true);
                                passwordResetTokenRepository.save(resetToken);

                                throw new IllegalArgumentException(
                                                "Invalid or expired password reset token.");
                        }

                        /*
                         * Prevent token/email mismatch attacks.
                         */
                        if (!tokenUser.getEmail()
                                        .trim()
                                        .equalsIgnoreCase(normalizedEmail)) {

                                throw new IllegalArgumentException(
                                                "Invalid or expired password reset token.");
                        }

                        /*
                         * Do not allow password reset for an inactive/deleted
                         * account.
                         */
                        if (Boolean.FALSE.equals(
                                        tokenUser.getIsActive())
                                        || Boolean.TRUE.equals(
                                                        tokenUser.getIsDeleted())) {

                                throw new IllegalArgumentException(
                                                "Password reset is not available for this account.");
                        }

                        /*
                         * Change password only after every token validation
                         * above succeeds.
                         */
                        tokenUser.setPassword(
                                        passwordEncoder.encode(
                                                        request.getNewPassword()));
                        tokenUser.setIsEmailVerified(true);

                        /*
                         * Invalidate every existing JWT issued before this
                         * password reset.
                         */
                        Long currentTokenVersion = tokenUser.getTokenVersion();

                        if (currentTokenVersion == null) {
                                currentTokenVersion = 0L;
                        }

                        tokenUser.setTokenVersion(
                                        currentTokenVersion + 1L);

                        userRepository.save(tokenUser);

                        /*
                         * Make the reset token permanently single-use.
                         */
                        resetToken.setUsed(true);
                        passwordResetTokenRepository.save(resetToken);

                        /*
                         * Invalidate any other outstanding reset tokens
                         * belonging to the same account.
                         */
                        List<PasswordResetTokenEntity> otherTokens = passwordResetTokenRepository
                                        .findAllByUserAndUsedFalse(
                                                        tokenUser);

                        if (!otherTokens.isEmpty()) {
                                otherTokens.forEach(token -> token.setUsed(true));
                                passwordResetTokenRepository.saveAll(otherTokens);
                        }

                } catch (AccessDeniedException | IllegalArgumentException e) {
                        throw e;

                } catch (Exception e) {
                        logger.error(
                                        "Unable to reset password",
                                        e);

                        throw new RuntimeException(
                                        "Unable to reset password.",
                                        e);
                }
        }

        @Override
        public RegisterResponse getUserByEmail(
                        String email) {

                try {
                        UserEntity user = userRepository.findByEmail(
                                        email.trim().toLowerCase())
                                        .orElseThrow(() -> new IllegalArgumentException(
                                                        "User not found"));

                        return userMapper.toResponse(user);

                } catch (AccessDeniedException | IllegalArgumentException e) {
                        throw e;

                } catch (Exception e) {
                        throw new RuntimeException(
                                        "Unable to fetch user by email.",
                                        e);
                }
        }

        @Override
        public UserEntity findUserById(UUID accountId) {

                return userRepository.findById(accountId)
                                .orElseThrow(() -> new IllegalArgumentException(
                                                "User not found"));
        }

        @Override
        public UserDetails loadUserByUsername(
                        String username)
                        throws UsernameNotFoundException {

                return userRepository
                                .findByEmail(
                                                username.trim().toLowerCase())
                                .orElseThrow(() -> new UsernameNotFoundException(
                                                "User not found with email: "
                                                                + username));
        }

        @Override
        public void save(UserEntity user) {
                userRepository.save(user);
        }

        @Override
        public long count() {
                return userRepository.count();
        }

        @Override
        public long countByIsActiveTrue() {
                return userRepository.countByIsActiveTrue();
        }

        @Override
        public long countByIsDeletedFalse() {
                return userRepository.countByIsDeletedFalse();
        }

        @Override
        public long countByIsActiveTrueAndIsDeletedFalse() {
                return userRepository
                                .countByIsActiveTrueAndIsDeletedFalse();
        }

        private static final long CAPTCHA_TTL_MILLIS = 5 * 60 * 1000L;
        private static final int CAPTCHA_MAX_PENDING = 10_000;

        private record CaptchaChallenge(int answer, long expiresAt) {
        }

        /** Lifetime of an email OTP (5 minutes) and max verification attempts per OTP. */
        private static final long OTP_VALIDITY_MINUTES = 1;
        private static final int OTP_MAX_ATTEMPTS = 5;

        private static final java.util.Map<String, CaptchaChallenge> CAPTCHA_STORE = new java.util.concurrent.ConcurrentHashMap<>();

        @Override
        @Transactional
        public org.proj.dto.CaptchaResponse generateCaptcha() {
                String challengeId = UUID.randomUUID().toString();
                int n1 = SECURE_RANDOM.nextInt(10, 100);
                int n2 = SECURE_RANDOM.nextInt(10, 100);
                boolean isAdd = SECURE_RANDOM.nextBoolean();

                int first = isAdd ? n1 : Math.max(n1, n2);
                int second = isAdd ? n2 : Math.min(n1, n2);
                String op = isAdd ? "+" : "-";
                int answer = isAdd ? (first + second) : (first - second);

                if (captchaChallengeRepository != null) {
                        LocalDateTime now = LocalDateTime.now();
                        captchaChallengeRepository.deleteExpired(now);
                        if (captchaChallengeRepository.count() >= CAPTCHA_MAX_PENDING) {
                                throw new IllegalStateException("CAPTCHA service is busy. Please try again shortly.");
                        }
                        captchaChallengeRepository.save(CaptchaChallengeEntity.builder()
                                        .challengeId(challengeId)
                                        .answerHash(sha256Hex(String.valueOf(answer)))
                                        .expiresAt(now.plusMinutes(5))
                                        .createdAt(now)
                                        .build());
                } else {
                        long nowMs = System.currentTimeMillis();
                        CAPTCHA_STORE.entrySet().removeIf(e -> e.getValue().expiresAt() < nowMs);
                        if (CAPTCHA_STORE.size() >= CAPTCHA_MAX_PENDING) {
                                throw new IllegalStateException("CAPTCHA service is busy. Please try again shortly.");
                        }
                        CAPTCHA_STORE.put(challengeId, new CaptchaChallenge(answer, nowMs + CAPTCHA_TTL_MILLIS));
                }

                return org.proj.dto.CaptchaResponse.builder()
                                .captchaChallengeId(challengeId)
                                .expression(first + " " + op + " " + second)
                                .num1(first)
                                .num2(second)
                                .operator(op)
                                .build();
        }

        private void verifyCaptcha(String challengeId, String rawAnswer) {
                if (challengeId == null || challengeId.trim().isEmpty() || rawAnswer == null
                                || rawAnswer.trim().isEmpty()) {
                        throw new IllegalArgumentException("CAPTCHA solution is required");
                }
                int parsed;
                try {
                        parsed = Integer.parseInt(rawAnswer.trim());
                } catch (NumberFormatException e) {
                        throw new IllegalArgumentException("CAPTCHA answer must be a valid number");
                }

                String cleanId = challengeId.trim();
                if (captchaChallengeRepository != null) {
                        CaptchaChallengeEntity entity = captchaChallengeRepository.findById(cleanId).orElse(null);
                        if (entity != null) {
                                // Single-use deletion prevents replay across all instances
                                captchaChallengeRepository.deleteById(cleanId);
                        }
                        if (entity == null || entity.getExpiresAt() == null
                                        || entity.getExpiresAt().isBefore(LocalDateTime.now())) {
                                throw new IllegalArgumentException("Invalid or expired CAPTCHA challenge. Please try again.");
                        }
                        if (!sha256Hex(String.valueOf(parsed)).equals(entity.getAnswerHash())) {
                                throw new IllegalArgumentException("Incorrect CAPTCHA answer. Please try again.");
                        }
                        return;
                }

                CaptchaChallenge expected = CAPTCHA_STORE.remove(cleanId);
                if (expected == null || expected.expiresAt() < System.currentTimeMillis()) {
                        throw new IllegalArgumentException("Invalid or expired CAPTCHA challenge. Please try again.");
                }
                if (parsed != expected.answer()) {
                        throw new IllegalArgumentException("Incorrect CAPTCHA answer. Please try again.");
                }
        }

        @Override
        public boolean verifyResetToken(String token) {
                if (token == null || token.trim().isEmpty()) {
                        return false;
                }
                String cleanToken = token.trim();
                Optional<PasswordResetTokenEntity> resetTokenOpt = passwordResetTokenRepository
                                .findByTokenAndUsedFalse(sha256Hex(cleanToken))
                                .or(() -> passwordResetTokenRepository.findByTokenAndUsedFalse(cleanToken));
                if (resetTokenOpt.isEmpty()) {
                        return false;
                }
                PasswordResetTokenEntity resetToken = resetTokenOpt.get();
                if (resetToken.getExpiryDate() == null || resetToken.getExpiryDate().isBefore(LocalDateTime.now())) {
                        return false;
                }
                UserEntity user = resetToken.getUser();
                return user != null && Boolean.TRUE.equals(user.getIsActive()) && !Boolean.TRUE.equals(user.getIsDeleted());
        }

        @Override
        @Transactional
        public LoginResponse googleLogin(GoogleLoginRequest request) {
                if (request == null || request.getIdToken() == null || request.getIdToken().trim().isEmpty()) {
                        throw new IllegalArgumentException("Firebase ID Token is required");
                }
                if (request.getRole() == null || request.getRole().trim().isEmpty()) {
                        throw new IllegalArgumentException("Role is required");
                }

                String requestedRole = request.getRole().trim().toUpperCase();

                com.google.firebase.auth.FirebaseToken decodedToken;
                try {
                        decodedToken = com.google.firebase.auth.FirebaseAuth.getInstance()
                                        .verifyIdToken(request.getIdToken().trim());
                } catch (Exception e) {
                        logger.error("Failed to verify Firebase ID Token", e);
                        throw new IllegalArgumentException("Invalid Firebase ID Token");
                }

                if (!decodedToken.isEmailVerified()) {
                        throw new IllegalArgumentException("Email is not verified with Google");
                }

                String verifiedEmail = decodedToken.getEmail();
                if (verifiedEmail == null || verifiedEmail.trim().isEmpty()) {
                        throw new IllegalArgumentException("Verified email missing from Firebase token");
                }
                String normalizedEmail = verifiedEmail.trim().toLowerCase();
                String name = decodedToken.getName();
                String picture = decodedToken.getPicture();

                UserEntity user = userRepository.findByEmail(normalizedEmail).orElse(null);

                if (user != null) {
                        if (user.getRole() != null && "ADMIN".equalsIgnoreCase(user.getRole().getRoleName())) {
                                throw new AccessDeniedException("Admin accounts must log in with email and password.");
                        }
                        if (Boolean.FALSE.equals(user.getIsActive()) || Boolean.TRUE.equals(user.getIsDeleted())) {
                                throw new IllegalArgumentException("Account access blocked");
                        }
                        user.setIsEmailVerified(true);
                        user.setLastLogin(LocalDateTime.now());
                        userRepository.save(user);
                } else {
                        if (!"PATIENT".equalsIgnoreCase(requestedRole)) {
                                throw new AccessDeniedException("Register through the app first");
                        }

                        RoleEntity patientRole = roleRepository.findByRoleName("patient")
                                        .orElseThrow(() -> new IllegalArgumentException("Role not found: patient"));

                        String firstName = "Patient";
                        String lastName = "";
                        if (name != null && !name.trim().isEmpty()) {
                                String[] parts = name.trim().split("\\s+", 2);
                                firstName = parts[0];
                                if (parts.length > 1) {
                                        lastName = parts[1];
                                }
                        }

                        byte[] randomBytes = new byte[16];
                        SECURE_RANDOM.nextBytes(randomBytes);
                        String randomPassword = HexFormat.of().formatHex(randomBytes);

                        user = UserEntity.builder()
                                        .userId(UUID.randomUUID())
                                        .firstName(firstName)
                                        .lastName(lastName)
                                        .email(normalizedEmail)
                                        .password(passwordEncoder.encode(randomPassword))
                                        .profilePicture(picture)
                                        .role(patientRole)
                                        .isActive(true)
                                        .isDeleted(false)
                                        .isEmailVerified(true)
                                        .lastLogin(LocalDateTime.now())
                                        .tokenVersion(0L)
                                        .build();

                        user = userRepository.saveAndFlush(user);
                }

                String jwt = jwtUtil.generateToken(user);

                return LoginResponse.builder()
                                .id(user.getId())
                                .userId(user.getUserId())
                                .firstName(user.getFirstName())
                                .lastName(user.getLastName())
                                .email(user.getEmail())
                                .phoneNumber(user.getPhoneNumber())
                                .role(user.getRole() != null ? user.getRole().getRoleName() : null)
                                .accessToken(jwt)
                                .refreshToken(null)
                                .lastLogin(user.getLastLogin())
                                .message("Google authentication successful")
                                .build();
        }

        @Override
        public long countByHospitalId(UUID hospitalId) {
                return userRepository.countByHospitalId(hospitalId);
        }

        @Override
        public long countActiveByHospitalId(UUID hospitalId) {
                return userRepository.countActiveByHospitalId(hospitalId);
        }

        @Override
        public long countDeletedByHospitalId(UUID hospitalId) {
                return userRepository.countDeletedByHospitalId(hospitalId);
        }

        @Override
        public boolean existsByIdAndHospitalId(UUID userId, UUID hospitalId) {
                return userRepository.existsByIdAndHospitalId(userId, hospitalId);
        }

        @Override
        @org.springframework.transaction.annotation.Transactional
        public void setTwoFactorEnabled(UUID userId, boolean enabled) {
                UserEntity user = userRepository.findById(userId)
                                .orElseThrow(() -> new IllegalArgumentException("User not found"));
                user.setTwoFactorEnabled(enabled);
                if (!enabled) {
                        user.setTwoFactorOtp(null);
                        user.setTwoFactorOtpExpiry(null);
                        user.setTwoFactorAttempts(0);
                }
                userRepository.save(user);
        }

        @Override
        @org.springframework.transaction.annotation.Transactional
        public LoginResponse verifyTwoFactor(TwoFactorVerifyRequest request) {
                String normalizedEmail = request.getEmail().trim().toLowerCase();
                UserEntity user = userRepository.findByEmail(normalizedEmail)
                                .orElseThrow(() -> new BadCredentialsException(INVALID_CREDENTIALS_MSG));

                if (Boolean.TRUE.equals(user.getIsDeleted())) {
                        throw new IllegalArgumentException("Profile doesn't exist");
                }
                if (Boolean.FALSE.equals(user.getIsActive())) {
                        throw new IllegalArgumentException("Account access blocked");
                }

                if (!Boolean.TRUE.equals(user.getTwoFactorEnabled()) && user.getTwoFactorOtp() == null) {
                        throw new IllegalArgumentException("No verification code has been requested. Sign in with \"Verify with Email OTP\" checked to receive a code first.");
                }

                if (user.getTwoFactorOtp() == null || user.getTwoFactorOtpExpiry() == null
                                || user.getTwoFactorOtpExpiry().isBefore(LocalDateTime.now())) {
                        user.setTwoFactorOtp(null);
                        user.setTwoFactorOtpExpiry(null);
                        user.setTwoFactorAttempts(0);
                        userRepository.save(user);
                        throw new IllegalArgumentException("Verification code has expired. Please request a new code.");
                }

                int attempts = user.getTwoFactorAttempts() != null ? user.getTwoFactorAttempts() : 0;
                if (attempts >= OTP_MAX_ATTEMPTS) {
                        user.setTwoFactorOtp(null);
                        user.setTwoFactorOtpExpiry(null);
                        user.setTwoFactorAttempts(0);
                        userRepository.save(user);
                        throw new IllegalArgumentException("Too many incorrect OTP attempts. Please request a new verification code.");
                }

                String suppliedOtp = request.getOtp().trim();
                String storedOtp = user.getTwoFactorOtp().trim();
                boolean matches = storedOtp.equals(sha256Hex(suppliedOtp))
                                || (storedOtp.length() == 6 && storedOtp.equals(suppliedOtp));

                if (!matches) {
                        int nextAttempts = attempts + 1;
                        if (nextAttempts >= OTP_MAX_ATTEMPTS) {
                                user.setTwoFactorOtp(null);
                                user.setTwoFactorOtpExpiry(null);
                                user.setTwoFactorAttempts(0);
                                userRepository.save(user);
                                throw new IllegalArgumentException("Too many incorrect OTP attempts. Code invalidated; please request a new one.");
                        }
                        user.setTwoFactorAttempts(nextAttempts);
                        userRepository.save(user);
                        throw new IllegalArgumentException("Invalid verification code. Please check and try again.");
                }

                user.setTwoFactorOtp(null);
                user.setTwoFactorOtpExpiry(null);
                user.setTwoFactorAttempts(0);
                if (!Boolean.TRUE.equals(user.getIsEmailVerified())) {
                        user.setIsEmailVerified(true);
                }
                user.setLastLogin(LocalDateTime.now());
                userRepository.save(user);

                String jwt = jwtUtil.generateToken(user);

                return LoginResponse.builder()
                                .id(user.getId())
                                .userId(user.getUserId())
                                .firstName(user.getFirstName())
                                .lastName(user.getLastName())
                                .email(user.getEmail())
                                .phoneNumber(user.getPhoneNumber())
                                .role(user.getRole() != null ? user.getRole().getRoleName() : null)
                                .accessToken(jwt)
                                .refreshToken(null)
                                .lastLogin(user.getLastLogin())
                                .twoFactorRequired(false)
                                .message("Login successful")
                                .build();
        }

        @Override
        @org.springframework.transaction.annotation.Transactional
        public void resendTwoFactorOtp(String email) {
                String normalizedEmail = email.trim().toLowerCase();
                if (authRateLimitService != null) {
                        authRateLimitService.assertResendAllowed("resend-2fa", normalizedEmail, resolveClientIp());
                }
                UserEntity user = userRepository.findByEmail(normalizedEmail)
                                .orElseThrow(() -> new IllegalArgumentException("User not found"));

                if (Boolean.TRUE.equals(user.getIsDeleted())) {
                        throw new IllegalArgumentException("Profile doesn't exist");
                }
                if (Boolean.FALSE.equals(user.getIsActive())) {
                        throw new IllegalArgumentException("Account access blocked");
                }

                if (!Boolean.TRUE.equals(user.getTwoFactorEnabled()) && user.getTwoFactorOtp() == null) {
                        throw new IllegalArgumentException("No verification code has been requested. Sign in with \"Verify with Email OTP\" checked to receive a code first.");
                }

                LocalDateTime now = LocalDateTime.now();

                String otp = String.format("%06d", SECURE_RANDOM.nextInt(1_000_000));
                user.setTwoFactorOtp(sha256Hex(otp));
                user.setTwoFactorOtpExpiry(now.plusMinutes(OTP_VALIDITY_MINUTES));
                user.setTwoFactorAttempts(0);
                userRepository.save(user);

                emailService.sendTwoFactorOtpEmail(user.getEmail(), otp);
        }

        @Override
        public List<UserEntity> findAllUsers() {
                return userRepository.findAll();
        }

        @Override
        @org.springframework.transaction.annotation.Transactional
        public void updateFcmToken(String fcmToken) {
                UserEntity currentUser = org.proj.security.SecurityUtils.getCurrentUser();
                if (currentUser == null) {
                        throw new org.springframework.security.access.AccessDeniedException("User must be authenticated to update FCM token");
                }
                currentUser.setFcmToken(fcmToken != null && !fcmToken.isBlank() ? fcmToken.trim() : null);
                userRepository.save(currentUser);
        }
}

