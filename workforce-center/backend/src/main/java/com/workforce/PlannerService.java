package com.workforce;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.workforce.PlannerDtos.*;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Service
public class PlannerService {
    private static final int MAX_DAYS = 366;
    private static final int MAX_IMPORT_ROWS = 20_000;

    private final JdbcTemplate db;
    private final PasswordEncoder passwordEncoder;
    private final ObjectMapper objectMapper;

    public PlannerService(JdbcTemplate db, PasswordEncoder passwordEncoder, ObjectMapper objectMapper) {
        this.db = db;
        this.passwordEncoder = passwordEncoder;
        this.objectMapper = objectMapper;
    }

    public List<ProjectView> projects(Authentication caller, boolean all) {
        if (all && !hasRole(caller, "ADMIN")) forbidden("Only administrators can view all projects");
        if (hasRole(caller, "ADMIN")) {
            return db.query("select id, name, timezone, active from projects where active or ? order by name",
                    (rs, row) -> projectView(rs), all);
        }
        String employeeId = employeeForUser(caller.getName());
        if (employeeId == null) return List.of();
        return db.query("""
                select p.id, p.name, p.timezone, p.active
                from projects p join allocations a on a.project_id = p.id
                where a.employee_id = ? and p.active
                order by p.name
                """, (rs, row) -> projectView(rs), employeeId);
    }

    @Transactional
    public ProjectView createProject(Authentication caller, String name, String timezone) {
                requireRole(caller, "ADMIN");
                String projectName = valueOr(name, "");
                String projectTimezone = valueOr(timezone, "Asia/Kolkata");
                if (projectName.isBlank() || projectName.length() > 160) badRequest("Project name is required and must be at most 160 characters");
                try {
                    ZoneId.of(projectTimezone);
                } catch (RuntimeException e) {
                    badRequest("Unknown project timezone");
                }
                Long id = db.queryForObject("insert into projects (name, timezone) values (?, ?) returning id",
                        Long.class, projectName, projectTimezone);
                audit(caller, id, "PROJECT_CREATED", "PROJECT", id, null, projectName, "Project created");
                return db.queryForObject("select id, name, timezone, active from projects where id = ?",
                        (rs, row) -> projectView(rs), id);
    }

    public List<EmployeeView> employees(Authentication caller, Long projectId) {
        if (projectId != null) requireProject(caller, projectId);
        if (!hasRole(caller, "ADMIN", "PLANNER", "APPROVER")) forbidden("Employee directory access is restricted");
        if (projectId == null && !hasRole(caller, "ADMIN")) forbidden("Select an assigned project");
        String sql = """
                select e.id, e.name, e.email, e.designation, e.project_role, e.active,
                       coalesce(string_agg(distinct s.skill, E'\\n'), '') as skills,
                       u.username
                from employees e
                left join employee_skills s on s.employee_id = e.id
                left join app_users u on u.employee_id = e.id
                """ + (projectId == null ? "" : "join allocations a on a.employee_id = e.id and a.project_id = ? ") +
                "group by e.id, e.name, e.email, e.designation, e.project_role, e.active, u.username order by e.name";
        return projectId == null
                ? db.query(sql, (rs, row) -> employeeView(rs))
                : db.query(sql, (rs, row) -> employeeView(rs), projectId);
    }

    @Transactional
    public EmployeeView saveEmployee(Authentication caller, EmployeeRequest request) {
        requireRole(caller, "ADMIN", "PLANNER");
        db.update("""
                insert into employees (id, name, email, designation, project_role, active)
                values (?, ?, ?, ?, ?, ?)
                on conflict (id) do update set name = excluded.name, email = excluded.email,
                  designation = excluded.designation, project_role = excluded.project_role, active = excluded.active
                """, request.id().trim().toUpperCase(Locale.ROOT), request.name().trim(), request.email().trim().toLowerCase(Locale.ROOT),
                valueOr(request.designation(), "Employee"), valueOr(request.projectRole(), "MEMBER"), request.active());
        String employeeId = request.id().trim().toUpperCase(Locale.ROOT);
        db.update("delete from employee_skills where employee_id = ?", employeeId);
        if (request.skills() != null) {
            for (String skill : request.skills()) {
                if (skill != null && !skill.isBlank()) db.update("insert into employee_skills (employee_id, skill) values (?, ?) on conflict do nothing",
                        employeeId, skill.trim());
            }
        }
        if (request.username() != null && !request.username().isBlank()) {
            List<Map<String, Object>> accounts = db.queryForList("""
                    select username, role, employee_id from app_users where lower(username) = lower(?)
                    """, request.username().trim());
            if (accounts.isEmpty()) {
                if (request.password() == null || request.password().isBlank()) {
                    badRequest("A password is required when creating an employee login");
                }
                db.update("""
                        insert into app_users (username, password_hash, role, employee_id, active)
                        values (?, ?, 'EMPLOYEE', ?, ?)
                        """, request.username().trim(), passwordEncoder.encode(request.password()), employeeId, request.active());
            } else {
                Map<String, Object> account = accounts.get(0);
                if (!"EMPLOYEE".equals(account.get("role")) || !employeeId.equalsIgnoreCase(
                        Objects.toString(account.get("employee_id"), ""))) {
                    conflict("Username is already assigned to another account");
                }
                db.update("update app_users set active = ? where username = ?", request.active(), account.get("username"));
            }
        }
        audit(caller, null, "EMPLOYEE_SAVED", "EMPLOYEE", employeeId, null, request.name(), "Employee record updated");
        return db.queryForObject("""
                select e.id, e.name, e.email, e.designation, e.project_role, e.active,
                       coalesce(string_agg(distinct s.skill, E'\\n'), '') as skills, u.username
                from employees e left join employee_skills s on s.employee_id = e.id
                left join app_users u on u.employee_id = e.id where e.id = ?
                group by e.id, e.name, e.email, e.designation, e.project_role, e.active, u.username
                """, (rs, row) -> employeeView(rs), employeeId);
    }

    @Transactional
    public void saveUser(Authentication caller, UserRequest request) {
        requireRole(caller, "ADMIN");
        String username = request.username().trim();
        String role = valueOr(request.role(), "").toUpperCase(Locale.ROOT);
        if (!Set.of("ADMIN", "PLANNER", "APPROVER", "EMPLOYEE").contains(role)) badRequest("Choose a supported account role");
        String employeeId = nullIfBlank(request.employeeId());
        if (employeeId != null) {
            employeeId = employeeId.toUpperCase(Locale.ROOT);
            Integer exists = db.queryForObject("select count(*) from employees where id = ?", Integer.class, employeeId);
            if (exists == null || exists == 0) badRequest("Linked employee does not exist");
            Integer linked = db.queryForObject("""
                    select count(*) from app_users where employee_id = ? and lower(username) <> lower(?)
                    """, Integer.class, employeeId, username);
            if (linked != null && linked > 0) conflict("Employee is already linked to another account");
        }
        Integer accountExists = db.queryForObject("select count(*) from app_users where lower(username) = lower(?)",
                Integer.class, username);
        if ((accountExists == null || accountExists == 0) && (request.password() == null || request.password().isBlank())) {
            badRequest("A password of at least 12 characters is required for a new account");
        }
        List<Map<String, Object>> current = db.queryForList("""
                select username, role, active from app_users where lower(username) = lower(?)
                """, username);
        if (!current.isEmpty() && "ADMIN".equals(current.get(0).get("role"))
                && Boolean.TRUE.equals(current.get(0).get("active"))
                && (!"ADMIN".equals(role) || !request.active())) {
            Integer activeAdmins = db.queryForObject("select count(*) from app_users where role = 'ADMIN' and active",
                    Integer.class);
            if (activeAdmins != null && activeAdmins <= 1) conflict("The last active administrator cannot be disabled or demoted");
        }
        String hash = request.password() == null || request.password().isBlank()
                ? null : passwordEncoder.encode(request.password());
        if (accountExists == null || accountExists == 0) {
            db.update("""
                    insert into app_users (username, password_hash, role, employee_id, active)
                    values (?, ?, ?, ?, ?)
                    """, username, hash, role, employeeId, request.active());
        } else {
            db.update("""
                    update app_users set password_hash = coalesce(?, password_hash), role = ?,
                      employee_id = ?, active = ? where lower(username) = lower(?)
                    """, hash, role, employeeId, request.active(), username);
        }
        audit(caller, null, "USER_ACCOUNT_SAVED", "APP_USER", username, null,
                role + " / active=" + request.active(), "Super Admin updated user access");
    }

    @Transactional
    public void allocate(Authentication caller, long projectId, String employeeId, LocalDate startDate, LocalDate endDate) {
        requireRole(caller, "ADMIN", "PLANNER");
        requireProject(caller, projectId);
        if (startDate != null && endDate != null && endDate.isBefore(startDate)) badRequest("Allocation end date must be on or after its start date");
        db.update("""
                insert into allocations (project_id, employee_id, start_date, end_date) values (?, ?, ?, ?)
                on conflict (project_id, employee_id) do update
                set start_date = excluded.start_date, end_date = excluded.end_date
                """, projectId, employeeId.trim().toUpperCase(Locale.ROOT), startDate, endDate);
        audit(caller, projectId, "EMPLOYEE_ALLOCATED", "ALLOCATION", employeeId, null, projectId, "Project allocation updated");
    }

    public List<ShiftView> shifts() {
        return db.query("""
                select code, name, start_time, end_time, color, required_skill, active, is_custom
                from shifts order by active desc, name
                """, (rs, row) -> shiftView(rs));
    }

    @Transactional
    public ShiftView saveShift(Authentication caller, ShiftRequest request) {
        requireRole(caller, "ADMIN");
        if ((request.startTime() == null) != (request.endTime() == null)) badRequest("Provide both shift times, or leave both blank for non-working shifts");
        if (request.startTime() != null && request.startTime().equals(request.endTime())) badRequest("Shift start and end times must differ");
        String code = request.code().trim().toUpperCase(Locale.ROOT);
        db.update("""
                insert into shifts (code, name, start_time, end_time, color, required_skill, active, is_custom)
                values (?, ?, ?, ?, ?, ?, ?, ?)
                on conflict (code) do update set name = excluded.name, start_time = excluded.start_time,
                  end_time = excluded.end_time, color = excluded.color, required_skill = excluded.required_skill,
                  active = excluded.active, is_custom = excluded.is_custom
                """, code, request.name().trim(), request.startTime(), request.endTime(), request.color(),
                nullIfBlank(request.requiredSkill()), request.active(), request.custom());
        audit(caller, null, "SHIFT_SAVED", "SHIFT", code, null, request.name(), "Shift definition updated");
        return db.queryForObject("""
                select code, name, start_time, end_time, color, required_skill, active, is_custom
                from shifts where code = ?
                """, (rs, row) -> shiftView(rs), code);
    }

    public List<RosterView> rosters(Authentication caller, long projectId) {
        requireProject(caller, projectId);
        if (!hasRole(caller, "ADMIN", "PLANNER", "APPROVER")) {
            String employeeId = employeeForUser(caller.getName());
            return db.query("""
                    select r.*, p.name as project_name from rosters r join projects p on p.id = r.project_id
                    where r.project_id = ? and r.status = 'PUBLISHED'
                      and exists (select 1 from entries e where e.roster_id = r.id and e.employee_id = ?)
                    order by r.start_date desc, r.revision desc, r.created_at desc
                    """, (rs, row) -> rosterView(rs), projectId, employeeId);
        }
        return db.query("""
                select r.*, p.name as project_name from rosters r join projects p on p.id = r.project_id
                where r.project_id = ? order by r.start_date desc, r.revision desc, r.created_at desc
                """, (rs, row) -> rosterView(rs), projectId);
    }

    public RosterView roster(Authentication caller, long rosterId) {
        long projectId = requireRoster(caller, rosterId);
        if (!hasRole(caller, "ADMIN", "PLANNER", "APPROVER")) {
            String employeeId = employeeForUser(caller.getName());
            Integer visible = db.queryForObject("""
                    select count(*) from rosters r where r.id = ? and r.status = 'PUBLISHED'
                      and exists (select 1 from entries e where e.roster_id = r.id and e.employee_id = ?)
                    """, Integer.class, rosterId, employeeId);
            if (visible == null || visible == 0) forbidden("Only your published rosters are available");
        }
        return db.queryForObject("""
                select r.*, p.name as project_name from rosters r join projects p on p.id = r.project_id where r.id = ?
                """, (rs, row) -> rosterView(rs), rosterId);
    }

    public List<EntryView> entries(Authentication caller, long rosterId) {
        requireRoster(caller, rosterId);
        if (!hasRole(caller, "ADMIN", "PLANNER", "APPROVER")) {
            String employeeId = employeeForUser(caller.getName());
            return db.query("""
                    select e.id, e.roster_id, e.employee_id, u.name as employee_name, u.designation, u.project_role,
                           e.day, e.shift, s.name as shift_name, s.color, s.start_time, s.end_time,
                           e.version, e.locked, e.approved
                    from entries e join rosters r on r.id = e.roster_id and r.status = 'PUBLISHED'
                    left join employees u on u.id = e.employee_id left join shifts s on s.code = e.shift
                    where e.roster_id = ? and e.employee_id = ? order by e.day
                    """, (rs, row) -> entryView(rs), rosterId, employeeId);
        }
        return db.query("""
                select e.id, e.roster_id, e.employee_id, u.name as employee_name, u.designation, u.project_role,
                       e.day, e.shift, s.name as shift_name, s.color, s.start_time, s.end_time,
                       e.version, e.locked, e.approved
                from entries e left join employees u on u.id = e.employee_id
                left join shifts s on s.code = e.shift
                where e.roster_id = ?
                order by u.name, e.day, e.id
                """, (rs, row) -> entryView(rs), rosterId);
    }

    @Transactional
    public CellUpdateResult updateCell(Authentication caller, long rosterId, CellChange change) {
        requireRole(caller, "ADMIN", "PLANNER");
        long projectId = requireRoster(caller, rosterId);
        ensureEditable(rosterId);
        Map<String, Object> old = entryState(rosterId, change.entryId());
        if (((Number) old.get("version")).longValue() != change.expectedVersion()) conflict("This cell changed in another session; reload before editing");
        boolean locked = (Boolean) old.get("locked");
        boolean approved = (Boolean) old.get("approved");
        if ((locked || approved) && !hasRole(caller, "ADMIN")) forbidden("Only an administrator can override locked or approved cells");
        if ((locked || approved) && (change.reason() == null || change.reason().isBlank())) badRequest("An override reason is required");
        String shift = nullIfBlank(change.shift());
        if (shift != null) shift = shift.toUpperCase(Locale.ROOT);
        validateShift(shift);
        Boolean requestedLock = change.locked();
        if (requestedLock != null && !hasRole(caller, "ADMIN")) forbidden("Only an administrator can lock roster cells");
        int updated = db.update("""
                update entries set shift = ?, locked = coalesce(?, locked), version = version + 1,
                  updated_at = now(), updated_by = ?, change_reason = ?
                where id = ? and roster_id = ? and version = ?
                """, shift, requestedLock, caller.getName(), nullIfBlank(change.reason()), change.entryId(),
                rosterId, change.expectedVersion());
        if (updated != 1) conflict("This cell changed in another session; reload before editing");
        db.update("update rosters set lock_version = lock_version + 1 where id = ?", rosterId);
        audit(caller, projectId, "SHIFT_CHANGED", "ROSTER_ENTRY", change.entryId(), old.get("shift"), shift,
                valueOr(change.reason(), "Roster cell edited"));
        return new CellUpdateResult(entryById(caller, rosterId, change.entryId()), validate(caller, rosterId));
    }

    @Transactional
    public ValidationSummary bulkUpdate(Authentication caller, long rosterId, BulkUpdateRequest request) {
        requireRole(caller, "ADMIN", "PLANNER");
        long projectId = requireRoster(caller, rosterId);
        ensureEditable(rosterId);
        if (request.cells().isEmpty() || request.cells().size() > 5_000) badRequest("Bulk update must include between 1 and 5,000 cells");
        Set<Long> unique = new HashSet<>();
        for (BulkCellChange cell : request.cells()) {
            if (!unique.add(cell.entryId())) badRequest("Bulk update contains duplicate cell IDs");
            Map<String, Object> old = entryState(rosterId, cell.entryId());
            if (((Number) old.get("version")).longValue() != cell.expectedVersion()) conflict("A selected cell changed in another session; reload before editing");
            if ((Boolean) old.get("locked") || (Boolean) old.get("approved")) {
                if (!hasRole(caller, "ADMIN")) forbidden("The selection contains a locked or approved cell");
                if (request.reason() == null || request.reason().isBlank()) badRequest("An override reason is required for locked or approved cells");
            }
            String shift = nullIfBlank(cell.shift());
            validateShift(shift == null ? null : shift.toUpperCase(Locale.ROOT));
        }
        for (BulkCellChange cell : request.cells()) {
            Map<String, Object> old = entryState(rosterId, cell.entryId());
            int updated = db.update("""
                    update entries set shift = ?, version = version + 1, updated_at = now(),
                      updated_by = ?, change_reason = ? where id = ? and roster_id = ? and version = ?
                    """, cell.shift() == null || cell.shift().isBlank() ? null : cell.shift().trim().toUpperCase(Locale.ROOT),
                    caller.getName(), nullIfBlank(request.reason()),
                    cell.entryId(), rosterId, cell.expectedVersion());
            if (updated != 1) conflict("A selected cell changed in another session; reload before editing");
            audit(caller, projectId, "SHIFT_CHANGED", "ROSTER_ENTRY", cell.entryId(), old.get("shift"),
                    cell.shift() == null || cell.shift().isBlank() ? null : cell.shift().trim().toUpperCase(Locale.ROOT),
                    valueOr(request.reason(), "Bulk roster edit"));
        }
        db.update("update rosters set lock_version = lock_version + 1 where id = ?", rosterId);
        return validate(caller, rosterId);
    }

    @Transactional
    public ValidationSummary swapCells(Authentication caller, long rosterId, SwapCellsRequest request) {
        requireRole(caller, "ADMIN", "PLANNER");
        long projectId = requireRoster(caller, rosterId);
        ensureEditable(rosterId);
        if (request.firstEntryId().equals(request.secondEntryId())) badRequest("Choose two different roster cells");
        Map<String, Object> first = entryState(rosterId, request.firstEntryId());
        Map<String, Object> second = entryState(rosterId, request.secondEntryId());
        if (((Number) first.get("version")).longValue() != request.firstExpectedVersion()
                || ((Number) second.get("version")).longValue() != request.secondExpectedVersion()) {
            conflict("A selected cell changed in another session; reload before swapping");
        }
        if ((Boolean) first.get("locked") || (Boolean) first.get("approved")
                || (Boolean) second.get("locked") || (Boolean) second.get("approved")) {
            if (!hasRole(caller, "ADMIN")) forbidden("Only an administrator can override locked or approved cells");
        }
        String firstShift = (String) first.get("shift");
        String secondShift = (String) second.get("shift");
        int firstUpdated = db.update("""
                update entries set shift = ?, version = version + 1, updated_at = now(), updated_by = ?, change_reason = ?
                where id = ? and roster_id = ? and version = ?
                """, secondShift, caller.getName(), request.reason(), request.firstEntryId(), rosterId, request.firstExpectedVersion());
        int secondUpdated = db.update("""
                update entries set shift = ?, version = version + 1, updated_at = now(), updated_by = ?, change_reason = ?
                where id = ? and roster_id = ? and version = ?
                """, firstShift, caller.getName(), request.reason(), request.secondEntryId(), rosterId, request.secondExpectedVersion());
        if (firstUpdated != 1 || secondUpdated != 1) conflict("A selected cell changed in another session; reload before swapping");
        db.update("update rosters set lock_version = lock_version + 1 where id = ?", rosterId);
        audit(caller, projectId, "SHIFTS_SWAPPED", "ROSTER_ENTRY", request.firstEntryId(),
                firstShift, secondShift, request.reason());
        audit(caller, projectId, "SHIFTS_SWAPPED", "ROSTER_ENTRY", request.secondEntryId(),
                secondShift, firstShift, request.reason());
        return validate(caller, rosterId);
    }

    private Map<String, Object> entryState(long rosterId, long entryId) {
        List<Map<String, Object>> rows = db.queryForList("""
                select id, shift, version, locked, approved from entries where id = ? and roster_id = ?
                """, entryId, rosterId);
        if (rows.isEmpty()) notFound("Roster cell");
        return rows.get(0);
    }

    private EntryView entryById(Authentication caller, long rosterId, long entryId) {
        List<EntryView> values = db.query("""
                select e.id, e.roster_id, e.employee_id, u.name as employee_name, u.designation, u.project_role,
                       e.day, e.shift, s.name as shift_name, s.color, s.start_time, s.end_time,
                       e.version, e.locked, e.approved
                from entries e left join employees u on u.id = e.employee_id
                left join shifts s on s.code = e.shift where e.roster_id = ? and e.id = ?
                """, (rs, row) -> entryView(rs), rosterId, entryId);
        if (values.isEmpty()) notFound("Roster cell");
        return values.get(0);
    }

    private void validateShift(String shift) {
        if (shift == null) return;
        Integer exists = db.queryForObject("select count(*) from shifts where code = ? and active", Integer.class, shift);
        if (exists == null || exists == 0) badRequest("Select an active shift code");
    }

    private void ensureEditable(long rosterId) {
        String status = db.queryForObject("select status from rosters where id = ?", String.class, rosterId);
        if (!"DRAFT".equals(status) && !"REJECTED".equals(status)) {
            conflict("Only draft or rejected rosters can be edited; create a revision for a published roster");
        }
    }

    public ValidationSummary validate(Authentication caller, long rosterId) {
        requireRole(caller, "ADMIN", "PLANNER", "APPROVER");
        long projectId = requireRoster(caller, rosterId);
        RosterView roster = roster(caller, rosterId);
        ConfigurationView config = readConfiguration();
        List<ValidationMessage> messages = new ArrayList<>();
        long[] counts = new long[3];
        List<ValidationEntry> cells = db.query("""
                select e.id, e.employee_id, e.day, e.shift, u.active, u.project_role,
                       s.name as shift_name, s.start_time, s.end_time, s.required_skill,
                       a.employee_id as allocated_id,
                       exists(select 1 from employee_leaves l where l.employee_id = e.employee_id
                         and l.status = 'APPROVED' and e.day between l.start_date and l.end_date) as on_leave,
                       exists(select 1 from employee_availability av where av.employee_id = e.employee_id
                         and av.day_of_week = extract(isodow from e.day)::smallint and not av.available) as unavailable,
                       exists(select 1 from employee_skills es where es.employee_id = e.employee_id
                         and es.skill = s.required_skill) as has_skill
                from entries e left join employees u on u.id = e.employee_id
                left join shifts s on s.code = e.shift
                left join allocations a on a.project_id = ? and a.employee_id = e.employee_id
                  and (a.start_date is null or a.start_date <= e.day)
                  and (a.end_date is null or a.end_date >= e.day)
                where e.roster_id = ? order by e.day, e.employee_id, e.id
                """, (rs, row) -> new ValidationEntry(rs.getLong("id"), rs.getString("employee_id"),
                rs.getObject("day", LocalDate.class), rs.getString("shift"), (Boolean) rs.getObject("active"),
                rs.getString("project_role"), rs.getString("shift_name"), localTime(rs, "start_time"),
                localTime(rs, "end_time"), rs.getString("required_skill"), rs.getString("allocated_id") != null,
                rs.getBoolean("on_leave"), rs.getBoolean("unavailable"), rs.getBoolean("has_skill")), projectId, rosterId);
        if (cells.isEmpty()) addMessage(messages, counts, "ERROR", "EMPTY_ROSTER", "Roster has no employee cells", null, null, null, null);
        Map<String, Set<LocalDate>> workingDays = new HashMap<>();
        Map<String, Double> weeklyHours = new HashMap<>();
        Map<String, List<WorkInterval>> employeeShifts = new HashMap<>();
        Map<LocalDate, Map<String, List<ValidationEntry>>> coverage = new HashMap<>();
        Set<String> seen = new HashSet<>();
        for (ValidationEntry cell : cells) {
            if (cell.shift() == null) continue;
            if (!seen.add(cell.employeeId() + "\u0000" + cell.day())) {
                addMessage(messages, counts, "WARNING", "DUPLICATE_ASSIGNMENT", "Employee has multiple assignments on this date",
                        cell.employeeId(), cell.day(), cell.id(), cell.shift());
            }
            if (cell.active() == null) {
                addMessage(messages, counts, "ERROR", "UNKNOWN_EMPLOYEE", "Employee record does not exist",
                        cell.employeeId(), cell.day(), cell.id(), cell.shift());
                continue;
            }
            if (!cell.active()) addMessage(messages, counts, "ERROR", "INACTIVE_EMPLOYEE", "Inactive employee is assigned",
                    cell.employeeId(), cell.day(), cell.id(), cell.shift());
            if (!cell.allocated()) addMessage(messages, counts, "ERROR", "PROJECT_ALLOCATION", "Employee is not allocated to this project on this date",
                    cell.employeeId(), cell.day(), cell.id(), cell.shift());
            if (cell.shiftName() == null) {
                addMessage(messages, counts, "ERROR", "INVALID_SHIFT", "Shift code is not defined",
                        cell.employeeId(), cell.day(), cell.id(), cell.shift());
                continue;
            }
            if (cell.onLeave()) addMessage(messages, counts, "ERROR", "APPROVED_LEAVE", "Employee has approved leave on this date",
                    cell.employeeId(), cell.day(), cell.id(), cell.shift());
            if (cell.unavailable()) addMessage(messages, counts, "WARNING", "UNAVAILABLE", "Employee is marked unavailable for this weekday",
                    cell.employeeId(), cell.day(), cell.id(), cell.shift());
            if (cell.requiredSkill() != null && !cell.hasSkill()) addMessage(messages, counts, "WARNING", "MISSING_SKILL",
                    "Employee does not have required skill " + cell.requiredSkill(), cell.employeeId(), cell.day(), cell.id(), cell.shift());
            coverage.computeIfAbsent(cell.day(), ignored -> new HashMap<>())
                    .computeIfAbsent(cell.shift(), ignored -> new ArrayList<>()).add(cell);
            if (cell.startTime() != null && cell.endTime() != null) {
                LocalDateTime start = cell.day().atTime(cell.startTime());
                LocalDateTime end = cell.day().atTime(cell.endTime());
                if (!end.isAfter(start)) end = end.plusDays(1);
                employeeShifts.computeIfAbsent(cell.employeeId(), ignored -> new ArrayList<>())
                        .add(new WorkInterval(cell.day(), start, end, cell.id(), cell.shift()));
                workingDays.computeIfAbsent(cell.employeeId(), ignored -> new HashSet<>()).add(cell.day());
                weeklyHours.merge(cell.employeeId() + "\u0000" + cell.day().with(java.time.DayOfWeek.MONDAY),
                        Duration.between(start, end).toMinutes() / 60.0, Double::sum);
            }
        }
        for (Map.Entry<String, List<WorkInterval>> employee : employeeShifts.entrySet()) {
            List<WorkInterval> intervals = new ArrayList<>(employee.getValue());
            intervals.addAll(db.query("""
                    select e.day, e.id, e.shift, s.start_time, s.end_time
                    from entries e join rosters other on other.id = e.roster_id
                    join shifts s on s.code = e.shift
                    where e.employee_id = ? and e.roster_id <> ? and other.status = 'PUBLISHED'
                      and e.day between ? and ? and s.start_time is not null and s.end_time is not null
                    """, (rs, row) -> {
                LocalDate day = rs.getObject("day", LocalDate.class);
                LocalTime shiftStart = localTime(rs, "start_time");
                LocalTime shiftEnd = localTime(rs, "end_time");
                LocalDateTime start = day.atTime(shiftStart);
                LocalDateTime end = day.atTime(shiftEnd);
                if (!end.isAfter(start)) end = end.plusDays(1);
                return new WorkInterval(day, start, end, rs.getLong("id"), rs.getString("shift"));
            }, employee.getKey(), rosterId, roster.startDate().minusDays(1), roster.endDate().plusDays(1)));
            intervals.sort(Comparator.comparing(WorkInterval::start));
            for (int i = 1; i < intervals.size(); i++) {
                WorkInterval previous = intervals.get(i - 1);
                WorkInterval current = intervals.get(i);
                long restMinutes = Duration.between(previous.end(), current.start()).toMinutes();
                if (restMinutes < 0) addMessage(messages, counts, "WARNING", "OVERLAPPING_SHIFT",
                        "Employee has overlapping shifts", employee.getKey(), current.day(), current.entryId(), current.shift());
                else if (restMinutes < config.minRestHours() * 60) addMessage(messages, counts,
                        previous.day().equals(current.day()) ? "WARNING" : "ERROR",
                        "INSUFFICIENT_REST", "Rest between shifts is below configured minimum", employee.getKey(),
                        current.day(), current.entryId(), current.shift());
            }
        }
        for (Map.Entry<String, Set<LocalDate>> e : workingDays.entrySet()) {
            List<LocalDate> dates = new ArrayList<>(e.getValue());
            dates.sort(Comparator.naturalOrder());
            int streak = 1;
            for (int i = 1; i < dates.size(); i++) {
                streak = dates.get(i).equals(dates.get(i - 1).plusDays(1)) ? streak + 1 : 1;
                if (streak > config.maxConsecutiveDays()) {
                    addMessage(messages, counts, "ERROR", "CONSECUTIVE_DAYS",
                            "Employee exceeds maximum consecutive working days", e.getKey(), dates.get(i), null, null);
                }
            }
        }
        for (Map.Entry<String, Double> e : weeklyHours.entrySet()) {
            String[] parts = e.getKey().split("\u0000", 2);
            Double employeeLimit = db.queryForObject("select weekly_hours_limit from employees where id = ?", Double.class, parts[0]);
            double limit = Math.min(config.maxWeeklyHours(), employeeLimit == null ? config.maxWeeklyHours() : employeeLimit);
            if (e.getValue() > limit) addMessage(messages, counts, "ERROR", "MAX_WEEKLY_HOURS",
                    "Employee exceeds the weekly working-hour limit", parts[0], LocalDate.parse(parts[1]), null, null);
        }
        List<RequirementView> requirements = requirements(caller, projectId);
        if (requirements.isEmpty()) addMessage(messages, counts, "INFO", "NO_COVERAGE_RULES",
                "No minimum staffing requirements are configured for this project", null, null, null, null);
        for (LocalDate day = roster.startDate(); !day.isAfter(roster.endDate()); day = day.plusDays(1)) {
            Map<String, List<ValidationEntry>> dayCoverage = coverage.getOrDefault(day, Map.of());
            for (RequirementView requirement : requirements) {
                List<ValidationEntry> assigned = dayCoverage.getOrDefault(requirement.shiftCode(), List.of());
                long qualified = assigned.stream().filter(cell -> requirement.requiredSkill() == null
                        || hasEmployeeSkill(cell.employeeId(), requirement.requiredSkill())).count();
                if (qualified < requirement.minStaff()) addMessage(messages, counts, "ERROR", "STAFFING_SHORTAGE",
                        "Shift " + requirement.shiftCode() + " needs " + requirement.minStaff()
                                + " qualified employees; only " + qualified + " assigned",
                        null, day, null, requirement.shiftCode());
                if (requirement.requireTeamLeader() && assigned.stream().noneMatch(v -> isLeader(v.projectRole()))) {
                    addMessage(messages, counts, "ERROR", "TEAM_LEADER_MISSING",
                            "Shift " + requirement.shiftCode() + " has no team leader", null, day, null, requirement.shiftCode());
                }
            }
        }
        return new ValidationSummary(counts[0], counts[1], counts[2], messages);
    }

    private boolean hasEmployeeSkill(String employeeId, String skill) {
        Integer count = db.queryForObject("select count(*) from employee_skills where employee_id = ? and skill = ?",
                Integer.class, employeeId, skill);
        return count != null && count > 0;
    }

    private static boolean isLeader(String role) {
        if (role == null) return false;
        String normalized = role.toUpperCase(Locale.ROOT);
        return normalized.contains("LEAD") || normalized.contains("SUPERVISOR");
    }

    private static void addMessage(List<ValidationMessage> messages, long[] counts, String severity, String code,
                                   String message, String employeeId, LocalDate day, Long entryId, String shift) {
        int index = "ERROR".equals(severity) ? 0 : "WARNING".equals(severity) ? 1 : 2;
        counts[index]++;
        if (messages.size() < 2_000) messages.add(new ValidationMessage(severity, code, message, employeeId, day, entryId, shift));
    }

    private record ValidationEntry(long id, String employeeId, LocalDate day, String shift, Boolean active,
                                   String projectRole, String shiftName, LocalTime startTime, LocalTime endTime,
                                   String requiredSkill, boolean allocated, boolean onLeave, boolean unavailable,
                                   boolean hasSkill) {}
    private record WorkInterval(LocalDate day, LocalDateTime start, LocalDateTime end, long entryId, String shift) {}

    @Transactional
    public GenerateResult generate(Authentication caller, long rosterId) {
        requireRole(caller, "ADMIN", "PLANNER");
        long projectId = requireRoster(caller, rosterId);
        ensureEditable(rosterId);
        List<RequirementView> rules = requirements(caller, projectId);
        if (rules.isEmpty()) return new GenerateResult(0, validate(caller, rosterId));
        ConfigurationView config = readConfiguration();
        List<String> assignedEmployees = db.queryForList("""
                select distinct e.employee_id from entries e join employees u on u.id = e.employee_id
                where e.roster_id = ? and u.active order by e.employee_id
                """, String.class, rosterId);
        Map<String, Double> hours = new HashMap<>();
        Map<String, Integer> nightCount = new HashMap<>();
        int assignedCount = 0;
        LocalDate start = db.queryForObject("select start_date from rosters where id = ?", LocalDate.class, rosterId);
        LocalDate end = db.queryForObject("select end_date from rosters where id = ?", LocalDate.class, rosterId);
        for (Map<String, Object> row : db.queryForList("""
                select e.employee_id, date_trunc('week', e.day)::date as week_start,
                       sum(extract(epoch from (e.day + s.end_time +
                         case when s.end_time <= s.start_time then interval '1 day' else interval '0 day' end
                         - (e.day + s.start_time))) / 3600.0) as hours
                from entries e join shifts s on s.code = e.shift
                where e.roster_id = ? and e.shift is not null and s.start_time is not null
                group by e.employee_id, date_trunc('week', e.day)::date
                """, rosterId)) {
            hours.put(row.get("employee_id") + "\u0000" + row.get("week_start"),
                    ((Number) row.get("hours")).doubleValue());
        }
        for (LocalDate day = start; !day.isAfter(end); day = day.plusDays(1)) {
            Map<String, String> preferences = new HashMap<>();
            int weekday = day.getDayOfWeek().getValue();
            for (Map<String, Object> preference : db.queryForList("""
                    select employee_id, preferred_shift from employee_availability
                    where day_of_week = ? and preferred_shift is not null
                    """, weekday)) {
                preferences.put((String) preference.get("employee_id"), (String) preference.get("preferred_shift"));
            }
            for (RequirementView rule : rules) {
                ShiftView shift = db.queryForObject("""
                        select code, name, start_time, end_time, color, required_skill, active, is_custom
                        from shifts where code = ? and active
                        """, (rs, row) -> shiftView(rs), rule.shiftCode());
                for (int seat = 0; seat < rule.minStaff(); seat++) {
                    final LocalDate rosterDay = day;
                    final ShiftView rosterShift = shift;
                    final boolean leaderSeat = rule.requireTeamLeader() && seat == 0;
                    final String neededSkill = rule.requiredSkill();
                    List<String> candidates = new ArrayList<>(assignedEmployees);
                    candidates.removeIf(employeeId -> !eligibleForGeneration(rosterId, employeeId, rosterDay,
                            rosterShift, neededSkill, config.maxConsecutiveDays(), config.maxWeeklyHours(),
                            config.minRestHours(), hours, leaderSeat));
                    candidates.sort(Comparator
                            .comparingInt((String employeeId) ->
                                    Objects.equals(preferences.get(employeeId), rosterShift.code()) ? 0 : 1)
                            .thenComparing((String employeeId) -> totalHours(hours, employeeId))
                            .thenComparingInt(employeeId -> config.nightRotationEnabled() && "N".equals(rosterShift.code())
                                    ? nightCount.getOrDefault(employeeId, 0) : 0)
                            .thenComparing(String::compareToIgnoreCase));
                    if (candidates.isEmpty()) break;
                    String employeeId = candidates.get(0);
                    List<Long> ids = db.queryForList("""
                            select id from entries where roster_id = ? and employee_id = ? and day = ?
                              and shift is null and not locked and not approved
                            """, Long.class, rosterId, employeeId, day);
                    if (ids.isEmpty()) continue;
                    db.update("""
                            update entries set shift = ?, version = version + 1, updated_at = now(),
                              updated_by = ?, change_reason = 'Automatic roster generation'
                            where id = ?
                            """, shift.code(), caller.getName(), ids.get(0));
                    double shiftHours = shiftDurationHours(shift);
                    hours.merge(employeeId + "\u0000" + day.with(java.time.DayOfWeek.MONDAY),
                            shiftHours, Double::sum);
                    if ("N".equals(shift.code())) nightCount.merge(employeeId, 1, Integer::sum);
                    assignedCount++;
                    audit(caller, projectId, "AUTO_SHIFT_ASSIGNED", "ROSTER_ENTRY", ids.get(0), null,
                            shift.code(), "Automatic roster generation");
                }
            }
        }
        if (assignedCount > 0) db.update("update rosters set lock_version = lock_version + 1 where id = ?", rosterId);
        return new GenerateResult(assignedCount, validate(caller, rosterId));
    }

    private boolean eligibleForGeneration(long rosterId, String employeeId, LocalDate day, ShiftView shift,
                                          String requiredSkill, int maxConsecutive, double maxWeeklyHours,
                                          double minRestHours, Map<String, Double> hours, boolean leaderRequired) {
        if (leaderRequired) {
            String role = db.queryForObject("select project_role from employees where id = ?", String.class, employeeId);
            if (!isLeader(role)) return false;
        }
        String skillName = requiredSkill == null ? shift.requiredSkill() : requiredSkill;
        if (skillName != null) {
            Integer skill = db.queryForObject("select count(*) from employee_skills where employee_id = ? and skill = ?",
                    Integer.class, employeeId, skillName);
            if (skill == null || skill == 0) return false;
        }
        Integer leave = db.queryForObject("""
                select count(*) from employee_leaves where employee_id = ? and status = 'APPROVED'
                  and ? between start_date and end_date
                """, Integer.class, employeeId, day);
        if (leave != null && leave > 0) return false;
        Integer unavailable = db.queryForObject("""
                select count(*) from employee_availability where employee_id = ?
                  and day_of_week = extract(isodow from ?::date)::smallint and not available
                """, Integer.class, employeeId, day);
        if (unavailable != null && unavailable > 0) return false;
        Integer alreadyAssigned = db.queryForObject("""
                select count(*) from entries where roster_id = ? and employee_id = ? and day = ?
                  and shift is not null
                """, Integer.class, rosterId, employeeId, day);
        if (alreadyAssigned != null && alreadyAssigned > 0) return false;
        Integer lockedCell = db.queryForObject("""
                select count(*) from entries where roster_id = ? and employee_id = ? and day = ?
                  and (locked or approved)
                """, Integer.class, rosterId, employeeId, day);
        if (lockedCell != null && lockedCell > 0) return false;
        Integer currentStreak = db.queryForObject("""
                select count(distinct day) from entries where roster_id = ? and employee_id = ?
                  and day between ?::date - (? - 1) and ?::date and shift is not null
                """, Integer.class, rosterId, employeeId, day, maxConsecutive, day.minusDays(1));
        if (currentStreak != null && currentStreak >= maxConsecutive) return false;
        if (hasRestConflict(rosterId, employeeId, day, shift, minRestHours)) return false;
        Double weeklyLimit = db.queryForObject("select weekly_hours_limit from employees where id = ?", Double.class, employeeId);
        double limit = Math.min(maxWeeklyHours, weeklyLimit == null ? 48.0 : weeklyLimit);
        String weekKey = employeeId + "\u0000" + day.with(java.time.DayOfWeek.MONDAY);
        if (hours.getOrDefault(weekKey, 0.0) + shiftDurationHours(shift) > limit) return false;
        return true;
    }

    private boolean hasRestConflict(long rosterId, String employeeId, LocalDate day, ShiftView shift, double minRestHours) {
        if (shift.startTime() == null || shift.endTime() == null) return false;
        LocalDateTime start = day.atTime(shift.startTime());
        LocalDateTime end = day.atTime(shift.endTime());
        if (!end.isAfter(start)) end = end.plusDays(1);
        List<WorkInterval> existing = db.query("""
                select e.day, e.id, e.shift, s.start_time, s.end_time
                from entries e join rosters r on r.id = e.roster_id
                join shifts s on s.code = e.shift
                where e.employee_id = ? and e.day between ? and ?
                  and e.shift is not null and s.start_time is not null
                  and (r.id = ? or r.status = 'PUBLISHED')
                """, (rs, row) -> {
            LocalDate existingDay = rs.getObject("day", LocalDate.class);
            LocalTime existingStartTime = localTime(rs, "start_time");
            LocalTime existingEndTime = localTime(rs, "end_time");
            LocalDateTime existingStart = existingDay.atTime(existingStartTime);
            LocalDateTime existingEnd = existingDay.atTime(existingEndTime);
            if (!existingEnd.isAfter(existingStart)) existingEnd = existingEnd.plusDays(1);
            return new WorkInterval(existingDay, existingStart, existingEnd, rs.getLong("id"), rs.getString("shift"));
        }, employeeId, day.minusDays(1), day.plusDays(1), rosterId);
        for (WorkInterval interval : existing) {
            if (interval.day().equals(day) || (interval.start().isBefore(end) && start.isBefore(interval.end()))) continue;
            long rest = interval.end().isBefore(start) || interval.end().equals(start)
                    ? Duration.between(interval.end(), start).toMinutes()
                    : Duration.between(end, interval.start()).toMinutes();
            if (rest < minRestHours * 60) return true;
        }
        return false;
    }

    private static double totalHours(Map<String, Double> hours, String employeeId) {
        return hours.entrySet().stream().filter(entry -> entry.getKey().startsWith(employeeId + "\u0000"))
                .mapToDouble(Map.Entry::getValue).sum();
    }

    static double shiftDurationHours(ShiftView shift) {
        if (shift.startTime() == null || shift.endTime() == null) return 0;
        long minutes = Duration.between(shift.startTime(), shift.endTime()).toMinutes();
        if (minutes <= 0) minutes += 24 * 60;
        return minutes / 60.0;
    }

    @Transactional
    public ValidationSummary submit(Authentication caller, long rosterId) {
        requireRole(caller, "ADMIN", "PLANNER");
        long projectId = requireRoster(caller, rosterId);
        ensureEditable(rosterId);
        ValidationSummary validation = validate(caller, rosterId);
        if (validation.errors() > 0) conflict("Resolve " + validation.errors() + " validation errors before submitting");
        db.update("update rosters set status = 'SUBMITTED', submitted_by = ?, lock_version = lock_version + 1 where id = ?",
                caller.getName(), rosterId);
        audit(caller, projectId, "ROSTER_SUBMITTED", "ROSTER", rosterId, "DRAFT", "SUBMITTED", "Submitted for approval");
        return validation;
    }

    @Transactional
    public RosterView approve(Authentication caller, long rosterId, ActionRequest request) {
        requireRole(caller, "ADMIN", "APPROVER");
        long projectId = requireRoster(caller, rosterId);
        requireStatus(rosterId, "SUBMITTED");
        ValidationSummary validation = validate(caller, rosterId);
        if (validation.errors() > 0) conflict("Resolve validation errors before approval");
        db.update("update rosters set status = 'APPROVED', approved_by = ?, lock_version = lock_version + 1 where id = ?",
                caller.getName(), rosterId);
        audit(caller, projectId, "ROSTER_APPROVED", "ROSTER", rosterId, "SUBMITTED", "APPROVED", request.reason());
        return roster(caller, rosterId);
    }

    @Transactional
    public RosterView reject(Authentication caller, long rosterId, ActionRequest request) {
        requireRole(caller, "ADMIN", "APPROVER");
        long projectId = requireRoster(caller, rosterId);
        requireStatus(rosterId, "SUBMITTED");
        db.update("""
                update rosters set status = 'REJECTED', rejected_reason = ?, lock_version = lock_version + 1 where id = ?
                """, request.reason(), rosterId);
        audit(caller, projectId, "ROSTER_REJECTED", "ROSTER", rosterId, "SUBMITTED", "REJECTED", request.reason());
        return roster(caller, rosterId);
    }

    @Transactional
    public RosterView publish(Authentication caller, long rosterId, ActionRequest request) {
        requireRole(caller, "ADMIN", "APPROVER");
        long projectId = requireRoster(caller, rosterId);
        RosterView roster = roster(caller, rosterId);
        ConfigurationView config = readConfiguration();
        if (config.approvalRequired() && !"APPROVED".equals(roster.status())) conflict("Roster must be approved before publication");
        if (!config.approvalRequired() && !"APPROVED".equals(roster.status()) && !"DRAFT".equals(roster.status())) {
            conflict("Only a draft or approved roster can be published");
        }
        ValidationSummary validation = validate(caller, rosterId);
        if (validation.errors() > 0) conflict("Resolve " + validation.errors() + " validation errors before publication");
        archivePublished(projectId, roster.period(), caller);
        saveSnapshot(caller, rosterId, "PUBLISHED", request.reason());
        db.update("""
                update rosters set status = 'PUBLISHED', published_at = now(), lock_version = lock_version + 1 where id = ?
                """, rosterId);
        notifyEmployees(rosterId, "Published roster " + roster.name() + " (" + roster.period() + ")");
        audit(caller, projectId, "ROSTER_PUBLISHED", "ROSTER", rosterId, roster.status(), "PUBLISHED", request.reason());
        return roster(caller, rosterId);
    }

    @Transactional
    public RosterView archive(Authentication caller, long rosterId, ActionRequest request) {
        requireRole(caller, "ADMIN");
        long projectId = requireRoster(caller, rosterId);
        RosterView roster = roster(caller, rosterId);
        if (!"PUBLISHED".equals(roster.status())) conflict("Only a published roster can be archived");
        saveSnapshot(caller, rosterId, "ARCHIVED", request.reason());
        db.update("update rosters set status = 'ARCHIVED', archived_at = now(), lock_version = lock_version + 1 where id = ?", rosterId);
        audit(caller, projectId, "ROSTER_ARCHIVED", "ROSTER", rosterId, "PUBLISHED", "ARCHIVED", request.reason());
        notifyEmployees(rosterId, "Roster " + roster.name() + " (" + roster.period() + ") was archived");
        return roster(caller, rosterId);
    }

    private void requireStatus(long rosterId, String status) {
        String actual = db.queryForObject("select status from rosters where id = ?", String.class, rosterId);
        if (!status.equals(actual)) conflict("Roster must be " + status.toLowerCase(Locale.ROOT));
    }

    private void archivePublished(long projectId, String period, Authentication caller) {
        List<Long> published = db.queryForList("""
                select id from rosters where project_id = ? and period = ? and status = 'PUBLISHED'
                """, Long.class, projectId, period);
        for (Long id : published) {
            saveSnapshot(caller, id, "ARCHIVED", "Superseded by another published roster");
            db.update("update rosters set status = 'ARCHIVED', archived_at = now(), lock_version = lock_version + 1 where id = ?", id);
            notifyEmployees(id, "A newer roster was published for " + period);
            audit(caller, projectId, "ROSTER_ARCHIVED", "ROSTER", id, "PUBLISHED", "ARCHIVED", "Superseded publication");
        }
    }

    private void saveSnapshot(Authentication caller, long rosterId, String status, String reason) {
        List<Map<String, Object>> snapshot = db.queryForList("""
                select employee_id, day, shift, version, locked, approved from entries where roster_id = ? order by employee_id, day, id
                """, rosterId);
        String json;
        try {
            json = objectMapper.writeValueAsString(snapshot);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize roster snapshot", e);
        }
        Integer version = db.queryForObject("select coalesce(max(version_no), 0) + 1 from roster_versions where roster_id = ?",
                Integer.class, rosterId);
        db.update("""
                insert into roster_versions (roster_id, version_no, status, snapshot, reason, created_by)
                values (?, ?, ?, ?::jsonb, ?, ?)
                """, rosterId, version, status, json, reason, caller.getName());
    }

    private void notifyEmployees(long rosterId, String message) {
        if (!readConfiguration().notificationsEnabled()) return;
        db.update("""
                insert into roster_notifications (username, roster_id, message)
                select distinct u.username, ?, ? from entries e join app_users u on u.employee_id = e.employee_id
                where e.roster_id = ? and u.active
                """, rosterId, message, rosterId);
    }

    public List<Map<String, Object>> rosterHistory(Authentication caller, long rosterId) {
        requireRole(caller, "ADMIN", "PLANNER", "APPROVER");
        requireRoster(caller, rosterId);
        return db.queryForList("""
                select id, version_no as "versionNo", status, snapshot, reason, created_by as "createdBy", created_at as "createdAt"
                from roster_versions where roster_id = ? order by version_no desc
                """, rosterId);
    }

    @Transactional
    public ImportResult importRoster(Authentication caller, long projectId, String name, LocalDate startDate,
                                     LocalDate endDate, String timezone, MultipartFile file) throws IOException {
        requireRole(caller, "ADMIN", "PLANNER");
        requireProject(caller, projectId);
        if (file == null || file.isEmpty()) badRequest("Choose a CSV or Excel file to import");
        String fileName = Objects.toString(file.getOriginalFilename(), "").toLowerCase(Locale.ROOT);
        List<List<String>> rows = readImportRows(file, fileName);
        if (rows.size() < 2 || rows.size() > MAX_IMPORT_ROWS + 1) badRequest("Import must contain between 1 and " + MAX_IMPORT_ROWS + " data rows");
        List<String> header = rows.get(0);
        if (header.size() < 3 || !header.get(0).replace("\uFEFF", "").trim().equalsIgnoreCase("employee_id")
                || !header.get(1).trim().equalsIgnoreCase("date") || !header.get(2).trim().equalsIgnoreCase("shift")) {
            badRequest("Expected the columns employee_id,date,shift");
        }
        RosterView created = createRoster(caller, new CreateRosterRequest(projectId, name, startDate, endDate,
                timezone, "IMPORT", null, null));
        db.update("delete from entries where roster_id = ?", created.id());
        int imported = 0;
        Set<String> seen = new HashSet<>();
        for (int i = 1; i < rows.size(); i++) {
            List<String> row = rows.get(i);
            if (row.stream().allMatch(value -> value == null || value.isBlank())) continue;
            if (row.size() < 3) badRequest("Import row " + (i + 1) + " is missing required columns");
            String employeeId = valueOr(row.get(0), "").toUpperCase(Locale.ROOT);
            if (employeeId.isBlank()) badRequest("Import row " + (i + 1) + " has no employee ID");
            LocalDate day;
            try {
                day = LocalDate.parse(row.get(1).trim());
            } catch (RuntimeException e) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Import row " + (i + 1) + " has an invalid date", e);
            }
            if (day.isBefore(startDate) || day.isAfter(endDate)) badRequest("Import row " + (i + 1) + " is outside the roster date range");
            String shift = nullIfBlank(row.get(2));
            if (shift == null) badRequest("Import row " + (i + 1) + " has no shift code");
            shift = shift.toUpperCase(Locale.ROOT);
            String key = employeeId + "\u0000" + day;
            if (!seen.add(key)) badRequest("Duplicate employee/date assignment on import row " + (i + 1));
            db.update("insert into entries (roster_id, employee_id, day, shift) values (?, ?, ?, ?)",
                    created.id(), employeeId, day, shift);
            imported++;
        }
        db.update("update rosters set lock_version = lock_version + 1 where id = ?", created.id());
        audit(caller, projectId, "ROSTER_IMPORTED", "ROSTER", created.id(), null, imported, fileName);
        return new ImportResult(roster(caller, created.id()), validate(caller, created.id()), imported);
    }

    private List<List<String>> readImportRows(MultipartFile file, String fileName) throws IOException {
        List<List<String>> rows = new ArrayList<>();
        try (InputStream input = file.getInputStream()) {
            if (fileName.endsWith(".csv")) {
                try (CSVParser parser = CSVFormat.DEFAULT.parse(new InputStreamReader(input, StandardCharsets.UTF_8))) {
                    for (var record : parser) {
                        List<String> row = new ArrayList<>();
                        record.forEach(row::add);
                        rows.add(row);
                        if (rows.size() > MAX_IMPORT_ROWS + 1) break;
                    }
                }
            } else if (fileName.endsWith(".xlsx") || fileName.endsWith(".xls")) {
                try (var workbook = WorkbookFactory.create(input)) {
                    if (workbook.getNumberOfSheets() == 0) badRequest("Excel workbook contains no sheets");
                    DataFormatter formatter = new DataFormatter();
                    var sheet = workbook.getSheetAt(0);
                    for (Row row : sheet) {
                        List<String> values = new ArrayList<>();
                        for (int col = 0; col < Math.max(0, row.getLastCellNum()); col++) {
                            values.add(formatter.formatCellValue(row.getCell(col)));
                        }
                        rows.add(values);
                        if (rows.size() > MAX_IMPORT_ROWS + 1) break;
                    }
                }
            } else {
                badRequest("Only .csv, .xlsx, and .xls files are supported");
            }
        }
        return rows;
    }

    public List<AuditView> auditLog(Authentication caller, Long projectId) {
        requireRole(caller, "ADMIN", "PLANNER", "APPROVER");
        if (!hasRole(caller, "ADMIN")) {
            if (projectId == null) badRequest("Project ID is required for audit access");
            requireProject(caller, projectId);
        }
        if (projectId == null) {
            return db.query("""
                    select id, actor_username, project_id, action, entity_type, entity_id, previous_value,
                           new_value, reason, created_at from audit order by id desc limit 1000
                    """, (rs, row) -> auditView(rs));
        }
        return db.query("""
                select id, actor_username, project_id, action, entity_type, entity_id, previous_value,
                       new_value, reason, created_at from audit where project_id = ? order by id desc limit 1000
                """, (rs, row) -> auditView(rs), projectId);
    }

    public ReportSummary report(Authentication caller, long rosterId) {
        requireRole(caller, "ADMIN", "PLANNER", "APPROVER");
        long projectId = requireRoster(caller, rosterId);
        RosterView roster = roster(caller, rosterId);
        Long employees = db.queryForObject("select count(distinct employee_id) from entries where roster_id = ?", Long.class, rosterId);
        Long scheduled = db.queryForObject("select count(*) from entries where roster_id = ? and shift is not null", Long.class, rosterId);
        Long shiftCount = db.queryForObject("select count(distinct shift) from entries where roster_id = ? and shift is not null", Long.class, rosterId);
        Map<String, Long> coverage = new HashMap<>();
        for (Map<String, Object> row : db.queryForList(
                "select shift, count(*) as count from entries where roster_id = ? and shift is not null group by shift",
                rosterId)) {
            coverage.put((String) row.get("shift"), ((Number) row.get("count")).longValue());
        }
        String projectName = db.queryForObject("select name from projects where id = ?", String.class, projectId);
        return new ReportSummary(rosterId, roster.name(), projectName, roster.startDate(), roster.endDate(),
                employees == null ? 0 : employees, scheduled == null ? 0 : scheduled,
                shiftCount == null ? 0 : shiftCount, coverage);
    }

    public ExportDocument exportRoster(Authentication caller, long rosterId, String format) throws IOException {
        requireRole(caller, "ADMIN", "PLANNER", "APPROVER");
        List<EntryView> rows = entries(caller, rosterId);
        String normalized = format == null ? "csv" : format.toLowerCase(Locale.ROOT);
        List<String> headers = List.of("employee_id", "employee_name", "designation", "project_role",
                "date", "shift", "shift_name");
        if ("xlsx".equals(normalized) || "excel".equals(normalized)) {
            try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                var sheet = workbook.createSheet("Roster");
                Row header = sheet.createRow(0);
                for (int i = 0; i < headers.size(); i++) header.createCell(i).setCellValue(headers.get(i));
                for (int i = 0; i < rows.size(); i++) {
                    EntryView entry = rows.get(i);
                    Row row = sheet.createRow(i + 1);
                    writeCell(row, 0, entry.employeeId());
                    writeCell(row, 1, entry.employeeName());
                    writeCell(row, 2, entry.designation());
                    writeCell(row, 3, entry.projectRole());
                    writeCell(row, 4, entry.day().toString());
                    writeCell(row, 5, entry.shift());
                    writeCell(row, 6, entry.shiftName());
                }
                for (int i = 0; i < headers.size(); i++) sheet.autoSizeColumn(i);
                workbook.write(output);
                return new ExportDocument(output.toByteArray(),
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                        "roster-" + rosterId + ".xlsx");
            }
        }
        if ("pdf".equals(normalized)) {
            try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                Document document = new Document();
                PdfWriter.getInstance(document, output);
                document.open();
                document.add(new Paragraph("Roster #" + rosterId));
                PdfPTable table = new PdfPTable(headers.size());
                for (String value : headers) table.addCell(new Phrase(value));
                for (EntryView entry : rows) {
                    for (String value : List.of(valueOr(entry.employeeId(), ""), valueOr(entry.employeeName(), ""),
                            valueOr(entry.designation(), ""), valueOr(entry.projectRole(), ""), entry.day().toString(),
                            valueOr(entry.shift(), ""), valueOr(entry.shiftName(), ""))) {
                        table.addCell(value);
                    }
                }
                document.add(table);
                document.close();
                return new ExportDocument(output.toByteArray(), "application/pdf", "roster-" + rosterId + ".pdf");
            } catch (DocumentException e) {
                throw new IllegalStateException("Could not generate the roster PDF", e);
            }
        }
        if (!"csv".equals(normalized)) badRequest("Choose csv, xlsx, or pdf export format");
        StringBuilder csv = new StringBuilder(String.join(",", headers)).append('\n');
        for (EntryView row : rows) {
            appendCsv(csv, row.employeeId());
            csv.append(',');
            appendCsv(csv, row.employeeName());
            csv.append(',');
            appendCsv(csv, row.designation());
            csv.append(',');
            appendCsv(csv, row.projectRole());
            csv.append(',').append(row.day()).append(',');
            appendCsv(csv, row.shift());
            csv.append(',');
            appendCsv(csv, row.shiftName());
            csv.append('\n');
        }
        return new ExportDocument(csv.toString().getBytes(StandardCharsets.UTF_8), "text/csv",
                "roster-" + rosterId + ".csv");
    }

    private static void appendCsv(StringBuilder csv, String value) {
        csv.append(csvValue(value));
    }

    static String csvValue(String value) {
        String safe = value == null ? "" : value.replaceAll("^[=+@\\-\\t\\r]", "'$0").replace("\"", "\"\"");
        return '"' + safe + '"';
    }

    private static void writeCell(Row row, int column, String value) {
        row.createCell(column).setCellValue(value == null ? "" : value);
    }

    public record ExportDocument(byte[] content, String contentType, String fileName) {}

    private static AuditView auditView(ResultSet rs) throws SQLException {
        return new AuditView(rs.getLong("id"), rs.getString("actor_username"), (Long) rs.getObject("project_id"),
                rs.getString("action"), rs.getString("entity_type"), rs.getString("entity_id"),
                rs.getString("previous_value"), rs.getString("new_value"), rs.getString("reason"),
                rs.getObject("created_at").toString());
    }

    public List<EntryView> myRoster(Authentication caller, LocalDate from, LocalDate to) {
        String employeeId = employeeForUser(caller.getName());
        if (employeeId == null) forbidden("This account is not linked to an employee record");
        LocalDate start = from == null ? LocalDate.now() : from;
        LocalDate end = to == null ? start.plusMonths(1) : to;
        if (end.isBefore(start) || Duration.between(start.atStartOfDay(), end.plusDays(1).atStartOfDay()).toDays() > 366) {
            badRequest("Roster query must cover at most 366 days");
        }
        return db.query("""
                select e.id, e.roster_id, e.employee_id, u.name as employee_name, u.designation, u.project_role,
                       e.day, e.shift, s.name as shift_name, s.color, s.start_time, s.end_time,
                       e.version, e.locked, e.approved
                from entries e join rosters r on r.id = e.roster_id and r.status = 'PUBLISHED'
                left join employees u on u.id = e.employee_id left join shifts s on s.code = e.shift
                where e.employee_id = ? and e.day between ? and ? order by e.day, e.id
                """, (rs, row) -> entryView(rs), employeeId, start, end);
    }

    @Transactional
    public RosterRequestView createRequest(Authentication caller, long rosterId, RosterRequestRequest request) {
        String employeeId = employeeForUser(caller.getName());
        if (employeeId == null) forbidden("This account is not linked to an employee record");
        long projectId = requireRoster(caller, rosterId);
        String type = request.requestType().trim().toUpperCase(Locale.ROOT);
        if (!Set.of("SWAP", "AVAILABILITY", "CORRECTION").contains(type)) badRequest("Unsupported roster request type");
        if (!"PUBLISHED".equals(roster(caller, rosterId).status())) conflict("Requests must reference a published roster");
        if (request.entryId() != null) {
            Integer belongs = db.queryForObject("select count(*) from entries where id = ? and roster_id = ? and employee_id = ?",
                    Integer.class, request.entryId(), rosterId, employeeId);
            if (belongs == null || belongs == 0) forbidden("The selected shift does not belong to your employee record");
        }
        if ("SWAP".equals(type) && (request.entryId() == null || request.targetEmployeeId() == null
                || request.targetEmployeeId().isBlank())) badRequest("A swap request needs a shift and another employee");
        if ("CORRECTION".equals(type) && (request.entryId() == null || request.requestedShift() == null)) {
            badRequest("A correction request needs a shift and requested shift code");
        }
        validateShift(nullIfBlank(request.requestedShift()));
        Long requestId = db.queryForObject("""
                insert into roster_requests (roster_id, employee_id, request_type, target_employee_id,
                                             entry_id, requested_shift, requested_date, reason)
                values (?, ?, ?, ?, ?, ?, ?, ?) returning id
                """, Long.class, rosterId, employeeId, type, nullIfBlank(request.targetEmployeeId()),
                request.entryId(), nullIfBlank(request.requestedShift()), request.requestedDate(), request.reason().trim());
        audit(caller, projectId, "ROSTER_REQUEST_CREATED", "ROSTER_REQUEST", requestId, null, type, request.reason());
        return requestView(requestId);
    }

    public List<RosterRequestView> requests(Authentication caller, Long rosterId, boolean pendingOnly) {
        if (hasRole(caller, "ADMIN", "PLANNER", "APPROVER")) {
            if (rosterId == null) {
                if (!hasRole(caller, "ADMIN")) badRequest("Roster ID is required for non-administrators");
                return db.query("""
                        select id, roster_id, employee_id, request_type, target_employee_id, entry_id,
                               requested_shift, requested_date, reason, status, decided_by, decision_reason
                        from roster_requests where (? = false or status = 'PENDING') order by created_at desc
                        """, (rs, row) -> requestView(rs), pendingOnly);
            }
            requireRoster(caller, rosterId);
            return db.query("""
                    select id, roster_id, employee_id, request_type, target_employee_id, entry_id,
                           requested_shift, requested_date, reason, status, decided_by, decision_reason
                    from roster_requests where roster_id = ? and (? = false or status = 'PENDING') order by created_at desc
                    """, (rs, row) -> requestView(rs), rosterId, pendingOnly);
        }
        String employeeId = employeeForUser(caller.getName());
        if (employeeId == null) forbidden("This account is not linked to an employee record");
        return db.query("""
                select id, roster_id, employee_id, request_type, target_employee_id, entry_id,
                       requested_shift, requested_date, reason, status, decided_by, decision_reason
                from roster_requests where employee_id = ? and (? = false or status = 'PENDING') order by created_at desc
                """, (rs, row) -> requestView(rs), employeeId, pendingOnly);
    }

    @Transactional
    public RosterRequestView decideRequest(Authentication caller, long requestId, boolean approve, ActionRequest decision) {
        requireRole(caller, "ADMIN", "APPROVER", "PLANNER");
        List<Map<String, Object>> rows = db.queryForList("select * from roster_requests where id = ?", requestId);
        if (rows.isEmpty()) notFound("Roster request");
        Map<String, Object> request = rows.get(0);
        long rosterId = ((Number) request.get("roster_id")).longValue();
        long projectId = requireRoster(caller, rosterId);
        if (!"PENDING".equals(request.get("status"))) conflict("This request has already been processed");
        if (approve) {
            String type = Objects.toString(request.get("request_type"));
            Long entryId = request.get("entry_id") == null ? null : ((Number) request.get("entry_id")).longValue();
            if ("CORRECTION".equals(type) && entryId != null) {
                String shift = Objects.toString(request.get("requested_shift"));
                db.update("update entries set shift = ?, version = version + 1, updated_at = now(), updated_by = ?, change_reason = ? where id = ?",
                        shift, caller.getName(), decision.reason(), entryId);
            } else if ("SWAP".equals(type) && entryId != null) {
                String targetId = Objects.toString(request.get("target_employee_id"));
                LocalDate day = db.queryForObject("select day from entries where id = ?", LocalDate.class, entryId);
                List<Map<String, Object>> target = db.queryForList("""
                        select id, shift, version from entries where roster_id = ? and employee_id = ? and day = ?
                        """, rosterId, targetId, day);
                if (target.isEmpty()) conflict("The other employee does not have a roster cell on the requested date");
                String oldShift = db.queryForObject("select shift from entries where id = ?", String.class, entryId);
                String targetShift = (String) target.get(0).get("shift");
                db.update("update entries set shift = ?, version = version + 1, updated_at = now(), updated_by = ?, change_reason = ? where id = ?",
                        targetShift, caller.getName(), decision.reason(), entryId);
                db.update("update entries set shift = ?, version = version + 1, updated_at = now(), updated_by = ?, change_reason = ? where id = ?",
                        oldShift, caller.getName(), decision.reason(), target.get(0).get("id"));
            } else if ("AVAILABILITY".equals(type)) {
                if (request.get("requested_date") == null) badRequest("Availability request must include a date");
                LocalDate date = (LocalDate) request.get("requested_date");
                db.update("""
                        insert into employee_availability (employee_id, day_of_week, available)
                        values (?, extract(isodow from ?::date)::smallint, false)
                        on conflict (employee_id, day_of_week) do update set available = false
                        """, request.get("employee_id"), date);
            }
        }
        String status = approve ? "APPROVED" : "REJECTED";
        db.update("""
                update roster_requests set status = ?, decided_by = ?, decision_reason = ?, decided_at = now()
                where id = ?
                """, status, caller.getName(), decision.reason(), requestId);
        db.update("update rosters set lock_version = lock_version + 1 where id = ?", rosterId);
        audit(caller, projectId, "ROSTER_REQUEST_" + status, "ROSTER_REQUEST", requestId, "PENDING", status, decision.reason());
        db.update("""
                insert into roster_notifications (username, roster_id, message)
                select u.username, ?, ? from app_users u where u.employee_id = ?
                """, rosterId, "Your roster request was " + status.toLowerCase(Locale.ROOT) + ": " + decision.reason(),
                request.get("employee_id"));
        return requestView(requestId);
    }

    private RosterRequestView requestView(long id) {
        return db.queryForObject("""
                select id, roster_id, employee_id, request_type, target_employee_id, entry_id,
                       requested_shift, requested_date, reason, status, decided_by, decision_reason
                from roster_requests where id = ?
                """, (rs, row) -> requestView(rs), id);
    }

    private static RosterRequestView requestView(ResultSet rs) throws SQLException {
        return new RosterRequestView(rs.getLong("id"), rs.getLong("roster_id"), rs.getString("employee_id"),
                rs.getString("request_type"), rs.getString("target_employee_id"), (Long) rs.getObject("entry_id"),
                rs.getString("requested_shift"), rs.getObject("requested_date", LocalDate.class),
                rs.getString("reason"), rs.getString("status"), rs.getString("decided_by"), rs.getString("decision_reason"));
    }

    @Transactional
    public void saveAvailability(Authentication caller, AvailabilityRequest request) {
        String employeeId = requireSelfOrAdmin(caller, request.employeeId());
        if (request.dayOfWeek() < 1 || request.dayOfWeek() > 7) badRequest("Day of week must be between 1 and 7");
        if ((request.availableFrom() == null) != (request.availableUntil() == null)) badRequest("Provide both availability times or neither");
        validateShift(nullIfBlank(request.preferredShift()));
        db.update("""
                insert into employee_availability (employee_id, day_of_week, available, available_from,
                                                   available_until, preferred_shift)
                values (?, ?, ?, ?, ?, ?)
                on conflict (employee_id, day_of_week) do update set available = excluded.available,
                  available_from = excluded.available_from, available_until = excluded.available_until,
                  preferred_shift = excluded.preferred_shift
                """, employeeId, request.dayOfWeek(), request.available(), request.availableFrom(),
                request.availableUntil(), nullIfBlank(request.preferredShift()));
        audit(caller, null, "EMPLOYEE_AVAILABILITY_UPDATED", "EMPLOYEE_AVAILABILITY", employeeId,
                null, request.toString(), "Availability preference updated");
    }

    @Transactional
    public long requestLeave(Authentication caller, LeaveRequest request) {
        String employeeId = requireSelfOrAdmin(caller, request.employeeId());
        if (request.endDate().isBefore(request.startDate())) badRequest("Leave end date must be on or after its start date");
        String type = request.leaveType().trim().toUpperCase(Locale.ROOT);
        if (!Set.of("PLANNED", "SICK", "HOLIDAY", "OTHER").contains(type)) badRequest("Unsupported leave type");
        Long id = db.queryForObject("""
                insert into employee_leaves (employee_id, start_date, end_date, leave_type, status, reason)
                values (?, ?, ?, ?, 'PENDING', ?) returning id
                """, Long.class, employeeId, request.startDate(), request.endDate(), type, request.reason().trim());
        audit(caller, null, "LEAVE_REQUESTED", "EMPLOYEE_LEAVE", id, null, type, request.reason());
        return id;
    }

    public List<Map<String, Object>> leaves(Authentication caller, boolean pendingOnly, Long projectId) {
        if (hasRole(caller, "ADMIN")) {
            if (projectId != null) requireProject(caller, projectId);
            return db.queryForList("""
                    select id, employee_id, start_date, end_date, leave_type, status, reason, approved_by, created_at
                    from employee_leaves where (? = false or status = 'PENDING')
                      and (?::bigint is null or exists (select 1 from allocations a where a.project_id = ? and a.employee_id = employee_leaves.employee_id))
                    order by start_date desc
                    """, pendingOnly, projectId, projectId);
        }
        if (hasRole(caller, "PLANNER", "APPROVER")) {
            if (projectId == null) badRequest("Project ID is required for leave management");
            requireProject(caller, projectId);
            return db.queryForList("""
                    select id, employee_id, start_date, end_date, leave_type, status, reason, approved_by, created_at
                    from employee_leaves where (? = false or status = 'PENDING')
                      and exists (select 1 from allocations a where a.project_id = ? and a.employee_id = employee_leaves.employee_id)
                    order by start_date desc
                    """, pendingOnly, projectId);
        }
        String employeeId = employeeForUser(caller.getName());
        if (employeeId == null) forbidden("This account is not linked to an employee record");
        return db.queryForList("""
                select id, employee_id, start_date, end_date, leave_type, status, reason, approved_by, created_at
                from employee_leaves where employee_id = ? order by start_date desc
                """, employeeId);
    }

    @Transactional
    public void decideLeave(Authentication caller, long leaveId, boolean approve, ActionRequest request) {
        requireRole(caller, "ADMIN", "APPROVER", "PLANNER");
        List<String> employeeIds = db.queryForList("select employee_id from employee_leaves where id = ?",
                String.class, leaveId);
        if (employeeIds.isEmpty()) notFound("Leave request");
        if (!hasRole(caller, "ADMIN")) {
            Integer allowed = db.queryForObject("""
                    select count(*) from allocations target
                    join allocations own on own.project_id = target.project_id
                    join app_users u on u.employee_id = own.employee_id
                    where target.employee_id = ? and lower(u.username) = lower(?) and u.active
                    """, Integer.class, employeeIds.get(0), caller.getName());
            if (allowed == null || allowed == 0) forbidden("Leave request is outside your project scope");
        }
        String status = approve ? "APPROVED" : "REJECTED";
        int updated = db.update("""
                update employee_leaves set status = ?, approved_by = ?
                where id = ? and status = 'PENDING'
                """, status, caller.getName(), leaveId);
        if (updated != 1) conflict("Leave request does not exist or is already decided");
        audit(caller, null, "LEAVE_" + status, "EMPLOYEE_LEAVE", leaveId, "PENDING", status, request.reason());
    }

    private String requireSelfOrAdmin(Authentication caller, String requestedId) {
        if (hasRole(caller, "ADMIN", "PLANNER")) return requestedId.trim().toUpperCase(Locale.ROOT);
        String actual = employeeForUser(caller.getName());
        String normalized = requestedId.trim().toUpperCase(Locale.ROOT);
        if (actual == null || !actual.equalsIgnoreCase(normalized)) forbidden("You can only manage your own employee record");
        return actual;
    }

    public List<Map<String, Object>> reconcileAttendance(Authentication caller, long rosterId) {
        requireRole(caller, "ADMIN", "PLANNER", "APPROVER");
        long projectId = requireRoster(caller, rosterId);
        return db.queryForList("""
                select e.employee_id, e.day, e.shift, a.check_in, a.check_out,
                       case when s.start_time is null then case when a.check_in is null then 'OFF' else 'UNSCHEDULED' end
                         when a.check_in is null or a.check_out is null then 'MISSING'
                         when a.check_in > (e.day + s.start_time) then 'LATE'
                         when a.check_out < (e.day + s.end_time + case when s.end_time <= s.start_time
                              then interval '1 day' else interval '0 day' end) then 'EARLY_EXIT'
                         else 'MATCHED' end as attendance_result,
                       presence.app_login_at, presence.app_logout_at,
                       case when s.start_time is null and presence.app_login_at is not null then 'UNSCHEDULED_LOGIN'
                         when s.start_time is null then 'NO_SCHEDULED_PRESENCE'
                         when presence.app_login_at is null then 'MISSING_APP_LOGIN'
                         when (presence.app_login_at at time zone r.timezone) > (e.day + s.start_time) then 'LATE_APP_LOGIN'
                         when presence.app_logout_at is null then 'MISSING_APP_LOGOUT'
                         when (presence.app_logout_at at time zone r.timezone) <
                              (e.day + s.end_time + case when s.end_time <= s.start_time
                               then interval '1 day' else interval '0 day' end) then 'EARLY_APP_LOGOUT'
                         else 'PRESENCE_MATCHED' end as presence_result
                from entries e join rosters r on r.id = e.roster_id
                left join shifts s on s.code = e.shift
                left join attendance a on a.employee_id = e.employee_id and a.day = e.day
                left join lateral (
                    select min(p.occurred_at) filter (where p.event_type = 'APP_LOGIN'
                               and (p.occurred_at at time zone r.timezone)::date = e.day) as app_login_at,
                           max(p.occurred_at) filter (where p.event_type = 'APP_LOGOUT'
                               and (p.occurred_at at time zone r.timezone)::date between e.day and
                                   e.day + case when s.end_time <= s.start_time then 1 else 0 end) as app_logout_at
                    from presence_events p
                    where p.employee_id = e.employee_id
                      and (p.occurred_at at time zone r.timezone)::date between e.day - 1 and e.day + 1
                ) presence on true
                where e.roster_id = ? order by e.day, e.employee_id
                """, rosterId);
    }

    @Transactional
    public void recordAttendance(Authentication caller, String employeeId, LocalDate day,
                                 LocalDateTime checkIn, LocalDateTime checkOut) {
        requireRole(caller, "ADMIN", "PLANNER");
        if (checkIn != null && checkOut != null && checkOut.isBefore(checkIn)) badRequest("Attendance check-out must follow check-in");
        db.update("""
                insert into attendance (employee_id, day, check_in, check_out) values (?, ?, ?, ?)
                on conflict (employee_id, day) do update set check_in = excluded.check_in, check_out = excluded.check_out
                """, employeeId.trim().toUpperCase(Locale.ROOT), day, checkIn, checkOut);
        audit(caller, null, "ATTENDANCE_RECORDED", "ATTENDANCE", employeeId + ":" + day, null,
                checkIn + "/" + checkOut, "Verified attendance record");
    }

    @Transactional
    public void recordPresence(Authentication caller, String eventType) {
        String employeeId = employeeForUser(caller.getName());
        if (employeeId == null) forbidden("This account is not linked to an employee record");
        String type = eventType.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("APP_LOGIN", "APP_LOGOUT").contains(type)) badRequest("Presence event must be APP_LOGIN or APP_LOGOUT");
        db.update("insert into presence_events (username, employee_id, event_type, source) values (?, ?, ?, 'APPLICATION')",
                caller.getName(), employeeId, type);
    }

    public List<NotificationView> notifications(Authentication caller) {
        return db.query("""
                select id, roster_id, message, read_at, created_at
                from roster_notifications where username = ? order by created_at desc limit 200
                """, (rs, row) -> new NotificationView(rs.getLong("id"), (Long) rs.getObject("roster_id"),
                rs.getString("message"), rs.getObject("read_at") != null, rs.getObject("created_at").toString()),
                caller.getName());
    }

    @Transactional
    public void markNotificationRead(Authentication caller, long notificationId) {
        int updated = db.update("""
                update roster_notifications set read_at = now()
                where id = ? and username = ? and read_at is null
                """, notificationId, caller.getName());
        if (updated == 0) {
            Integer exists = db.queryForObject("""
                    select count(*) from roster_notifications where id = ? and username = ?
                    """, Integer.class, notificationId, caller.getName());
            if (exists == null || exists == 0) notFound("Notification");
        }
    }

    @Transactional
    public RosterView createRoster(Authentication caller, CreateRosterRequest request) {
        requireRole(caller, "ADMIN", "PLANNER");
        requireProject(caller, request.projectId());
        if (request.endDate().isBefore(request.startDate())) badRequest("Roster end date must be on or after its start date");
        if (Duration.between(request.startDate().atStartOfDay(), request.endDate().plusDays(1).atStartOfDay()).toDays() > MAX_DAYS) {
            badRequest("A roster may cover at most " + MAX_DAYS + " days");
        }
        String timezone = valueOr(request.timezone(), db.queryForObject("select timezone from projects where id = ?",
                String.class, request.projectId()));
        try {
            ZoneId.of(timezone);
        } catch (RuntimeException e) {
            badRequest("Unknown reporting timezone");
        }
        String method = valueOr(request.creationMethod(), "MANUAL").toUpperCase(Locale.ROOT);
        YearMonth period = YearMonth.from(request.startDate());
        Long parentId = request.sourceRosterId();
        if ("DUPLICATE".equals(method) || "RECURRING".equals(method)) {
            if (parentId == null) badRequest("Select a previous roster to duplicate");
            RosterView source = roster(caller, parentId);
            if (source.projectId() != request.projectId()) badRequest("Source roster must belong to the selected project");
        } else if ("TEMPLATE".equals(method) && request.templateId() == null) {
            badRequest("Select a roster template");
        }
        Long rosterId = db.queryForObject("""
                insert into rosters (project_id, period, roster_name, start_date, end_date, timezone,
                                     creation_method, created_by, parent_roster_id, revision)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                returning id
                """, Long.class, request.projectId(), period.toString(), request.name().trim(), request.startDate(),
                request.endDate(), timezone, method, caller.getName(), parentId, nextRevision(parentId));
        List<String> assignedEmployees = db.queryForList("""
                select e.id from employees e join allocations a on a.employee_id = e.id
                where a.project_id = ? and e.active
                  and (a.start_date is null or a.start_date <= ?)
                  and (a.end_date is null or a.end_date >= ?)
                order by e.name
                """, String.class, request.projectId(), request.endDate(), request.startDate());
        if (assignedEmployees.size() > 2_000) badRequest("A roster may contain at most 2,000 assigned employees");
        if (assignedEmployees.isEmpty()) badRequest("No active employees are assigned to this project for the selected period");
        List<Object[]> cells = new ArrayList<>();
        for (String employeeId : assignedEmployees) {
            for (LocalDate day = request.startDate(); !day.isAfter(request.endDate()); day = day.plusDays(1)) {
                cells.add(new Object[]{rosterId, employeeId, day});
            }
        }
        db.batchUpdate("insert into entries (roster_id, employee_id, day, shift) values (?, ?, ?, null)", cells);
        if (parentId != null) copyRosterCells(parentId, rosterId, request.startDate(), request.endDate());
        if ("TEMPLATE".equals(method)) applyTemplate(caller, request.templateId(), rosterId, request.projectId(), request.startDate(), request.endDate());
        audit(caller, request.projectId(), "ROSTER_CREATED", "ROSTER", rosterId, null, request.name(), "Method " + method);
        if ("AUTO".equals(method)) generate(caller, rosterId);
        return roster(caller, rosterId);
    }

    private void copyRosterCells(long sourceId, long destinationId, LocalDate startDate, LocalDate endDate) {
        LocalDate sourceStart = db.queryForObject("select start_date from rosters where id = ?", LocalDate.class, sourceId);
        db.update("""
                update entries target set shift = source.shift, locked = false, approved = false, version = 0
                from entries source
                where source.roster_id = ? and target.roster_id = ?
                  and source.employee_id = target.employee_id
                  and target.day = ? + (source.day - ?)
                  and target.day between ? and ?
                """, sourceId, destinationId, startDate, sourceStart, startDate, endDate);
    }

    private void applyTemplate(Authentication caller, long templateId, long rosterId, long projectId,
                               LocalDate startDate, LocalDate endDate) {
        Integer accessible = db.queryForObject("""
                select count(*) from roster_templates where id = ? and (project_id is null or project_id = ?)
                """, Integer.class, templateId, projectId);
        if (accessible == null || accessible == 0) notFound("Roster template");
        db.update("""
                update entries e set shift = t.shift_code
                from roster_template_entries t
                where t.template_id = ? and t.employee_id = e.employee_id and e.roster_id = ?
                  and e.day = ? + t.day_offset and e.day between ? and ?
                """, templateId, rosterId, startDate, startDate, endDate);
    }

    @Transactional
    public RosterView createRevision(Authentication caller, long rosterId, ActionRequest request) {
        RosterView source = roster(caller, rosterId);
        if (!"PUBLISHED".equals(source.status())) conflict("Only a published roster can be revised");
        CreateRosterRequest create = new CreateRosterRequest(source.projectId(), source.name() + " revision",
                source.startDate(), source.endDate(), source.timezone(), "DUPLICATE", rosterId, null);
        RosterView revision = createRoster(caller, create);
        db.update("update rosters set creation_method = 'MANUAL', parent_roster_id = ?, revision = ? where id = ?",
                rosterId, source.revision() + 1, revision.id());
        audit(caller, source.projectId(), "ROSTER_REVISION_CREATED", "ROSTER", revision.id(), source.status(),
                "DRAFT", request.reason());
        return roster(caller, revision.id());
    }

    private int nextRevision(Long parentId) {
        if (parentId == null) return 1;
        Integer revision = db.queryForObject("select revision from rosters where id = ?", Integer.class, parentId);
        return revision == null ? 1 : revision + 1;
    }

    public List<TemplateView> templates(Authentication caller, Long projectId) {
        if (projectId != null) requireProject(caller, projectId);
        if (!hasRole(caller, "ADMIN") && projectId == null) forbidden("Select an assigned project");
        if (projectId == null) return db.query("""
                select id, project_id, name, created_by from roster_templates where project_id is null
                order by name
                """, (rs, row) -> new TemplateView(rs.getLong("id"), (Long) rs.getObject("project_id"),
                rs.getString("name"), rs.getString("created_by")));
        return db.query("""
                select id, project_id, name, created_by from roster_templates
                where project_id = ? or project_id is null order by name
                """, (rs, row) -> new TemplateView(rs.getLong("id"), (Long) rs.getObject("project_id"),
                rs.getString("name"), rs.getString("created_by")), projectId);
    }

    @Transactional
    public TemplateView saveTemplate(Authentication caller, long rosterId, CreateTemplateRequest request) {
        requireRole(caller, "ADMIN", "PLANNER");
        RosterView source = roster(caller, rosterId);
        Long templateId = db.queryForObject("""
                insert into roster_templates (project_id, name, created_by) values (?, ?, ?) returning id
                """, Long.class, source.projectId(), request.name().trim(), caller.getName());
        db.update("""
                insert into roster_template_entries (template_id, employee_id, day_offset, shift_code)
                select ?, employee_id, day - ?, shift from entries where roster_id = ? and shift is not null
                on conflict (template_id, employee_id, day_offset) do update set shift_code = excluded.shift_code
                """, templateId, source.startDate(), rosterId);
        audit(caller, source.projectId(), "ROSTER_TEMPLATE_SAVED", "ROSTER_TEMPLATE", templateId, null,
                request.name(), "Saved from roster " + rosterId);
        return new TemplateView(templateId, source.projectId(), request.name().trim(), caller.getName());
    }

    public ConfigurationView configuration(Authentication caller) {
        requireRole(caller, "ADMIN");
        return readConfiguration();
    }

    private ConfigurationView readConfiguration() {
        return db.queryForObject("""
                select default_timezone, max_consecutive_days, max_weekly_hours, min_rest_hours,
                       approval_required, auto_save_seconds, notifications_enabled, night_rotation_enabled
                from roster_config where id = 1
                """, (rs, row) -> new ConfigurationView(rs.getString("default_timezone"),
                rs.getInt("max_consecutive_days"), rs.getDouble("max_weekly_hours"), rs.getDouble("min_rest_hours"),
                rs.getBoolean("approval_required"), rs.getInt("auto_save_seconds"),
                rs.getBoolean("notifications_enabled"), rs.getBoolean("night_rotation_enabled")));
    }

    @Transactional
    public ConfigurationView saveConfiguration(Authentication caller, ConfigurationRequest request) {
        requireRole(caller, "ADMIN");
        try {
            ZoneId.of(request.defaultTimezone());
        } catch (RuntimeException e) {
            badRequest("Unknown default reporting timezone");
        }
        if (request.maxConsecutiveDays() < 1 || request.maxConsecutiveDays() > 31
                || request.maxWeeklyHours() <= 0 || request.maxWeeklyHours() > 168
                || request.minRestHours() < 0 || request.minRestHours() > 48
                || request.autoSaveSeconds() < 1 || request.autoSaveSeconds() > 120) {
            badRequest("One or more roster configuration values are outside the allowed range");
        }
        db.update("""
                update roster_config set default_timezone = ?, max_consecutive_days = ?, max_weekly_hours = ?,
                  min_rest_hours = ?, approval_required = ?, auto_save_seconds = ?, notifications_enabled = ?,
                  night_rotation_enabled = ?, updated_by = ?, updated_at = now() where id = 1
                """, request.defaultTimezone(), request.maxConsecutiveDays(), request.maxWeeklyHours(),
                request.minRestHours(), request.approvalRequired(), request.autoSaveSeconds(),
                request.notificationsEnabled(), request.nightRotationEnabled(), caller.getName());
        audit(caller, null, "ROSTER_CONFIGURATION_UPDATED", "ROSTER_CONFIG", "1", null,
                request.toString(), "Super Admin configuration updated");
        return configuration(caller);
    }

    public List<RequirementView> requirements(Authentication caller, long projectId) {
        requireRole(caller, "ADMIN", "PLANNER", "APPROVER");
        requireProject(caller, projectId);
        return db.query("""
                select shift_code, min_staff, require_team_leader, required_skill
                from roster_requirements where project_id = ? order by shift_code
                """, (rs, row) -> new RequirementView(rs.getString("shift_code"), rs.getInt("min_staff"),
                rs.getBoolean("require_team_leader"), rs.getString("required_skill")), projectId);
    }

    @Transactional
    public RequirementView saveRequirement(Authentication caller, long projectId, RequirementRequest request) {
        requireRole(caller, "ADMIN", "PLANNER");
        requireProject(caller, projectId);
        if (request.minStaff() < 0 || request.minStaff() > 500) badRequest("Minimum staffing must be between 0 and 500");
        db.update("""
                insert into roster_requirements (project_id, shift_code, min_staff, require_team_leader, required_skill)
                values (?, ?, ?, ?, ?)
                on conflict (project_id, shift_code) do update set min_staff = excluded.min_staff,
                  require_team_leader = excluded.require_team_leader, required_skill = excluded.required_skill
                """, projectId, request.shiftCode().trim().toUpperCase(Locale.ROOT), request.minStaff(),
                request.requireTeamLeader(), nullIfBlank(request.requiredSkill()));
        audit(caller, projectId, "ROSTER_REQUIREMENT_SAVED", "ROSTER_REQUIREMENT", request.shiftCode(),
                null, request.toString(), "Coverage requirement updated");
        return new RequirementView(request.shiftCode().trim().toUpperCase(Locale.ROOT), request.minStaff(),
                request.requireTeamLeader(), nullIfBlank(request.requiredSkill()));
    }

    private long requireProject(Authentication caller, long projectId) {
        Integer exists = db.queryForObject("select count(*) from projects where id = ? and active", Integer.class, projectId);
        if (exists == null || exists == 0) notFound("Project");
        if (hasRole(caller, "ADMIN")) return projectId;
        Integer allowed = db.queryForObject("""
                select count(*) from allocations a join app_users u on u.employee_id = a.employee_id
                where a.project_id = ? and lower(u.username) = lower(?) and u.active
                """, Integer.class, projectId, caller.getName());
        if (allowed == null || allowed == 0) forbidden("You do not have access to this project");
        return projectId;
    }

    private long requireRoster(Authentication caller, long rosterId) {
        List<Long> projectIds = db.query("select project_id from rosters where id = ?",
                (rs, row) -> rs.getLong("project_id"), rosterId);
        if (projectIds.isEmpty()) notFound("Roster");
        requireProject(caller, projectIds.get(0));
        return projectIds.get(0);
    }

    private String employeeForUser(String username) {
        List<String> ids = db.query("select employee_id from app_users where lower(username) = lower(?)",
                (rs, row) -> rs.getString("employee_id"), username);
        return ids.isEmpty() ? null : ids.get(0);
    }

    private static boolean hasRole(Authentication caller, String... roles) {
        if (caller == null) return false;
        Set<String> granted = new HashSet<>();
        for (GrantedAuthority authority : caller.getAuthorities()) granted.add(authority.getAuthority());
        for (String role : roles) if (granted.contains("ROLE_" + role)) return true;
        return false;
    }

    private static void requireRole(Authentication caller, String... roles) {
        if (!hasRole(caller, roles)) forbidden("Your role is not permitted to perform this action");
    }

    private void audit(Authentication caller, Long projectId, String action, String entityType, Object entityId,
                       Object oldValue, Object newValue, String reason) {
        db.update("""
                insert into audit (actor_username, project_id, action, entity_type, entity_id,
                                   previous_value, new_value, reason, detail)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, caller == null ? "system" : caller.getName(), projectId, action, entityType,
                entityId == null ? null : entityId.toString(), stringify(oldValue), stringify(newValue),
                reason, reason);
    }

    private static String stringify(Object value) {
        return value == null ? null : value.toString();
    }

    private static String valueOr(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static String nullIfBlank(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static ProjectView projectView(ResultSet rs) throws SQLException {
        return new ProjectView(rs.getLong("id"), rs.getString("name"), rs.getString("timezone"), rs.getBoolean("active"));
    }

    private static EmployeeView employeeView(ResultSet rs) throws SQLException {
        String skillsValue = rs.getString("skills");
        List<String> skills = skillsValue == null || skillsValue.isBlank() ? List.of() : List.of(skillsValue.split("\\n"));
        return new EmployeeView(rs.getString("id"), rs.getString("name"), rs.getString("email"),
                rs.getString("designation"), rs.getString("project_role"), rs.getBoolean("active"),
                skills, rs.getString("username"));
    }

    private static ShiftView shiftView(ResultSet rs) throws SQLException {
        return new ShiftView(rs.getString("code"), rs.getString("name"), localTime(rs, "start_time"),
                localTime(rs, "end_time"), rs.getString("color"), rs.getString("required_skill"),
                rs.getBoolean("active"), rs.getBoolean("is_custom"));
    }

    private static RosterView rosterView(ResultSet rs) throws SQLException {
        return new RosterView(rs.getLong("id"), rs.getLong("project_id"), rs.getString("project_name"),
                rs.getString("roster_name"), rs.getString("period"), rs.getObject("start_date", LocalDate.class),
                rs.getObject("end_date", LocalDate.class), rs.getString("timezone"), rs.getString("status"),
                rs.getString("creation_method"), rs.getLong("lock_version"), rs.getInt("revision"),
                (Long) rs.getObject("parent_roster_id"), rs.getString("created_by"), rs.getString("submitted_by"),
                rs.getString("approved_by"), rs.getString("rejected_reason"));
    }

    private static EntryView entryView(ResultSet rs) throws SQLException {
        return new EntryView(rs.getLong("id"), rs.getLong("roster_id"), rs.getString("employee_id"), rs.getString("employee_name"),
                rs.getString("designation"), rs.getString("project_role"), rs.getObject("day", LocalDate.class),
                rs.getString("shift"), rs.getString("shift_name"), rs.getString("color"),
                localTime(rs, "start_time"), localTime(rs, "end_time"), rs.getLong("version"),
                rs.getBoolean("locked"), rs.getBoolean("approved"));
    }

    private static LocalTime localTime(ResultSet rs, String column) throws SQLException {
        return rs.getTime(column) == null ? null : rs.getTime(column).toLocalTime();
    }

    private static void badRequest(String message) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static void forbidden(String message) {
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, message);
    }

    private static void notFound(String what) {
        throw new ResponseStatusException(HttpStatus.NOT_FOUND, what + " not found");
    }

    private static void conflict(String message) {
        throw new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
