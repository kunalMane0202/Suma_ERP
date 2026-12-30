package com.suma.helpdesk;

import com.suma.audit.AuditService;
import com.suma.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/helpdesk")
@PreAuthorize("isAuthenticated()")
public class HelpdeskController {
    private static final String FAQ_FALLBACK =
            "I can help with published portal FAQs. For account-specific information, submit a support request for administrator review.";
    private final JdbcTemplate jdbc;
    private final AuditService audit;

    public HelpdeskController(JdbcTemplate jdbc, AuditService audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    public record Faq(long id, String question, String answer, boolean published) {}
    public record RequestSummary(long id, String subject, String status, Instant createdAt) {}
    public record AdminRequest(long id, String ownerName, String subject, String description,
                               String status, Instant createdAt, Instant updatedAt) {}
    public record RequestInput(@NotBlank @Size(max = 200) String subject,
                               @NotBlank @Size(max = 4000) String description) {}
    public record ChatInput(@NotBlank @Size(max = 1000) String question) {}
    public record FaqInput(@NotBlank @Size(max = 300) String question,
                           @NotBlank @Size(max = 10000) String answer,
                           @NotNull Boolean published) {}
    public record StatusInput(@NotNull @Pattern(regexp = "OPEN|IN_PROGRESS|RESOLVED|CLOSED") String status) {}

    @GetMapping("/faqs")
    public List<Faq> faqs() {
        return jdbc.query("select id, question, answer, published from erp_help_faq where published = true order by id",
                (rs, row) -> new Faq(rs.getLong("id"), rs.getString("question"), rs.getString("answer"), rs.getBoolean("published")));
    }

    @PostMapping("/chat")
    public java.util.Map<String, String> chat(@Valid @RequestBody ChatInput input) {
        List<String> answers = jdbc.query("select answer from erp_help_faq where published = true and lower(question) = lower(?) limit 1",
                (rs, row) -> rs.getString("answer"), input.question().trim());
        return java.util.Map.of("answer", answers.isEmpty() ? FAQ_FALLBACK : answers.get(0));
    }

    @PostMapping("/requests")
    @Transactional
    public java.util.Map<String, Long> createRequest(@Valid @RequestBody RequestInput input) {
        UUID ownerId = CurrentUser.get().id();
        long id = jdbc.queryForObject("""
                insert into erp_help_request (owner_id, subject, description)
                values (?, ?, ?) returning id
                """, Long.class, ownerId, input.subject().trim(), input.description().trim());
        audit.log("HELP_REQUEST_CREATED", "HelpdeskRequest", id, "Confidential support request submitted");
        return java.util.Map.of("id", id);
    }

    @GetMapping("/requests/me")
    public List<RequestSummary> myRequests() {
        return jdbc.query("""
                select id, subject, status, created_at
                from erp_help_request where owner_id = ? order by id desc limit 100
                """, (rs, row) -> new RequestSummary(rs.getLong("id"), rs.getString("subject"),
                rs.getString("status"), instant(rs.getTimestamp("created_at"))), CurrentUser.get().id());
    }

    @GetMapping("/admin/requests")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public List<AdminRequest> allRequests() {
        audit.log("HELP_REQUEST_QUEUE_VIEWED", "HelpdeskRequest", null, "Administrator reviewed the support queue");
        return jdbc.query("""
                select r.id, u.full_name, r.subject, r.description, r.status, r.created_at, r.updated_at
                from erp_help_request r join users u on u.id = r.owner_id
                order by r.created_at desc, r.id desc limit 100
                """, (rs, row) -> new AdminRequest(rs.getLong("id"), rs.getString("full_name"),
                rs.getString("subject"), rs.getString("description"),
                rs.getString("status"), instant(rs.getTimestamp("created_at")), instant(rs.getTimestamp("updated_at"))));
    }

    @GetMapping("/admin/faqs")
    @PreAuthorize("hasRole('ADMIN')")
    public List<Faq> allFaqs() {
        return jdbc.query("select id, question, answer, published from erp_help_faq order by id",
                (rs, row) -> new Faq(rs.getLong("id"), rs.getString("question"), rs.getString("answer"), rs.getBoolean("published")));
    }

    @PostMapping("/admin/faqs")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public java.util.Map<String, Long> createFaq(@Valid @RequestBody FaqInput input) {
        long id = jdbc.queryForObject("""
                insert into erp_help_faq (question, answer, published, created_by, updated_by)
                values (?, ?, ?, ?, ?) returning id
                """, Long.class, input.question().trim(), input.answer().trim(), input.published(), CurrentUser.get().id(), CurrentUser.get().id());
        audit.log("HELP_FAQ_CREATED", "HelpdeskFaq", id, "FAQ created");
        return java.util.Map.of("id", id);
    }

    @PutMapping("/admin/faqs/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public java.util.Map<String, Long> updateFaq(@PathVariable long id, @Valid @RequestBody FaqInput input) {
        int changed = jdbc.update("""
                update erp_help_faq
                set question = ?, answer = ?, published = ?, updated_by = ?, updated_at = now()
                where id = ?
                """, input.question().trim(), input.answer().trim(), input.published(), CurrentUser.get().id(), id);
        if (changed == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        audit.log("HELP_FAQ_UPDATED", "HelpdeskFaq", id, "FAQ updated");
        return java.util.Map.of("id", id);
    }

    @PutMapping("/admin/requests/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public java.util.Map<String, Long> updateRequestStatus(@PathVariable long id, @Valid @RequestBody StatusInput input) {
        int changed = jdbc.update("update erp_help_request set status = ?, updated_at = now() where id = ?", input.status(), id);
        if (changed == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        audit.log("HELP_REQUEST_STATUS_CHANGED", "HelpdeskRequest", id, "Status changed to " + input.status());
        return java.util.Map.of("id", id);
    }

    private static Instant instant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }
}
