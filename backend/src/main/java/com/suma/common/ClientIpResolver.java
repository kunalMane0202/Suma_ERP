package com.suma.common;

import com.suma.config.SumaProperties;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.web.util.matcher.IpAddressMatcher;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Resolves the real client IP. X-Forwarded-For is honoured ONLY when the direct peer is a configured trusted proxy;
 * the chain is walked right-to-left skipping trusted proxies, so a client cannot spoof its address by sending the header.
 */
@Component
public class ClientIpResolver {
    private static final Pattern IP_CHARS = Pattern.compile("^[0-9a-fA-F:.]+$");
    private static final Pattern IPV4 = Pattern.compile("(?:0|[1-9][0-9]{0,2})(?:\\.(?:0|[1-9][0-9]{0,2})){3}");
    private final List<IpAddressMatcher> trusted = new ArrayList<>();

    private final byte[] portalProxyKey;

    public ClientIpResolver(SumaProperties props, @Value("${suma.portal-proxy-key:}") String key) {
        if (!key.isEmpty() && (key.isBlank() || key.length() < 32)) {
            throw new IllegalArgumentException("SUMA_PORTAL_PROXY_KEY must have at least 32 characters");
        }
        this.portalProxyKey = key.getBytes(StandardCharsets.UTF_8);
        for (String cidr : props.trustedProxies()) {
            trusted.add(new IpAddressMatcher(cidr));
        }
    }

    public String resolve(HttpServletRequest request) {
        return origin(request).ip();
    }

    private record Origin(String ip, String source) {}

    private Origin origin(HttpServletRequest request) {
        String key = request.getHeader("X-Suma-Proxy-Key");
        if (portalProxyKey.length > 0 && key != null
                && MessageDigest.isEqual(portalProxyKey, key.getBytes(StandardCharsets.UTF_8))) {
            var values = request.getHeaders("X-Vercel-Forwarded-For");
            if (values != null && values.hasMoreElements()) {
                String ip = literal(values.nextElement());
                if (ip != null && !values.hasMoreElements()) return new Origin(ip, "VERCEL_EDGE");
            }
        }
        String remote = normalize(request.getRemoteAddr());
        if (remote == null) return new Origin("0.0.0.0", "UNAVAILABLE");
        Origin peer = new Origin(remote, "CONNECTION_PEER");
        if (!isTrusted(remote)) return peer;
        var forwarded = java.util.Collections.list(request.getHeaders("X-Forwarded-For"));
        String[] parts = String.join(",", forwarded).split(",", -1);
        for (int i = parts.length - 1; i >= 0; i--) {
            String candidate = normalize(parts[i]);
            if (candidate == null) return peer;
            if (!isTrusted(candidate)) return new Origin(candidate, "TRUSTED_PROXY");
        }
        return peer;
    }

    public ClientInfo clientInfo(HttpServletRequest request) {
        Origin origin = origin(request);
        String ua = request.getHeader("User-Agent");
        if (ua != null && ua.length() > 500) ua = ua.substring(0, 500);
        return new ClientInfo(origin.ip(), version(origin.ip()), ua, UserAgentParser.device(ua), UserAgentParser.browser(ua), origin.source());
    }

    boolean isTrusted(String ip) {
        for (IpAddressMatcher m : trusted) {
            try {
                if (m.matches(ip)) return true;
            } catch (IllegalArgumentException ignored) {
                // address family mismatch
            }
        }
        return false;
    }

    public static short version(String ip) {
        return (short) (ip != null && ip.contains(":") ? 6 : 4);
    }

    /** Normalises an IP literal (strips brackets/ports/zone ids, canonical IPv6). Returns null if not an IP literal. */
    public static String normalize(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;
        if (s.startsWith("[")) {
            int end = s.indexOf(']');
            if (end < 0) return null;
            s = s.substring(1, end);
        } else if (s.indexOf(':') > 0 && s.indexOf(':') == s.lastIndexOf(':') && s.contains(".")) {
            s = s.substring(0, s.indexOf(':')); // IPv4:port
        }
        int zone = s.indexOf('%');
        if (zone > 0) s = s.substring(0, zone);
        return literal(s);
    }

    private static String literal(String s) {
        // InetAddress also accepts hostnames and abbreviated IPv4. Only parse complete numeric addresses.
        if (s.length() > 45 || !IP_CHARS.matcher(s).matches()) return null;
        if (!s.contains(":")) {
            if (!IPV4.matcher(s).matches()) return null;
            for (String octet : s.split("\\.")) if (Integer.parseInt(octet) > 255) return null;
            return s;
        }
        try {
            // Literal only (validated characters), so no DNS lookup happens.
            InetAddress addr = InetAddress.getByName(s);
            String host = addr.getHostAddress();
            if (host.contains(":")) {
                // compress IPv4-mapped IPv6 to plain IPv4
                if (addr instanceof java.net.Inet4Address) return host;
                return compressIpv6(host);
            }
            return host;
        } catch (Exception e) {
            return null;
        }
    }

    /** RFC 5952 style compression of a full IPv6 address string. */
    static String compressIpv6(String full) {
        String[] groups = full.toLowerCase().split(":");
        for (int i = 0; i < groups.length; i++) groups[i] = groups[i].replaceFirst("^0+(?!$)", "");
        int bestStart = -1, bestLen = 0;
        for (int i = 0; i < groups.length; ) {
            if (groups[i].equals("0")) {
                int j = i;
                while (j < groups.length && groups[j].equals("0")) j++;
                if (j - i > bestLen) { bestStart = i; bestLen = j - i; }
                i = j;
            } else i++;
        }
        if (bestLen < 2) return String.join(":", groups);
        String left = String.join(":", java.util.Arrays.copyOfRange(groups, 0, bestStart));
        String right = String.join(":", java.util.Arrays.copyOfRange(groups, bestStart + bestLen, groups.length));
        return left + "::" + right;
    }
}
