package com.suma.ipmonitoring;

import com.suma.common.ApiException;
import com.suma.common.PageResponse;
import com.suma.security.AuthUser;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

@Service
public class SignInHistory {
    public static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    static final int EXPORT_LIMIT = 10_000;
    private static final String SOURCE = """
            from login_activity_logs l
            left join users u on u.id = l.user_id
            left join user_sessions s on s.id = l.session_id and s.user_id = l.user_id
            left join signin_devices d on d.device_id = l.browser_device_id and d.user_id = l.user_id
            """;
    private static final String SELECT = """
            select l.id,l.user_id,u.full_name,u.employee_code,u.email,l.username_attempted,l.created_at,
                s.ended_at,s.status as session_status,l.session_id,l.ip_address,l.geo_location,l.browser_device_id,
                d.name,d.hostname,d.hostname_source,d.status as device_status,l.device,l.browser,l.user_agent,l.auth_method,
                l.outcome,l.failure_category,l.recognized_device,l.trusted_device,l.suspicious,l.suspicious_reasons,
                (select string_agg(p.project_name || ' · ' || replace(p.roster_status,'_',' '), '; ' order by p.project_name,p.project_id)
                    from signin_project_context p where p.login_id = l.id) as projects,
                case when s.id is not null then greatest(0, floor(extract(epoch from
                      (coalesce(s.ended_at, least(s.expires_at, :now)) - s.created_at))))::bigint end as session_seconds,
                case when l.suspicious or l.outcome in ('BLOCKED','FAILED_MFA','FAILED_OTP') then 'HIGH'
                     when l.recognized_device = false or l.suspicious_reasons is not null or l.outcome = 'FAILED' then 'MEDIUM'
                     else 'LOW' end as risk
            """;
    private final NamedParameterJdbcTemplate db;
    private final Clock clock;

    public SignInHistory(NamedParameterJdbcTemplate db, Clock clock) {
        this.db = db;
        this.clock = clock;
    }

    public record Filters(String search, String employee, UUID project, String device, String ip, String status,
                          @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                          @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, String sort, Boolean suspicious) {}
    public record Event(UUID id, UUID userId, String employee, String employeeCode, String email,
                        String attemptedUsername, Instant at, Instant endedAt, String sessionStatus, UUID sessionId,
                        Long sessionSeconds, String ip, String location, UUID deviceId, String deviceName, String hostname,
                        String hostnameSource, String deviceStatus, String deviceType, String os, String browser,
                        String browserVersion, String method, String outcome, String reason, Boolean recognized,
                        boolean trusted, String risk, String indicators, String projects) {}
    public record Totals(long attempts, long successful, long failed, long blocked, long activeSessions, long unrecognizedDevices) {}
    public record Project(UUID id, String name) {}
    private record Query(String where, MapSqlParameterSource values) {}

    public boolean canSeeOrganization(AuthUser caller) { return caller.has("SECURITY_VIEW"); }

    @Transactional(readOnly = true)
    public PageResponse<Event> search(AuthUser caller, Filters f, int page, int size) {
        if (page < 0 || size < 1 || size > 100) throw ApiException.badRequest("Invalid page or page size");
        Query query = query(caller, f);
        long total = db.queryForObject("select count(*) " + SOURCE + query.where(), query.values(), Long.class);
        var rows = select(f, query, size, (long) page * size);
        return new PageResponse<>(rows, page, size, total, (int) ((total + size - 1) / size));
    }

    @Transactional(readOnly = true)
    public List<Event> export(AuthUser caller, Filters f) {
        var list = select(f, query(caller, f), EXPORT_LIMIT + 1, 0);
        if (list.size() > EXPORT_LIMIT) throw ApiException.badRequest("Narrow the filters to export at most 10,000 attempts");
        return list;
    }

    @Transactional(readOnly = true)
    public Totals totals(AuthUser caller, Filters f) {
        Query q = query(caller, f);
        return db.queryForObject("""
                select count(*),count(*) filter(where l.outcome = 'SUCCESS'),
                    count(*) filter(where l.outcome in ('FAILED','FAILED_MFA','FAILED_OTP')),
                    count(*) filter(where l.outcome = 'BLOCKED'),
                    count(distinct s.id) filter(where s.status = 'ACTIVE' and s.expires_at > :now),
                    count(distinct l.browser_device_id) filter(where l.recognized_device is distinct from true)
                """ + SOURCE + q.where(), q.values(), (rs, row) -> new Totals(rs.getLong(1), rs.getLong(2), rs.getLong(3),
                rs.getLong(4), rs.getLong(5), rs.getLong(6)));
    }

    public List<Project> projects(AuthUser caller) {
        Query q = query(caller, new Filters(null,null,null,null,null,null,null,null,null,null));
        return db.query("""
                select distinct p.project_id, p.project_name
                """ + SOURCE + " join signin_project_context p on p.login_id = l.id " + q.where()
                + " order by p.project_name, p.project_id", q.values(),
                (rs,row) -> new Project(rs.getObject(1, UUID.class),rs.getString(2)));
    }

    private List<Event> select(Filters f, Query query, int size, long offset) {
        String order = switch (f.sort() == null ? "newest" : f.sort()) {
            case "newest" -> "l.created_at desc";
            case "oldest" -> "l.created_at asc";
            case "employee" -> "lower(u.full_name) asc nulls last,l.created_at desc";
            case "outcome" -> "l.outcome asc,l.created_at desc";
            case "ip" -> "l.ip_address asc,l.created_at desc";
            case "risk" -> "case when l.suspicious or l.outcome in ('BLOCKED','FAILED_MFA','FAILED_OTP') then 0 when l.recognized_device = false or l.suspicious_reasons is not null or l.outcome = 'FAILED' then 1 else 2 end,l.created_at desc";
            default -> throw ApiException.badRequest("Unknown sort");
        };
        query.values().addValue("limit", size).addValue("offset", offset);
        return db.query(SELECT + SOURCE + query.where() + " order by " + order + ", l.id desc limit :limit offset :offset",
                query.values(), (rs, row) -> event(rs));
    }

    private Query query(AuthUser caller, Filters f) {
        var where = new StringBuilder(" where true");
        var values = new MapSqlParameterSource("now", clock.instant().atOffset(OffsetDateTime.now(IST).getOffset()));
        if (!canSeeOrganization(caller)) {
            where.append(" and l.user_id = :caller");
            values.addValue("caller", caller.id());
        }
        find(where, values, "search", f.search(), """
                concat_ws(' ',u.full_name,u.email,u.employee_code,l.username_attempted,l.ip_address,d.name,d.hostname,l.browser_device_id)
                """);
        find(where, values, "employee", f.employee(), "concat_ws(' ',u.full_name,u.email,u.employee_code,l.username_attempted)");
        find(where, values, "device", f.device(), "concat_ws(' ',d.name,d.hostname,l.browser_device_id,l.device,l.browser)");
        find(where, values, "ip", f.ip(), "l.ip_address");
        if (f.project() != null) {
            where.append(" and exists(select 1 from signin_project_context p where p.login_id=l.id and p.project_id=:project)");
            values.addValue("project", f.project());
        }
        if (f.status() != null && !f.status().isBlank()) {
            if (!List.of("SUCCESS","FAILED","BLOCKED","PENDING_MFA","PENDING_OTP","FAILED_MFA","FAILED_OTP","VERIFIED").contains(f.status())) {
                throw ApiException.badRequest("Unknown sign-in status");
            }
            where.append(" and l.outcome=:status");
            values.addValue("status", f.status());
        }
        if (Boolean.TRUE.equals(f.suspicious())) where.append(" and l.suspicious");
        if (f.from() != null && f.to() != null && f.to().isBefore(f.from())) throw ApiException.badRequest("Invalid date range");
        if (f.from() != null) {
            where.append(" and l.created_at >= :from");
            values.addValue("from", f.from().atStartOfDay(IST).toOffsetDateTime());
        }
        if (f.to() != null) {
            where.append(" and l.created_at < :to");
            values.addValue("to", f.to().plusDays(1).atStartOfDay(IST).toOffsetDateTime());
        }
        return new Query(where.toString(), values);
    }

    private static void find(StringBuilder where, MapSqlParameterSource values, String key, String term, String column) {
        if (term == null || term.isBlank()) return;
        if (term.length() > 200) throw ApiException.badRequest("A search term is too long");
        where.append(" and position(lower(:").append(key).append(") in lower(").append(column).append(")) > 0");
        values.addValue(key, term.trim());
    }

    private static Event event(ResultSet r) throws SQLException {
        var ua = com.suma.common.UserAgentParser.details(r.getString("user_agent"));
        return new Event(r.getObject("id", UUID.class),r.getObject("user_id", UUID.class),r.getString("full_name"),
                r.getString("employee_code"),r.getString("email"),r.getString("username_attempted"),instant(r,"created_at"),
                instant(r,"ended_at"),r.getString("session_status"),r.getObject("session_id", UUID.class),
                r.getObject("session_seconds", Long.class),r.getString("ip_address"),r.getString("geo_location"),
                r.getObject("browser_device_id", UUID.class),r.getString("name"),r.getString("hostname"),
                r.getString("hostname_source"),r.getString("device_status"),ua.type(),ua.os(),r.getString("browser"),
                ua.version(),r.getString("auth_method"),r.getString("outcome"),r.getString("failure_category"),
                r.getObject("recognized_device", Boolean.class),r.getBoolean("trusted_device"),r.getString("risk"),
                r.getString("suspicious_reasons"),r.getString("projects"));
    }

    private static Instant instant(ResultSet rs, String name) throws SQLException {
        OffsetDateTime value = rs.getObject(name, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
