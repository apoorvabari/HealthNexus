package org.proj.controller;

import lombok.RequiredArgsConstructor;
import org.proj.dto.VideoSignalMessage;
import org.proj.entity.AppointmentEntity;
import org.proj.entity.NotificationEntity.NotificationType;
import org.proj.entity.UserEntity;
import org.proj.repository.AppointmentRepo;
import org.proj.repository.UserRepo;
import org.proj.service.NotificationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import java.security.Principal;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Zero-cost, feature-flagged WebRTC signaling controller (STOMP over existing /ws-healthnexus).
 *
 * Disabled by default (app.video.enabled=false). When disabled, this bean is NOT registered
 * and zero signaling routes exist.
 *
 * - Enforces per-appointment active-call locking via shared callSessionId.
 * - Rejects overlapping calls with CALL_BUSY instead of clobbering active sessions.
 * - Clears active session on LEAVE/CALL_DECLINE only when callSessionId matches.
 * - Deduplicates DB notifications per callSessionId.
 * - Relays ONLY signaling metadata — never raw audio/video packets.
 */
@Controller
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.video.enabled", havingValue = "true")
public class VideoSignalingController {

    private static final Logger log = LoggerFactory.getLogger(VideoSignalingController.class);
    private static final String VIDEO_TOPIC_PREFIX = "/topic/video/";
    private static final String VIDEO_USER_TOPIC_PREFIX = "/topic/video/user/";
    private static final long RINGING_STALE_TIMEOUT_MS = 60_000L;

    private enum CallState {
        RINGING,
        ACTIVE
    }

    private record ActiveCallSession(
            String callSessionId,
            UUID initiatorUserId,
            String initiatorRole,
            CallState state,
            long startedAt
    ) {}

    private final AppointmentRepo appointmentRepo;
    private final UserRepo userRepo;
    private final SimpMessagingTemplate messagingTemplate;
    private final NotificationService notificationService;

    private final Map<UUID, ActiveCallSession> activeCalls = new ConcurrentHashMap<>();
    private final Set<String> notifiedCallSessionIds = ConcurrentHashMap.newKeySet();

    @GetMapping("/api/video/status")
    @ResponseBody
    public Map<String, Object> status() {
        return Map.of(
                "enabled", true,
                "mode", "p2p-stun-only",
                "iceServers", new String[]{"stun:stun.l.google.com:19302"}
        );
    }

    @MessageMapping("/video/{appointmentId}/signal")
    @Transactional(readOnly = true)
    public void relaySignal(
            @DestinationVariable UUID appointmentId,
            @Payload VideoSignalMessage payload,
            SimpMessageHeaderAccessor headerAccessor) {

        UserEntity currentUser = extractCurrentUser(headerAccessor.getUser());
        if (currentUser == null || currentUser.getId() == null) {
            throw new AccessDeniedException("Authentication required for video signaling");
        }

        if (appointmentId == null || payload == null || payload.getType() == null) {
            throw new IllegalArgumentException("Invalid video signaling payload");
        }

        AppointmentEntity appointment = appointmentRepo.findById(appointmentId)
                .orElseThrow(() -> new AccessDeniedException("Appointment not found"));

        boolean isPatientOwner = appointment.getPatient() != null
                && appointment.getPatient().getAccount() != null
                && currentUser.getId().equals(appointment.getPatient().getAccount().getId());

        boolean isDoctorOwner = appointment.getDoctor() != null
                && appointment.getDoctor().getAccount() != null
                && currentUser.getId().equals(appointment.getDoctor().getAccount().getId());

        if (!isPatientOwner && !isDoctorOwner) {
            log.warn("Blocked unauthorized video signal for appointment {} by user {}", appointmentId, currentUser.getId());
            throw new AccessDeniedException("You are not authorized for this video consultation room");
        }

        if ((payload.getType() == VideoSignalMessage.SignalType.CALL_INVITE
                || payload.getType() == VideoSignalMessage.SignalType.JOIN)
                && appointment.getAppointmentStatus() != AppointmentEntity.AppointmentStatus.IN_PROGRESS) {
            throw new AccessDeniedException(
                    "Video call can only start after receptionist check-in and doctor calls in the patient."
            );
        }

        String senderRole = isDoctorOwner ? "DOCTOR" : "PATIENT";
        String senderName = buildFullName(currentUser, isDoctorOwner ? "Doctor" : "Patient");
        String sessionId = normalizeSessionId(payload.getCallSessionId());
        long now = System.currentTimeMillis();

        String normalizedAppointmentId = appointmentId.toString().toLowerCase();
        ActiveCallSession currentSession = activeCalls.get(appointmentId);
        if (currentSession != null
                && currentSession.state() == CallState.RINGING
                && (now - currentSession.startedAt()) > RINGING_STALE_TIMEOUT_MS) {
            activeCalls.remove(appointmentId, currentSession);
            notifiedCallSessionIds.remove(currentSession.callSessionId());
            currentSession = null;
        }

        if (payload.getType() == VideoSignalMessage.SignalType.CALL_INVITE) {
            if (sessionId == null) {
                sessionId = UUID.randomUUID().toString();
            }
            if (currentSession != null && !currentSession.callSessionId().equals(sessionId)) {
                // If the OTHER participant of the same appointment opens the call while RINGING,
                // merge them into the existing session instead of stranding both in RINGING.
                if (currentSession.state() == CallState.RINGING
                        && !currentUser.getId().equals(currentSession.initiatorUserId())) {
                    sessionId = currentSession.callSessionId();
                    activeCalls.put(
                            appointmentId,
                            new ActiveCallSession(
                                    sessionId,
                                    currentSession.initiatorUserId(),
                                    currentSession.initiatorRole(),
                                    CallState.ACTIVE,
                                    currentSession.startedAt()
                            )
                    );
                    VideoSignalMessage autoAccept = VideoSignalMessage.builder()
                            .appointmentId(appointmentId)
                            .callSessionId(sessionId)
                            .senderUserId(currentUser.getId())
                            .senderRole(senderRole)
                            .senderName(senderName)
                            .type(VideoSignalMessage.SignalType.CALL_ACCEPT)
                            .timestamp(now)
                            .build();
                    messagingTemplate.convertAndSend(VIDEO_TOPIC_PREFIX + normalizedAppointmentId, autoAccept);
                    return;
                }
                sendBusySignal(appointmentId, sessionId, currentUser.getId(), senderRole, now);
                return;
            }
            activeCalls.put(
                    appointmentId,
                    new ActiveCallSession(sessionId, currentUser.getId(), senderRole, CallState.RINGING, now)
            );
        } else if (payload.getType() == VideoSignalMessage.SignalType.CALL_ACCEPT
                || payload.getType() == VideoSignalMessage.SignalType.OFFER
                || payload.getType() == VideoSignalMessage.SignalType.ANSWER) {
            if (sessionId == null && currentSession != null) {
                sessionId = currentSession.callSessionId();
            }
            if (currentSession != null && sessionId != null && !currentSession.callSessionId().equals(sessionId)) {
                sendBusySignal(appointmentId, sessionId, currentUser.getId(), senderRole, now);
                return;
            }
            if (sessionId != null) {
                activeCalls.put(
                        appointmentId,
                        new ActiveCallSession(
                                sessionId,
                                currentSession != null ? currentSession.initiatorUserId() : currentUser.getId(),
                                currentSession != null ? currentSession.initiatorRole() : senderRole,
                                CallState.ACTIVE,
                                currentSession != null ? currentSession.startedAt() : now
                        )
                );
            }
        } else if (payload.getType() == VideoSignalMessage.SignalType.JOIN) {
            if (sessionId == null && currentSession != null) {
                sessionId = currentSession.callSessionId();
            } else if (sessionId != null && currentSession == null) {
                activeCalls.put(
                        appointmentId,
                        new ActiveCallSession(sessionId, currentUser.getId(), senderRole, CallState.RINGING, now)
                );
            }
        } else if (payload.getType() == VideoSignalMessage.SignalType.LEAVE
                || payload.getType() == VideoSignalMessage.SignalType.CALL_DECLINE) {
            if (currentSession != null
                    && sessionId != null
                    && currentSession.callSessionId().equals(sessionId)) {
                activeCalls.remove(appointmentId, currentSession);
                notifiedCallSessionIds.remove(sessionId);
            }
        }

        VideoSignalMessage outbound = VideoSignalMessage.builder()
                .appointmentId(appointmentId)
                .callSessionId(sessionId)
                .senderUserId(currentUser.getId())
                .senderRole(senderRole)
                .senderName(senderName)
                .type(payload.getType())
                .sdp(payload.getSdp())
                .candidate(payload.getCandidate())
                .sdpMid(payload.getSdpMid())
                .sdpMLineIndex(payload.getSdpMLineIndex())
                .audioEnabled(payload.getAudioEnabled())
                .videoEnabled(payload.getVideoEnabled())
                .timestamp(now)
                .build();

        messagingTemplate.convertAndSend(VIDEO_TOPIC_PREFIX + normalizedAppointmentId, outbound);

        if (payload.getType() == VideoSignalMessage.SignalType.CALL_INVITE
                || payload.getType() == VideoSignalMessage.SignalType.JOIN) {
            UserEntity recipient = isDoctorOwner
                    ? (appointment.getPatient() != null ? appointment.getPatient().getAccount() : null)
                    : (appointment.getDoctor() != null ? appointment.getDoctor().getAccount() : null);

            if (recipient != null && recipient.getId() != null) {
                // Deliver real-time incoming-call signal to recipient's user topic
                if (payload.getType() == VideoSignalMessage.SignalType.CALL_INVITE) {
                    messagingTemplate.convertAndSend(VIDEO_USER_TOPIC_PREFIX + recipient.getId(), outbound);
                }

                // Deduplicate persistent in-app notification per callSessionId
                if (sessionId != null && notifiedCallSessionIds.add(sessionId)) {
                    try {
                        String body = isDoctorOwner
                                ? "Dr. " + senderName + " is calling you for appointment "
                                        + appointment.getAppointmentNumber() + ". Open your appointment to join."
                                : senderName + " is calling you for appointment "
                                        + appointment.getAppointmentNumber() + ". Open your appointment to join.";
                        notificationService.createNotification(
                                recipient,
                                "Incoming Video Call",
                                body,
                                NotificationType.GENERAL
                        );
                    } catch (Exception ex) {
                        log.warn("Failed to create video call notification for appointment {}: {}", appointmentId, ex.getMessage());
                    }
                }
            }
        }
    }

    private void sendBusySignal(
            UUID appointmentId,
            String attemptedSessionId,
            UUID senderUserId,
            String senderRole,
            long now) {
        VideoSignalMessage busy = VideoSignalMessage.builder()
                .appointmentId(appointmentId)
                .callSessionId(attemptedSessionId)
                .senderUserId(senderUserId)
                .senderRole(senderRole)
                .type(VideoSignalMessage.SignalType.CALL_BUSY)
                .timestamp(now)
                .build();
        messagingTemplate.convertAndSend(VIDEO_TOPIC_PREFIX + appointmentId.toString().toLowerCase(), busy);
    }

    private String normalizeSessionId(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String buildFullName(UserEntity user, String fallback) {
        String first = user.getFirstName() != null ? user.getFirstName().trim() : "";
        String last = user.getLastName() != null ? user.getLastName().trim() : "";
        String combined = (first + " " + last).trim();
        return combined.isEmpty() ? fallback : combined;
    }

    private UserEntity extractCurrentUser(Principal principal) {
        if (principal == null) {
            return null;
        }
        if (principal instanceof Authentication auth) {
            Object p = auth.getPrincipal();
            if (p instanceof UserEntity user) {
                return user;
            }
            if (p instanceof UserDetails userDetails && userDetails.getUsername() != null) {
                return userRepo.findByEmail(userDetails.getUsername().trim().toLowerCase()).orElse(null);
            }
        }
        String name = principal.getName();
        if (name == null || name.isBlank()) {
            return null;
        }
        String trimmed = name.trim();
        UserEntity byEmail = userRepo.findByEmail(trimmed.toLowerCase()).orElse(null);
        if (byEmail != null) {
            return byEmail;
        }
        try {
            return userRepo.findById(UUID.fromString(trimmed)).orElse(null);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
