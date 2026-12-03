package com.suma.auth;

import java.util.UUID;
import java.util.regex.Pattern;

/** First-party browser recognition for reporting only. The cookie grants no access. */
final class BrowserProfile {
    private static final Pattern TOKEN = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");

    private BrowserProfile() {}

    static String token(String previous) {
        return previous != null && TOKEN.matcher(previous).matches() ? previous : UUID.randomUUID().toString();
    }

    static String reportingId(UUID userId, String token) {
        // A shared workstation has a separate reporting label for each employee.
        return AuthService.hash(userId + ":" + token).substring(0, 20);
    }
}
