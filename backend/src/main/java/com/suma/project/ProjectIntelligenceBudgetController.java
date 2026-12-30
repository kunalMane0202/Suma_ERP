package com.suma.project;

import com.suma.project.ProjectIntelligenceBudgetDtos.Budget;
import com.suma.project.ProjectIntelligenceBudgetDtos.Version;
import com.suma.project.ProjectIntelligenceBudgetDtos.Workspace;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/projects/{projectId}/intelligence/budget")
public class ProjectIntelligenceBudgetController {
    private final ProjectIntelligenceBudgetService service;

    public ProjectIntelligenceBudgetController(ProjectIntelligenceBudgetService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('PROJECT_READ')")
    public Workspace workspace(@PathVariable UUID projectId) {
        return service.workspace(projectId);
    }

    @GetMapping("/versions/{version}")
    @PreAuthorize("hasAuthority('PROJECT_READ')")
    public Version version(@PathVariable UUID projectId, @PathVariable @Min(1) int version) {
        return service.version(projectId, version);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PROJECT_WRITE')")
    public Version save(@PathVariable UUID projectId, @Valid @RequestBody Budget budget) {
        return service.save(projectId, budget);
    }
}
