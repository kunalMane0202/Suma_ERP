package com.workforce;

import com.workforce.PlannerDtos.*;
import jakarta.validation.Valid;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api")
public class Api {
    private final PlannerService planner;

    public Api(PlannerService planner) {
        this.planner = planner;
    }

    @GetMapping("/csrf")
    public Object csrf(CsrfToken token) {
        return java.util.Map.of("token", token.getToken(), "header", token.getHeaderName());
    }

    @GetMapping("/projects")
    public List<ProjectView> projects(Authentication caller,
                                      @RequestParam(defaultValue = "false") boolean all) {
        return planner.projects(caller, all);
    }

    @PostMapping("/projects")
    public ProjectView createProject(Authentication caller, @Valid @RequestBody ProjectRequest request) {
        return planner.createProject(caller, request.name(), request.timezone());
    }

    @GetMapping("/employees")
    public List<EmployeeView> employees(Authentication caller, @RequestParam(required = false) Long projectId) {
        return planner.employees(caller, projectId);
    }

    @PostMapping("/employees")
    public EmployeeView saveEmployee(Authentication caller, @Valid @RequestBody EmployeeRequest request) {
        return planner.saveEmployee(caller, request);
    }

    @PostMapping("/users")
    public void saveUser(Authentication caller, @Valid @RequestBody UserRequest request) {
        planner.saveUser(caller, request);
    }

    @PostMapping("/allocate")
    public void allocate(Authentication caller, @Valid @RequestBody AllocationRequest request,
                         @RequestParam long projectId) {
        planner.allocate(caller, projectId, request.employeeId(), request.startDate(), request.endDate());
    }

    @PostMapping("/projects/{projectId}/employees/{employeeId}")
    public void allocate(Authentication caller, @PathVariable long projectId, @PathVariable String employeeId,
                         @RequestBody(required = false) AllocationRequest request) {
        planner.allocate(caller, projectId, employeeId,
                request == null ? null : request.startDate(), request == null ? null : request.endDate());
    }

    @GetMapping("/shifts")
    public List<ShiftView> shifts() {
        return planner.shifts();
    }

    @PostMapping("/shifts")
    public ShiftView saveShift(Authentication caller, @Valid @RequestBody ShiftRequest request) {
        return planner.saveShift(caller, request);
    }

    @GetMapping("/rosters")
    public List<RosterView> rosters(Authentication caller, @RequestParam long projectId) {
        return planner.rosters(caller, projectId);
    }

    @PostMapping("/rosters")
    public RosterView createRoster(Authentication caller, @Valid @RequestBody CreateRosterRequest request) {
        return planner.createRoster(caller, request);
    }

    @GetMapping("/rosters/{rosterId}")
    public RosterView roster(Authentication caller, @PathVariable long rosterId) {
        return planner.roster(caller, rosterId);
    }

    @GetMapping("/rosters/{rosterId}/entries")
    public List<EntryView> entries(Authentication caller, @PathVariable long rosterId) {
        return planner.entries(caller, rosterId);
    }

    @PutMapping("/rosters/{rosterId}/cells")
    public CellUpdateResult updateCell(Authentication caller, @PathVariable long rosterId,
                                       @Valid @RequestBody CellChange change) {
        return planner.updateCell(caller, rosterId, change);
    }

    @PutMapping("/rosters/{rosterId}/cells/bulk")
    public ValidationSummary bulkUpdate(Authentication caller, @PathVariable long rosterId,
                                        @Valid @RequestBody BulkUpdateRequest request) {
        return planner.bulkUpdate(caller, rosterId, request);
    }

    @PutMapping("/rosters/{rosterId}/cells/swap")
    public ValidationSummary swapCells(Authentication caller, @PathVariable long rosterId,
                                       @Valid @RequestBody SwapCellsRequest request) {
        return planner.swapCells(caller, rosterId, request);
    }

    @PostMapping("/rosters/{rosterId}/generate")
    public GenerateResult generate(Authentication caller, @PathVariable long rosterId) {
        return planner.generate(caller, rosterId);
    }

    @GetMapping("/rosters/{rosterId}/validate")
    public ValidationSummary validate(Authentication caller, @PathVariable long rosterId) {
        return planner.validate(caller, rosterId);
    }

    @PostMapping("/rosters/{rosterId}/submit")
    public ValidationSummary submit(Authentication caller, @PathVariable long rosterId) {
        return planner.submit(caller, rosterId);
    }

    @PostMapping("/rosters/{rosterId}/approve")
    public RosterView approve(Authentication caller, @PathVariable long rosterId,
                              @Valid @RequestBody ActionRequest request) {
        return planner.approve(caller, rosterId, request);
    }

    @PostMapping("/rosters/{rosterId}/reject")
    public RosterView reject(Authentication caller, @PathVariable long rosterId,
                             @Valid @RequestBody ActionRequest request) {
        return planner.reject(caller, rosterId, request);
    }

    @PostMapping("/rosters/{rosterId}/publish")
    public RosterView publish(Authentication caller, @PathVariable long rosterId,
                              @Valid @RequestBody ActionRequest request) {
        return planner.publish(caller, rosterId, request);
    }

    @PostMapping("/rosters/{rosterId}/archive")
    public RosterView archive(Authentication caller, @PathVariable long rosterId,
                              @Valid @RequestBody ActionRequest request) {
        return planner.archive(caller, rosterId, request);
    }

    @PostMapping("/rosters/{rosterId}/revision")
    public RosterView revision(Authentication caller, @PathVariable long rosterId,
                               @Valid @RequestBody ActionRequest request) {
        return planner.createRevision(caller, rosterId, request);
    }

    @GetMapping("/rosters/{rosterId}/history")
    public Object history(Authentication caller, @PathVariable long rosterId) {
        return planner.rosterHistory(caller, rosterId);
    }

    @PostMapping("/rosters/{rosterId}/template")
    public TemplateView saveTemplate(Authentication caller, @PathVariable long rosterId,
                                     @Valid @RequestBody CreateTemplateRequest request) {
        return planner.saveTemplate(caller, rosterId, request);
    }

    @GetMapping("/templates")
    public List<TemplateView> templates(Authentication caller, @RequestParam(required = false) Long projectId) {
        return planner.templates(caller, projectId);
    }

    @PostMapping("/import")
    public ImportResult importRoster(Authentication caller, @RequestParam long projectId,
                                     @RequestParam String name, @RequestParam LocalDate startDate,
                                     @RequestParam LocalDate endDate,
                                     @RequestParam(defaultValue = "Asia/Kolkata") String timezone,
                                     @RequestParam MultipartFile file) throws IOException {
        return planner.importRoster(caller, projectId, name, startDate, endDate, timezone, file);
    }

    @GetMapping("/projects/{projectId}/requirements")
    public List<RequirementView> requirements(Authentication caller, @PathVariable long projectId) {
        return planner.requirements(caller, projectId);
    }

    @PostMapping("/projects/{projectId}/requirements")
    public RequirementView saveRequirement(Authentication caller, @PathVariable long projectId,
                                            @Valid @RequestBody RequirementRequest request) {
        return planner.saveRequirement(caller, projectId, request);
    }

    @GetMapping("/settings/roster")
    public ConfigurationView configuration(Authentication caller) {
        return planner.configuration(caller);
    }

    @PutMapping("/settings/roster")
    public ConfigurationView saveConfiguration(Authentication caller,
                                               @Valid @RequestBody ConfigurationRequest request) {
        return planner.saveConfiguration(caller, request);
    }

    @GetMapping("/my/roster")
    public List<EntryView> myRoster(Authentication caller,
                                    @RequestParam(required = false) LocalDate from,
                                    @RequestParam(required = false) LocalDate to) {
        return planner.myRoster(caller, from, to);
    }

    @GetMapping("/requests")
    public List<RosterRequestView> requests(Authentication caller,
                                            @RequestParam(required = false) Long rosterId,
                                            @RequestParam(defaultValue = "false") boolean pendingOnly) {
        return planner.requests(caller, rosterId, pendingOnly);
    }

    @PostMapping("/rosters/{rosterId}/requests")
    public RosterRequestView createRequest(Authentication caller, @PathVariable long rosterId,
                                           @Valid @RequestBody RosterRequestRequest request) {
        return planner.createRequest(caller, rosterId, request);
    }

    @PostMapping("/requests/{requestId}/approve")
    public RosterRequestView approveRequest(Authentication caller, @PathVariable long requestId,
                                            @Valid @RequestBody ActionRequest request) {
        return planner.decideRequest(caller, requestId, true, request);
    }

    @PostMapping("/requests/{requestId}/reject")
    public RosterRequestView rejectRequest(Authentication caller, @PathVariable long requestId,
                                           @Valid @RequestBody ActionRequest request) {
        return planner.decideRequest(caller, requestId, false, request);
    }

    @PutMapping("/employees/{employeeId}/availability")
    public void availability(Authentication caller, @PathVariable String employeeId,
                             @Valid @RequestBody AvailabilityRequest request) {
        if (!employeeId.equalsIgnoreCase(request.employeeId())) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, "Employee ID does not match URL");
        }
        planner.saveAvailability(caller, request);
    }

    @GetMapping("/leaves")
    public Object leaves(Authentication caller, @RequestParam(defaultValue = "false") boolean pendingOnly,
                          @RequestParam(required = false) Long projectId) {
        return planner.leaves(caller, pendingOnly, projectId);
    }

    @PostMapping("/leaves")
    public long requestLeave(Authentication caller, @Valid @RequestBody LeaveRequest request) {
        return planner.requestLeave(caller, request);
    }

    @PostMapping("/leaves/{leaveId}/approve")
    public void approveLeave(Authentication caller, @PathVariable long leaveId,
                             @Valid @RequestBody ActionRequest request) {
        planner.decideLeave(caller, leaveId, true, request);
    }

    @PostMapping("/leaves/{leaveId}/reject")
    public void rejectLeave(Authentication caller, @PathVariable long leaveId,
                            @Valid @RequestBody ActionRequest request) {
        planner.decideLeave(caller, leaveId, false, request);
    }

    @PostMapping("/attendance")
    public void attendance(Authentication caller, @Valid @RequestBody AttendanceRequest request) {
        planner.recordAttendance(caller, request.employeeId(), request.day(), request.checkIn(), request.checkOut());
    }

    @GetMapping("/rosters/{rosterId}/attendance")
    public Object reconcileAttendance(Authentication caller, @PathVariable long rosterId) {
        return planner.reconcileAttendance(caller, rosterId);
    }

    @PostMapping("/presence")
    public void presence(Authentication caller, @Valid @RequestBody PresenceRequest request) {
        planner.recordPresence(caller, request.eventType());
    }

    @GetMapping("/notifications")
    public List<NotificationView> notifications(Authentication caller) {
        return planner.notifications(caller);
    }

    @PutMapping("/notifications/{notificationId}/read")
    public void markNotificationRead(Authentication caller, @PathVariable long notificationId) {
        planner.markNotificationRead(caller, notificationId);
    }

    @GetMapping("/audit")
    public List<AuditView> audit(Authentication caller, @RequestParam(required = false) Long projectId) {
        return planner.auditLog(caller, projectId);
    }

    @GetMapping("/rosters/{rosterId}/report")
    public ReportSummary report(Authentication caller, @PathVariable long rosterId) {
        return planner.report(caller, rosterId);
    }

    @GetMapping("/rosters/{rosterId}/export")
    public ResponseEntity<byte[]> export(Authentication caller, @PathVariable long rosterId,
                                         @RequestParam(defaultValue = "csv") String format) throws java.io.IOException {
        PlannerService.ExportDocument document = planner.exportRoster(caller, rosterId, format);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(document.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(document.fileName()).build().toString())
                .body(document.content());
    }
}
