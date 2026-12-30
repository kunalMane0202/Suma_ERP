package com.suma.auth;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.suma.audit.AuditService;
import com.suma.common.ApiException;
import com.suma.security.AccessScopeService;
import com.suma.security.AuthUser;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class TrustCenterService {
    private static final List<String> METRICS = List.of("quality", "sla", "completion", "satisfaction", "roster");
    private static final Map<String, Integer> DEFAULT_WEIGHTS = Map.of("quality", 25, "sla", 25, "completion", 20, "satisfaction", 20, "roster", 10);
    private final JdbcTemplate db;
    private final AccessScopeService scope;
    private final AuditService audit;
    private final TrustAuthentication auth;
    private final AuthService sessions;
    private final ObjectMapper json;
    private final com.suma.notification.NotificationService notifications;

    public TrustCenterService(JdbcTemplate db, AccessScopeService scope, AuditService audit,
                              TrustAuthentication auth, AuthService sessions, ObjectMapper json,
                              com.suma.notification.NotificationService notifications) {
        this.db = db;
        this.scope = scope;
        this.audit = audit;
        this.auth = auth;
        this.sessions = sessions;
        this.json = json;
        this.notifications = notifications;
    }

    public record Policy(boolean requireMfa, boolean requireAdminPasskey, int trustDays, int rosterGraceMinutes,
                         int retentionDays, Map<String, Map<String, Integer>> scoreWeights) {}
    public record Session(UUID id, String status, String browser, String device, Instant createdAt, Instant lastSeenAt, boolean current) {}
    public record Account(boolean authenticatorEnrolled, List<TrustAuthentication.Device> devices, List<Session> sessions) {}
    public record Event(UUID id, String actor, String action, String entityType, String entityId, Instant occurredAt) {}
    public record RosterCheck(UUID entryId, UUID userId, String employee, LocalDate day, String shift, String timezone,
                              Instant scheduledStart, Instant scheduledEnd, Instant observedLogin, String outcome,
                              String review, String note) {}
    public record Scorecard(UUID userId, String employee, String role, Map<String, Double> metrics, Double score) {}
    public record Alert(UUID id, String category, String subject, Instant occurredAt, String review) {}
    public record Correction(UUID id, String employee, String note, Instant createdAt, String resolution) {}
    public record ReviewedTicket(UUID id, String number, String title, Integer quality, Integer satisfaction, String note) {}

    public Account account(AuthUser caller) {
        List<Session> active = db.query("""
                select id, status, browser, device, created_at, last_seen_at from user_sessions
                where user_id = ? order by created_at desc limit 50
                """, (rs, row) -> new Session(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                rs.getString(4), instant(rs, 5), instant(rs, 6), rs.getObject(1, UUID.class).equals(caller.sessionId())), caller.id());
        return new Account(auth.enrolled(caller.id()), auth.devices(caller.id()), active);
    }

    public Policy policy(AuthUser caller) {
        requireAdmin(caller);
        return readPolicy(false);
    }

    @Transactional
    public Policy savePolicy(AuthUser caller, Policy next) {
        requireAdmin(caller);
        auth.requireRecent(caller.id(), caller.sessionId());
        Policy saved = readPolicy(true);
        if ((saved.requireMfa() && !next.requireMfa()) || (saved.requireAdminPasskey() && !next.requireAdminPasskey())) {
            throw ApiException.badRequest("Mandatory authentication safeguards cannot be disabled");
        }
        if (next.trustDays() < 1 || next.trustDays() > 30 || next.rosterGraceMinutes() < 0
                || next.rosterGraceMinutes() > 120 || next.retentionDays() < 30 || next.retentionDays() > 730) {
            throw ApiException.badRequest("Security policy values are outside the allowed ranges");
        }
        var weights = next.scoreWeights() == null ? Map.<String, Map<String, Integer>>of() : next.scoreWeights();
        weights.forEach((role, values) -> {
            if (!role.matches("DEFAULT|ADMIN|MANAGER|TEAM_LEADER|L1|L2|L3") || values == null
                    || !values.keySet().equals(DEFAULT_WEIGHTS.keySet())
                    || values.values().stream().anyMatch(v -> v == null || v < 0 || v > 100)
                    || values.values().stream().mapToInt(Integer::intValue).sum() != 100) {
                throw ApiException.badRequest("Each role must have five metric weights totaling 100");
            }
        });
        try {
            db.update("""
                    update etac_policy set require_mfa = ?, require_admin_passkey = ?, trust_days = ?,
                    roster_grace_minutes = ?, retention_days = ?, score_weights = ?::jsonb where id = 1
                    """, next.requireMfa(), next.requireAdminPasskey(), next.trustDays(), next.rosterGraceMinutes(),
                    next.retentionDays(), json.writeValueAsString(weights));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to save Trust Center policy", ex);
        }
        if ((!saved.requireMfa() && next.requireMfa()) || (!saved.requireAdminPasskey() && next.requireAdminPasskey())) {
            boolean everyone = !saved.requireMfa() && next.requireMfa();
            var affected = db.queryForList("""
                    select distinct u.id from users u join roles r on r.id = u.role_id
                    join user_sessions s on s.user_id = u.id and s.status = 'ACTIVE'
                    where ? or r.code = 'ADMIN' order by u.id
                    """, UUID.class, everyone);
            for (UUID id : affected) sessions.endOtherSessions(id, null, "Authentication policy updated", caller.id());
        }
        audit.log("TRUST_POLICY_UPDATED", "SystemSetting", "ETAC", "Authentication, retention and scorecard policy updated");
        return readPolicy(false);
    }

    private Policy readPolicy(boolean lock) {
        return db.queryForObject("select * from etac_policy where id = 1" + (lock ? " for update" : ""), (rs, row) -> {
            try {
                Map<String, Map<String, Integer>> weights = json.readValue(rs.getString("score_weights"), new TypeReference<>() {});
                return new Policy(rs.getBoolean("require_mfa"), rs.getBoolean("require_admin_passkey"),
                        rs.getInt("trust_days"), rs.getInt("roster_grace_minutes"), rs.getInt("retention_days"), weights);
            } catch (JsonProcessingException ex) {
                throw new IllegalStateException("Unable to read Trust Center policy", ex);
            }
        });
    }

    public List<Event> projectAudit(AuthUser caller, UUID projectId) {
        scope.requireProject(caller, projectId);
        return db.query("""
                select id, actor_username, action, entity_type, entity_id, created_at
                from audit_logs where project_id = ? order by created_at desc, id desc limit 200
                """, (rs, row) -> new Event(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getString(5), instant(rs, 6)), projectId);
    }

    public List<RosterCheck> roster(AuthUser caller, UUID projectId, LocalDate from, LocalDate to) {
        scope.requireProject(caller, projectId);
        requireRange(from, to);
        return rosterChecks(projectId, from, to, canReview(caller, projectId) ? null : caller.id());
    }

    private List<RosterCheck> rosterChecks(UUID projectId, LocalDate from, LocalDate to, UUID employee) {
        return db.query("""
                with schedule as (
                    select e.id, u.id as user_id, u.full_name, e.work_date, e.shift_code, r.timezone,
                      (e.work_date + s.start_time) at time zone r.timezone as starts,
                      (e.work_date + s.end_time + case when s.end_time <= s.start_time
                        then interval '1 day' else interval '0 day' end) at time zone r.timezone as ends,
                      p.roster_grace_minutes * interval '1 minute' as grace
                    from workforce_roster_entries e
                    join workforce_rosters r on r.id = e.roster_id and r.status = 'PUBLISHED'
                    join workforce_shift_types s on s.code = e.shift_code and s.start_time is not null
                    join users u on upper(u.employee_code) = e.employee_code
                    cross join etac_policy p
                    where r.project_id = ? and e.work_date between ? and ? and (?::uuid is null or u.id = ?)
                )
                select s.*, l.observed, review.outcome as review, review.note,
                    case when absence.approved then 'APPROVED_LEAVE'
                         when review.outcome in ('EXCUSED', 'OUTAGE') then review.outcome
                         when l.observed is not null and l.observed <= s.starts + s.grace then 'ON_TIME'
                         when l.observed is not null then 'LATE'
                         when ? < s.ends then 'PENDING'
                         else 'MISSED' end as result
                from schedule s
                left join lateral (
                    select min(created_at) as observed from login_activity_logs
                    where user_id = s.user_id and success and created_at >= s.starts - s.grace and created_at < s.ends
                ) l on true
                left join lateral (
                    select exists(select 1 from workforce_employee_leaves e where e.user_id = s.user_id
                      and e.status = 'APPROVED' and s.work_date between e.start_date and e.end_date) approved
                ) absence on true
                left join etac_workforce_reviews review on review.entry_id = s.id and review.project_id = ?
                order by s.work_date desc, s.full_name, s.id
                """, (rs, row) -> new RosterCheck(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                rs.getString("full_name"), rs.getObject("work_date", LocalDate.class), rs.getString("shift_code"),
                rs.getString("timezone"), rs.getObject("starts", OffsetDateTime.class).toInstant(),
                rs.getObject("ends", OffsetDateTime.class).toInstant(),
                rs.getObject("observed", OffsetDateTime.class) == null ? null : rs.getObject("observed", OffsetDateTime.class).toInstant(),
                rs.getString("result"), rs.getString("review"), rs.getString("note")),
                projectId, from, to, employee, employee, auth.now(), projectId);
    }

    @Transactional
    public void reviewRoster(AuthUser caller, UUID projectId, UUID entryId, String outcome, String note) {
        requireReviewer(caller, projectId);
        if (!List.of("CONFIRMED", "EXCUSED", "OUTAGE").contains(outcome)) throw ApiException.badRequest("Invalid roster review outcome");
        int count = db.update("""
                insert into etac_workforce_reviews (project_id, entry_id, reviewer_id, outcome, note, reviewed_at)
                  select r.project_id, e.id, ?, ?, ?, ? from workforce_roster_entries e
                  join workforce_rosters r on r.id = e.roster_id and r.status = 'PUBLISHED'
                  where e.id = ? and r.project_id = ?
                on conflict (project_id, entry_id) do update set reviewer_id = excluded.reviewer_id,
                    outcome = excluded.outcome, note = excluded.note, reviewed_at = excluded.reviewed_at
                """, caller.id(), outcome, note, auth.now(), entryId, projectId);
        if (count == 0) throw ApiException.notFound("Published roster entry");
        audit.logProject(projectId, "ROSTER_EXCEPTION_REVIEWED", "WorkforceRosterEntry", entryId, outcome);
        notifyMember(projectId, """
                select u.id from workforce_roster_entries e join users u on upper(u.employee_code) = e.employee_code
                where e.id = ?
                """, entryId, "Roster review completed", "A reviewer updated an exception on your published roster.");
    }

    public List<Scorecard> scorecards(AuthUser caller, UUID projectId, LocalDate from, LocalDate to) {
        scope.requireProject(caller, projectId);
        requireRange(from, to);
        UUID employee = canReview(caller, projectId) ? null : caller.id();
        Map<UUID, long[]> adherence = new LinkedHashMap<>();
        for (RosterCheck check : rosterChecks(projectId, from, to, employee)) {
            if (!List.of("ON_TIME", "LATE", "MISSED").contains(check.outcome())) continue;
            var totals = adherence.computeIfAbsent(check.userId(), id -> new long[2]);
            totals[0]++;
            if ("ON_TIME".equals(check.outcome())) totals[1]++;
        }
        Policy policy = readPolicy(false);
        return db.query("""
                select u.id, u.full_name, role.code,
                  avg(a.quality) quality, avg(a.satisfaction) satisfaction,
                  avg(case when t.resolution_due_at is not null and t.status in ('RESOLVED','CLOSED')
                    then case when t.resolution_breached then 0 else 100 end end) sla,
                  avg(case when t.id is not null then case when t.status in ('RESOLVED','CLOSED') then 100 else 0 end end) completion
                from project_members pm join users u on u.id = pm.user_id join roles role on role.id = u.role_id
                join projects p on p.id = pm.project_id
                left join tickets t on t.project_id = pm.project_id and t.assignee_id = u.id
                    and t.created_at >= ?::date::timestamp at time zone p.timezone
                    and t.created_at < (?::date + 1)::timestamp at time zone p.timezone
                left join etac_ticket_assessments a on a.ticket_id = t.id
                where pm.project_id = ? and (?::uuid is null or u.id = ?)
                group by u.id, u.full_name, role.code order by u.full_name, u.id
                """, (rs, row) -> {
            UUID id = rs.getObject("id", UUID.class);
            String role = rs.getString("code");
            Map<String, Double> metrics = new LinkedHashMap<>();
            for (String metric : METRICS.subList(0, 4)) {
                double value = rs.getDouble(metric);
                if (!rs.wasNull()) metrics.put(metric, round(value));
            }
            long[] totals = adherence.get(id);
            if (totals != null) metrics.put("roster", round(100.0 * totals[1] / totals[0]));
            var weights = policy.scoreWeights().getOrDefault(role, policy.scoreWeights().getOrDefault("DEFAULT", DEFAULT_WEIGHTS));
            int weight = metrics.keySet().stream().mapToInt(weights::get).sum();
            Double score = weight == 0 ? null : round(metrics.entrySet().stream()
                    .mapToDouble(e -> e.getValue() * weights.get(e.getKey())).sum() / weight);
            return new Scorecard(id, rs.getString("full_name"), role, metrics, score);
        }, from, to, projectId, employee, employee);
    }

    public List<ReviewedTicket> reviewableTickets(AuthUser caller, UUID projectId, LocalDate from, LocalDate to) {
        requireReviewer(caller, projectId);
        requireRange(from, to);
        return db.query("""
                select t.id, t.ticket_number, t.title, a.quality, a.satisfaction, a.note
                from tickets t join projects p on p.id = t.project_id
                left join etac_ticket_assessments a on a.ticket_id = t.id
                where t.project_id = ? and t.status in ('RESOLVED', 'CLOSED')
                  and t.created_at >= ?::date::timestamp at time zone p.timezone
                  and t.created_at < (?::date + 1)::timestamp at time zone p.timezone
                order by t.created_at desc limit 200
                """, (rs, row) -> new ReviewedTicket(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                rs.getObject(4, Integer.class), rs.getObject(5, Integer.class), rs.getString(6)), projectId, from, to);
    }

    @Transactional
    public void assessTicket(AuthUser caller, UUID projectId, UUID ticketId, Integer quality, Integer satisfaction, String note) {
        requireReviewer(caller, projectId);
        int count = db.update("""
                insert into etac_ticket_assessments
                  select id, ?, ?, ?, ?, ? from tickets where id = ? and project_id = ? and status in ('RESOLVED', 'CLOSED')
                on conflict (ticket_id) do update set reviewer_id = excluded.reviewer_id, quality = excluded.quality,
                  satisfaction = excluded.satisfaction, note = excluded.note, reviewed_at = excluded.reviewed_at
                """, caller.id(), quality, satisfaction, note, auth.now(), ticketId, projectId);
        if (count == 0) throw ApiException.notFound("Completed ticket");
        audit.logProject(projectId, "TICKET_ASSESSED", "Ticket", ticketId, null);
    }

    public List<Correction> corrections(AuthUser caller, UUID projectId) {
        scope.requireProject(caller, projectId);
        UUID employee = canReview(caller, projectId) ? null : caller.id();
        return db.query("""
                select c.id, u.full_name, c.note, c.created_at, c.resolution from etac_employee_corrections c
                join users u on u.id = c.user_id where c.project_id = ? and (?::uuid is null or c.user_id = ?)
                order by c.created_at desc limit 200
                """, (rs, row) -> new Correction(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                instant(rs, 4), rs.getString(5)), projectId, employee, employee);
    }

    @Transactional
    public void requestCorrection(AuthUser caller, UUID projectId, String note) {
        scope.requireProject(caller, projectId);
        UUID id = UUID.randomUUID();
        db.update("insert into etac_employee_corrections (id, project_id, user_id, note, created_at) values (?, ?, ?, ?, ?)",
                id, projectId, caller.id(), note, auth.now());
        audit.logProject(projectId, "TRUST_CORRECTION_REQUESTED", "EmployeeCorrection", id, null);
    }

    @Transactional
    public void resolveCorrection(AuthUser caller, UUID projectId, UUID correctionId, String note) {
        requireReviewer(caller, projectId);
        int count = db.update("""
                update etac_employee_corrections set resolution = ?, reviewed_at = ?, reviewed_by = ?
                where project_id = ? and id = ? and resolution is null
                """, note, auth.now(), caller.id(), projectId, correctionId);
        if (count == 0) throw ApiException.notFound("Open correction request");
        audit.logProject(projectId, "TRUST_CORRECTION_REVIEWED", "EmployeeCorrection", correctionId, null);
        notifyMember(projectId, "select user_id from etac_employee_corrections where id = ?", correctionId,
                "Trust Center correction reviewed", "Open the Trust Center to read the resolution.");
    }

    public List<Alert> alerts() {
        return db.query("""
                with events as (
                  select id, coalesce(failure_category, 'SUSPICIOUS_LOGIN') category, username_attempted subject, created_at
                  from login_activity_logs where suspicious or failure_category in ('ACCOUNT_LOCKED', 'RATE_LIMITED', 'BLOCKED_IP')
                  union all
                  select id, action, entity_id, created_at from audit_logs where action in ('MFA_VERIFICATION_FAILED', 'REFRESH_TOKEN_REUSE')
                )
                select e.*, a.note from events e left join etac_alert_reviews a on a.event_id = e.id
                where e.created_at >= ? order by e.created_at desc limit 200
                """, (rs, row) -> new Alert(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                instant(rs, 4), rs.getString(5)), auth.now().minusDays(readPolicy(false).retentionDays()));
    }

    @Transactional
    public void reviewAlert(AuthUser caller, UUID id, String note) {
        requireAdmin(caller);
        auth.requireRecent(caller.id(), caller.sessionId());
        int count = db.update("""
                insert into etac_alert_reviews
                  select ?, ?, ?, ? where exists (
                    select 1 from login_activity_logs where id = ? and
                      (suspicious or failure_category in ('ACCOUNT_LOCKED','RATE_LIMITED','BLOCKED_IP'))
                    union all select 1 from audit_logs where id = ? and action in ('MFA_VERIFICATION_FAILED','REFRESH_TOKEN_REUSE'))
                on conflict (event_id) do update set reviewed_by = excluded.reviewed_by, note = excluded.note,
                    reviewed_at = excluded.reviewed_at
                """, id, caller.id(), note, auth.now(), id, id);
        if (count == 0) throw ApiException.notFound("Security alert");
        audit.log("TRUST_ALERT_REVIEWED", "SecurityAlert", id, null);
    }

    @Transactional
    public void purgeExpired() {
        var now = auth.now();
        var cutoff = now.minusDays(readPolicy(false).retentionDays());
        db.update("delete from etac_challenges where expires_at <= ?", now);
        db.update("delete from etac_trusted_devices where expires_at <= ? or revoked_at < ?", now, cutoff);
        db.update("delete from etac_workforce_reviews where reviewed_at < ?", cutoff);
        db.update("delete from etac_employee_corrections where reviewed_at < ?", cutoff);
        db.update("delete from etac_ticket_assessments where reviewed_at < ?", cutoff);
        db.update("delete from etac_alert_reviews where reviewed_at < ?", cutoff);
    }

    public boolean canReview(AuthUser caller, UUID projectId) {
        var projects = scope.attendanceVisibleProjectIds(caller);
        return projects == null || projects.contains(projectId);
    }

    void requireProjectAccess(AuthUser caller, UUID projectId) { scope.requireProject(caller, projectId); }

    private void requireReviewer(AuthUser caller, UUID projectId) {
        scope.requireProject(caller, projectId);
        if (!canReview(caller, projectId)) throw ApiException.forbidden("Project review authority required");
    }

    private void notifyMember(UUID projectId, String lookup, UUID id, String title, String message) {
        for (UUID userId : db.queryForList(lookup, UUID.class, id)) {
            if (Boolean.TRUE.equals(db.queryForObject("""
                    select exists(select 1 from project_members pm join users u on u.id = pm.user_id
                        where pm.project_id = ? and pm.user_id = ? and u.status = 'ACTIVE')
                    """, Boolean.class, projectId, userId))) {
                notifications.notify(userId, "TRUST_REVIEW", title, message, "INFO", "Project", projectId);
            }
        }
    }

    private static void requireAdmin(AuthUser caller) {
        if (!caller.isAdmin() || !caller.has("SETTINGS_MANAGE")) throw ApiException.forbidden("Super Admin access required");
    }

    private static void requireRange(LocalDate from, LocalDate to) {
        if (to.isBefore(from) || to.isAfter(from.plusDays(92))) throw ApiException.badRequest("Choose a date range of at most 93 days");
    }

    private static Instant instant(ResultSet rs, int column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static double round(double value) { return Math.round(value * 10) / 10.0; }
}
