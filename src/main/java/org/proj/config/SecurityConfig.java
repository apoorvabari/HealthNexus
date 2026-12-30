package org.proj.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.proj.repository.AdminSystemSettingsRepo;
import org.proj.security.JwtAuthFilter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.http.HttpStatus;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

@EnableWebSecurity
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

        @Autowired
        private JwtAuthFilter jwtAuthFilter;

        @Autowired
        private org.proj.security.TwilioSignatureFilter twilioSignatureFilter;

        @Autowired
        private AdminSystemSettingsRepo adminSystemSettingsRepo;

        @Autowired
        private ObjectMapper objectMapper;

        @Value("${app.cors.allowed-origins:}")
        private String allowedOrigins;

        @Value("${app.frontend.base-url:}")
        private String frontendBaseUrl;

        @Bean
        @Order(1)
        public SecurityFilterChain publicSecurityFilterChain(HttpSecurity http) throws Exception {
                http
                                .securityMatcher(
                                                "/api/users/register",
                                                "/api/users/login",
                                                "/api/users/google-login",
                                                "/api/users/reset-password",
                                                "/api/users/forgot-password",
                                                "/api/users/verify-reset-token",
                                                "/api/users/verify-email",
                                                "/api/users/resend-verification",
                                                "/api/users/verify-2fa",
                                                "/api/users/resend-2fa",
                                                "/api/users/captcha",
                                                "/api/hospitals/public",
                                                "/api/departments/public",
                                                "/api/public/twilio/**",
                                                "/ws-healthnexus",
                                                "/ws-healthnexus/**")
                                .cors(Customizer.withDefaults())
                                .csrf(csrf -> csrf.disable())
                                .authorizeHttpRequests(auth -> auth
                                                // Explicit allow-list: each public URL with its exact HTTP method.
                                                .requestMatchers(org.springframework.http.HttpMethod.POST,
                                                                "/api/users/register",
                                                                "/api/users/login",
                                                                "/api/users/google-login",
                                                                "/api/users/reset-password",
                                                                "/api/users/forgot-password",
                                                                "/api/users/verify-reset-token",
                                                                "/api/users/verify-email",
                                                                "/api/users/resend-verification",
                                                                "/api/users/verify-2fa",
                                                                "/api/users/resend-2fa",
                                                                "/api/public/twilio/**")
                                                .permitAll()
                                                .requestMatchers(org.springframework.http.HttpMethod.GET,
                                                                "/api/users/verify-email",
                                                                "/api/users/captcha",
                                                                "/api/hospitals/public",
                                                                "/api/departments/public")
                                                .permitAll()
                                                .requestMatchers(org.springframework.http.HttpMethod.OPTIONS, "/**")
                                                .permitAll()
                                                .requestMatchers("/ws-healthnexus", "/ws-healthnexus/**").permitAll()
                                                // Anything else that reaches this chain (e.g. wrong method) is denied.
                                                .anyRequest().denyAll())
                                .sessionManagement(session -> session
                                                .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                                .addFilterBefore(
                                                twilioSignatureFilter,
                                                UsernamePasswordAuthenticationFilter.class);

                return http.build();
        }

        @Bean
        @Order(2)
        public SecurityFilterChain securityFilterChain(
                        HttpSecurity http,
                        AuthenticationProvider authenticationProvider) throws Exception {

                http
                                .cors(Customizer.withDefaults())
                                .csrf(csrf -> csrf.disable())
                                .authorizeHttpRequests(auth -> auth
                                                .requestMatchers(org.springframework.http.HttpMethod.OPTIONS, "/**")
                                                .permitAll()
                                                .anyRequest().authenticated())
                                .sessionManagement(session -> session
                                                .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                                .exceptionHandling(exceptions -> exceptions
                                                .authenticationEntryPoint(
                                                                new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                                .authenticationProvider(authenticationProvider)
                                .addFilterBefore(
                                                jwtAuthFilter,
                                                UsernamePasswordAuthenticationFilter.class)
                                .addFilterAfter(
                                                new org.proj.security.MaintenanceModeFilter(
                                                                adminSystemSettingsRepo,
                                                                objectMapper),
                                                JwtAuthFilter.class);

                return http.build();
        }

        @Bean
        public CorsConfigurationSource corsConfigurationSource() {

                List<String> origins = new java.util.ArrayList<>();
                if (allowedOrigins != null && !allowedOrigins.isBlank()) {
                        origins.addAll(Arrays.stream(allowedOrigins.split(","))
                                        .map(s -> s.trim())
                                        .filter(origin -> !origin.isEmpty())
                                        .collect(Collectors.toList()));
                }

                // Default development & mobile/web origins
                List<String> defaultOrigins = List.of(
                                "http://localhost:5173",
                                "http://127.0.0.1:5173",
                                "http://localhost:8081",
                                "http://localhost:8082",
                                "http://10.0.2.2:8080");

                for (String defaultOrigin : defaultOrigins) {
                        if (!origins.contains(defaultOrigin)) {
                                origins.add(defaultOrigin);
                        }
                }

                if (frontendBaseUrl != null && !frontendBaseUrl.isBlank()) {
                        String normalizedFrontend = frontendBaseUrl.trim().replaceAll("/+$", "");
                        if (!origins.contains(normalizedFrontend)) {
                                origins.add(normalizedFrontend);
                        }
                }

                CorsConfiguration configuration = new CorsConfiguration();

                configuration.setAllowedOrigins(origins);

                configuration.setAllowedMethods(List.of(
                                "GET",
                                "POST",
                                "PUT",
                                "DELETE",
                                "PATCH",
                                "OPTIONS"));

                configuration.setAllowedHeaders(List.of(
                                "Authorization",
                                "Content-Type",
                                "Accept",
                                "Origin",
                                "X-Hospital-Id"));

                configuration.setExposedHeaders(List.of(
                                "Content-Disposition"));

                configuration.setAllowCredentials(true);

                UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();

                source.registerCorsConfiguration("/**", configuration);

                return source;
        }
}