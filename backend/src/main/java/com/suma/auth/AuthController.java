package com.suma.auth;

import com.suma.common.ClientIpResolver;
import com.suma.config.SumaProperties;
import com.suma.security.AuthUser;
import com.suma.security.CurrentUser;
import com.suma.user.User;
import com.suma.user.UserRepository;
import com.suma.common.ApiException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;

@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Authentication")
public class AuthController {
    static final String REFRESH_COOKIE = "suma_rt";
    static final String PROFILE_COOKIE = "suma_reporting_profile";
    private static final String TRUST_COOKIE = "suma_trusted";
    private static final String COOKIE_PATH = "/api/v1/auth";
    private final AuthService auth;
    private final ClientIpResolver ipResolver;
    private final ProfileService profiles;
    private final UserRepository users;
    private final boolean secureCookie;
    private final long accessTtlSeconds;
    private final TrustAuthentication trust;
    private final java.util.List<String> browserOrigins;

    public AuthController(AuthService auth, ClientIpResolver ipResolver, ProfileService profiles, UserRepository users,
                          SumaProperties props, TrustAuthentication trust) {
        this.auth = auth;
        this.ipResolver = ipResolver;
        this.profiles = profiles;
        this.users = users;
        this.secureCookie = props.cookieSecure();
        this.accessTtlSeconds = props.jwt().accessTtlMinutes() * 60;
        this.trust = trust;
        this.browserOrigins = props.corsOrigins();
    }

    @PostMapping("/login")
    @Operation(summary = "Authenticate with username/email and password", description = "Returns an access token; the refresh token is set as an HttpOnly cookie. Every attempt is recorded with source IP.")
    public ResponseEntity<?> login(@Valid @RequestBody AuthDtos.LoginRequest req, HttpServletRequest http,
            @CookieValue(name = PROFILE_COOKIE, required = false) String previousProfile,
            jakarta.servlet.http.HttpServletResponse response,
            @CookieValue(name = TRUST_COOKIE, required = false) String device) {
        checkCookieOrigin(http);
        String profile = BrowserProfile.token(previousProfile);
        var result = auth.login(req, ipResolver.clientInfo(http), device, profile);
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(PROFILE_COOKIE, profile)
                .httpOnly(true).secure(secureCookie).sameSite("Strict").path(COOKIE_PATH + "/login")
                .maxAge(Duration.ofDays(365)).build().toString());
        if (result.challenge() != null) {
            response.addHeader(HttpHeaders.SET_COOKIE, verificationProfile(profile, Duration.ofMinutes(10)));
        }
        return signIn(result);
    }

    private String verificationProfile(String value, Duration ttl) {
        return ResponseCookie.from(PROFILE_COOKIE, value).httpOnly(true).secure(secureCookie)
                .sameSite("Strict").path(COOKIE_PATH + "/verify").maxAge(ttl).build().toString();
    }

    @PostMapping("/verify")
    public ResponseEntity<?> verify(@Valid @RequestBody AuthDtos.VerificationRequest req, HttpServletRequest http,
            @CookieValue(name = PROFILE_COOKIE, required = false) String previousProfile,
            jakarta.servlet.http.HttpServletResponse response) {
        checkCookieOrigin(http);
        String profile = BrowserProfile.token(previousProfile);
        var result = auth.verify(req, ipResolver.clientInfo(http), profile);
        response.addHeader(HttpHeaders.SET_COOKIE, verificationProfile("", Duration.ZERO));
        return signIn(result);
    }

    @PostMapping("/step-up")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void stepUp(@Valid @RequestBody AuthDtos.FactorRequest req, HttpServletRequest http) {
        trust.stepUp(CurrentUser.get(), req.code(), ipResolver.clientInfo(http).ip());
    }

    @PostMapping("/enroll-authenticator")
    public ResponseEntity<TrustAuthentication.ChallengeResponse> enroll(@Valid @RequestBody AuthDtos.FactorRequest req,
                                                                        HttpServletRequest http) {
        return ResponseEntity.status(202).header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(auth.enrollAuthenticator(CurrentUser.id(), req.code(), ipResolver.clientInfo(http)));
    }

    @DeleteMapping("/sessions/{id}")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void endSession(@PathVariable java.util.UUID id) {
        AuthUser user = CurrentUser.get();
        if (!id.equals(user.sessionId())) trust.requireRecentForEnrolled(user.id(), user.sessionId());
        auth.endOwnSession(user.id(), id);
    }

    @PostMapping("/refresh")
    @Operation(summary = "Rotate refresh token and obtain a new access token")
    public ResponseEntity<AuthDtos.TokenResponse> refresh(@CookieValue(name = REFRESH_COOKIE, required = false) String rt, HttpServletRequest http) {
        checkCookieOrigin(http);
        return withCookie(auth.refresh(rt, ipResolver.clientInfo(http)));
    }

    @PostMapping("/logout")
    @Operation(summary = "End the current session (idempotent). source=BROWSER_UNLOAD for best-effort tab-close beacons.")
    public ResponseEntity<Void> logout(@CookieValue(name = REFRESH_COOKIE, required = false) String rt,
                                       @RequestParam(name = "source", required = false) String source, HttpServletRequest http) {
        checkCookieOrigin(http);
        AuthUser u = CurrentUser.orNull();
        String src = "BROWSER_UNLOAD".equals(source) ? "BROWSER_UNLOAD" : "USER_LOGOUT";
        auth.logout(rt, u == null ? null : u.sessionId(), src);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString()).build();
    }

    @GetMapping("/me")
    @Transactional(readOnly = true)
    public AuthDtos.MeResponse me() {
        AuthUser u = CurrentUser.get();
        User user = users.findById(u.id()).orElseThrow(() -> ApiException.notFound("User"));
        return profiles.me(user, u.sessionId());
    }

    @PutMapping("/me/preferences")
    @Transactional
    public AuthDtos.MeResponse preferences(@Valid @RequestBody AuthDtos.PreferencesRequest req) {
        AuthUser u = CurrentUser.get();
        User user = users.findById(u.id()).orElseThrow(() -> ApiException.notFound("User"));
        if (req.themePreference() != null) user.setThemePreference(req.themePreference());
        if (req.timezone() != null) {
            try {
                java.time.ZoneId.of(req.timezone());
            } catch (Exception e) {
                throw ApiException.badRequest("Unknown timezone");
            }
            user.setTimezone(req.timezone());
        }
        return profiles.me(user, u.sessionId());
    }

    @PostMapping("/change-password")
    public ResponseEntity<Void> changePassword(@Valid @RequestBody AuthDtos.ChangePasswordRequest req) {
        auth.changePassword(CurrentUser.get().id(), CurrentUser.get().sessionId(), req);
        return ResponseEntity.noContent().build();
    }

    private ResponseEntity<AuthDtos.TokenResponse> withCookie(AuthService.LoginResult r, ResponseCookie... extraCookies) {
        var response = ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie(r.refreshToken(), r.refreshTtl()).toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store");
        for (var extra : extraCookies) response.header(HttpHeaders.SET_COOKIE, extra.toString());
        return response.body(new AuthDtos.TokenResponse(r.accessToken(), accessTtlSeconds, r.me()));
    }

    private ResponseEntity<?> signIn(AuthService.SignIn result) {
        if (result.challenge() != null) {
            return ResponseEntity.status(202).header(HttpHeaders.CACHE_CONTROL, "no-store").body(result.challenge());
        }
        if (result.verification() == null) return withCookie(result.credentials());
        var verified = result.verification();
        var r = result.credentials();
        var response = ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.SET_COOKIE, cookie(r.refreshToken(), r.refreshTtl()).toString());
        if (verified.deviceToken() != null) {
            response.header(HttpHeaders.SET_COOKIE, ResponseCookie.from(TRUST_COOKIE, verified.deviceToken())
                    .httpOnly(true).secure(secureCookie).sameSite("Strict").path(COOKIE_PATH)
                    .maxAge(verified.deviceTtl()).build().toString());
        }
        return response.body(java.util.Map.of("accessToken", r.accessToken(), "expiresInSeconds", accessTtlSeconds,
                "user", r.me(), "recoveryCodes", verified.recoveryCodes()));
    }

    private ResponseCookie cookie(String value, Duration maxAge) {
        return ResponseCookie.from(REFRESH_COOKIE, value).httpOnly(true).secure(secureCookie).sameSite("Strict")
                .path(COOKIE_PATH).maxAge(maxAge).build();
    }

    private void checkCookieOrigin(HttpServletRequest request) {
        String origin = request.getHeader("Origin");
        String site = request.getHeader("Sec-Fetch-Site");
        if ("same-origin".equals(site)) return;
        if (origin != null && browserOrigins.contains(origin)) return;
        if (origin == null && site == null) return;
        throw ApiException.forbidden("This site is not permitted to change the sign-in session");
    }
}
