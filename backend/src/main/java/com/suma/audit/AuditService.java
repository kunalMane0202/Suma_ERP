package com.suma.audit;

import com.suma.common.CorrelationIdFilter;
import com.suma.common.RequestContext;
import com.suma.security.AuthUser;
import com.suma.security.CurrentUser;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;

@Service
public class AuditService {
    private final AuditLogRepository repo;
    private final RequestContext requestContext;
    private final Clock clock;
    private final JdbcTemplate jdbc;

    public AuditService(AuditLogRepository repo, RequestContext requestContext, Clock clock, JdbcTemplate jdbc) {
        this.repo = repo;
        this.requestContext = requestContext;
        this.clock = clock;
        this.jdbc = jdbc;
    }

    /** Records an audit entry in the caller's transaction (rolled back together with the business change). */
    @Transactional(propagation = Propagation.REQUIRED)
    public void log(String action, String entityType, Object entityId, String details) {
        java.util.UUID projectId = "Ticket".equals(entityType) && entityId instanceof java.util.UUID id
                ? jdbc.query("select project_id from tickets where id = ?", (rs, row) -> rs.getObject(1, java.util.UUID.class), id)
                        .stream().findFirst().orElse(null) : null;
        logProject(projectId, action, entityType, entityId, details);
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public void logProject(java.util.UUID projectId, String action, String entityType, Object entityId, String details) {
        AuthUser actor = CurrentUser.orNull();
        logProjectAs(projectId, actor == null ? null : actor.id(), action, entityType, entityId, details);
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public void logProjectAs(java.util.UUID projectId, java.util.UUID actorId, String action, String entityType,
                             Object entityId, String details) {
        AuditLog a = new AuditLog();
        AuthUser current = CurrentUser.orNull();
        a.setActorId(actorId);
        a.setActorUsername(actorId == null ? "system" : current != null && actorId.equals(current.id()) ? current.username()
                : jdbc.query("select username from users where id = ?", (rs, row) -> rs.getString(1), actorId)
                        .stream().findFirst().orElse(null));
        a.setAction(action);
        a.setProjectId(projectId);
        a.setEntityType(entityType);
        a.setEntityId(entityId == null ? null : entityId.toString());
        a.setDetails(details);
        a.setIpAddress(requestContext.currentIp());
        a.setCorrelationId(CorrelationIdFilter.current());
        a.setCreatedAt(Instant.now(clock));
        repo.save(a);
    }
}
