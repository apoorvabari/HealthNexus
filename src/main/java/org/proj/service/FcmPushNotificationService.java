package org.proj.service;

import com.google.firebase.FirebaseApp;
import com.google.firebase.messaging.AndroidConfig;
import com.google.firebase.messaging.AndroidNotification;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.Message;
import com.google.firebase.messaging.Notification;
import lombok.extern.slf4j.Slf4j;
import org.proj.entity.UserEntity;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class FcmPushNotificationService {

    @Async
    public void sendPushNotification(UserEntity recipient, String title, String body, String type) {
        if (recipient == null || recipient.getFcmToken() == null || recipient.getFcmToken().isBlank()) {
            return;
        }

        if (FirebaseApp.getApps().isEmpty()) {
            log.debug("FirebaseApp not initialized. Skipping FCM dispatch to user {}.", recipient.getId());
            return;
        }

        try {
            Notification notification = Notification.builder()
                    .setTitle(title)
                    .setBody(body)
                    .build();

            AndroidConfig androidConfig = AndroidConfig.builder()
                    .setPriority(AndroidConfig.Priority.HIGH)
                    .setNotification(AndroidNotification.builder()
                            .setChannelId("healthnexus-alerts")
                            .setSound("default")
                            .setDefaultVibrateTimings(true)
                            .build())
                    .build();

            Message message = Message.builder()
                    .setToken(recipient.getFcmToken().trim())
                    .setNotification(notification)
                    .setAndroidConfig(androidConfig)
                    .putData("type", type != null ? type : "GENERAL")
                    .build();

            FirebaseMessaging.getInstance().sendAsync(message);
            log.info("FCM push notification successfully dispatched to user {}", recipient.getId());
        } catch (Exception e) {
            log.warn("Failed to dispatch FCM push notification to user {}: {}", recipient.getId(), e.getMessage());
        }
    }
}
