package com.workforce;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

public final class PlannerDtos {
    private PlannerDtos() {}

    public record ProjectView(long id, String name, String timezone, boolean active) {}
    public record ProjectRequest(@NotBlank @Size(max = 160) String name, @Size(max = 60) String timezone) {}
    public record AllocationRequest(@NotBlank String employeeId, LocalDate startDate, LocalDate endDate) {}
    public record AttendanceRequest(@NotBlank String employeeId, @NotNull LocalDate day,
                                    LocalDateTime checkIn, LocalDateTime checkOut) {}
    public record PresenceRequest(@NotBlank String eventType) {}
    public record EmployeeView(String id, String name, String email, String designation, String projectRole,
                               boolean active, List<String> skills, String username) {}
    public record EmployeeRequest(
            @NotBlank @Size(max = 40) @Pattern(regexp = "^[A-Za-z0-9_-]+$") String id,
            @NotBlank @Size(max = 120) String name,
            @NotBlank @Size(max = 200) String email,
            @Size(max = 120) String designation,
            @Size(max = 60) String projectRole,
            boolean active,
            List<@Size(max = 100) String> skills,
            @Size(max = 80) String username,
            @Size(min = 12, max = 200) String password) {}
    public record UserRequest(@NotBlank @Size(max = 80) String username,
                              @Size(min = 12, max = 200) String password,
                              @Pattern(regexp = "^(ADMIN|PLANNER|APPROVER|EMPLOYEE)$") String role,
                              String employeeId, boolean active) {}

    public record CreateRosterRequest(
            @NotNull Long projectId,
            @NotBlank @Size(max = 160) String name,
            @NotNull LocalDate startDate,
            @NotNull LocalDate endDate,
            @Size(max = 60) String timezone,
            @Pattern(regexp = "^(MANUAL|BLANK|DUPLICATE|IMPORT|RECURRING|TEMPLATE|AUTO)$") String creationMethod,
            Long sourceRosterId,
            Long templateId) {}

    public record RosterView(long id, long projectId, String projectName, String name, String period,
                             LocalDate startDate, LocalDate endDate, String timezone, String status,
                             String creationMethod, long lockVersion, int revision, Long parentRosterId,
                             String createdBy, String submittedBy, String approvedBy, String rejectedReason) {}
    public record EntryView(long id, long rosterId, String employeeId, String employeeName, String designation, String projectRole,
                            LocalDate day, String shift, String shiftName, String color, LocalTime startTime,
                            LocalTime endTime, long version, boolean locked, boolean approved) {}

    public record CellChange(@NotNull Long entryId, @NotNull Long expectedVersion, String shift,
                             Boolean locked, String reason) {}
    public record BulkCellChange(@NotNull Long entryId, @NotNull Long expectedVersion, String shift) {}
    public record BulkUpdateRequest(@NotNull List<BulkCellChange> cells, String reason) {}
    public record SwapCellsRequest(@NotNull Long firstEntryId, @NotNull Long firstExpectedVersion,
                                   @NotNull Long secondEntryId, @NotNull Long secondExpectedVersion,
                                   @NotBlank String reason) {}
    public record CellUpdateResult(EntryView entry, ValidationSummary validation) {}
    public record ShiftRequest(
            @NotBlank @Size(max = 20) @Pattern(regexp = "^[A-Za-z0-9_-]+$") String code,
            @NotBlank @Size(max = 100) String name,
            LocalTime startTime,
            LocalTime endTime,
            @NotBlank @Pattern(regexp = "^#[0-9A-Fa-f]{6}$") String color,
            @Size(max = 100) String requiredSkill,
            boolean active,
            boolean custom) {}
    public record ShiftView(String code, String name, LocalTime startTime, LocalTime endTime, String color,
                            String requiredSkill, boolean active, boolean custom) {}

    public record ValidationMessage(String severity, String code, String message, String employeeId,
                                    LocalDate day, Long entryId, String shift) {}
    public record ValidationSummary(long errors, long warnings, long information, List<ValidationMessage> messages) {}
    public record GenerateResult(int assigned, ValidationSummary validation) {}
    public record ActionRequest(@NotBlank @Size(max = 500) String reason) {}
    public record CreateTemplateRequest(@NotBlank @Size(max = 120) String name) {}
    public record TemplateView(long id, Long projectId, String name, String createdBy) {}
    public record RequirementRequest(@NotBlank String shiftCode, int minStaff, boolean requireTeamLeader,
                                     String requiredSkill) {}
    public record RequirementView(String shiftCode, int minStaff, boolean requireTeamLeader, String requiredSkill) {}
    public record ConfigurationView(String defaultTimezone, int maxConsecutiveDays, double maxWeeklyHours,
                                    double minRestHours, boolean approvalRequired, int autoSaveSeconds,
                                    boolean notificationsEnabled, boolean nightRotationEnabled) {}
    public record ConfigurationRequest(@NotBlank String defaultTimezone, int maxConsecutiveDays,
                                       double maxWeeklyHours, double minRestHours, boolean approvalRequired,
                                       int autoSaveSeconds, boolean notificationsEnabled, boolean nightRotationEnabled) {}
    public record LeaveRequest(@NotBlank String employeeId, @NotNull LocalDate startDate, @NotNull LocalDate endDate,
                               @NotBlank String leaveType, @NotBlank String reason) {}
    public record AvailabilityRequest(@NotBlank String employeeId, int dayOfWeek, boolean available,
                                      LocalTime availableFrom, LocalTime availableUntil, String preferredShift) {}
    public record RosterRequestRequest(@NotBlank String requestType, @NotBlank String reason, Long entryId,
                                       String targetEmployeeId, String requestedShift, LocalDate requestedDate) {}
    public record RosterRequestView(long id, long rosterId, String employeeId, String requestType,
                                    String targetEmployeeId, Long entryId, String requestedShift,
                                    LocalDate requestedDate, String reason, String status,
                                    String decidedBy, String decisionReason) {}
    public record NotificationView(long id, Long rosterId, String message, boolean read, String createdAt) {}
    public record AuditView(long id, String actorUsername, Long projectId, String action, String entityType,
                            String entityId, String previousValue, String newValue, String reason, String createdAt) {}
    public record ReportSummary(long rosterId, String name, String projectName, LocalDate startDate,
                                LocalDate endDate, long employees, long scheduledDays, long shiftCount,
                                Map<String, Long> coverage) {}
    public record ImportResult(RosterView roster, ValidationSummary validation, int importedRows) {}
}
