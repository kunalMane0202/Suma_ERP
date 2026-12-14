package etac;
import org.springframework.security.core.Authentication;
// Implement using the host application's actual project membership and permissions.
public interface ProjectAuditAccess { boolean canRead(Authentication user,long projectId); }
