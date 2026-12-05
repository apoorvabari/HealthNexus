package org.proj.service;

import com.twilio.rest.api.v2010.account.Call;
import com.twilio.type.PhoneNumber;
import com.twilio.type.Twiml;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class TwilioVoiceService {

    @Value("${twilio.enabled:false}")
    private boolean enabled;

    @Value("${twilio.phone-number:}")
    private String fromPhoneNumber;

    @Async
    public void makeAutomatedVoiceCall(String toPhoneNumber, String spokenMessage) {
        if (!enabled || toPhoneNumber == null || toPhoneNumber.isBlank() || fromPhoneNumber == null || fromPhoneNumber.isBlank()) {
            return;
        }
        try {
            String safeMessage = spokenMessage != null ? spokenMessage.replace("<", "&lt;").replace(">", "&gt;").replace("&", "&amp;") : "";
            String twimlXml = "<Response><Say language=\"en-IN\" voice=\"Polly.Aditi\">" 
                    + safeMessage + "</Say></Response>";

            Call.creator(
                    new PhoneNumber(toPhoneNumber.trim()),
                    new PhoneNumber(fromPhoneNumber.trim()),
                    new Twiml(twimlXml)
            ).create();
            log.info("Twilio voice call triggered successfully to {}", toPhoneNumber);
        } catch (Exception e) {
            log.error("Failed to initiate Twilio voice call to {}: {}", toPhoneNumber, e.getMessage());
        }
    }
}
