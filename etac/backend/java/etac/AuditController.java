package etac;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.Authentication;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api/etac/projects")
public class AuditController {
 private final AuditService audit; private final ObjectProvider<ProjectAuditAccess> access;
 public AuditController(AuditService audit,ObjectProvider<ProjectAuditAccess> access){this.audit=audit;this.access=access;}
 @GetMapping("/{projectId}/audit")
 public List<AuditService.Event> recent(@PathVariable long projectId,Authentication auth){
  var policy=access.getIfAvailable();
  if(auth==null || !auth.isAuthenticated() || policy==null || !policy.canRead(auth,projectId)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
  return audit.recent(projectId);
 }
}
