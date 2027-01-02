package org.proj.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

/**
 * Lightweight WebRTC signaling payload for 1-on-1 doctor-patient PoC.
 * Carries ONLY SDP/ICE/call-control metadata — never raw audio or video bytes.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class VideoSignalMessage {

    public enum SignalType {
        CALL_INVITE,
        CALL_ACCEPT,
        CALL_DECLINE,
        CALL_BUSY,
        JOIN,
        OFFER,
        ANSWER,
        ICE_CANDIDATE,
        LEAVE,
        MEDIA_STATE
    }

    private UUID appointmentId;
    private String callSessionId;
    private UUID senderUserId;
    private String senderRole;
    private String senderName;
    private SignalType type;
    private String sdp;
    private String candidate;
    private String sdpMid;
    private Integer sdpMLineIndex;
    private Boolean audioEnabled;
    private Boolean videoEnabled;
    private Long timestamp;
}
