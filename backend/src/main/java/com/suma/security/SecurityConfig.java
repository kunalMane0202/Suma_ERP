package com.suma.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.suma.common.ClientIpResolver;
import com.suma.config.SumaProperties;
import com.suma.ipmonitoring.IpRuleService;
import com.suma.ipmonitoring.SecurityEventRecorder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http, JwtService jwt, SessionValidator validator,
                                           SessionTouchService touch, IpRuleService ipRules, ClientIpResolver ipResolver,
                                           SecurityEventRecorder recorder, ObjectMapper mapper,
                                           com.suma.auth.LoginActivityService activity, com.suma.ipmonitoring.SignInDevices devices,
                                           SumaProperties props) throws Exception {
        http
                // Auth cookie actions require a trusted browser origin in AuthController.
                // Other authenticated mutations require the in-memory bearer token.
                .csrf(c -> c.disable())
                .cors(c -> {})
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .headers(h -> h
                        .contentSecurityPolicy(csp -> csp.policyDirectives("default-src 'self'; frame-ancestors 'none'; object-src 'none'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; img-src 'self' data:"))
                        .referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                        .frameOptions(f -> f.deny()))
                .authorizeHttpRequests(a -> a
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers("/api/v1/auth/login", "/api/v1/auth/verify", "/api/v1/auth/refresh", "/api/v1/auth/logout",
                                "/api/v1/auth/registration-requests", "/api/v1/auth/password-reset-requests",
                                "/api/v1/auth/password/complete", "/api/v1/auth/password/challenge",
                                "/api/v1/security/device-attestation").permitAll()
                        .requestMatchers("/actuator/health", "/actuator/info").permitAll()
                        .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().denyAll())
                .exceptionHandling(e -> e
                        .authenticationEntryPoint(new RestAuthenticationEntryPoint(recorder, mapper))
                        .accessDeniedHandler(new RestAccessDeniedHandler(recorder, mapper)))
                .addFilterBefore(new JwtAuthenticationFilter(jwt, validator, touch), UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(new IpRuleFilter(ipRules, ipResolver, recorder, mapper), JwtAuthenticationFilter.class)
                .addFilterBefore(new com.suma.ipmonitoring.SignInObservationFilter(ipResolver, activity, devices, props),
                        org.springframework.web.filter.CorsFilter.class)
                .httpBasic(b -> b.disable())
                .formLogin(f -> f.disable())
                .logout(l -> l.disable());
        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource(SumaProperties props) {
        CorsConfiguration c = new CorsConfiguration();
        c.setAllowedOrigins(props.corsOrigins());
        c.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        c.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Correlation-Id"));
        c.setExposedHeaders(List.of("X-Correlation-Id", "Content-Disposition"));
        c.setAllowCredentials(true);
        c.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource src = new UrlBasedCorsConfigurationSource();
        src.registerCorsConfiguration("/api/**", c);
        return src;
    }

}
