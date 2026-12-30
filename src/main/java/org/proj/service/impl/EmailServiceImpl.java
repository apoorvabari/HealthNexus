package org.proj.service.impl;

import lombok.RequiredArgsConstructor;
import org.proj.service.EmailService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class EmailServiceImpl implements EmailService {

    private static final Logger logger =
            LoggerFactory.getLogger(EmailServiceImpl.class);

    private final JavaMailSender mailSender;

    @Value("${spring.mail.username}")
    private String fromEmail;

    @Value("${app.password-reset.frontend-url}")
    private String passwordResetFrontendUrl;

    @Value("${app.frontend.base-url}")
    private String frontendBaseUrl;

    private String getSanitizedFromEmail() {
        return (fromEmail == null || fromEmail.trim().isBlank() || fromEmail.contains("[") || fromEmail.contains("]")) ? "[EMAIL_ADDRESS]" : fromEmail.trim();
    }

    @Override
    @Async
    public void sendPasswordResetEmail(
            String email,
            String token) {

        String resetLink =
                passwordResetFrontendUrl
                        + "?token="
                        + token
                        + "&email="
                        + email;

        SimpleMailMessage message =
                new SimpleMailMessage();

        message.setFrom(getSanitizedFromEmail());
        message.setTo(email);
        message.setSubject("HealthNexus - Password Reset");

        message.setText(
                "Hello,\n\n"
                        + "We received a request to reset your HealthNexus password.\n\n"
                        + "Use the following link to reset your password:\n\n"
                        + resetLink
                        + "\n\n"
                        + "This link will expire in 15 minutes.\n\n"
                        + "If you did not request a password reset, you can safely ignore this email.\n\n"
                        + "HealthNexus"
        );

        try {

            mailSender.send(message);

            logger.info(
                    "Password reset email sent successfully");

        } catch (Exception e) {

            logger.error(
                    "Failed to send password reset email to recipient: {}",
                    email,
                    e);

            throw new RuntimeException("Failed to send password reset email", e);
        }
    }

    @Override
    @Async
    public void sendVerificationEmail(
            String email,
            String token) {

        String baseUrl = (frontendBaseUrl != null ? frontendBaseUrl.trim() : "")
                .replaceAll("/+$", "");
        String encodedEmail = java.net.URLEncoder.encode(
                email != null ? email.trim() : "",
                java.nio.charset.StandardCharsets.UTF_8);

        String verifyLink =
                baseUrl
                        + "/verify-email?token="
                        + token
                        + "&email="
                        + encodedEmail;

        SimpleMailMessage message =
                new SimpleMailMessage();

        message.setFrom(getSanitizedFromEmail());
        message.setTo(email);
        message.setSubject("HealthNexus - Email Verification");

        message.setText(
                "Hello,\n\n"
                        + "Welcome to HealthNexus! Please verify your email address by clicking the link below:\n\n"
                        + verifyLink
                        + "\n\n"
                        + "This verification link will expire in 24 hours.\n\n"
                        + "If you did not create a HealthNexus account, you can safely ignore this email.\n\n"
                        + "HealthNexus"
        );

        try {

            mailSender.send(message);

            logger.info(
                    "Email verification email sent successfully");

        } catch (Exception e) {

            logger.error(
                    "Failed to send verification email to recipient: {}",
                    email,
                    e);

            throw new RuntimeException("Failed to send verification email", e);
        }
    }

    @Override
    public void sendTwoFactorOtpEmail(
            String email,
            String otp) {

        String sender = getSanitizedFromEmail();
        if ("[EMAIL_ADDRESS]".equals(sender) || !sender.contains("@")) {
            logger.error("2FA OTP email cannot be sent: MAIL_USERNAME is not configured.");
            throw new IllegalStateException("Email service is not configured. Please set MAIL_USERNAME and MAIL_PASSWORD.");
        }

        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(sender);
        message.setTo(email);
        message.setSubject("HealthNexus - Two-Factor Authentication Code");

        message.setText(
                "Hello,\n\n"
                        + "Your HealthNexus login verification code is:\n\n"
                        + "    " + otp + "\n\n"
                        + "This code will expire in 5 minutes.\n\n"
                        + "If you did not attempt to log in to HealthNexus, please change your password immediately.\n\n"
                        + "HealthNexus Security Team"
        );

        try {
            mailSender.send(message);
            logger.info("2FA OTP email dispatched successfully");
        } catch (Exception e) {
            logger.error("Failed to dispatch 2FA OTP email via SMTP: {}", e.getMessage());
            throw new IllegalStateException("Unable to send verification email. Please verify SMTP settings and try again.");
        }
    }

    @Override
    @Async
    public void sendWalkInActivationEmail(
            String email,
            String firstName,
            String hospitalName,
            String token) {

        String activationLink =
                frontendBaseUrl
                        + "/set-password?token="
                        + token
                        + "&email="
                        + email;

        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(getSanitizedFromEmail());
        message.setTo(email);
        message.setSubject("HealthNexus - Set Your Account Password");

        String greetingName = (firstName != null && !firstName.isBlank()) ? firstName.trim() : "Patient";
        String clinicName = (hospitalName != null && !hospitalName.isBlank()) ? hospitalName.trim() : "HealthNexus";

        message.setText(
                "Hello " + greetingName + ",\n\n"
                        + clinicName + " has registered your walk-in patient account on HealthNexus.\n\n"
                        + "Please use the link below to set your password and verify your email address (valid for 48 hours):\n\n"
                        + activationLink
                        + "\n\n"
                        + "If you did not visit " + clinicName + ", you can safely ignore this email.\n\n"
                        + "HealthNexus"
        );

        try {
            mailSender.send(message);
            logger.info("Walk-in activation email sent successfully");
        } catch (Exception e) {
            logger.warn("Could not dispatch walk-in activation email via SMTP: {}", e.getMessage());
        }
    }
}