package com.suma.common;

import java.util.Locale;
import java.util.regex.Pattern;

/** Lightweight, dependency-free user agent classification (best effort, informational only). */
public final class UserAgentParser {
    private UserAgentParser() {}
    public record Details(String type, String os, String version) {}
    private static final java.util.regex.Pattern VERSION = java.util.regex.Pattern.compile(
            "(?:edg(?:a|ios)?|opr|fxios|firefox|headlesschrome|chrome|crios|version|curl)/([0-9]+(?:\\.[0-9]+)*)",
            java.util.regex.Pattern.CASE_INSENSITIVE);

    public static Details details(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) return new Details("Unknown", "Unknown", null);
        String os = device(userAgent).split(" \\(", 2)[0];
        String ua = userAgent.toLowerCase(java.util.Locale.ROOT);
        String type = ua.contains("ipad") || ua.contains("tablet") || (ua.contains("android") && !ua.contains("mobile"))
                ? "Tablet" : ua.contains("mobile") || ua.contains("iphone") ? "Phone" : "Desktop";
        if (ua.contains("curl/") || ua.contains("headless") || ua.contains("postman") || ua.contains("apache-httpclient")) type = "Client";
        var match = VERSION.matcher(userAgent);
        String version = null;
        while (match.find()) version = match.group(1);
        return new Details(type, os, version);
    }

    private record Browser(String name, Pattern token) {
        Browser(String name, String token) {
            this(name, Pattern.compile("\\b(?:" + token + ")/(\\d{1,5})\\b", Pattern.CASE_INSENSITIVE));
        }
    }

    // Several browsers include Chrome and Safari compatibility tokens alongside their own.
    private static final Browser[] BROWSERS = {
            new Browser("Edge", "Edg|EdgA|EdgiOS|Edge"),
            new Browser("Opera", "OPR|OPiOS"),
            new Browser("Samsung Internet", "SamsungBrowser"),
            new Browser("Firefox", "Firefox|FxiOS"),
            new Browser("Headless Chrome", "HeadlessChrome"),
            new Browser("Chrome", "Chrome|CriOS|Chromium")
    };
    private static final Browser SAFARI = new Browser("Safari", "Version");

    public static String browser(String ua) {
        if (ua == null || ua.isBlank()) return "Unknown";
        for (var browser : BROWSERS) {
            var match = browser.token().matcher(ua);
            if (match.find()) return browser.name() + " " + match.group(1);
        }
        String u = ua.toLowerCase(Locale.ROOT);
        if (u.contains("opera")) return "Opera";
        if (u.contains("safari/")) {
            var version = SAFARI.token().matcher(ua);
            return version.find() ? "Safari " + version.group(1) : "Safari";
        }
        if (u.contains("curl/")) return "curl";
        if (u.contains("postman")) return "Postman";
        if (u.contains("java/") || u.contains("apache-httpclient")) return "Java client";
        return "Other";
    }

    public static String device(String ua) {
        if (ua == null || ua.isBlank()) return "Unknown";
        String u = ua.toLowerCase(Locale.ROOT);
        if (u.contains("ipad")) return "iPadOS (tablet)";
        String os;
        if (u.contains("windows")) os = "Windows";
        else if (u.contains("android")) os = "Android";
        else if (u.contains("iphone") || u.contains("ipod")) os = "iOS";
        else if (u.contains("mac os")) os = "macOS";
        else if (u.contains("linux")) os = "Linux";
        else if (u.contains("cros")) os = "ChromeOS";
        else return "Unknown device";
        if (u.contains("tablet") || (os.equals("Android") && !u.contains("mobile"))) return os + " (tablet)";
        boolean mobile = u.contains("mobile") || os.equals("iOS");
        return os + (mobile ? " (mobile)" : " (desktop)");
    }
}
