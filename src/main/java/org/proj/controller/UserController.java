package org.proj.controller;

import java.util.List;
import java.util.UUID;
import java.util.Map;
import org.proj.dto.CaptchaResponse;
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
import org.proj.entity.UserEntity;
import org.proj.service.UserService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import org.proj.dto.GoogleLoginRequest;
import org.proj.dto.VerifyResetTokenRequest;


import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/users")
public class UserController {

    @Autowired
    private UserService userService;

    @PostMapping("/register")
    public ResponseEntity<RegisterResponse> registerUser(
            @Valid @RequestBody RegisterRequest request) {

        RegisterResponse response =
                userService.register(request);

        return new ResponseEntity<>(
                response,
                HttpStatus.CREATED
        );
    }

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(
            @Valid @RequestBody LoginRequest request) {

        return ResponseEntity.ok(
                userService.login(request)
        );
    }

    @PostMapping("/logout")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<LogoutResponse> logout() {

        return ResponseEntity.ok(
                userService.logout()
        );
    }

    @GetMapping("/profile")
    public ResponseEntity<RegisterResponse> getProfile(
            Authentication authentication) {

        UserEntity userDetails =
                (UserEntity) authentication.getPrincipal();

        return ResponseEntity.ok(
                userService.getUserByEmail(
                        userDetails.getUsername()
                )
        );
    }

    @PutMapping("/profile")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<RegisterResponse> updateProfile(
            Authentication authentication,
            @Valid @RequestBody UpdateProfileRequest request) {

        UserEntity userDetails =
                (UserEntity) authentication.getPrincipal();

        return ResponseEntity.ok(
                userService.updateProfile(
                        userDetails.getUsername(),
                        request
                )
        );
    }

    @DeleteMapping("/profile")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, String>> deleteMyProfile(
            Authentication authentication) {

        UserEntity userDetails =
                (UserEntity) authentication.getPrincipal();

        userService.deleteMyProfile(userDetails.getUsername());

        return ResponseEntity.ok(
                Map.of("message", "Profile deleted successfully")
        );
    }

    @GetMapping("/{id}")
    @PreAuthorize("""
        hasRole('ADMIN')
        or
        (hasAnyRole('DOCTOR', 'RECEPTIONIST', 'PATIENT')
            and @securityService.isOwner(authentication, #id))
        """)
    public ResponseEntity<RegisterResponse> getUserById(
            @PathVariable UUID id) {

        return ResponseEntity.ok(
                userService.getUserById(id)
        );
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<PageResponse<RegisterResponse>> getAllUsers(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String role,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {

        return ResponseEntity.ok(
                userService.getAllUsers(
                        search,
                        role,
                        page,
                        size
                )
        );
    }

    @GetMapping("/filter")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<List<RegisterResponse>> filterUsers(
            @ModelAttribute UserFilterRequest request) {

        return ResponseEntity.ok(
                userService.filterUsers(request)
        );
    }

    @PutMapping("/{id}")
    @PreAuthorize("""
        hasRole('ADMIN')
        or
        (hasAnyRole('DOCTOR', 'RECEPTIONIST', 'PATIENT')
            and @securityService.isOwner(authentication, #id))
        """)
    public ResponseEntity<RegisterResponse> updateUser(
            @PathVariable UUID id,
            @Valid @RequestBody RegisterRequest request) {

        return ResponseEntity.ok(
                userService.updateUser(
                        id,
                        request
                )
        );
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<String> deleteUser(
            @PathVariable UUID id) {

        userService.deleteUser(id);

        return ResponseEntity.ok(
                "User deleted successfully"
        );
    }

    @PostMapping("/update-last-login")
    public ResponseEntity<String> updateLastLogin(
            Authentication authentication) {

        UserEntity userDetails =
                (UserEntity) authentication.getPrincipal();

        userService.updateLastLogin(
                userDetails.getUsername()
        );

        return ResponseEntity.ok(
                "Last login time updated successfully"
        );
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<Map<String, String>> forgotPassword(
            @RequestParam String email) {

        userService.requestPasswordReset(email);

        return ResponseEntity.ok(
                Map.of(
                        "message",
                        "If an account exists for this email, "
                                + "a password reset link has been sent."
                )
        );
    }

    @PostMapping("/reset-password")
    public ResponseEntity<Map<String, String>> resetPassword(
            @Valid @RequestBody PasswordResetRequest request) {

        userService.resetPassword(request);

        return ResponseEntity.ok(
           Map.of("message", "Password reset successfully")
        );
    }

    @PostMapping("/verify-email")
    public ResponseEntity<Map<String, String>> verifyEmail(
            @RequestParam String token) {

        userService.verifyEmail(token);

        return ResponseEntity.ok(
                Map.of(
                        "message",
                        "Email verified successfully. You can now log in."
                )
        );
    }

    @GetMapping("/verify-email")
    public ResponseEntity<Map<String, String>> verifyEmailViaGet(
            @RequestParam String token) {

        userService.verifyEmail(token);

        return ResponseEntity.ok(
                Map.of(
                        "message",
                        "Email verified successfully. You can now log in."
                )
        );
    }

    @PostMapping("/resend-verification")
    public ResponseEntity<Map<String, String>> resendVerification(
            @RequestParam String email) {

        userService.resendVerification(email);

        return ResponseEntity.ok(
                Map.of(
                        "message",
                        "If an unverified account exists for this email, a new verification link has been sent."
                )
        );
    }

    @PostMapping("/google-login")
    public ResponseEntity<LoginResponse> googleLogin(
            @Valid @RequestBody GoogleLoginRequest request) {

        return ResponseEntity.ok(
                userService.googleLogin(request)
        );
    }

    @PostMapping("/verify-reset-token")
    public ResponseEntity<Map<String, Object>> verifyResetToken(
            @Valid @RequestBody VerifyResetTokenRequest request) {

        boolean valid = userService.verifyResetToken(request.getToken());

        return ResponseEntity.ok(
                Map.of(
                        "valid", valid,
                        "message", valid ? "Reset token is valid." : "Invalid or expired reset token."
                )
        );
    }

    @GetMapping("/captcha")
    public ResponseEntity<CaptchaResponse> getCaptcha() {
        return ResponseEntity.ok(userService.generateCaptcha());
    }

    @PutMapping("/2fa")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> toggleTwoFactor(
            Authentication authentication,
            @RequestBody Map<String, Boolean> request) {

        UserEntity userDetails = (UserEntity) authentication.getPrincipal();
        boolean enabled = Boolean.TRUE.equals(request.get("enabled"));

        userService.setTwoFactorEnabled(userDetails.getId(), enabled);

        return ResponseEntity.ok(Map.of(
                "twoFactorEnabled", enabled,
                "message", enabled ? "Two-Factor Authentication enabled successfully." : "Two-Factor Authentication disabled successfully."
        ));
    }

    @PostMapping("/verify-2fa")
    public ResponseEntity<LoginResponse> verifyTwoFactor(
            @Valid @RequestBody TwoFactorVerifyRequest request) {

        return ResponseEntity.ok(
                userService.verifyTwoFactor(request)
        );
    }

    @PostMapping("/resend-2fa")
    public ResponseEntity<Map<String, String>> resendTwoFactor(
            @RequestParam String email) {

        userService.resendTwoFactorOtp(email);

        return ResponseEntity.ok(
                Map.of(
                        "message", "A new verification code has been sent to your email."
                )
        );
    }

    @PostMapping("/fcm-token")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, String>> updateFcmToken(@RequestBody Map<String, String> body) {
        userService.updateFcmToken(body != null ? body.get("fcmToken") : null);
        return ResponseEntity.ok(Map.of("message", "FCM token updated successfully"));
    }
}
