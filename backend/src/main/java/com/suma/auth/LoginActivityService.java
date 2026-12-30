package com.suma.auth;

import com.suma.common.ClientInfo;
import com.suma.common.CorrelationIdFilter;
import com.suma.ipmonitoring.IpActivityLog;
import com.suma.ipmonitoring.IpActivityLogRepository;
import com.suma.ipmonitoring.LoginActivityLog;
import com.suma.ipmonitoring.LoginActivityLogRepository;
import com.suma.ipmonitoring.SignInRequest;
import com.suma.notification.NotificationService;
import com.suma.settings.SettingsService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Records successful and failed logins with source IP and computes suspicious-login indicators. */
@Service
public class LoginActivityService {
    private final LoginActivityLogRepository logs;
    private final IpActivityLogRepository ipLogs;
    private final UserSessionRepository sessions;
    private final SettingsService settings;
    private final Clock clock;
    private final JdbcTemplate db;
    private final NotificationService notifications;

    public LoginActivityService(LoginActivityLogRepository logs, IpActivityLogRepository ipLogs,
                                UserSessionRepository sessions, SettingsService settings, Clock clock,
                                JdbcTemplate db, NotificationService notifications) {
        this.logs = logs;
        this.ipLogs = ipLogs;
        this.sessions = sessions;
        this.settings = settings;
        this.clock = clock;
        this.db = db;
        this.notifications = notifications;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public LoginActivityLog recordFailure(String usernameAttempted, UUID userId, String category, ClientInfo ci) {
        Instant now = Instant.now(clock);
        Instant windowStart = now.minus(Duration.ofMinutes(settings.getInt("security.failed_attempt_window_minutes", 15)));
        int threshold = settings.getInt("security.failed_attempt_alert_threshold", 5);
        long ipFailures = logs.countByIpAddressAndSuccessFalseAndCreatedAtAfter(ci.ip(), windowStart) + 1;
        long userFailures = usernameAttempted == null ? 0
                : logs.countByUsernameAttemptedIgnoreCaseAndSuccessFalseAndCreatedAtAfter(usernameAttempted, windowStart) + 1;
        List<String> reasons = new ArrayList<>();
        if (ipFailures >= threshold) reasons.add("REPEATED_FAILURES_FROM_IP");
        if (userFailures >= threshold) reasons.add("REPEATED_FAILURES_FOR_USER");
        if ("UNKNOWN_USER".equals(category)) reasons.add("UNKNOWN_USERNAME");

        LoginActivityLog l = base(ci, now);
        l.setUserId(userId);
        l.setUsernameAttempted(truncate(usernameAttempted));
        l.setSuccess(false);
        l.setOutcome(List.of("ACCOUNT_LOCKED", "ACCOUNT_DISABLED", "BLOCKED_IP", "RATE_LIMITED").contains(category)
                ? "BLOCKED" : "FAILED");
        l.setFailureCategory(category);
        l.setAttemptCount((int) Math.max(ipFailures, userFailures));
        l.setSuspicious(reasons.stream().anyMatch(r -> r.startsWith("REPEATED")));
        l.setSuspiciousReasons(reasons.isEmpty() ? null : String.join(",", reasons));
        persist(l);
        ip(ci, userId, "UNKNOWN_USER".equals(category) ? "UNKNOWN_USER" : "LOGIN_FAILURE",
                category + (usernameAttempted != null ? " username=" + truncate(usernameAttempted) : ""), now);
        if (l.isSuspicious()) ip(ci, userId, "SUSPICIOUS", String.join(",", reasons), now);
        return l;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public LoginActivityLog recordSuccess(UUID userId, String username, UUID sessionId, ClientInfo ci, String method) {
        Instant now = Instant.now(clock);
        Instant windowStart = now.minus(Duration.ofMinutes(settings.getInt("security.failed_attempt_window_minutes", 15)));
        int threshold = settings.getInt("security.failed_attempt_alert_threshold", 5);
        List<String> reasons = new ArrayList<>();
        boolean suspicious = false;
        var previous = logs.findTop5ByUserIdAndSuccessTrueOrderByCreatedAtDesc(userId);
        if (!previous.isEmpty() && previous.stream().noneMatch(p -> ci.ip().equals(p.getIpAddress()))) {
            reasons.add("NEW_IP"); // informational only; never blocks
        }
        if (logs.countByUsernameAttemptedIgnoreCaseAndSuccessFalseAndCreatedAtAfter(username, windowStart) >= threshold) {
            reasons.add("SUCCESS_AFTER_REPEATED_FAILURES");
            suspicious = true;
        }
        boolean otherIpActive = sessions.findByUserIdAndStatus(userId, "ACTIVE").stream()
                .anyMatch(s -> !s.getId().equals(sessionId) && s.getIpAddress() != null && !s.getIpAddress().equals(ci.ip()));
        if (otherIpActive) reasons.add("CONCURRENT_SESSION_DIFFERENT_IP");

        LoginActivityLog l = base(ci, now);
        l.setUserId(userId);
        l.setUsernameAttempted(truncate(username));
        l.setSuccess(true);
        l.setOutcome("SUCCESS");
        l.setSessionId(sessionId);
        l.setAuthMethod(method);
        l.setSuspicious(suspicious);
        if (Boolean.FALSE.equals(l.getRecognizedDevice())) reasons.add("NEW_BROWSER_DEVICE");
        l.setSuspiciousReasons(reasons.isEmpty() ? null : String.join(",", reasons));
        persist(l);
        ip(ci, userId, "LOGIN_SUCCESS", "session " + sessionId, now);
        if (reasons.contains("NEW_IP")) ip(ci, userId, "IP_CHANGE", "Login from an IP not seen in recent logins", now);
        if (suspicious) ip(ci, userId, "SUSPICIOUS", String.join(",", reasons), now);
        return l;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordStage(String outcome, String reason, ClientInfo ci) {
        var request = SignInRequest.current();
        if (request == null) return;
        LoginActivityLog log = base(ci, Instant.now(clock));
        log.setUserId(request.userId);
        log.setUsernameAttempted(truncate(request.username));
        log.setOutcome(outcome);
        log.setFailureCategory(reason);
        if ("BLOCKED".equals(outcome) || "FAILED_MFA".equals(outcome)) {
            log.setSuspicious(true);
            log.setSuspiciousReasons(reason);
        } else if (Boolean.FALSE.equals(request.recognized)) {
            log.setSuspiciousReasons("NEW_BROWSER_DEVICE");
        }
        persist(log);
    }

    private LoginActivityLog base(ClientInfo ci, Instant now) {
        LoginActivityLog l = new LoginActivityLog();
        l.setIpAddress(ci.ip());
        l.setIpVersion(ci.ipVersion());
        l.setUserAgent(ci.userAgent());
        l.setDevice(ci.device());
        l.setBrowser(ci.browser());
        l.setCorrelationId(CorrelationIdFilter.current());
        l.setCreatedAt(now);
        var request = SignInRequest.current();
        if (request != null) {
            l.setBrowserDeviceId(request.deviceId);
            l.setRecognizedDevice(request.recognized);
            l.setTrustedDevice(request.trusted);
            l.setAuthMethod(request.method);
        }
        l.setGeoLocation(db.query("""
                select coalesce((select location from signin_ip_locations where ?::inet <<= network
                    order by masklen(network) desc limit 1),
                   case when ?::inet <<= '127.0.0.0/8'::cidr or ?::inet = '::1'::inet then 'Loopback'
                   when ?::inet <<= '10.0.0.0/8'::cidr or ?::inet <<= '172.16.0.0/12'::cidr
                     or ?::inet <<= '192.168.0.0/16'::cidr or ?::inet <<= 'fc00::/7'::cidr then 'Private network' end)
                """, rs -> rs.next() ? rs.getString(1) : null, ci.ip(), ci.ip(), ci.ip(), ci.ip(), ci.ip(), ci.ip(), ci.ip()));
        return l;
    }

    private void persist(LoginActivityLog entry) {
        logs.saveAndFlush(entry);
        if (entry.getUserId() != null) snapshotProjects(entry);
        var request = SignInRequest.current();
        if (request != null) request.recorded = true;
        if (entry.getUserId() != null && (entry.isSuspicious() || Boolean.FALSE.equals(entry.getRecognizedDevice()))
                && Boolean.parseBoolean(settings.get("security.signin_notifications", "false"))) {
            notifyAdministrators(entry);
        }
    }

    private void snapshotProjects(LoginActivityLog entry) {
        var timestamp = java.time.OffsetDateTime.ofInstant(entry.getCreatedAt(), java.time.ZoneOffset.UTC);
        db.update("""
                insert into signin_project_context(login_id, project_id, project_name, roster_status)
                select ?, p.id, p.name,
                    case when approved.absent then 'APPROVED_LEAVE'
                         when coalesce(assignment.on_shift,false) then 'ON_SHIFT'
                         when coalesce(assignment.working,false) then 'OUTSIDE_SHIFT'
                         when coalesce(assignment.has_entry,false) then 'NON_WORKING'
                         else 'NO_PUBLISHED_ASSIGNMENT' end
                from project_members pm join projects p on p.id = pm.project_id join users u on u.id = pm.user_id
                cross join (select ?::timestamptz as at) event
                left join lateral (
                  select exists(select 1 from workforce_employee_leaves l where l.user_id = u.id and l.status = 'APPROVED'
                    and (event.at at time zone p.timezone)::date between l.start_date and l.end_date) absent
                ) approved on true
                left join lateral (
                  select bool_or(e.shift_code is not null and e.work_date = (event.at at time zone r.timezone)::date) has_entry,
                    bool_or(s.start_time is not null and e.work_date = (event.at at time zone r.timezone)::date) working,
                    bool_or(s.start_time is not null
                      and event.at >= ((e.work_date + s.start_time) at time zone r.timezone)
                      and event.at < ((e.work_date + s.end_time + case when s.end_time <= s.start_time
                        then interval '1 day' else interval '0 day' end) at time zone r.timezone)) on_shift
                  from workforce_rosters r join workforce_roster_entries e on e.roster_id = r.id
                  join workforce_shift_types s on s.code = e.shift_code
                  where r.project_id = p.id and r.status = 'PUBLISHED' and upper(e.employee_code) = upper(u.employee_code)
                    and e.work_date between (event.at at time zone r.timezone)::date - 1 and (event.at at time zone r.timezone)::date
                ) assignment on true
                where pm.user_id = ?
                """, entry.getId(), timestamp, entry.getUserId());
    }

    private void notifyAdministrators(LoginActivityLog entry) {
        var since = java.time.OffsetDateTime.ofInstant(entry.getCreatedAt().minus(Duration.ofMinutes(15)), java.time.ZoneOffset.UTC);
        Boolean duplicate = db.queryForObject("""
                select exists(select 1 from login_activity_logs where user_id = ? and browser_device_id is not distinct from ?
                  and id <> ? and created_at >= ? and (suspicious or recognized_device = false))
                """, Boolean.class, entry.getUserId(), entry.getBrowserDeviceId(), entry.getId(), since);
        if (!Boolean.TRUE.equals(duplicate)) {
            var admins = db.queryForList("""
                    select u.id from users u join roles r on r.id=u.role_id where r.code='ADMIN' and u.status='ACTIVE'
                    """, UUID.class);
            notifications.notifyAll(admins, "SIGNIN_SECURITY", "Sign-in needs review",
                    "Open Login Security to review the recorded sign-in.", "WARNING", "SignIn", entry.getId());
        }
    }

    private void ip(ClientInfo ci, UUID userId, String type, String details, Instant now) {
        IpActivityLog l = new IpActivityLog();
        l.setIpAddress(ci.ip());
        l.setIpVersion(ci.ipVersion());
        l.setUserId(userId);
        l.setActivityType(type);
        l.setDetails(details.length() > 500 ? details.substring(0, 500) : details);
        l.setCreatedAt(now);
        ipLogs.save(l);
    }

    private static String truncate(String s) {
        return s == null ? null : s.length() > 120 ? s.substring(0, 120) : s;
    }
}
