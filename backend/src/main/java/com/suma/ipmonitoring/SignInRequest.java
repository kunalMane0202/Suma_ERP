package com.suma.ipmonitoring;

import java.util.UUID;

/** Safe metadata for one authentication request. Credentials never enter this context. */
public final class SignInRequest {
    private static final ThreadLocal<SignInRequest> ACTIVE = new ThreadLocal<>();
    public final UUID deviceId;
    public UUID userId;
    public String username;
    public String method;
    public String blockedReason;
    public Boolean recognized;
    public boolean trusted;
    public boolean recorded;

    public SignInRequest(UUID deviceId, String method) {
        this.deviceId = deviceId;
        this.method = method;
    }

    public static SignInRequest current() { return ACTIVE.get(); }
    static void open(SignInRequest request) { ACTIVE.set(request); }
    static void close() { ACTIVE.remove(); }

    public static void identify(UUID userId, String username) {
        var request = current();
        if (request != null) {
            request.userId = userId;
            request.username = username;
        }
    }

    public static void method(String method) {
        var request = current();
        if (request != null) request.method = method;
    }

    public static void blocked(String reason) {
        var request = current();
        if (request != null) request.blockedReason = reason;
    }
}
