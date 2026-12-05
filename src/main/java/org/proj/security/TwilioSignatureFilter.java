package org.proj.security;

import com.twilio.security.RequestValidator;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * Verifies cryptographic X-Twilio-Signature headers on incoming /api/public/twilio/** webhooks.
 */
@Component
public class TwilioSignatureFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(TwilioSignatureFilter.class);

    @Value("${twilio.enabled:false}")
    private boolean twilioEnabled;

    @Value("${twilio.auth-token:}")
    private String authToken;

    @Value("${twilio.callback-base-url:http://localhost:8080}")
    private String callbackBaseUrl;

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain)
            throws ServletException, IOException {

        String uri = request.getRequestURI();
        if (uri == null || !uri.startsWith("/api/public/twilio/")) {
            filterChain.doFilter(request, response);
            return;
        }

        if (!twilioEnabled) {
            log.warn("Rejected Twilio webhook to {} because Twilio integration is disabled", uri);
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "Twilio webhooks are disabled.");
            return;
        }

        if (authToken == null || authToken.isBlank()) {
            log.error("Twilio webhook received at {} but twilio.auth-token is missing", uri);
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "Webhook signature verification misconfigured.");
            return;
        }

        String signature = request.getHeader("X-Twilio-Signature");
        if (signature == null || signature.isBlank()) {
            log.warn("Missing X-Twilio-Signature header on Twilio webhook {}", uri);
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "Missing X-Twilio-Signature.");
            return;
        }

        String baseUrl = resolveBaseUrl(request);
        String fullUrl = baseUrl + uri + (request.getQueryString() != null ? "?" + request.getQueryString() : "");

        Map<String, String> params = new HashMap<>();
        request.getParameterMap().forEach((k, v) -> {
            if (v != null && v.length > 0) {
                params.put(k, v[0]);
            }
        });

        RequestValidator validator = new RequestValidator(authToken.trim());
        if (!validator.validate(fullUrl, params, signature.trim())) {
            log.warn("Invalid X-Twilio-Signature for URL {}", fullUrl);
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "Invalid X-Twilio-Signature.");
            return;
        }

        filterChain.doFilter(request, response);
    }

    private String resolveBaseUrl(HttpServletRequest request) {
        if (callbackBaseUrl != null && !callbackBaseUrl.isBlank()) {
            return callbackBaseUrl.trim().replaceAll("/+$", "");
        }
        String proto = request.getHeader("X-Forwarded-Proto");
        String host = request.getHeader("X-Forwarded-Host");
        if (proto != null && !proto.isBlank() && host != null && !host.isBlank()) {
            return proto.split(",")[0].trim() + "://" + host.split(",")[0].trim();
        }
        return request.getScheme() + "://" + request.getServerName()
                + ((request.getServerPort() == 80 || request.getServerPort() == 443) ? "" : ":" + request.getServerPort());
    }
}
