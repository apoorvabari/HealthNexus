package org.proj.controller;

import com.twilio.security.RequestValidator;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.proj.service.communication.VoiceService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/api/public/twilio")
@RequiredArgsConstructor
public class TwilioCallbackController {

    private final VoiceService voiceService;

    @Value("${twilio.auth-token:}")
    private String twilioAuthToken;

    private boolean isValidTwilioSignature(HttpServletRequest request, Map<String, String> params, String signature) {
        if (twilioAuthToken == null || twilioAuthToken.isBlank()) {
            log.warn("Twilio auth token is not configured; skipping signature validation");
            return true;
        }
        if (signature == null || signature.isBlank()) {
            return false;
        }
        StringBuffer url = request.getRequestURL();
        String query = request.getQueryString();
        if (query != null && !query.isBlank()) {
            url.append('?').append(query);
        }
        return new RequestValidator(twilioAuthToken).validate(url.toString(), params, signature);
    }

    /**
     * Dynamically serve TwiML instructions when Twilio executes an outbound voice call.
     */
    @PostMapping(value = "/voice-twiml", produces = MediaType.APPLICATION_XML_VALUE)
    public ResponseEntity<String> getVoiceTwiml(
            @RequestParam(value = "message", required = false) String message,
            @RequestParam Map<String, String> allParams,
            @RequestHeader(value = "X-Twilio-Signature", required = false) String twilioSignature,
            HttpServletRequest request
    ) {
        if (!isValidTwilioSignature(request, allParams, twilioSignature)) {
            log.warn("Rejected Twilio voice-twiml request with invalid X-Twilio-Signature");
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        log.info("Serving dynamic TwiML for Twilio voice callback. Params: {}", allParams.keySet());
        String textToSpeak = (message != null && !message.isBlank())
                ? message
                : "Hello. This is an automated notification from HealthNexus.";
        String twimlXml = voiceService.generateTwiML(textToSpeak);
        return ResponseEntity.ok(twimlXml);
    }

    /**
     * Track delivery receipts and call completion status from Twilio.
     */
    @PostMapping("/status-callback")
    public ResponseEntity<Void> handleStatusCallback(
            @RequestParam Map<String, String> payload,
            @RequestHeader(value = "X-Twilio-Signature", required = false) String twilioSignature,
            HttpServletRequest request
    ) {
        if (!isValidTwilioSignature(request, payload, twilioSignature)) {
            log.warn("Rejected Twilio status-callback request with invalid X-Twilio-Signature");
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        String messageSid = payload.get("MessageSid");
        String callSid = payload.get("CallSid");
        String messageStatus = payload.get("MessageStatus");
        String callStatus = payload.get("CallStatus");
        String to = payload.get("To");

        if (callSid != null) {
            log.info("Twilio Voice Call Status Event: CallSid={}, To={}, CallStatus={}", callSid, to, callStatus);
        } else if (messageSid != null) {
            log.info("Twilio Message Status Event: MessageSid={}, To={}, MessageStatus={}", messageSid, to, messageStatus);
        } else {
            log.info("Twilio Status Event: {}", payload);
        }

        return ResponseEntity.ok().build();
    }
}
