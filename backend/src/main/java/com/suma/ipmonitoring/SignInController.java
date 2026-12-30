package com.suma.ipmonitoring;

import com.suma.auth.AuthService;
import com.suma.auth.LoginRateLimiter;
import com.suma.auth.UserSessionRepository;
import com.suma.common.ApiException;
import com.suma.common.ClientIpResolver;
import com.suma.common.PageResponse;
import com.suma.security.AuthUser;
import com.suma.security.CurrentUser;
import com.suma.settings.SettingsService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/security")
public class SignInController {
    private final SignInHistory history;
    private final SignInDevices devices;
    private final AuthService auth;
    private final UserSessionRepository sessions;
    private final LoginRateLimiter limit;
    private final ClientIpResolver ip;
    private final SettingsService settings;
    private final JdbcTemplate db;
    private final Clock clock;
    private final com.suma.audit.AuditService audit;

    public SignInController(SignInHistory history, SignInDevices devices, AuthService auth, UserSessionRepository sessions,
                            LoginRateLimiter limit, ClientIpResolver ip, SettingsService settings, JdbcTemplate db, Clock clock,
                            com.suma.audit.AuditService audit) {
        this.history = history;
        this.devices = devices;
        this.auth = auth;
        this.sessions = sessions;
        this.limit = limit;
        this.ip = ip;
        this.settings = settings;
        this.db = db;
        this.clock = clock;
        this.audit = audit;
    }

    public record Policy(@Min(1) @Max(20) int failedLoginThreshold, @Min(1) @Max(1440) int lockMinutes,
                         @Min(1) @Max(3650) int retentionDays, boolean newDeviceMfa, boolean approvalRequired,
                         boolean notifications) {}
    public record Registration(@NotBlank @Size(max = 120) String name,
                               @Size(max = 253) @Pattern(regexp = "[A-Za-z0-9._-]*") String hostname) {}
    public record Decision(@NotBlank @Pattern(regexp = "APPROVED|BLOCKED|PENDING") String status) {}
    public record Attestation(@NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{43}") String credential,
                              @NotBlank @Size(max = 253) @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9._-]*") String hostname) {}
    public record Location(@NotBlank @Size(max = 64) @Pattern(regexp = "[A-Fa-f0-9.:]+/[0-9]{1,3}") String network,
                           @NotBlank @Size(max = 120) String location) {}

    @GetMapping("/sign-ins")
    public PageResponse<SignInHistory.Event> signIns(@ModelAttribute SignInHistory.Filters filters,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return history.search(CurrentUser.get(), filters, page, size);
    }

    @GetMapping("/sign-ins/summary")
    public SignInHistory.Totals summary(@ModelAttribute SignInHistory.Filters filters) {
        return history.totals(CurrentUser.get(), filters);
    }

    @GetMapping("/sign-ins/projects")
    public List<SignInHistory.Project> projects() { return history.projects(CurrentUser.get()); }

    @GetMapping("/sign-ins/export")
    public ResponseEntity<byte[]> export(@ModelAttribute SignInHistory.Filters filters,
                                        @RequestParam(defaultValue = "csv") String format) throws IOException {
        if (!List.of("csv","xlsx").contains(format)) throw ApiException.badRequest("Choose CSV or Excel");
        var caller = CurrentUser.get();
        if (history.canSeeOrganization(caller) && !caller.has("REPORT_EXPORT")) throw ApiException.forbidden("Export permission required");
        var rows = history.export(caller, filters);
        var content = "csv".equals(format) ? csv(rows) : excel(rows);
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=erp-sign-ins." + format)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.parseMediaType("csv".equals(format) ? "text/csv;charset=UTF-8"
                        : "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(content);
    }

    @PutMapping("/sign-in-devices/{userId}/{deviceId}/registration")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void register(@PathVariable UUID userId, @PathVariable UUID deviceId, @Valid @RequestBody Registration request) {
        var caller = CurrentUser.get();
        if (!caller.id().equals(userId)) requireAdmin();
        auth.requireSensitiveAction(caller);
        devices.register(userId, deviceId, request.name(), request.hostname());
    }

    @DeleteMapping("/sign-in-devices/{userId}/{deviceId}/trust")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeTrust(@PathVariable UUID userId, @PathVariable UUID deviceId) {
        var caller = CurrentUser.get();
        if (!caller.id().equals(userId)) requireAdmin();
        auth.requireSensitiveAction(caller);
        devices.revokeTrust(userId, deviceId);
    }

    @PutMapping("/sign-in-devices/{userId}/{deviceId}/status")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void decide(@PathVariable UUID userId, @PathVariable UUID deviceId, @Valid @RequestBody Decision request) {
        AuthUser caller = requireAdmin();
        auth.requireSensitiveAction(caller);
        var active = sessions.findByUserIdAndStatus(userId, "ACTIVE").stream()
                .filter(session -> deviceId.equals(session.getBrowserDeviceId())).toList();
        if ("BLOCKED".equals(request.status()) && active.stream().anyMatch(session -> session.getId().equals(caller.sessionId()))) {
            throw ApiException.badRequest("Use another approved device to block your current browser");
        }
        devices.decide(userId, deviceId, request.status());
        if ("BLOCKED".equals(request.status())) {
            for (var session : sessions.findByUserIdAndStatus(userId, "ACTIVE")) {
                if (deviceId.equals(session.getBrowserDeviceId())) {
                    auth.endSession(session, "TERMINATED", "Browser device blocked", caller.id(), "ADMIN_TERMINATED", clock.instant());
                }
            }
        }
    }

    @PostMapping("/sign-in-devices/{userId}/{deviceId}/agent")
    public ResponseEntity<Map<String, String>> issueAgent(@PathVariable UUID userId, @PathVariable UUID deviceId) {
        auth.requireSensitiveAction(requireAdmin());
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(Map.of("credential", devices.issueAgentCredential(userId, deviceId)));
    }

    @PostMapping("/device-attestation")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void attest(@Valid @RequestBody Attestation request, HttpServletRequest http) {
        if (!limit.tryAcquire("device-attestation:" + ip.resolve(http))) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Try again later");
        }
        devices.attest(request.credential(), request.hostname());
    }

    @GetMapping("/sign-ins/policy")
    public Policy policy() {
        requireAdmin();
        return new Policy(settings.getInt("security.max_failed_logins", 5), settings.getInt("security.lock_minutes", 15),
                settings.getInt("retention.security_log_days", 30), devices.enabled("security.new_device_mfa"),
                devices.enabled("security.device_approval_required"), devices.enabled("security.signin_notifications"));
    }

    @PutMapping("/sign-ins/policy")
    @Transactional
    public Policy savePolicy(@Valid @RequestBody Policy request) {
        AuthUser admin = requireAdmin();
        auth.requireSensitiveAction(admin);
        if (request.approvalRequired() && !devices.enabled("security.device_approval_required")) {
            var session = sessions.findById(admin.sessionId()).orElseThrow(() -> ApiException.notFound("Current session"));
            if (session.getBrowserDeviceId() == null || devices.find(admin.id(), session.getBrowserDeviceId())
                    .filter(d -> "APPROVED".equals(d.status())).isEmpty()) {
                throw ApiException.badRequest("Approve your current browser before requiring device approval");
            }
        }
        settings.update("security.max_failed_logins", String.valueOf(request.failedLoginThreshold()));
        settings.update("security.lock_minutes", String.valueOf(request.lockMinutes()));
        settings.update("retention.security_log_days", String.valueOf(request.retentionDays()));
        settings.update("security.new_device_mfa", String.valueOf(request.newDeviceMfa()));
        settings.update("security.device_approval_required", String.valueOf(request.approvalRequired()));
        settings.update("security.signin_notifications", String.valueOf(request.notifications()));
        return request;
    }

    @GetMapping("/sign-ins/locations")
    public List<Location> locations() {
        requireAdmin();
        return db.query("select network::text, location from signin_ip_locations order by network",
                (r, row) -> new Location(r.getString(1), r.getString(2)));
    }

    @PutMapping("/sign-ins/locations")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void saveLocation(@Valid @RequestBody Location location) {
        auth.requireSensitiveAction(requireAdmin());
        db.update("""
                insert into signin_ip_locations values (?::cidr, ?) on conflict(network) do update set location=excluded.location
                """, location.network(), location.location().trim());
        audit.log("SIGNIN_NETWORK_LOCATION_UPDATED", "SecurityNetwork", location.network(), null);
    }

    @DeleteMapping("/sign-ins/locations")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void removeLocation(@RequestParam @Size(max = 64) String network) {
        auth.requireSensitiveAction(requireAdmin());
        if (network.length() > 64 || !network.matches("[A-Fa-f0-9.:]+/[0-9]{1,3}")) throw ApiException.badRequest("Enter a CIDR network");
        db.update("delete from signin_ip_locations where network = ?::cidr", network);
        audit.log("SIGNIN_NETWORK_LOCATION_REMOVED", "SecurityNetwork", network, null);
    }

    private static AuthUser requireAdmin() {
        var caller = CurrentUser.get();
        if (!caller.isAdmin() || !caller.has("SECURITY_MANAGE")) throw ApiException.forbidden("Super Admin access required");
        return caller;
    }

    private static final List<String> COLUMNS = List.of("Sign-in (IST)","Session ended (IST)","Duration (seconds)",
            "Employee","Employee ID","Email","Attempted username","Outcome","Failure reason","Authentication",
            "Device ID","Device name","Hostname","Hostname source","Device status","Device type","OS","Browser",
            "Browser version","IP address","Approximate location","Trusted","Risk","Project and roster validation");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss z").withZone(SignInHistory.IST);

    private static List<String> values(SignInHistory.Event x) {
        return java.util.stream.Stream.of(DATE.format(x.at()), x.endedAt() == null ? null : DATE.format(x.endedAt()),
                x.sessionSeconds(), x.employee(), x.employeeCode(), x.email(), x.attemptedUsername(), x.outcome(),
                x.reason(), x.method(), x.deviceId(), x.deviceName(), x.hostname(), x.hostnameSource(), x.deviceStatus(),
                x.deviceType(), x.os(), x.browser(), x.browserVersion(), x.ip(), x.location(), x.trusted(), x.risk(), x.projects())
                .map(v -> v == null ? "" : v.toString()).toList();
    }

    private static byte[] csv(List<SignInHistory.Event> rows) throws IOException {
        StringWriter writer = new StringWriter();
        writer.write('\ufeff');
        try (CSVPrinter printer = new CSVPrinter(writer, CSVFormat.DEFAULT)) {
            printer.printRecord(COLUMNS);
            for (var row : rows) {
                printer.printRecord(values(row).stream().map(value -> value.matches("(?s)^[\\s]*[=+@-].*") ? "'" + value : value).toList());
            }
        }
        return writer.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] excel(List<SignInHistory.Event> rows) throws IOException {
        try (var workbook = new SXSSFWorkbook(100); var output = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("Sign-ins");
            sheet.createFreezePane(0, 1);
            var header = sheet.createRow(0);
            for (int i = 0; i < COLUMNS.size(); i++) {
                header.createCell(i).setCellValue(COLUMNS.get(i));
                sheet.setColumnWidth(i, 22 * 256);
            }
            int index = 1;
            for (var event : rows) {
                var row = sheet.createRow(index++);
                var values = values(event);
                for (int i = 0; i < values.size(); i++) {
                    String value = values.get(i);
                    row.createCell(i).setCellValue(value.substring(0, Math.min(value.length(), 32_767)));
                }
            }
            workbook.write(output);
            return output.toByteArray();
        }
    }
}
