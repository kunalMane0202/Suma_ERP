package com.suma.workforce;

import com.suma.audit.AuditService;
import com.suma.common.ApiException;
import com.suma.project.Project;
import com.suma.project.ProjectRepository;
import com.suma.security.AccessScopeService;
import com.suma.security.AuthUser;
import com.suma.security.CurrentUser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.Duration;
import java.time.LocalDateTime;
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
import java.util.UUID;

import static com.suma.workforce.WorkforceDtos.*;

@Service
public class WorkforcePlanningService {
    private static final int MAX_IMPORT_ROWS = 20_000;

    private final JdbcTemplate jdbc;
    private final ProjectRepository projects;
    private final AccessScopeService scope;
    private final AuditService audit;
    private final ObjectMapper objectMapper;

    public WorkforcePlanningService(JdbcTemplate jdbc, ProjectRepository projects, AccessScopeService scope,
                                    AuditService audit, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.projects = projects;
        this.scope = scope;
        this.audit = audit;
        this.objectMapper = objectMapper;
    }

    public List<ProjectOption> projects() {
        AuthUser caller = CurrentUser.get();
        Set<UUID> visible = scope.visibleProjectIds(caller);
        return projects.findByStatus("ACTIVE").stream()
                .filter(p -> visible == null || visible.contains(p.getId()))
                .map(p -> new ProjectOption(p.getId(), p.getCode(), p.getName(), p.getTimezone()))
                .toList();
    }

    public List<Roster> rosters(UUID projectId) {
        requireProject(projectId);
        return jdbc.query("""
                select * from workforce_rosters
                where project_id = ? order by start_date desc, revision desc, created_at desc
                """, (rs, row) -> roster(rs), projectId);
    }

    public Roster getRoster(UUID rosterId) {
        requireRoster(rosterId);
        return rosterForUpdate(rosterId);
    }

    @Transactional
    public void deleteRoster(UUID rosterId) {
        UUID projectId = requireRoster(rosterId);
        List<String> deletedNames = jdbc.queryForList("""
                delete from workforce_rosters where id = ? and project_id = ? and status in ('DRAFT', 'REJECTED')
                returning roster_name
                """, String.class, rosterId, projectId);
        if (deletedNames.isEmpty()) {
            throw ApiException.conflict("Only draft or rejected roster versions can be deleted");
        }
        audit.log("WORKFORCE_ROSTER_DELETED", "WORKFORCE_ROSTER", rosterId,
                "Deleted roster " + deletedNames.get(0) + " from project " + projectId);
    }

    public List<Entry> entries(UUID rosterId) {
        requireRoster(rosterId);
        return jdbc.query("""
                select e.id, e.roster_id, e.employee_code, u.full_name, u.job_title, pm.designation,
                       e.work_date, e.shift_code, s.name as shift_name, s.color,
                       s.start_time, s.end_time, e.version, e.locked, e.approved
                from workforce_roster_entries e
                left join users u on upper(u.employee_code) = e.employee_code
                left join project_members pm on pm.project_id = (select project_id from workforce_rosters where id = e.roster_id)
                  and pm.user_id = u.id
                left join workforce_shift_types s on s.code = e.shift_code
                where e.roster_id = ?
                order by u.full_name nulls last, e.employee_code, e.work_date
                """, (rs, row) -> entry(rs), rosterId);
    }

    public List<ValidationRow> validate(UUID rosterId) {
        requireRoster(rosterId);
        return validationRows(rosterId);
    }

    @Transactional
    public Roster createRoster(CreateRosterRequest request) {
        UUID projectId = request.projectId();
        requireProject(projectId);
        if (request.endDate().isBefore(request.startDate())
                || Duration.between(request.startDate().atStartOfDay(), request.endDate().plusDays(1).atStartOfDay()).toDays() > 366) {
            throw ApiException.badRequest("Roster dates must be valid and may cover at most 366 days");
        }
        String timezone = request.timezone() == null || request.timezone().isBlank()
                ? jdbc.queryForObject("select default_timezone from workforce_planner_config where id = 1", String.class)
                : request.timezone().trim();
        try {
            ZoneId.of(timezone);
        } catch (RuntimeException e) {
            throw ApiException.badRequest("Unknown roster reporting timezone");
        }
        String method = request.creationMethod() == null ? "MANUAL" : request.creationMethod().toUpperCase(Locale.ROOT);
        if (!Set.of("MANUAL", "BLANK", "DUPLICATE", "TEMPLATE", "AUTO").contains(method)) {
            throw ApiException.badRequest("Unsupported roster creation method");
        }
        UUID sourceId = request.sourceRosterId();
        if ("DUPLICATE".equals(method)) {
            if (sourceId == null) throw ApiException.badRequest("Select a previous roster to duplicate");
            Roster source = rosterForUpdate(sourceId);
            if (!source.projectId().equals(projectId)) throw ApiException.badRequest("Source roster must belong to this project");
        }
        if ("TEMPLATE".equals(method) && request.templateId() == null) {
            throw ApiException.badRequest("Select a roster template");
        }
        YearMonth period = YearMonth.from(request.startDate());
        UUID rosterId = jdbc.queryForObject("""
                insert into workforce_rosters (project_id, period, status, created_by, roster_name, start_date,
                                               end_date, timezone, creation_method, parent_roster_id, revision)
                values (?, ?, 'DRAFT', ?, ?, ?, ?, ?, ?, ?, ?)
                returning id
                """, UUID.class, projectId, period.toString(), CurrentUser.get().id(), request.name().trim(),
                request.startDate(), request.endDate(), timezone, method, sourceId, nextRevision(sourceId));
        Integer employeeCount = jdbc.queryForObject("""
                select count(*)
                from project_members pm join users u on u.id = pm.user_id
                where pm.project_id = ? and u.status = 'ACTIVE' and pm.allocation_percent > 0
                """, Integer.class, projectId);
        if (employeeCount == null || employeeCount == 0) throw ApiException.badRequest("No active employees are assigned to this project");
        long dateCount = Duration.between(request.startDate().atStartOfDay(), request.endDate().plusDays(1).atStartOfDay()).toDays();
        if (employeeCount > 2_000 || (long) employeeCount * dateCount > 250_000) {
            throw ApiException.badRequest("The roster range is too large; reduce the date range or project allocation size");
        }
        jdbc.update("""
                insert into workforce_roster_entries (roster_id, employee_code, work_date, shift_code)
                select ?, upper(u.employee_code), days.work_date::date, null
                from project_members pm join users u on u.id = pm.user_id
                cross join generate_series(?::date, ?::date, interval '1 day') as days(work_date)
                where pm.project_id = ? and u.status = 'ACTIVE' and pm.allocation_percent > 0
                """, rosterId, request.startDate(), request.endDate(), projectId);
        if (sourceId != null) copyRosterCells(sourceId, rosterId, request.startDate(), request.endDate());
        if ("TEMPLATE".equals(method)) applyTemplate(request.templateId(), rosterId, request.startDate(), request.endDate());
        audit.log("WORKFORCE_ROSTER_CREATED", "WORKFORCE_ROSTER", rosterId,
                "Project " + projectId + ", period " + period + ", method " + method);
        return rosterForUpdate(rosterId);
    }

    public List<RosterEmployee> projectEmployees(UUID projectId) {
        requireProject(projectId);
        return jdbc.query("""
                select upper(u.employee_code) as employee_code, u.full_name, u.job_title, pm.designation
                from project_members pm join users u on u.id = pm.user_id
                where pm.project_id = ? and u.status = 'ACTIVE' and pm.allocation_percent > 0
                order by u.full_name, u.employee_code
                """, (rs, row) -> new RosterEmployee(rs.getString("employee_code"),
                rs.getString("full_name"), rs.getString("job_title"), rs.getString("designation")), projectId);
    }

    private void copyRosterCells(UUID sourceId, UUID targetId, LocalDate startDate, LocalDate endDate) {
        Roster source = rosterForUpdate(sourceId);
        jdbc.update("""
                update workforce_roster_entries target set shift_code = source.shift_code
                from workforce_roster_entries source
                where source.roster_id = ? and target.roster_id = ?
                  and source.employee_code = target.employee_code
                  and target.work_date = ?::date + (source.work_date - ?::date)
                  and target.work_date between ? and ?
                """, sourceId, targetId, startDate, source.startDate(), startDate, endDate);
    }

    private void applyTemplate(UUID templateId, UUID rosterId, LocalDate startDate, LocalDate endDate) {
        Integer accessible = jdbc.queryForObject("""
                select count(*) from workforce_roster_templates t
                join workforce_rosters r on r.id = ? and (t.project_id is null or t.project_id = r.project_id)
                where t.id = ?
                """, Integer.class, rosterId, templateId);
        if (accessible == null || accessible == 0) throw ApiException.notFound("Roster template");
        jdbc.update("""
                update workforce_roster_entries e set shift_code = t.shift_code
                from workforce_roster_template_entries t
                where t.template_id = ? and t.employee_code = e.employee_code and e.roster_id = ?
                  and e.work_date = ?::date + t.day_offset and e.work_date between ? and ?
                """, templateId, rosterId, startDate, startDate, endDate);
    }

    private int nextRevision(UUID parentId) {
        if (parentId == null) return 1;
        Integer current = jdbc.queryForObject("select revision from workforce_rosters where id = ?", Integer.class, parentId);
        return current == null ? 1 : current + 1;
    }

    @Transactional
    public Entry updateCell(UUID rosterId, CellChange change) {
        requireRoster(rosterId);
        requireEditable(rosterId);
        String shift = normalizeShift(change.shift());
        CellBefore before = lockCell(change.entryId(), rosterId, change.expectedVersion());
        int updated = jdbc.update("""
                update workforce_roster_entries
                set shift_code = ?, version = version + 1, updated_at = now(), updated_by = ?, change_reason = ?
                where id = ? and roster_id = ? and version = ? and locked = false and approved = false
                """, shift, CurrentUser.get().id(), change.reason(), change.entryId(), rosterId, change.expectedVersion());
        if (updated != 1) throw ApiException.conflict("Roster cell changed or is locked; reload before editing");
        jdbc.update("update workforce_rosters set lock_version = lock_version + 1 where id = ?", rosterId);
        audit.log("WORKFORCE_ROSTER_CELL_UPDATED", "WORKFORCE_ROSTER_ENTRY", change.entryId(),
                "Roster " + rosterId + "; previous " + before.shiftCode() + "; new " + shift
                        + "; reason " + Objects.toString(change.reason(), ""));
        return entryById(change.entryId());
    }

    @Transactional
    public void submit(UUID rosterId) {
        requireRoster(rosterId);
        requireEditable(rosterId);
        requireValidRoster(rosterId, "submitting");
        jdbc.update("""
                update workforce_rosters set status = 'SUBMITTED', submitted_by = ?, lock_version = lock_version + 1
                where id = ?
                """, CurrentUser.get().id(), rosterId);
        audit.log("WORKFORCE_ROSTER_SUBMITTED", "WORKFORCE_ROSTER", rosterId, "Submitted for approval");
    }

    @Transactional
    public void approve(UUID rosterId, boolean approved, String reason) {
        requireRoster(rosterId);
        if (!CurrentUser.get().isAdmin()) throw ApiException.forbidden("Only a Super Admin may approve or reject rosters");
        String status = jdbc.queryForObject("select status from workforce_rosters where id = ?", String.class, rosterId);
        if (!"SUBMITTED".equals(status)) throw ApiException.conflict("Only submitted rosters can be reviewed");
        String nextStatus = approved ? "APPROVED" : "REJECTED";
        jdbc.update("""
                update workforce_rosters set status = ?, approved_by = ?, rejected_reason = ?,
                  lock_version = lock_version + 1 where id = ?
                """, nextStatus, CurrentUser.get().id(), approved ? null : reason, rosterId);
        audit.log(approved ? "WORKFORCE_ROSTER_APPROVED" : "WORKFORCE_ROSTER_REJECTED",
                "WORKFORCE_ROSTER", rosterId, reason);
    }

    @Transactional
    public List<Entry> updateCells(UUID rosterId, BulkUpdateRequest request) {
        requireRoster(rosterId);
        requireEditable(rosterId);
        if (request.cells().isEmpty() || request.cells().size() > 5_000) {
            throw ApiException.badRequest("Select between 1 and 5,000 roster cells");
        }
        Set<UUID> distinct = new HashSet<>();
        for (BulkCellChange cell : request.cells()) {
            if (!distinct.add(cell.entryId())) throw ApiException.badRequest("A roster cell may only be selected once");
            String shift = normalizeShift(cell.shift());
            CellBefore before = lockCell(cell.entryId(), rosterId, cell.expectedVersion());
            int updated = jdbc.update("""
                    update workforce_roster_entries
                    set shift_code = ?, version = version + 1, updated_at = now(), updated_by = ?, change_reason = ?
                    where id = ? and roster_id = ? and version = ? and locked = false and approved = false
                    """, shift, CurrentUser.get().id(), request.reason(), cell.entryId(), rosterId, cell.expectedVersion());
            if (updated != 1) throw ApiException.conflict("A selected roster cell changed or is locked; reload before editing");
            audit.log("WORKFORCE_ROSTER_CELL_UPDATED", "WORKFORCE_ROSTER_ENTRY", cell.entryId(),
                    "Roster " + rosterId + "; previous " + before.shiftCode() + "; new " + shift
                            + "; reason " + Objects.toString(request.reason(), ""));
        }
        jdbc.update("update workforce_rosters set lock_version = lock_version + 1 where id = ?", rosterId);
        audit.log("WORKFORCE_ROSTER_BULK_UPDATED", "WORKFORCE_ROSTER", rosterId,
                "Updated " + request.cells().size() + " cells");
        return entries(rosterId);
    }

    @Transactional
    public GenerationResult generate(UUID rosterId) {
        UUID projectId = requireRoster(rosterId);
        requireEditable(rosterId);
        List<GenerationRequirement> requirements = jdbc.query("""
                select r.shift_code, r.min_staff, r.require_team_leader, coalesce(r.required_skill, s.required_skill) required_skill
                from workforce_project_shift_requirements r
                join workforce_shift_types s on s.code = r.shift_code and s.active and s.start_time is not null
                where r.project_id = ? and r.min_staff > 0 order by r.shift_code
                """, (rs, row) -> new GenerationRequirement(rs.getString("shift_code"), rs.getInt("min_staff"),
                rs.getBoolean("require_team_leader"), rs.getString("required_skill")), projectId);
        if (requirements.isEmpty()) {
            return new GenerationResult(0, List.of("No minimum staffing requirements are configured for this project"), 0);
        }
        Roster roster = rosterForUpdate(rosterId);
        PlannerLimits limits = jdbc.queryForObject("""
                select max_consecutive_days, max_weekly_hours, min_rest_hours
                from workforce_planner_config where id = 1
                """, (rs, row) -> new PlannerLimits(rs.getInt(1), rs.getDouble(2), rs.getDouble(3)));
        List<PlannerCandidate> candidates = jdbc.query("""
                select u.id, upper(u.employee_code) employee_code, u.full_name, pm.designation
                from project_members pm join users u on u.id = pm.user_id
                where pm.project_id = ? and u.status = 'ACTIVE' and pm.allocation_percent > 0
                order by u.employee_code
                """, (rs, row) -> new PlannerCandidate(rs.getObject("id", UUID.class),
                rs.getString("employee_code"), rs.getString("full_name"), rs.getString("designation")), projectId);
        Map<String, Integer> assignedCount = new HashMap<>();
        List<String> shortages = new ArrayList<>();
        int assigned = 0;
        int warningAssignments = 0;
        for (LocalDate day = roster.startDate(); !day.isAfter(roster.endDate()); day = day.plusDays(1)) {
            LocalDate shiftDay = day;
            Map<String, List<GenerationCell>> dailyCells = new HashMap<>();
            jdbc.query("""
                    select id, employee_code, shift_code, not (locked or approved) as editable
                    from workforce_roster_entries where roster_id = ? and work_date = ?
                    """, (rs, row) -> new GenerationCell(rs.getObject("id", UUID.class),
                    rs.getString("employee_code"), rs.getString("shift_code"), rs.getBoolean("editable")),
                    rosterId, day).forEach(cell -> dailyCells
                    .computeIfAbsent(cell.employeeCode(), ignored -> new ArrayList<>()).add(cell));
            Map<String, UUID> openCells = new HashMap<>();
            dailyCells.forEach((employeeCode, cells) -> {
                GenerationCell cell = cells.get(0);
                if (cells.size() == 1 && cell.shiftCode() == null && cell.editable()) {
                    openCells.put(employeeCode, cell.id());
                }
            });
            for (GenerationRequirement requirement : requirements) {
                List<PlannerCandidate> alreadyAssigned = candidates.stream()
                        .filter(c -> dailyCells.getOrDefault(c.employeeCode(), List.of()).stream()
                                .anyMatch(cell -> requirement.shiftCode().equals(cell.shiftCode())))
                        .filter(c -> hasRequiredSkill(c.userId(), requirement.requiredSkill()))
                        .toList();
                int covered = alreadyAssigned.size();
                boolean needsLeader = requirement.requireTeamLeader()
                        && alreadyAssigned.stream().noneMatch(c -> isTeamLeader(c.designation()));
                while (covered < requirement.minStaff() || needsLeader) {
                    boolean leaderSlot = needsLeader;
                    List<PlannerCandidate> eligible = candidates.stream()
                            .filter(c -> openCells.containsKey(c.employeeCode()))
                            .filter(c -> !onApprovedLeave(c.userId(), shiftDay))
                            .filter(c -> isAvailable(c.userId(), shiftDay, requirement.shiftCode()))
                            .filter(c -> hasRequiredSkill(c.userId(), requirement.requiredSkill()))
                            .filter(c -> !leaderSlot || isTeamLeader(c.designation()))
                            .sorted(Comparator.comparing((PlannerCandidate c) -> !prefersShift(c.userId(), shiftDay, requirement.shiftCode()))
                                    .thenComparingInt(c -> assignedCount.getOrDefault(c.employeeCode(), 0)))
                            .toList();
                    needsLeader = false;
                    if (eligible.isEmpty()) {
                        String shiftLabel = day + " " + requirement.shiftCode() + ": ";
                        if (leaderSlot) {
                            shortages.add(shiftLabel + "no eligible team leader");
                            continue;
                        }
                        shortages.add(shiftLabel + covered + "/" + requirement.minStaff()
                                + " assigned; no eligible employee");
                        break;
                    }
                    var withoutWarnings = eligible.stream()
                            .filter(c -> !isWeeklyOff(c.userId(), shiftDay))
                            .filter(c -> respectsHoursAndRest(c, shiftDay, requirement.shiftCode(), limits, roster))
                            .findFirst();
                    PlannerCandidate selected = withoutWarnings.orElse(eligible.get(0));
                    int updated = jdbc.update("""
                            update workforce_roster_entries set shift_code = ?, version = version + 1,
                              updated_at = now(), updated_by = ?, change_reason = 'Automatic generation'
                            where id = ? and shift_code is null and not (locked or approved)
                            """, requirement.shiftCode(), CurrentUser.get().id(), openCells.get(selected.employeeCode()));
                    if (updated != 1) throw ApiException.conflict("A roster cell changed during generation. Reload the roster and retry.");
                    openCells.remove(selected.employeeCode());
                    assignedCount.merge(selected.employeeCode(), 1, Integer::sum);
                    covered++;
                    assigned++;
                    if (withoutWarnings.isEmpty()) warningAssignments++;
                }
            }
        }
        jdbc.update("update workforce_rosters set lock_version = lock_version + 1 where id = ?", rosterId);
        audit.log("WORKFORCE_ROSTER_GENERATED", "WORKFORCE_ROSTER", rosterId,
                "Assigned " + assigned + " cells; warning assignments " + warningAssignments + "; shortages " + shortages.size());
        return new GenerationResult(assigned, shortages, warningAssignments);
    }

    private boolean onApprovedLeave(UUID userId, LocalDate day) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from workforce_employee_leaves where user_id = ? and status = 'APPROVED'
                  and ? between start_date and end_date)
                """, Boolean.class, userId, day));
    }

    private boolean isWeeklyOff(UUID userId, LocalDate day) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from user_weekly_offs where user_id = ? and day_of_week = ?)
                """, Boolean.class, userId, day.getDayOfWeek().getValue()));
    }

    private boolean isAvailable(UUID userId, LocalDate day, String shift) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select coalesce((select available
                  from workforce_employee_availability where user_id = ? and day_of_week = ?), true)
                """, Boolean.class, userId, day.getDayOfWeek().getValue()));
    }

    private boolean prefersShift(UUID userId, LocalDate day, String shift) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select coalesce((select preferred_shift = ? from workforce_employee_availability
                  where user_id = ? and day_of_week = ?), false)
                """, Boolean.class, shift, userId, day.getDayOfWeek().getValue()));
    }

    private boolean hasRequiredSkill(UUID userId, String skill) {
        if (skill == null || skill.isBlank()) return true;
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from workforce_employee_skills where user_id = ? and lower(skill) = lower(?))
                """, Boolean.class, userId, skill));
    }

    private boolean respectsHoursAndRest(PlannerCandidate candidate, LocalDate day, String shift,
                                        PlannerLimits limits, Roster roster) {
        Integer consecutive = jdbc.queryForObject("""
                select count(*) from generate_series(1, ?) d
                where exists (
                  select 1 from workforce_roster_entries e
                  join workforce_shift_types s on s.code = e.shift_code and s.start_time is not null
                  where e.roster_id = ? and e.employee_code = ? and e.work_date = ?::date - d
                )
                """, Integer.class, limits.maxConsecutiveDays(), roster.id(), candidate.employeeCode(), day);
        if (consecutive != null && consecutive >= limits.maxConsecutiveDays()) return false;
        Double weeklyHours = jdbc.queryForObject("""
                select coalesce(sum(extract(epoch from (s.end_time - s.start_time +
                  case when s.end_time <= s.start_time then interval '1 day' else interval '0 day' end)) / 3600), 0)
                from workforce_roster_entries e join workforce_shift_types s on s.code = e.shift_code
                where e.roster_id = ? and e.employee_code = ? and e.work_date >= ? - interval '6 days'
                  and e.work_date < ? and s.start_time is not null
                """, Double.class, roster.id(), candidate.employeeCode(), day, day);
        Integer duration = jdbc.queryForObject("""
                select extract(epoch from (end_time - start_time +
                  case when end_time <= start_time then interval '1 day' else interval '0 day' end))::integer / 3600
                from workforce_shift_types where code = ?
                """, Integer.class, shift);
        if (weeklyHours != null && duration != null && weeklyHours + duration > limits.maxWeeklyHours()) return false;
        return !hasRestConflict(candidate.employeeCode(), roster.id(), day, shift, limits.minRestHours());
    }

    private boolean hasRestConflict(String employeeCode, UUID rosterId, LocalDate day, String shift, double minRestHours) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                with candidate as (
                  select ?::date + s.start_time as starts_at,
                    ?::date + s.end_time + case when s.end_time <= s.start_time
                      then interval '1 day' else interval '0 day' end as ends_at
                  from workforce_shift_types s where s.code = ?
                )
                select exists (
                  select 1
                  from workforce_roster_entries e
                  join workforce_rosters r on r.id = e.roster_id
                  join workforce_shift_types s on s.code = e.shift_code and s.active and s.start_time is not null
                  cross join candidate c
                  where upper(e.employee_code) = upper(?)
                    and (e.roster_id = ? or (r.status = 'PUBLISHED' and
                      (r.project_id <> (select project_id from workforce_rosters where id = ?)
                       or e.work_date < (select start_date from workforce_rosters where id = ?)
                       or e.work_date > (select end_date from workforce_rosters where id = ?))))
                    and e.work_date between ?::date - interval '2 days' and ?::date + interval '2 days'
                    and (
                      ((e.work_date + s.start_time < c.ends_at)
                       and (e.work_date + s.end_time + case when s.end_time <= s.start_time
                        then interval '1 day' else interval '0 day' end > c.starts_at))
                      or (e.work_date + s.end_time + case when s.end_time <= s.start_time
                        then interval '1 day' else interval '0 day' end <= c.starts_at
                       and c.starts_at - (e.work_date + s.end_time + case when s.end_time <= s.start_time
                        then interval '1 day' else interval '0 day' end) < ? * interval '1 hour')
                      or
                      (e.work_date + s.start_time >= c.ends_at
                       and (e.work_date + s.start_time) - c.ends_at < ? * interval '1 hour')
                    )
                )
                """, Boolean.class, day, day, shift, employeeCode,
                rosterId, rosterId, rosterId, rosterId, day, day, minRestHours, minRestHours));
    }

    private static boolean isTeamLeader(String designation) {
        return designation != null && (designation.toLowerCase(Locale.ROOT).contains("lead")
                || designation.toLowerCase(Locale.ROOT).contains("supervisor")
                || designation.toLowerCase(Locale.ROOT).contains("manager"));
    }

    private void requireEditable(UUID rosterId) {
        String status = jdbc.queryForObject("select status from workforce_rosters where id = ?", String.class, rosterId);
        if (!Set.of("DRAFT", "REJECTED").contains(status)) {
            throw ApiException.conflict("Only draft or rejected rosters can be edited; create a revision for a published roster");
        }
    }

    private String normalizeShift(String shift) {
        if (shift == null || shift.isBlank()) return null;
        String normalized = shift.trim().toUpperCase(Locale.ROOT);
        Integer count = jdbc.queryForObject("""
                select count(*) from workforce_shift_types where code = ? and active
                """, Integer.class, normalized);
        if (count == null || count == 0) throw ApiException.badRequest("Unknown or inactive shift code");
        return normalized;
    }

    private Entry entryById(UUID entryId) {
        return jdbc.queryForObject("""
                select e.id, e.roster_id, e.employee_code, u.full_name, u.job_title, pm.designation,
                       e.work_date, e.shift_code, s.name as shift_name, s.color,
                       s.start_time, s.end_time, e.version, e.locked, e.approved
                from workforce_roster_entries e
                left join users u on upper(u.employee_code) = e.employee_code
                left join project_members pm on pm.project_id = (select project_id from workforce_rosters where id = e.roster_id)
                  and pm.user_id = u.id
                left join workforce_shift_types s on s.code = e.shift_code
                where e.id = ?
                """, (rs, row) -> entry(rs), entryId);
    }

    private CellBefore lockCell(UUID entryId, UUID rosterId, long expectedVersion) {
        List<CellBefore> rows = jdbc.query("""
                select shift_code, locked, approved from workforce_roster_entries
                where id = ? and roster_id = ? and version = ? for update
                """, (rs, row) -> new CellBefore(rs.getString("shift_code"),
                rs.getBoolean("locked"), rs.getBoolean("approved")), entryId, rosterId, expectedVersion);
        if (rows.isEmpty() || rows.get(0).locked() || rows.get(0).approved()) {
            throw ApiException.conflict("Roster cell changed or is locked; reload before editing");
        }
        return rows.get(0);
    }

    @Transactional
    public ImportResult importRoster(UUID projectId, String periodValue, MultipartFile file) {
        requireProject(projectId);
        YearMonth period;
        try {
            period = YearMonth.parse(periodValue);
        } catch (RuntimeException e) {
            throw ApiException.badRequest("Period must be in YYYY-MM format");
        }
        if (!period.toString().equals(periodValue)) throw ApiException.badRequest("Period must be in YYYY-MM format");
        List<List<String>> rows = parseFile(file);
        if (rows.size() < 2) throw ApiException.badRequest("The roster file must include a header and at least one entry");
        List<String> header = rows.get(0);
        if (header.isEmpty()) throw ApiException.badRequest("Expected employee_id,date,shift headers");
        String first = header.get(0).replace("\uFEFF", "").trim();
        if (header.size() < 3 || !"employee_id".equalsIgnoreCase(first)
                || !"date".equalsIgnoreCase(header.get(1).trim()) || !"shift".equalsIgnoreCase(header.get(2).trim())) {
            throw ApiException.badRequest("Expected employee_id,date,shift headers");
        }

        List<ImportRow> entries = new ArrayList<>();
        for (int i = 1; i < rows.size(); i++) {
            List<String> row = rows.get(i);
            if (row.stream().allMatch(String::isBlank)) continue;
            if (row.size() < 3) throw ApiException.badRequest("Row " + (i + 1) + " is missing columns");
            String employeeCode = row.get(0).trim().toUpperCase(Locale.ROOT);
            String dateValue = row.get(1).trim();
            String shift = row.get(2).trim().toUpperCase();
            if (employeeCode.isEmpty() || employeeCode.length() > 40) {
                throw ApiException.badRequest("Row " + (i + 1) + " has an invalid employee ID");
            }
            if (shift.isEmpty() || shift.length() > 20) {
                throw ApiException.badRequest("Row " + (i + 1) + " has an invalid shift code");
            }
            LocalDate day;
            try {
                day = LocalDate.parse(dateValue);
            } catch (RuntimeException e) {
                throw ApiException.badRequest("Row " + (i + 1) + " date must use YYYY-MM-DD format");
            }
            if (!YearMonth.from(day).equals(period)) {
                throw ApiException.badRequest("Row " + (i + 1) + " date is outside the roster period");
            }
            entries.add(new ImportRow(employeeCode, day, shift));
            if (entries.size() > MAX_IMPORT_ROWS) throw ApiException.badRequest("Roster files may contain at most " + MAX_IMPORT_ROWS + " entries");
        }
        if (entries.isEmpty()) throw ApiException.badRequest("The roster file contains no entries");

        UUID rosterId = jdbc.queryForObject("""
                insert into workforce_rosters (project_id, period, created_by, roster_name, start_date, end_date, timezone, creation_method)
                select ?, ?, ?, ?, ?::date, ?::date, p.timezone, 'IMPORT'
                from projects p where p.id = ?
                returning id
                """, UUID.class, projectId, period.toString(), CurrentUser.get().id(), "Imported roster " + period,
                period.atDay(1), period.atEndOfMonth(), projectId);
        jdbc.batchUpdate("""
                insert into workforce_roster_entries (roster_id, employee_code, work_date, shift_code)
                values (?, ?, ?, ?)
                """, entries, entries.size(), (ps, entry) -> {
            ps.setObject(1, rosterId);
            ps.setString(2, entry.employeeCode());
            ps.setObject(3, entry.day());
            ps.setString(4, entry.shift());
        });
        audit.log("WORKFORCE_ROSTER_IMPORTED", "WORKFORCE_ROSTER", rosterId,
                "Project " + projectId + ", period " + period + ", entries " + entries.size());
        return new ImportResult(rosterId, validationRows(rosterId));
    }

    @Transactional
    public void publish(UUID rosterId) {
        UUID projectId = requireRoster(rosterId);
        jdbc.queryForObject("select id from projects where id = ? for update", UUID.class, projectId);
        Roster roster = jdbc.queryForObject("""
                select *
                from workforce_rosters where id = ?
                """, (rs, row) -> roster(rs), rosterId);
        if ("PUBLISHED".equals(roster.status())) return;
        if ("ARCHIVED".equals(roster.status())) {
            throw ApiException.conflict("Create a new revision from an archived roster before publishing");
        }
        Boolean approvalRequired = jdbc.queryForObject(
                "select approval_required from workforce_planner_config where id = 1", Boolean.class);
        if (Boolean.TRUE.equals(approvalRequired) && !"APPROVED".equals(roster.status())) {
            throw ApiException.conflict("This roster must be approved before publication");
        }
        requireValidRoster(rosterId, "publishing");
        jdbc.update("update workforce_rosters set status = 'PUBLISHED', published_at = now() where id = ?", rosterId);
        saveSnapshot(rosterId, "Published roster version");
        jdbc.update("""
                update workforce_rosters set status = 'ARCHIVED', archived_at = now()
                where project_id = ? and period = ? and status = 'PUBLISHED' and id <> ?
                """, projectId, roster.period(), rosterId);
        jdbc.update("""
                insert into workforce_notifications (user_id, roster_id, message)
                select distinct u.id, ?, 'A roster has been published for your project'
                from workforce_roster_entries e join users u on upper(u.employee_code) = e.employee_code
                where e.roster_id = ?
                """, rosterId, rosterId);
        audit.log("WORKFORCE_ROSTER_PUBLISHED", "WORKFORCE_ROSTER", rosterId,
                "Project " + projectId + ", period " + roster.period());
    }

    private void saveSnapshot(UUID rosterId, String reason) {
        try {
            String snapshot = objectMapper.writeValueAsString(Map.of(
                    "roster", rosterForUpdate(rosterId),
                    "entries", entries(rosterId)));
            Integer version = jdbc.queryForObject("""
                    select coalesce(max(version_no), 0) + 1 from workforce_roster_versions where roster_id = ?
                    """, Integer.class, rosterId);
            jdbc.update("""
                    insert into workforce_roster_versions (roster_id, version_no, status, snapshot, reason, created_by)
                    values (?, ?, 'PUBLISHED', ?::jsonb, ?, ?)
                    """, rosterId, version, snapshot, reason, CurrentUser.get().id());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unable to serialize roster snapshot", e);
        }
    }

    public List<Map<String, Object>> history(UUID rosterId) {
        requireRoster(rosterId);
        return jdbc.query("""
                select version_no, status, snapshot, reason, created_by, created_at
                from workforce_roster_versions where roster_id = ? order by version_no desc
                """, (rs, row) -> {
            Map<String, Object> version = new HashMap<>();
            version.put("version", rs.getInt("version_no"));
            version.put("status", rs.getString("status"));
            version.put("snapshot", rs.getString("snapshot"));
            version.put("reason", rs.getString("reason"));
            version.put("createdBy", rs.getObject("created_by", UUID.class));
            version.put("createdAt", rs.getTimestamp("created_at").toInstant());
            return version;
        }, rosterId);
    }

    public Configuration configuration() {
        return jdbc.queryForObject("""
                select default_timezone, max_consecutive_days, max_weekly_hours, min_rest_hours,
                       approval_required, autosave_seconds, notifications_enabled, night_rotation_enabled
                from workforce_planner_config where id = 1
                """, (rs, row) -> new Configuration(rs.getString("default_timezone"),
                rs.getInt("max_consecutive_days"), rs.getDouble("max_weekly_hours"),
                rs.getDouble("min_rest_hours"), rs.getBoolean("approval_required"),
                rs.getInt("autosave_seconds"), rs.getBoolean("notifications_enabled"),
                rs.getBoolean("night_rotation_enabled")));
    }

    @Transactional
    public Configuration saveConfiguration(ConfigurationRequest request) {
        if (!CurrentUser.get().isAdmin()) throw ApiException.forbidden("Only a Super Admin may configure roster rules");
        try {
            ZoneId.of(request.defaultTimezone());
        } catch (RuntimeException e) {
            throw ApiException.badRequest("Unknown reporting timezone");
        }
        if (request.maxConsecutiveDays() < 1 || request.maxConsecutiveDays() > 31
                || request.maxWeeklyHours() <= 0 || request.minRestHours() < 0 || request.minRestHours() > 48
                || request.autosaveSeconds() < 1 || request.autosaveSeconds() > 120) {
            throw ApiException.badRequest("Roster configuration values are outside the allowed range");
        }
        jdbc.update("""
                update workforce_planner_config set default_timezone = ?, max_consecutive_days = ?,
                  max_weekly_hours = ?, min_rest_hours = ?, approval_required = ?, autosave_seconds = ?,
                  notifications_enabled = ?, night_rotation_enabled = ?, updated_by = ?, updated_at = now()
                where id = 1
                """, request.defaultTimezone(), request.maxConsecutiveDays(), request.maxWeeklyHours(),
                request.minRestHours(), request.approvalRequired(), request.autosaveSeconds(),
                request.notificationsEnabled(), request.nightRotationEnabled(), CurrentUser.get().id());
        audit.log("WORKFORCE_CONFIGURATION_UPDATED", "WORKFORCE_CONFIGURATION", "1",
                "Roster builder configuration updated");
        return configuration();
    }

    public List<Requirement> requirements(UUID projectId) {
        requireProject(projectId);
        return jdbc.query("""
                select shift_code, min_staff, require_team_leader, required_skill
                from workforce_project_shift_requirements where project_id = ? order by shift_code
                """, (rs, row) -> new Requirement(rs.getString("shift_code"), rs.getInt("min_staff"),
                rs.getBoolean("require_team_leader"), rs.getString("required_skill")), projectId);
    }

    @Transactional
    public Requirement saveRequirement(UUID projectId, RequirementRequest request) {
        requireProject(projectId);
        if (request.minStaff() < 0 || request.minStaff() > 500) throw ApiException.badRequest("Minimum staffing must be between 0 and 500");
        String shiftCode = normalizeShift(request.shiftCode());
        Boolean workingShift = jdbc.queryForObject("select start_time is not null from workforce_shift_types where code = ?",
                Boolean.class, shiftCode);
        if (request.minStaff() > 0 && !Boolean.TRUE.equals(workingShift)) {
            throw ApiException.badRequest("Staffing requirements must use a working shift");
        }
        jdbc.update("""
                insert into workforce_project_shift_requirements (project_id, shift_code, min_staff, require_team_leader, required_skill)
                values (?, ?, ?, ?, ?)
                on conflict (project_id, shift_code) do update set min_staff = excluded.min_staff,
                  require_team_leader = excluded.require_team_leader, required_skill = excluded.required_skill
                """, projectId, shiftCode, request.minStaff(),
                request.requireTeamLeader(), request.requiredSkill());
        audit.log("WORKFORCE_REQUIREMENT_SAVED", "WORKFORCE_PROJECT_REQUIREMENT", projectId,
                "Saved staffing requirement for " + shiftCode);
        return new Requirement(shiftCode, request.minStaff(),
                request.requireTeamLeader(), request.requiredSkill());
    }

    public List<ShiftType> shiftTypes() {
        return jdbc.query("""
                select code, name, start_time, end_time, color, required_skill, active, is_custom
                from workforce_shift_types order by code
                """, (rs, row) -> new ShiftType(rs.getString("code"), rs.getString("name"),
                localTime(rs, "start_time"), localTime(rs, "end_time"), rs.getString("color"),
                rs.getString("required_skill"), rs.getBoolean("active"), rs.getBoolean("is_custom")));
    }

    @Transactional
    public ShiftType saveShiftType(ShiftTypeRequest request) {
        if ((request.startTime() == null) != (request.endTime() == null)) {
            throw ApiException.badRequest("Provide both shift times, or leave both blank for a non-working shift");
        }
        if (request.startTime() != null && request.startTime().equals(request.endTime())) {
            throw ApiException.badRequest("Shift start and end times must be different");
        }
        String code = request.code().trim().toUpperCase(Locale.ROOT);
        jdbc.update("""
                insert into workforce_shift_types (code, name, start_time, end_time, color, required_skill, active, is_custom)
                values (?, ?, ?, ?, ?, ?, ?, ?)
                on conflict (code) do update set name = excluded.name, start_time = excluded.start_time,
                  end_time = excluded.end_time, color = excluded.color, required_skill = excluded.required_skill,
                  active = excluded.active, is_custom = excluded.is_custom
                """, code, request.name() == null || request.name().isBlank() ? code : request.name().trim(),
                request.startTime(), request.endTime(), request.color() == null ? "#64748b" : request.color(),
                request.requiredSkill(), request.active(), request.custom());
        audit.log("WORKFORCE_SHIFT_TYPE_SAVED", "WORKFORCE_SHIFT_TYPE", code, "Shift definition updated");
        return jdbc.queryForObject("""
                select code, name, start_time, end_time, color, required_skill, active, is_custom
                from workforce_shift_types where code = ?
                """, (rs, row) -> new ShiftType(rs.getString("code"), rs.getString("name"),
                localTime(rs, "start_time"), localTime(rs, "end_time"), rs.getString("color"),
                rs.getString("required_skill"), rs.getBoolean("active"), rs.getBoolean("is_custom")), code);
    }

    @Transactional
    public ShiftType renameShiftType(String originalCode, ShiftTypeRequest request) {
        jdbc.execute("lock table workforce_roster_entries in share row exclusive mode");
        String code = request.code().trim().toUpperCase(Locale.ROOT);
        jdbc.query("select code from workforce_shift_types where code = ? for update", (rs, row) -> rs.getString(1), originalCode)
                .stream().findFirst().orElseThrow(() -> ApiException.notFound("Shift type"));
        if (originalCode.equals(code)) {
            return saveShiftType(request);
        }
        int reserved = jdbc.update("""
                insert into workforce_shift_types (code, name) values (?, ?)
                on conflict (code) do nothing
                """, code, code);
        if (reserved == 0) {
            throw ApiException.conflict("Shift code " + code + " already exists");
        }
        jdbc.update("""
                update workforce_roster_entries set shift_code = ?, version = version + 1, updated_at = now()
                where shift_code = ?
                """, code, originalCode);
        jdbc.update("update workforce_project_shift_requirements set shift_code = ? where shift_code = ?", code, originalCode);
        jdbc.update("update workforce_employee_availability set preferred_shift = ? where preferred_shift = ?", code, originalCode);
        jdbc.update("update workforce_roster_template_entries set shift_code = ? where shift_code = ?", code, originalCode);
        jdbc.update("update workforce_roster_requests set requested_shift = ? where requested_shift = ?", code, originalCode);
        jdbc.update("delete from workforce_shift_types where code = ?", originalCode);
        audit.log("WORKFORCE_SHIFT_TYPE_RENAMED", "WORKFORCE_SHIFT_TYPE", code, "Previous code: " + originalCode);
        return saveShiftType(request);
    }

    @Transactional
    public void deleteShiftType(String code) {
        jdbc.execute("lock table workforce_roster_entries in share row exclusive mode");
        if (Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from workforce_roster_entries where shift_code = ?)", Boolean.class, code))) {
            throw ApiException.conflict("This shift code is assigned to roster entries and cannot be deleted");
        }
        try {
            if (jdbc.update("delete from workforce_shift_types where code = ?", code) == 0) {
                throw ApiException.notFound("Shift type");
            }
        } catch (org.springframework.dao.DataIntegrityViolationException ignored) {
            throw ApiException.conflict("This shift code is used by roster settings or requests and cannot be deleted");
        }
        audit.log("WORKFORCE_SHIFT_TYPE_DELETED", "WORKFORCE_SHIFT_TYPE", code, "Shift definition deleted");
    }


    public List<AttendanceRow> attendance(UUID rosterId) {
        UUID projectId = requireRoster(rosterId);
        return jdbc.query("""
                select e.employee_code, u.full_name, e.work_date, e.shift_code,
                       min(a.login_at at time zone p.timezone) as actual_check_in,
                       max(a.logout_at at time zone p.timezone) as actual_check_out,
                       case
                         when s.start_time is null and count(a.id) = 0 then 'OFF'
                         when s.start_time is null then 'UNSCHEDULED'
                         when min(a.login_at) is null then 'MISSING'
                         when min(a.login_at at time zone p.timezone) > e.work_date + s.start_time then 'LATE'
                         when max(a.logout_at at time zone p.timezone) <
                           e.work_date + s.end_time + case when s.end_time <= s.start_time then interval '1 day' else interval '0 day' end
                           then 'EARLY_EXIT'
                         else 'MATCHED'
                       end as result
                from workforce_roster_entries e
                join workforce_rosters r on r.id = e.roster_id
                join projects p on p.id = r.project_id
                left join users u on upper(u.employee_code) = e.employee_code
                left join workforce_shift_types s on s.code = e.shift_code and s.active
                left join attendance_sessions a on a.user_id = u.id and a.work_date = e.work_date
                  and (a.project_id = r.project_id or a.project_id is null)
                where e.roster_id = ?
                group by e.id, e.employee_code, u.full_name, e.work_date, e.shift_code,
                         s.start_time, s.end_time, p.timezone
                order by e.work_date, e.employee_code
                """, (rs, row) -> new AttendanceRow(rs.getString("employee_code"), rs.getString("full_name"),
                rs.getObject("work_date", LocalDate.class), rs.getString("shift_code"),
                localDateTime(rs, "actual_check_in"), localDateTime(rs, "actual_check_out"), rs.getString("result")), rosterId);
    }

    public List<EmployeeSelfEntry> myRoster() {
        UUID userId = CurrentUser.get().id();
        return jdbc.query("""
                select r.id as roster_id, p.name as project_name, r.roster_name,
                       e.id, e.employee_code, u.full_name, u.job_title, pm.designation,
                       e.work_date, e.shift_code, s.name as shift_name, s.color,
                       s.start_time, s.end_time, e.version, e.locked, e.approved
                from workforce_roster_entries e
                join workforce_rosters r on r.id = e.roster_id and r.status = 'PUBLISHED'
                join projects p on p.id = r.project_id
                join users u on upper(u.employee_code) = e.employee_code and u.id = ?
                left join project_members pm on pm.project_id = r.project_id and pm.user_id = u.id
                left join workforce_shift_types s on s.code = e.shift_code
                order by e.work_date, p.name
                """, (rs, row) -> new EmployeeSelfEntry(rs.getObject("roster_id", UUID.class),
                rs.getString("project_name"), rs.getString("roster_name"), entry(rs)), userId);
    }

    @Transactional
    public RosterRequestView requestRosterChange(RosterRequestRequest request) {
        UUID projectId = requireRoster(request.rosterId());
        String requestType = request.requestType().toUpperCase(Locale.ROOT);
        Roster roster = rosterForUpdate(request.rosterId());
        if (!"PUBLISHED".equals(roster.status())) {
            throw ApiException.conflict("Requests can only be made against a published roster");
        }
        if (request.requestedDate() != null
                && (request.requestedDate().isBefore(roster.startDate()) || request.requestedDate().isAfter(roster.endDate()))) {
            throw ApiException.badRequest("Requested date is outside the published roster");
        }
        String requestedShift = request.requestedShift() == null ? null : normalizeShift(request.requestedShift());
        if ("AVAILABILITY".equals(requestType)) {
            if (request.requestedDate() == null) throw ApiException.badRequest("Availability requests need a date");
        } else {
            if (request.entryId() == null) throw ApiException.badRequest("Select the roster cell for this request");
            Integer owned = jdbc.queryForObject("""
                    select count(*) from workforce_roster_entries e join users u
                      on upper(u.employee_code) = e.employee_code
                    where e.id = ? and e.roster_id = ? and u.id = ?
                    """, Integer.class, request.entryId(), request.rosterId(), CurrentUser.get().id());
            if (owned == null || owned == 0) throw ApiException.forbidden("You can only request changes to your own roster cells");
        }
        if ("CORRECTION".equals(requestType) && requestedShift == null) {
            throw ApiException.badRequest("Choose a shift code for the correction request");
        }
        if ("SWAP".equals(requestType)) {
            if (request.targetUserId() == null || request.requestedDate() == null) {
                throw ApiException.badRequest("Shift swap requests need a target employee and date");
            }
            Integer sourceOnDate = jdbc.queryForObject("""
                    select count(*) from workforce_roster_entries
                    where id = ? and roster_id = ? and work_date = ?
                    """, Integer.class, request.entryId(), request.rosterId(), request.requestedDate());
            if (sourceOnDate == null || sourceOnDate == 0) throw ApiException.badRequest("Select your shift on the requested date");
            Integer target = jdbc.queryForObject("""
                    select count(*) from workforce_roster_entries e join users u
                      on upper(u.employee_code) = e.employee_code
                    join project_members pm on pm.project_id = ? and pm.user_id = u.id
                    where e.roster_id = ? and e.work_date = ? and u.id = ?
                    """, Integer.class, projectId, request.rosterId(), request.requestedDate(), request.targetUserId());
            if (target == null || target == 0) throw ApiException.badRequest("The target employee has no shift on that date");
        }
        UUID requestId = jdbc.queryForObject("""
                insert into workforce_roster_requests (roster_id, user_id, request_type, target_user_id,
                    entry_id, requested_shift, requested_date, reason)
                values (?, ?, ?, ?, ?, ?, ?, ?) returning id
                """, UUID.class, request.rosterId(), CurrentUser.get().id(), requestType, request.targetUserId(),
                request.entryId(), requestedShift, request.requestedDate(), request.reason().trim());
        audit.log("WORKFORCE_ROSTER_REQUESTED", "WORKFORCE_ROSTER_REQUEST", requestId,
                requestType + " request for roster " + request.rosterId());
        return requestById(requestId);
    }

    public List<RosterRequestView> myRosterRequests() {
        return jdbc.query("""
                select id, roster_id, request_type, status, reason, requested_date, requested_shift,
                       target_user_id, created_at
                from workforce_roster_requests where user_id = ? order by created_at desc
                """, (rs, row) -> requestView(rs), CurrentUser.get().id());
    }

    public List<RosterRequestView> pendingRosterRequests() {
        if (!CurrentUser.get().isAdmin()) throw ApiException.forbidden("Only a Super Admin may review roster requests");
        return jdbc.query("""
                select id, roster_id, request_type, status, reason, requested_date, requested_shift,
                       target_user_id, created_at
                from workforce_roster_requests where status = 'PENDING' order by created_at
                """, (rs, row) -> requestView(rs));
    }

    @Transactional
    public void decideRosterRequest(UUID requestId, boolean approved, String reason) {
        if (!CurrentUser.get().isAdmin()) throw ApiException.forbidden("Only a Super Admin may review roster requests");
        RosterRequestData request = jdbc.queryForObject("""
                select id, roster_id, user_id, request_type, target_user_id, entry_id, requested_shift, requested_date, status
                from workforce_roster_requests where id = ? for update
                """, (rs, row) -> new RosterRequestData(rs.getObject("id", UUID.class),
                rs.getObject("roster_id", UUID.class), rs.getObject("user_id", UUID.class),
                rs.getString("request_type"), rs.getObject("target_user_id", UUID.class),
                rs.getObject("entry_id", UUID.class), rs.getString("requested_shift"),
                rs.getObject("requested_date", LocalDate.class), rs.getString("status")), requestId);
        if (!"PENDING".equals(request.status())) throw ApiException.conflict("This roster request has already been reviewed");
        requireRoster(request.rosterId());
        if (approved) {
            if (!"PUBLISHED".equals(rosterForUpdate(request.rosterId()).status())) {
                throw ApiException.conflict("This request is for a roster that is no longer published");
            }
            applyRosterRequest(request, reason);
            if (!"AVAILABILITY".equals(request.requestType())) {
                saveSnapshot(request.rosterId(), "Approved employee request: " + request.requestType());
            }
        }
        jdbc.update("""
                update workforce_roster_requests set status = ?, decided_by = ?, decision_reason = ?, decided_at = now()
                where id = ?
                """, approved ? "APPROVED" : "REJECTED", CurrentUser.get().id(), reason, requestId);
        jdbc.update("""
                insert into workforce_notifications (user_id, roster_id, message)
                values (?, ?, ?)
                """, request.userId(), request.rosterId(), approved
                ? "Your roster change request was approved" : "Your roster change request was rejected");
        audit.log(approved ? "WORKFORCE_ROSTER_REQUEST_APPROVED" : "WORKFORCE_ROSTER_REQUEST_REJECTED",
                "WORKFORCE_ROSTER_REQUEST", requestId, Objects.toString(reason, ""));
    }

    private void applyRosterRequest(RosterRequestData request, String reason) {
        switch (request.requestType()) {
            case "CORRECTION" -> {
                String shift = normalizeShift(request.requestedShift());
                Entry current = entryById(request.entryId());
                if (!request.rosterId().equals(current.rosterId())) throw ApiException.notFound("Roster cell");
                CellBefore before = lockCell(request.entryId(), request.rosterId(), current.version());
                int updated = jdbc.update("""
                        update workforce_roster_entries set shift_code = ?, version = version + 1,
                          updated_at = now(), updated_by = ?, change_reason = ?
                        where id = ? and roster_id = ? and locked = false
                        """, shift, CurrentUser.get().id(), reason, request.entryId(), request.rosterId());
                if (updated != 1) throw ApiException.conflict("The requested roster cell is locked or no longer exists");
                        audit.log("WORKFORCE_ROSTER_CELL_UPDATED", "WORKFORCE_ROSTER_ENTRY", request.entryId(),
                                "Approved correction; previous " + before.shiftCode() + "; new " + shift
                                        + "; reason " + Objects.toString(reason, ""));
            }
            case "SWAP" -> {
                SwapPair pair = jdbc.queryForObject("""
                        select f.id first_id, f.shift_code first_shift, f.version first_version,
                               s.id second_id, s.shift_code second_shift, s.version second_version
                        from workforce_roster_entries f
                        join users fu on upper(fu.employee_code) = f.employee_code
                        join workforce_roster_entries s on s.roster_id = f.roster_id and s.work_date = f.work_date
                        join users su on upper(su.employee_code) = s.employee_code
                        where f.id = ? and fu.id = ? and su.id = ? and f.work_date = ?
                          and f.id <> s.id and f.locked = false and s.locked = false
                        for update of f, s
                        """, (rs, row) -> new SwapPair(rs.getObject("first_id", UUID.class),
                        rs.getString("first_shift"), rs.getLong("first_version"),
                        rs.getObject("second_id", UUID.class), rs.getString("second_shift"),
                        rs.getLong("second_version")), request.entryId(), request.userId(),
                        request.targetUserId(), request.requestedDate());
                jdbc.update("""
                        update workforce_roster_entries set shift_code = ?, version = version + 1,
                          updated_at = now(), updated_by = ?, change_reason = ? where id = ? and version = ?
                        """, pair.secondShift(), CurrentUser.get().id(), reason, pair.firstId(), pair.firstVersion());
                jdbc.update("""
                        update workforce_roster_entries set shift_code = ?, version = version + 1,
                          updated_at = now(), updated_by = ?, change_reason = ? where id = ? and version = ?
                        """, pair.firstShift(), CurrentUser.get().id(), reason, pair.secondId(), pair.secondVersion());
                audit.log("WORKFORCE_ROSTER_CELL_UPDATED", "WORKFORCE_ROSTER_ENTRY", pair.firstId(),
                        "Approved swap; previous " + pair.firstShift() + "; new " + pair.secondShift()
                                + "; reason " + Objects.toString(reason, ""));
                audit.log("WORKFORCE_ROSTER_CELL_UPDATED", "WORKFORCE_ROSTER_ENTRY", pair.secondId(),
                        "Approved swap; previous " + pair.secondShift() + "; new " + pair.firstShift()
                                + "; reason " + Objects.toString(reason, ""));
            }
            case "AVAILABILITY" -> {
                jdbc.update("""
                        insert into workforce_employee_availability (user_id, day_of_week, available, preferred_shift)
                        values (?, ?, true, ?)
                        on conflict (user_id, day_of_week) do update set available = true,
                          preferred_shift = excluded.preferred_shift
                        """, request.userId(), request.requestedDate().getDayOfWeek().getValue(), request.requestedShift());
            }
            default -> throw ApiException.badRequest("Unsupported roster request type");
        }
        List<ValidationRow> validation = validationRows(request.rosterId());
        if (validation.stream().anyMatch(row -> row.severity() == ValidationSeverity.ERROR)) {
            throw ApiException.conflict("Applying this request would make the roster invalid");
        }
        jdbc.update("update workforce_rosters set lock_version = lock_version + 1 where id = ?", request.rosterId());
    }

    private RosterRequestView requestById(UUID requestId) {
        return jdbc.queryForObject("""
                select id, roster_id, request_type, status, reason, requested_date, requested_shift,
                       target_user_id, created_at
                from workforce_roster_requests where id = ?
                """, (rs, row) -> requestView(rs), requestId);
    }

    private static RosterRequestView requestView(ResultSet rs) throws SQLException {
        return new RosterRequestView(rs.getObject("id", UUID.class), rs.getObject("roster_id", UUID.class),
                rs.getString("request_type"), rs.getString("status"), rs.getString("reason"),
                rs.getObject("requested_date", LocalDate.class), rs.getString("requested_shift"),
                rs.getObject("target_user_id", UUID.class), rs.getTimestamp("created_at").toInstant());
    }

    private void requireProject(UUID projectId) {
        scope.requireProject(CurrentUser.get(), projectId);
        Project project = projects.findById(projectId).orElseThrow(() -> ApiException.notFound("Project"));
        if (!"ACTIVE".equals(project.getStatus())) throw ApiException.badRequest("Workforce planning is only available for active projects");
    }

    private UUID requireRoster(UUID rosterId) {
        List<UUID> ids = jdbc.query("select project_id from workforce_rosters where id = ?",
                (rs, row) -> rs.getObject("project_id", UUID.class), rosterId);
        if (ids.isEmpty()) throw ApiException.notFound("Roster");
        scope.requireProject(CurrentUser.get(), ids.get(0));
        return ids.get(0);
    }

    private Roster rosterForUpdate(UUID rosterId) {
        return jdbc.queryForObject("select * from workforce_rosters where id = ?",
                (rs, row) -> roster(rs), rosterId);
    }

    private void requireValidRoster(UUID rosterId, String action) {
        List<ValidationRow> rows = validationRows(rosterId);
        if (rows.isEmpty()) {
            throw ApiException.conflict("Add roster entries before " + action + " this roster");
        }
        if (rows.stream().anyMatch(row -> row.severity() == ValidationSeverity.ERROR)) {
            throw ApiException.conflict("Fix entries marked as errors before " + action + " this roster");
        }
    }

    private List<ValidationRow> validationRows(UUID rosterId) {
        return jdbc.query("""
                select e.id, e.employee_code, u.full_name, e.work_date, e.shift_code,
                  case
                    when u.id is null then 'UNKNOWN_EMPLOYEE'
                    when u.status <> 'ACTIVE' then 'INACTIVE_EMPLOYEE'
                    when pm.user_id is null then 'PROJECT_MISMATCH'
                    when e.shift_code is null then 'UNASSIGNED'
                    when s.code is null then 'INVALID_SHIFT'
                    when exists (
                      select 1 from workforce_roster_entries z
                      where z.roster_id = e.roster_id and upper(z.employee_code) = e.employee_code
                        and z.work_date = e.work_date and z.id <> e.id
                    ) then 'DUPLICATE_DAY'
                    when s.start_time is not null and exists (
                      select 1 from user_weekly_offs w
                      where w.user_id = u.id and w.day_of_week = extract(isodow from e.work_date)
                    ) then 'WEEKLY_OFF_CONFLICT'
                    when s.start_time is not null and exists (
                      select 1 from workforce_roster_entries z
                      join workforce_rosters zr on zr.id = z.roster_id
                      join workforce_shift_types zs on zs.code = z.shift_code and zs.active
                      where upper(z.employee_code) = e.employee_code and z.id <> e.id
                        and (z.roster_id = e.roster_id or (zr.status = 'PUBLISHED' and
                          (zr.project_id <> r.project_id or z.work_date < r.start_date or z.work_date > r.end_date)))
                        and zs.start_time is not null
                        and (e.work_date + s.start_time) <
                          (z.work_date + zs.end_time + case when zs.end_time <= zs.start_time then interval '1 day' else interval '0 day' end)
                        and (z.work_date + zs.start_time) <
                          (e.work_date + s.end_time + case when s.end_time <= s.start_time then interval '1 day' else interval '0 day' end)
                    ) then 'SHIFT_OVERLAP'
                    when s.start_time is not null and exists (
                      select 1 from workforce_roster_entries z
                      join workforce_rosters zr on zr.id = z.roster_id
                      join workforce_shift_types zs on zs.code = z.shift_code and zs.active
                      cross join workforce_planner_config cfg
                      where upper(z.employee_code) = e.employee_code and z.id <> e.id
                        and (z.roster_id = e.roster_id or (zr.status = 'PUBLISHED' and
                          (zr.project_id <> r.project_id or z.work_date < r.start_date or z.work_date > r.end_date)))
                        and zs.start_time is not null
                        and z.work_date between e.work_date - interval '2 days' and e.work_date + interval '2 days'
                        and (
                          (z.work_date + zs.end_time + case when zs.end_time <= zs.start_time
                            then interval '1 day' else interval '0 day' end <= e.work_date + s.start_time
                           and e.work_date + s.start_time - (z.work_date + zs.end_time + case when zs.end_time <= zs.start_time
                            then interval '1 day' else interval '0 day' end) < cfg.min_rest_hours * interval '1 hour')
                          or
                          (z.work_date + zs.start_time >= e.work_date + s.end_time + case when s.end_time <= s.start_time
                            then interval '1 day' else interval '0 day' end
                           and z.work_date + zs.start_time - (e.work_date + s.end_time + case when s.end_time <= s.start_time
                            then interval '1 day' else interval '0 day' end) < cfg.min_rest_hours * interval '1 hour')
                        )
                    ) then 'INSUFFICIENT_REST'
                    when s.start_time is not null and exists (
                      select 1 from workforce_planner_config cfg
                      where (select count(*) from generate_series(1, cfg.max_consecutive_days) d
                        where exists (
                          select 1 from workforce_roster_entries z
                          join workforce_shift_types zs on zs.code = z.shift_code and zs.start_time is not null
                          where z.roster_id = e.roster_id and z.employee_code = e.employee_code
                            and z.work_date = e.work_date - d
                        )) = cfg.max_consecutive_days
                    ) then 'MAX_CONSECUTIVE_DAYS'
                    when s.start_time is not null and exists (
                      select 1 from workforce_planner_config cfg
                      where (
                        select coalesce(sum(extract(epoch from (zs.end_time - zs.start_time +
                          case when zs.end_time <= zs.start_time then interval '1 day' else interval '0 day' end)) / 3600), 0)
                        from workforce_roster_entries z
                        join workforce_rosters zr on zr.id = z.roster_id
                        join workforce_shift_types zs on zs.code = z.shift_code and zs.start_time is not null
                        where z.employee_code = e.employee_code and z.work_date between e.work_date - 6 and e.work_date
                          and (z.roster_id = e.roster_id or (zr.status = 'PUBLISHED' and
                            (zr.project_id <> r.project_id or z.work_date < r.start_date or z.work_date > r.end_date)))
                      ) > cfg.max_weekly_hours
                    ) then 'EXCESSIVE_WEEKLY_HOURS'
                    else 'VERIFIED'
                  end as result
                from workforce_roster_entries e
                join workforce_rosters r on r.id = e.roster_id
                left join users u on upper(u.employee_code) = e.employee_code
                left join project_members pm on pm.project_id = r.project_id and pm.user_id = u.id
                left join workforce_shift_types s on s.code = e.shift_code and s.active
                where e.roster_id = ?
                order by e.work_date, e.employee_code
                """, (rs, row) -> {
            String result = rs.getString("result");
            ValidationSeverity severity = switch (result) {
                case "VERIFIED" -> ValidationSeverity.OK;
                case "WEEKLY_OFF_CONFLICT", "SHIFT_OVERLAP", "INSUFFICIENT_REST",
                        "MAX_CONSECUTIVE_DAYS", "EXCESSIVE_WEEKLY_HOURS" -> ValidationSeverity.WARNING;
                default -> ValidationSeverity.ERROR;
            };
            return new ValidationRow(rs.getObject("id", UUID.class), rs.getString("employee_code"),
                    rs.getString("full_name"), rs.getObject("work_date", LocalDate.class),
                    rs.getString("shift_code"), result, severity);
        }, rosterId);
    }

    private List<List<String>> parseFile(MultipartFile file) {
        if (file == null || file.isEmpty()) throw ApiException.badRequest("Choose a non-empty CSV or Excel roster file");
        if (file.getSize() > 10L * 1024 * 1024) throw ApiException.badRequest("Roster files may not exceed 10 MB");
        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase(Locale.ROOT);
        try (InputStream input = file.getInputStream()) {
            if (name.endsWith(".csv")) {
                List<List<String>> rows = new ArrayList<>();
                try (InputStreamReader reader = new InputStreamReader(input, StandardCharsets.UTF_8);
                     CSVParser parser = CSVFormat.DEFAULT.parse(reader)) {
                    for (var record : parser) {
                        List<String> row = new ArrayList<>(record.size());
                        record.forEach(row::add);
                        rows.add(row);
                        if (rows.size() > MAX_IMPORT_ROWS + 1) throw ApiException.badRequest("Roster files may contain at most " + MAX_IMPORT_ROWS + " entries");
                    }
                }
                return rows;
            }
            if (name.endsWith(".xlsx") || name.endsWith(".xls")) {
                try (Workbook workbook = WorkbookFactory.create(input)) {
                    if (workbook.getNumberOfSheets() == 0) throw ApiException.badRequest("The Excel file has no worksheets");
                    List<List<String>> rows = new ArrayList<>();
                    DataFormatter formatter = new DataFormatter();
                    for (Row source : workbook.getSheetAt(0)) {
                        List<String> row = new ArrayList<>();
                        short lastCell = source.getLastCellNum();
                        for (int col = 0; col < Math.max(lastCell, 0); col++) {
                            row.add(formatter.formatCellValue(source.getCell(col)));
                        }
                        rows.add(row);
                        if (rows.size() > MAX_IMPORT_ROWS + 1) throw ApiException.badRequest("Roster files may contain at most " + MAX_IMPORT_ROWS + " entries");
                    }
                    return rows;
                }
            }
            throw ApiException.badRequest("Roster file must be .csv, .xlsx, or .xls");
        } catch (ApiException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw ApiException.badRequest("Unable to read the roster file");
        }
    }

    private static Roster roster(ResultSet rs) throws SQLException {
        return new Roster(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class),
                rs.getString("period"), rs.getString("status"), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("published_at") == null ? null : rs.getTimestamp("published_at").toInstant(),
                rs.getString("roster_name"), rs.getObject("start_date", LocalDate.class),
                rs.getObject("end_date", LocalDate.class), rs.getString("timezone"),
                rs.getString("creation_method"), rs.getLong("lock_version"), rs.getInt("revision"),
                rs.getObject("parent_roster_id", UUID.class), rs.getObject("created_by", UUID.class) == null
                ? null : rs.getObject("created_by", UUID.class).toString(), rs.getString("rejected_reason"));
    }

    private static Entry entry(ResultSet rs) throws SQLException {
        return new Entry(rs.getObject("id", UUID.class), rs.getObject("roster_id", UUID.class),
                rs.getString("employee_code"), rs.getString("full_name"), rs.getString("job_title"),
                rs.getString("designation"), rs.getObject("work_date", LocalDate.class),
                rs.getString("shift_code"), rs.getString("shift_name"), rs.getString("color"),
                localTime(rs, "start_time"), localTime(rs, "end_time"), rs.getLong("version"),
                rs.getBoolean("locked"), rs.getBoolean("approved"));
    }

    private static LocalTime localTime(ResultSet rs, String column) throws SQLException {
        return rs.getTime(column) == null ? null : rs.getTime(column).toLocalTime();
    }

    private static LocalDateTime localDateTime(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, LocalDateTime.class);
    }

    private record ImportRow(String employeeCode, LocalDate day, String shift) {}
    private record GenerationRequirement(String shiftCode, int minStaff, boolean requireTeamLeader,
                                          String requiredSkill) {}
    private record PlannerCandidate(UUID userId, String employeeCode, String fullName, String designation) {}
    private record GenerationCell(UUID id, String employeeCode, String shiftCode, boolean editable) {}
    private record PlannerLimits(int maxConsecutiveDays, double maxWeeklyHours, double minRestHours) {}
    private record CellBefore(String shiftCode, boolean locked, boolean approved) {}
    private record RosterRequestData(UUID id, UUID rosterId, UUID userId, String requestType, UUID targetUserId,
                                     UUID entryId, String requestedShift, LocalDate requestedDate, String status) {}
    private record SwapPair(UUID firstId, String firstShift, long firstVersion, UUID secondId,
                            String secondShift, long secondVersion) {}
}
