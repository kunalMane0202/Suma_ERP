package com.erp.intelligence;
import java.util.*;
import java.security.Principal;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
@RestController @RequestMapping("/api/helpdesk") @PreAuthorize("isAuthenticated()")
public class HelpdeskController {
 private final JdbcTemplate db;
 public HelpdeskController(JdbcTemplate db){this.db=db;}
 record Request(String subject,String description){} record Chat(String question){} record Faq(String question,String answer,boolean published){} record Status(String status){}
 private String valid(String s,int max){if(s==null||s.isBlank()||s.length()>max)throw new ResponseStatusException(HttpStatus.BAD_REQUEST);return s.trim();}
 @GetMapping("/faqs") public List<Map<String,Object>> faqs(){return db.queryForList("select id,question,answer from erp_help_faq where published=true order by id");}
 @PostMapping("/chat") public Map<String,String> chat(@RequestBody Chat c){String q=valid(c.question(),1000);var hits=db.queryForList("select answer from erp_help_faq where published=true and lower(question)=lower(?) limit 1",q);return Map.of("answer",hits.isEmpty()?"I can help with published portal FAQs. For account-specific or ticket information, submit a helpdesk request for Super Admin review.":hits.get(0).get("answer").toString());}
 @PostMapping("/requests") public Map<String,Object> create(Principal p,@RequestBody Request r){return Map.of("id",db.queryForObject("insert into erp_help_request(owner_name,subject,description) values (?,?,?) returning id",Long.class,p.getName(),valid(r.subject(),200),valid(r.description(),4000)));}
 @GetMapping("/requests/me") public List<Map<String,Object>> mine(Principal p){return db.queryForList("select id,subject,status,created_at from erp_help_request where owner_name=? order by id desc limit 100",p.getName());}
 @PreAuthorize("hasAuthority('SUPER_USER')") @GetMapping("/admin/requests") public List<Map<String,Object>> all(){return db.queryForList("select * from erp_help_request order by id desc limit 100");}
 @PreAuthorize("hasAuthority('SUPER_USER')") @GetMapping("/admin/faqs") public List<Map<String,Object>> allFaq(){return db.queryForList("select * from erp_help_faq order by id");}
 @PreAuthorize("hasAuthority('SUPER_USER')") @PostMapping("/admin/faqs") @Transactional public Map<String,Object> add(Principal p,@RequestBody Faq f){Long id=db.queryForObject("insert into erp_help_faq(question,answer,published) values (?,?,?) returning id",Long.class,valid(f.question(),300),valid(f.answer(),10000),f.published());audit(p,"FAQ_CREATE",id);return Map.of("id",id);}
 @PreAuthorize("hasAuthority('SUPER_USER')") @PutMapping("/admin/faqs/{id}") @Transactional public Map<String,Object> edit(Principal p,@PathVariable long id,@RequestBody Faq f){if(db.update("update erp_help_faq set question=?,answer=?,published=? where id=?",valid(f.question(),300),valid(f.answer(),10000),f.published(),id)==0)throw new ResponseStatusException(HttpStatus.NOT_FOUND);audit(p,"FAQ_EDIT",id);return Map.of("id",id);}
 @PreAuthorize("hasAuthority('SUPER_USER')") @PutMapping("/admin/requests/{id}") @Transactional public Map<String,Object> status(Principal p,@PathVariable long id,@RequestBody Status s){if(s.status()==null||!Set.of("OPEN","IN_PROGRESS","RESOLVED","CLOSED").contains(s.status()))throw new ResponseStatusException(HttpStatus.BAD_REQUEST);if(db.update("update erp_help_request set status=? where id=?",s.status(),id)==0)throw new ResponseStatusException(HttpStatus.NOT_FOUND);audit(p,"REQUEST_STATUS",id);return Map.of("id",id);}
 private void audit(Principal p,String action,long id){db.update("insert into erp_help_audit(actor,action,target_id) values (?,?,?)",p.getName(),action,id);}
}
