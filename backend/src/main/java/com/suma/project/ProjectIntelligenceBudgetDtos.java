package com.suma.project;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public final class ProjectIntelligenceBudgetDtos {
    private ProjectIntelligenceBudgetDtos() {}

    public record Line(@NotBlank @Size(max = 64) String id,
                       @NotBlank @Size(max = 200) String label,
                       @NotNull @DecimalMin("0") @DecimalMax("1000000000") @Digits(integer = 10, fraction = 4) BigDecimal quantity,
                       @NotNull @DecimalMin("0") @DecimalMax("1000000000") @Digits(integer = 10, fraction = 4) BigDecimal rate,
                       @NotNull @DecimalMin("0") @DecimalMax("1000000000") @Digits(integer = 10, fraction = 4) BigDecimal actual,
                       @NotNull Boolean included) {}

    public record Budget(@NotNull @Size(min = 1, max = 100) List<@Valid Line> lines,
                         @NotNull @DecimalMin("0") @DecimalMax("1000000000") @Digits(integer = 10, fraction = 2) BigDecimal revenue,
                         @NotNull @Min(1) @Max(120) Integer months,
                         @NotNull @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal reserve,
                         @NotNull @Size(min = 5, max = 5) List<@NotNull @DecimalMin("0") @DecimalMax("1000000000") @Digits(integer = 10, fraction = 2) BigDecimal> awards) {}

    public record VersionSummary(int version, Instant createdAt, String createdByName) {}
    public record Version(int version, Budget budget, Instant createdAt, String createdByName) {}
    public record Workspace(Version current, List<VersionSummary> history) {}
}
