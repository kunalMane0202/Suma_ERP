package com.suma.workforce;

import com.suma.workforce.WorkforceDtos.ImportResult;
import com.suma.workforce.WorkforceDtos.ProjectOption;
import com.suma.workforce.WorkforceDtos.Roster;
import com.suma.workforce.WorkforceDtos.ShiftType;
import com.suma.workforce.WorkforceDtos.ShiftTypeRequest;
import com.suma.workforce.WorkforceDtos.Entry;
import com.suma.workforce.WorkforceDtos.ValidationRow;
import com.suma.workforce.WorkforceDtos.AttendanceRow;
import com.suma.workforce.WorkforceDtos.CreateRosterRequest;
import com.suma.workforce.WorkforceDtos.CellChange;
import com.suma.workforce.WorkforceDtos.BulkUpdateRequest;
import com.suma.workforce.WorkforceDtos.Configuration;
import com.suma.workforce.WorkforceDtos.ConfigurationRequest;
import com.suma.workforce.WorkforceDtos.GenerationResult;
import com.suma.workforce.WorkforceDtos.Requirement;
import com.suma.workforce.WorkforceDtos.RequirementRequest;
import com.suma.workforce.WorkforceDtos.RosterEmployee;
import com.suma.workforce.WorkforceDtos.ActionRequest;
import com.suma.workforce.WorkforceDtos.EmployeeSelfEntry;
import com.suma.workforce.WorkforceDtos.RosterRequestRequest;
import com.suma.workforce.WorkforceDtos.RosterRequestView;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.UUID;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/workforce")
public class WorkforceController {
    private final WorkforcePlanningService service;

    public WorkforceController(WorkforcePlanningService service) {
        this.service = service;
    }

    @GetMapping("/projects")
    @PreAuthorize("hasAuthority('PROJECT_READ')")
    public List<ProjectOption> projects() {
        return service.projects();
    }

    @GetMapping("/projects/{projectId}/rosters")
    @PreAuthorize("hasAuthority('PROJECT_READ')")
    public List<Roster> rosters(@PathVariable UUID projectId) {
        return service.rosters(projectId);
    }

    @GetMapping("/projects/{projectId}/employees")
    @PreAuthorize("hasAuthority('PROJECT_READ')")
    public List<RosterEmployee> employees(@PathVariable UUID projectId) {
        return service.projectEmployees(projectId);
    }

    @GetMapping("/projects/{projectId}/requirements")
    @PreAuthorize("hasAuthority('PROJECT_READ')")
    public List<Requirement> requirements(@PathVariable UUID projectId) {
        return service.requirements(projectId);
    }

    @PutMapping("/projects/{projectId}/requirements")
    @PreAuthorize("hasAuthority('PROJECT_WRITE')")
    public Requirement saveRequirement(@PathVariable UUID projectId, @Valid @RequestBody RequirementRequest request) {
        return service.saveRequirement(projectId, request);
    }

    @PostMapping("/rosters")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PROJECT_WRITE')")
    public Roster createRoster(@Valid @RequestBody CreateRosterRequest request) {
        return service.createRoster(request);
    }

    @GetMapping("/rosters/{rosterId}")
    @PreAuthorize("hasAuthority('PROJECT_READ')")
    public Roster roster(@PathVariable UUID rosterId) {
        return service.getRoster(rosterId);
    }

    @DeleteMapping("/rosters/{rosterId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('PROJECT_WRITE')")
    public void deleteRoster(@PathVariable UUID rosterId) {
        service.deleteRoster(rosterId);
    }

    @PostMapping("/rosters/import")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PROJECT_WRITE')")
    public ImportResult importRoster(@RequestParam UUID projectId, @RequestParam String period,
                                     @RequestParam("file") MultipartFile file) {
        return service.importRoster(projectId, period, file);
    }

    @GetMapping("/rosters/{rosterId}/entries")
    @PreAuthorize("hasAuthority('PROJECT_READ')")
    public List<Entry> entries(@PathVariable UUID rosterId) {
        return service.entries(rosterId);
    }

    @GetMapping("/rosters/{rosterId}/validation")
    @PreAuthorize("hasAuthority('PROJECT_READ')")
    public List<ValidationRow> validation(@PathVariable UUID rosterId) {
        return service.validate(rosterId);
    }

    @PutMapping("/rosters/{rosterId}/cells")
    @PreAuthorize("hasAuthority('PROJECT_WRITE')")
    public Entry updateCell(@PathVariable UUID rosterId, @Valid @RequestBody CellChange request) {
        return service.updateCell(rosterId, request);
    }

    @PutMapping("/rosters/{rosterId}/cells/bulk")
    @PreAuthorize("hasAuthority('PROJECT_WRITE')")
    public List<Entry> updateCells(@PathVariable UUID rosterId, @Valid @RequestBody BulkUpdateRequest request) {
        return service.updateCells(rosterId, request);
    }

    @PostMapping("/rosters/{rosterId}/generate")
    @PreAuthorize("hasAuthority('PROJECT_WRITE')")
    public GenerationResult generate(@PathVariable UUID rosterId) {
        return service.generate(rosterId);
    }

    @PostMapping("/rosters/{rosterId}/submit")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('PROJECT_WRITE')")
    public void submit(@PathVariable UUID rosterId) {
        service.submit(rosterId);
    }

    @PostMapping("/rosters/{rosterId}/approve")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('PROJECT_WRITE')")
    public void approve(@PathVariable UUID rosterId, @Valid @RequestBody ActionRequest request) {
        service.approve(rosterId, true, request.reason());
    }

    @PostMapping("/rosters/{rosterId}/reject")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('PROJECT_WRITE')")
    public void reject(@PathVariable UUID rosterId, @Valid @RequestBody ActionRequest request) {
        service.approve(rosterId, false, request.reason());
    }

    @GetMapping("/rosters/{rosterId}/history")
    @PreAuthorize("hasAuthority('PROJECT_READ')")
    public List<Map<String, Object>> history(@PathVariable UUID rosterId) {
        return service.history(rosterId);
    }

    @GetMapping("/my-roster")
    @PreAuthorize("hasAuthority('ATTENDANCE_SELF')")
    public List<EmployeeSelfEntry> myRoster() {
        return service.myRoster();
    }

    @GetMapping("/requests/me")
    @PreAuthorize("hasAuthority('ATTENDANCE_SELF')")
    public List<RosterRequestView> myRosterRequests() {
        return service.myRosterRequests();
    }

    @PostMapping("/requests")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('ATTENDANCE_SELF')")
    public RosterRequestView requestRosterChange(@Valid @RequestBody RosterRequestRequest request) {
        return service.requestRosterChange(request);
    }

    @GetMapping("/requests/pending")
    @PreAuthorize("hasAuthority('PROJECT_WRITE')")
    public List<RosterRequestView> pendingRosterRequests() {
        return service.pendingRosterRequests();
    }

    @PostMapping("/requests/{requestId}/{decision}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('PROJECT_WRITE')")
    public void decideRosterRequest(@PathVariable UUID requestId, @PathVariable String decision,
                                    @Valid @RequestBody ActionRequest request) {
        if (!"approve".equalsIgnoreCase(decision) && !"reject".equalsIgnoreCase(decision)) {
            throw com.suma.common.ApiException.badRequest("Decision must be approve or reject");
        }
        service.decideRosterRequest(requestId, "approve".equalsIgnoreCase(decision), request.reason());
    }

    @PostMapping("/rosters/{rosterId}/publish")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('PROJECT_WRITE')")
    public void publish(@PathVariable UUID rosterId) {
        service.publish(rosterId);
    }

    @GetMapping("/rosters/{rosterId}/attendance")
    @PreAuthorize("hasAuthority('ATTENDANCE_REPORT_VIEW')")
    public List<AttendanceRow> attendance(@PathVariable UUID rosterId) {
        return service.attendance(rosterId);
    }

    @GetMapping("/shift-types")
    @PreAuthorize("hasAuthority('PROJECT_READ')")
    public List<ShiftType> shiftTypes() {
        return service.shiftTypes();
    }

    @PutMapping("/shift-types")
    @PreAuthorize("hasAuthority('PROJECT_WRITE')")
    public ShiftType saveShiftType(@Valid @RequestBody ShiftTypeRequest request) {
        return service.saveShiftType(request);
    }

    @PutMapping("/shift-types/{originalCode}")
    @PreAuthorize("hasAuthority('PROJECT_WRITE')")
    public ShiftType renameShiftType(@PathVariable String originalCode, @Valid @RequestBody ShiftTypeRequest request) {
        return service.renameShiftType(originalCode, request);
    }

    @DeleteMapping("/shift-types/{code}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('PROJECT_WRITE')")
    public void deleteShiftType(@PathVariable String code) {
        service.deleteShiftType(code);
    }


    @GetMapping("/configuration")
    @PreAuthorize("hasAuthority('SETTINGS_MANAGE')")
    public Configuration configuration() {
        return service.configuration();
    }

    @PutMapping("/configuration")
    @PreAuthorize("hasAuthority('SETTINGS_MANAGE')")
    public Configuration saveConfiguration(@Valid @RequestBody ConfigurationRequest request) {
        return service.saveConfiguration(request);
    }
}
