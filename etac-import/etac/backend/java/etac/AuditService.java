package etac;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
@Service
public class AuditService {
 private final JdbcTemplate db;
 public AuditService(JdbcTemplate db){this.db=db;}
 public record Event(long id,long actorId,String eventType,String objectRef,OffsetDateTime occurredAt){}
 // Call only from trusted server-side business operations, never a public event submission API.
 public void record(long actorId,long projectId,String eventType,String objectRef){
  db.update("INSERT INTO etac_audit(actor_id,project_id,event_type,object_ref) VALUES (?,?,?,?)",actorId,projectId,eventType,objectRef);
 }
 public List<Event> recent(long projectId){return db.query("SELECT id,actor_id,event_type,object_ref,occurred_at FROM etac_audit WHERE project_id=? ORDER BY occurred_at DESC,id DESC LIMIT 200",(r,n)->new Event(r.getLong(1),r.getLong(2),r.getString(3),r.getString(4),r.getObject(5,OffsetDateTime.class)),projectId);}
}
