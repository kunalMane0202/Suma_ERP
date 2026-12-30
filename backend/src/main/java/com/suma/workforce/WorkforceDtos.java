package com.suma.workforce;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class WorkforceDtos {
    private WorkforceDtos() {}

    public record ProjectOption(UUID id, String code, String name, String timezone) {}
    public record Roster(UUID id, UUID projectId, String period, String status, Instant createdAt, Instant publishedAt,
                         String name, LocalDate startDate, LocalDate endDate, String timezone, String creationMethod,
                         long lockVersion, int revision, UUID parentRosterId, String createdBy, String rejectedReason) {}
    public record Entry(UUID id, UUID rosterId, String employeeCode, String employeeName, String designation,
                        String projectRole, LocalDate day, String shift, String shiftName, String color,
                        LocalTime startTime, LocalTime endTime, long version, boolean locked, boolean approved) {}
    public enum ValidationSeverity { OK, WARNING, ERROR }
    public record ValidationRow(UUID id, String employeeCode, String employeeName, LocalDate day, String shift,
                                String result, ValidationSeverity severity) {}
    public record AttendanceRow(String employeeCode, String employeeName, LocalDate day, String shift,
                                LocalDateTime actualCheckIn, LocalDateTime actualCheckOut, String result) {}
    public record ImportResult(UUID id, List<ValidationRow> issues) {}
    public record CreateRosterRequest(@NotNull UUID projectId, @NotBlank @Size(max = 160) String name,
                                      @NotNull LocalDate startDate, @NotNull LocalDate endDate,
                                      @Size(max = 60) String timezone,
                                      @Pattern(regexp = "^(MANUAL|BLANK|DUPLICATE|TEMPLATE|AUTO)$") String creationMethod,
                                      UUID sourceRosterId, UUID templateId) {}
    public record CellChange(@NotNull UUID entryId, @NotNull Long expectedVersion, String shift, String reason) {}
    public record BulkCellChange(@NotNull UUID entryId, @NotNull Long expectedVersion, String shift) {}
    public record BulkUpdateRequest(@NotNull List<BulkCellChange> cells, String reason) {}
    public record SwapCellsRequest(@NotNull UUID firstEntryId, @NotNull Long firstExpectedVersion,
                                   @NotNull UUID secondEntryId, @NotNull Long secondExpectedVersion,
                                   @NotBlank String reason) {}
    public record Configuration(String defaultTimezone, int maxConsecutiveDays, double maxWeeklyHours,
                                double minRestHours, boolean approvalRequired, int autosaveSeconds,
                                boolean notificationsEnabled, boolean nightRotationEnabled) {}
    public record ConfigurationRequest(@NotBlank String defaultTimezone, int maxConsecutiveDays,
                                       double maxWeeklyHours, double minRestHours, boolean approvalRequired,
                                       int autosaveSeconds, boolean notificationsEnabled, boolean nightRotationEnabled) {}
    public record Requirement(String shiftCode, int minStaff, boolean requireTeamLeader, String requiredSkill) {}
    public record RequirementRequest(@NotBlank String shiftCode, int minStaff, boolean requireTeamLeader,
                                     String requiredSkill) {}
    public record Template(UUID id, UUID projectId, String name) {}
    public record TemplateRequest(@NotBlank @Size(max = 120) String name) {}
    public record ActionRequest(@NotBlank @Size(max = 500) String reason) {}
    public record GenerationResult(int assigned, List<String> shortages, int warningAssignments) {}
    public record EmployeeSelfEntry(UUID rosterId, String projectName, String rosterName, Entry entry) {}
    public record RosterRequestRequest(@NotNull UUID rosterId,
                                       @NotNull @Pattern(regexp = "^(SWAP|AVAILABILITY|CORRECTION)$") String requestType,
                                       UUID targetUserId, UUID entryId, String requestedShift,
                                       LocalDate requestedDate, @NotBlank @Size(max = 500) String reason) {}
    public record RosterRequestView(UUID id, UUID rosterId, String requestType, String status,
                                    String reason, LocalDate requestedDate, String requestedShift,
                                    UUID targetUserId, Instant createdAt) {}
    public record ShiftType(String code, String name, LocalTime startTime, LocalTime endTime, String color,
                            String requiredSkill, boolean active, boolean custom) {}
    public record ShiftTypeRequest(
            @NotBlank @Size(max = 20) @Pattern(regexp = "^[A-Za-z0-9_-]+$") String code,
            LocalTime startTime,
            LocalTime endTime,
            boolean active,
            @Size(max = 100) String name,
            @Pattern(regexp = "^#[0-9A-Fa-f]{6}$") String color,
            String requiredSkill,
            boolean custom) {}
    public record RosterEmployee(String employeeCode, String fullName, String designation, String projectRole) {}
}
