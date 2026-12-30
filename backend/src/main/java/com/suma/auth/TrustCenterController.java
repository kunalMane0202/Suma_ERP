package com.suma.auth;

import com.suma.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/trust")
public class TrustCenterController {
    private final TrustCenterService trust;
    private final TrustAuthentication authentication;

    public TrustCenterController(TrustCenterService trust, TrustAuthentication authentication) {
        this.trust = trust;
        this.authentication = authentication;
    }

    public record Review(@NotBlank @Pattern(regexp = "CONFIRMED|EXCUSED|OUTAGE") String outcome,
                         @NotBlank @Size(max = 1000) String note) {}
    public record Note(@NotBlank @Size(max = 1000) String note) {}
    public record Assessment(@Min(0) @Max(100) Integer quality, @Min(0) @Max(100) Integer satisfaction,
                             @NotBlank @Size(max = 1000) String note) {}

    @GetMapping("/account")
    public TrustCenterService.Account account() { return trust.account(CurrentUser.get()); }

    @DeleteMapping("/devices/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeDevice(@PathVariable UUID id) { authentication.revokeDevice(CurrentUser.get(), id); }

    @GetMapping("/policy")
    @PreAuthorize("hasAuthority('SETTINGS_MANAGE')")
    public TrustCenterService.Policy policy() { return trust.policy(CurrentUser.get()); }

    @PutMapping("/policy")
    @PreAuthorize("hasAuthority('SETTINGS_MANAGE')")
    public TrustCenterService.Policy savePolicy(@RequestBody TrustCenterService.Policy policy) {
        return trust.savePolicy(CurrentUser.get(), policy);
    }

    @GetMapping("/alerts")
    @PreAuthorize("hasAuthority('SECURITY_VIEW')")
    public List<TrustCenterService.Alert> alerts() { return trust.alerts(); }

    @PutMapping("/alerts/{id}")
    @PreAuthorize("hasAuthority('SECURITY_VIEW') and hasAuthority('SETTINGS_MANAGE')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reviewAlert(@PathVariable UUID id, @Valid @RequestBody Note review) {
        trust.reviewAlert(CurrentUser.get(), id, review.note());
    }

    @GetMapping("/projects/{projectId}/audit")
    @PreAuthorize("hasAuthority('AUDIT_VIEW')")
    public List<TrustCenterService.Event> audit(@PathVariable UUID projectId) {
        return trust.projectAudit(CurrentUser.get(), projectId);
    }

    @GetMapping("/projects/{projectId}/roster")
    @PreAuthorize("hasAuthority('PROJECT_READ')")
    public List<TrustCenterService.RosterCheck> roster(@PathVariable UUID projectId, @RequestParam LocalDate from, @RequestParam LocalDate to) {
        return trust.roster(CurrentUser.get(), projectId, from, to);
    }

    @GetMapping("/projects/{projectId}/capabilities")
    @PreAuthorize("hasAuthority('PROJECT_READ')")
    public Map<String, Boolean> capabilities(@PathVariable UUID projectId) {
        trust.requireProjectAccess(CurrentUser.get(), projectId);
        boolean review = trust.canReview(CurrentUser.get(), projectId);
        return Map.of("review", review, "assess", review && CurrentUser.get().has("TICKET_READ"));
    }

    @PutMapping("/projects/{projectId}/roster/{id}")
    @PreAuthorize("hasAuthority('PROJECT_READ')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reviewRoster(@PathVariable UUID projectId, @PathVariable UUID id, @Valid @RequestBody Review review) {
        trust.reviewRoster(CurrentUser.get(), projectId, id, review.outcome(), review.note());
    }

    @GetMapping("/projects/{projectId}/scorecards")
    @PreAuthorize("hasAuthority('PROJECT_READ')")
    public List<TrustCenterService.Scorecard> scorecards(@PathVariable UUID projectId, @RequestParam LocalDate from, @RequestParam LocalDate to) {
        return trust.scorecards(CurrentUser.get(), projectId, from, to);
    }

    @GetMapping("/projects/{projectId}/assessments")
    @PreAuthorize("hasAuthority('PROJECT_READ') and hasAuthority('TICKET_READ')")
    public List<TrustCenterService.ReviewedTicket> assessments(@PathVariable UUID projectId, @RequestParam LocalDate from,
                                                               @RequestParam LocalDate to) {
        return trust.reviewableTickets(CurrentUser.get(), projectId, from, to);
    }

    @PutMapping("/projects/{projectId}/assessments/{id}")
    @PreAuthorize("hasAuthority('PROJECT_READ') and hasAuthority('TICKET_READ')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void assess(@PathVariable UUID projectId, @PathVariable UUID id, @Valid @RequestBody Assessment request) {
        trust.assessTicket(CurrentUser.get(), projectId, id, request.quality(), request.satisfaction(), request.note());
    }

    @GetMapping("/projects/{projectId}/corrections")
    @PreAuthorize("hasAuthority('PROJECT_READ')")
    public List<TrustCenterService.Correction> corrections(@PathVariable UUID projectId) {
        return trust.corrections(CurrentUser.get(), projectId);
    }

    @PostMapping("/projects/{projectId}/corrections")
    @PreAuthorize("hasAuthority('PROJECT_READ')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void requestCorrection(@PathVariable UUID projectId, @Valid @RequestBody Note req) {
        trust.requestCorrection(CurrentUser.get(), projectId, req.note());
    }

    @PutMapping("/projects/{projectId}/corrections/{id}")
    @PreAuthorize("hasAuthority('PROJECT_READ')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resolveCorrection(@PathVariable UUID projectId, @PathVariable UUID id, @Valid @RequestBody Note req) {
        trust.resolveCorrection(CurrentUser.get(), projectId, id, req.note());
    }
}
