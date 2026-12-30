package com.suma.project;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.suma.audit.AuditService;
import com.suma.common.ApiException;
import com.suma.security.AuthUser;
import com.suma.security.CurrentUser;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;

import static com.suma.project.ProjectIntelligenceBudgetDtos.*;

@Service
public class ProjectIntelligenceBudgetService {
    private final ProjectService projects;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final AuditService audit;

    public ProjectIntelligenceBudgetService(ProjectService projects, JdbcTemplate jdbc, ObjectMapper mapper, AuditService audit) {
        this.projects = projects;
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public Workspace workspace(UUID projectId) {
        projects.load(projectId);
        List<VersionSummary> history = jdbc.query("""
                select v.version, v.created_at, coalesce(u.full_name, 'Former user') as created_by_name
                from project_intelligence_budget_versions v
                left join users u on u.id = v.created_by
                where v.project_id = ?
                order by v.version desc
                limit 20
                """, (rs, row) -> summary(rs), projectId);
        Version current = history.isEmpty() ? null : readVersion(projectId, history.get(0).version());
        return new Workspace(current, history);
    }

    @Transactional(readOnly = true)
    public Version version(UUID projectId, int version) {
        projects.load(projectId);
        return readVersion(projectId, version);
    }

    @Transactional
    public Version save(UUID projectId, Budget budget) {
        projects.load(projectId);
        jdbc.queryForObject("select id from projects where id = ? for update", UUID.class, projectId);
        int nextVersion = jdbc.queryForObject(
                "select coalesce(max(version), 0) + 1 from project_intelligence_budget_versions where project_id = ?",
                Integer.class, projectId);
        String encoded;
        try {
            encoded = mapper.writeValueAsString(budget);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not encode project budget snapshot", e);
        }

        UUID versionId = UUID.randomUUID();
        AuthUser actor = CurrentUser.get();
        jdbc.update("""
                insert into project_intelligence_budget_versions
                    (id, project_id, version, created_by, budget_data)
                values (?, ?, ?, ?, cast(? as jsonb))
                """, versionId, projectId, nextVersion, actor.id(), encoded);
        audit.log("PROJECT_INTELLIGENCE_BUDGET_SAVED", "Project", projectId,
                "Saved project budget version " + nextVersion);
        return readVersion(projectId, nextVersion);
    }

    private Version readVersion(UUID projectId, int version) {
        List<Version> versions = jdbc.query("""
                select v.version, v.budget_data, v.created_at, coalesce(u.full_name, 'Former user') as created_by_name
                from project_intelligence_budget_versions v
                left join users u on u.id = v.created_by
                where v.project_id = ? and v.version = ?
                """, (rs, row) -> {
            Budget budget;
            try {
                budget = mapper.readValue(rs.getString("budget_data"), Budget.class);
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("Stored project budget snapshot is invalid", e);
            }
            return new Version(rs.getInt("version"), budget, instant(rs.getTimestamp("created_at")),
                    rs.getString("created_by_name"));
        }, projectId, version);
        if (versions.isEmpty()) throw ApiException.notFound("Project budget version");
        return versions.get(0);
    }

    private static VersionSummary summary(ResultSet rs) throws SQLException {
        return new VersionSummary(rs.getInt("version"), instant(rs.getTimestamp("created_at")),
                rs.getString("created_by_name"));
    }

    private static java.time.Instant instant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }
}
