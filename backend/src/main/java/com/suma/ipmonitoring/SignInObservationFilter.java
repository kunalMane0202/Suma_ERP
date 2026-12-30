package com.suma.ipmonitoring;

import com.suma.auth.LoginActivityService;
import com.suma.common.ClientIpResolver;
import com.suma.config.SumaProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.Arrays;
import java.util.Set;

public class SignInObservationFilter extends OncePerRequestFilter {
    private static final Set<String> PATHS = Set.of("/api/v1/auth/login", "/api/v1/auth/verify",
            "/api/v1/auth/password/challenge", "/api/v1/auth/password/complete");
    private final ClientIpResolver ip;
    private final LoginActivityService activity;
    private final SignInDevices devices;
    private final boolean secure;

    public SignInObservationFilter(ClientIpResolver ip, LoginActivityService activity, SignInDevices devices, SumaProperties props) {
        this.ip = ip;
        this.activity = activity;
        this.devices = devices;
        this.secure = props.cookieSecure();
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !"POST".equals(request.getMethod()) || !PATHS.contains(request.getServletPath().isEmpty()
                ? request.getRequestURI() : request.getServletPath());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String token = request.getCookies() == null ? null : Arrays.stream(request.getCookies())
                .filter(c -> SignInDevices.COOKIE.equals(c.getName())).map(Cookie::getValue)
                .filter(SignInDevices::validToken).findFirst().orElse(null);
        if (token == null) {
            token = SignInDevices.newToken();
            response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(SignInDevices.COOKIE, token)
                    .path("/api/v1").secure(secure).httpOnly(true).sameSite("Strict").maxAge(Duration.ofDays(365)).build().toString());
        }
        String path = request.getRequestURI();
        boolean verify = path.endsWith("/verify");
        boolean otp = path.contains("/password/");
        var state = new SignInRequest(devices.id(token), verify ? "MFA" : otp ? "EMAIL_OTP" : "PASSWORD");
        SignInRequest.open(state);
        boolean completed = false;
        try {
            chain.doFilter(request, response);
            completed = true;
        } finally {
            try {
                if (!state.recorded) {
                    int status = completed ? response.getStatus() : 500;
                    String outcome;
                    String reason = null;
                    if (state.blockedReason != null || status == 403 || status == 423 || status == 429) {
                        outcome = "BLOCKED";
                        reason = state.blockedReason != null ? state.blockedReason : status == 429 ? "RATE_LIMITED" : "REQUEST_REJECTED";
                    } else if (status == 202 || (otp && status < 300 && path.endsWith("/challenge") && "EMAIL_OTP".equals(state.method))) {
                        outcome = otp ? "PENDING_OTP" : "PENDING_MFA";
                    } else if (status >= 400) {
                        outcome = verify ? "FAILED_MFA" : otp ? "FAILED_OTP" : "FAILED";
                        reason = status >= 500 ? "AUTH_ERROR" : verify ? "MFA_REJECTED" : otp ? "OTP_REJECTED" : "REQUEST_REJECTED";
                    } else {
                        outcome = "VERIFIED";
                    }
                    activity.recordStage(outcome, reason, ip.clientInfo(request));
                }
            } finally {
                SignInRequest.close();
            }
        }
    }
}
