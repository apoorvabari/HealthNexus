package org.proj.security;

import org.proj.exception.TooManyRequestsException;
import org.springframework.security.authentication.LockedException;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Self-contained account lockout, per-IP login throttling, and resend cooldown service.
 * Works zero-config without requiring external Redis infrastructure.
 */
@Service
public class AuthRateLimitService {

    private static final int MAX_LOGIN_FAILURES = 5;
    private static final long LOCK_MILLIS = Duration.ofMinutes(15).toMillis();

    private static final int MAX_IP_REQUESTS_PER_MINUTE = 20;
    private static final long IP_WINDOW_MILLIS = Duration.ofMinutes(1).toMillis();

    private static final long RESEND_COOLDOWN_MILLIS = Duration.ofSeconds(60).toMillis();
    private static final int MAX_RESENDS_PER_HOUR = 5;
    private static final long HOUR_MILLIS = Duration.ofHours(1).toMillis();

    private static final int MAX_TRACKED_KEYS = 50_000;

    private record FailureWindow(int count, long windowEndsAt, long lockedUntil) {}
    private record CounterWindow(int count, long windowEndsAt) {}

    private final Map<String, FailureWindow> loginFailures = new ConcurrentHashMap<>();
    private final Map<String, CounterWindow> ipLoginRequests = new ConcurrentHashMap<>();
    private final Map<String, Long> resendCooldowns = new ConcurrentHashMap<>();
    private final Map<String, CounterWindow> hourlyResends = new ConcurrentHashMap<>();

    public void checkLoginAllowed(String email, String clientIp) {
        long now = System.currentTimeMillis();
        evictIfOversized(now);

        if (clientIp != null && !clientIp.isBlank()) {
            String ipKey = clientIp.trim();
            CounterWindow current = ipLoginRequests.compute(ipKey, (k, existing) -> {
                if (existing == null || existing.windowEndsAt() <= now) {
                    return new CounterWindow(1, now + IP_WINDOW_MILLIS);
                }
                return new CounterWindow(existing.count() + 1, existing.windowEndsAt());
            });
            if (current.count() > MAX_IP_REQUESTS_PER_MINUTE) {
                throw new TooManyRequestsException("Too many login requests from your network. Please wait a minute and try again.");
            }
        }

        if (email != null && !email.isBlank()) {
            String emailKey = email.trim().toLowerCase();
            FailureWindow fw = loginFailures.get(emailKey);
            if (fw != null && fw.lockedUntil() > now) {
                long minutesLeft = Math.max(1L, (fw.lockedUntil() - now + 59_999L) / 60_000L);
                throw new LockedException("Too many failed login attempts. Try again in " + minutesLeft + " minute(s).");
            }
        }
    }

    public void recordLoginFailure(String email) {
        if (email == null || email.isBlank()) {
            return;
        }
        long now = System.currentTimeMillis();
        String emailKey = email.trim().toLowerCase();
        loginFailures.compute(emailKey, (k, existing) -> {
            if (existing == null || (existing.windowEndsAt() <= now && existing.lockedUntil() <= now)) {
                return new FailureWindow(1, now + LOCK_MILLIS, 0L);
            }
            int nextCount = existing.count() + 1;
            long lockedUntil = nextCount >= MAX_LOGIN_FAILURES ? (now + LOCK_MILLIS) : existing.lockedUntil();
            return new FailureWindow(nextCount, existing.windowEndsAt(), lockedUntil);
        });
    }

    public void resetLoginFailures(String email) {
        if (email != null && !email.isBlank()) {
            loginFailures.remove(email.trim().toLowerCase());
        }
    }

    public void assertResendAllowed(String action, String identifier, String clientIp) {
        long now = System.currentTimeMillis();
        evictIfOversized(now);

        String targetKey = action + ":" + (identifier != null ? identifier.trim().toLowerCase() : "unknown");
        Long cooldownEnds = resendCooldowns.get(targetKey);
        if (cooldownEnds != null && cooldownEnds > now) {
            long secs = Math.max(1L, (cooldownEnds - now + 999L) / 1000L);
            throw new TooManyRequestsException("Please wait " + secs + " seconds before requesting another email.");
        }

        CounterWindow hourly = hourlyResends.compute(targetKey, (k, existing) -> {
            if (existing == null || existing.windowEndsAt() <= now) {
                return new CounterWindow(1, now + HOUR_MILLIS);
            }
            return new CounterWindow(existing.count() + 1, existing.windowEndsAt());
        });
        if (hourly.count() > MAX_RESENDS_PER_HOUR) {
            throw new TooManyRequestsException("Hourly limit reached. Please try again later.");
        }

        if (clientIp != null && !clientIp.isBlank()) {
            String ipKey = action + ":ip:" + clientIp.trim();
            CounterWindow ipHourly = hourlyResends.compute(ipKey, (k, existing) -> {
                if (existing == null || existing.windowEndsAt() <= now) {
                    return new CounterWindow(1, now + HOUR_MILLIS);
                }
                return new CounterWindow(existing.count() + 1, existing.windowEndsAt());
            });
            if (ipHourly.count() > MAX_RESENDS_PER_HOUR * 3) {
                throw new TooManyRequestsException("Too many requests from your network. Please try again later.");
            }
        }

        resendCooldowns.put(targetKey, now + RESEND_COOLDOWN_MILLIS);
    }

    private void evictIfOversized(long now) {
        if (loginFailures.size() > MAX_TRACKED_KEYS) {
            loginFailures.entrySet().removeIf(e -> e.getValue().windowEndsAt() <= now && e.getValue().lockedUntil() <= now);
        }
        if (ipLoginRequests.size() > MAX_TRACKED_KEYS) {
            ipLoginRequests.entrySet().removeIf(e -> e.getValue().windowEndsAt() <= now);
        }
        if (resendCooldowns.size() > MAX_TRACKED_KEYS) {
            resendCooldowns.entrySet().removeIf(e -> e.getValue() <= now);
        }
        if (hourlyResends.size() > MAX_TRACKED_KEYS) {
            hourlyResends.entrySet().removeIf(e -> e.getValue().windowEndsAt() <= now);
        }
    }
}
