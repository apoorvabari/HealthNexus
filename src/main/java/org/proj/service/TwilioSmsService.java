package org.proj.service;

import com.twilio.rest.api.v2010.account.Message;
import com.twilio.type.PhoneNumber;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class TwilioSmsService {

    @Value("${twilio.enabled:false}")
    private boolean enabled;

    @Value("${twilio.phone-number:}")
    private String fromPhoneNumber;

    @Async
    public void sendSms(String toPhoneNumber, String messageBody) {
        if (!enabled || toPhoneNumber == null || toPhoneNumber.isBlank() || fromPhoneNumber == null || fromPhoneNumber.isBlank()) {
            return;
        }
        try {
            Message.creator(
                    new PhoneNumber(toPhoneNumber.trim()),
                    new PhoneNumber(fromPhoneNumber.trim()),
                    messageBody
            ).create();
            log.info("Twilio SMS dispatched successfully to {}", toPhoneNumber);
        } catch (Exception e) {
            log.error("Failed to send Twilio SMS to {}: {}", toPhoneNumber, e.getMessage());
        }
    }
}
