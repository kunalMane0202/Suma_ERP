package com.suma.report;

import com.suma.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/reports")
@Tag(name = "Reports & Analytics")
public class ReportController {
    private final OperationalReportService service;
    private final ReportExportService exporter;
    private final ReportEmailService email;

    public ReportController(OperationalReportService service, ReportExportService exporter, ReportEmailService email) {
        this.service = service;
        this.exporter = exporter;
        this.email = email;
    }

    @GetMapping("/{type}")
    @PreAuthorize("hasAuthority('REPORT_VIEW')")
    @Operation(summary = "type: productivity, sla, pending, ageing, client, project, team, daily, weekly, monthly")
    public OperationalReportService.Report run(@PathVariable String type,
                                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                               @RequestParam(required = false) UUID projectId, @RequestParam(required = false) UUID clientId,
                                               @RequestParam(required = false) UUID teamId) {
        return service.run(CurrentUser.get(), type, from, to, projectId, clientId, teamId);
    }

    @GetMapping("/{type}/export")
    @PreAuthorize("hasAuthority('REPORT_EXPORT')")
    public ResponseEntity<byte[]> export(@PathVariable String type, @RequestParam(defaultValue = "csv") String format,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                         @RequestParam(required = false) UUID projectId, @RequestParam(required = false) UUID clientId,
                                         @RequestParam(required = false) UUID teamId) throws IOException {
        var r = service.run(CurrentUser.get(), type, from, to, projectId, clientId, teamId);
        var export = exporter.export(r, format);
        return file(export.content(), export.filename(), export.contentType());
    }

    public record EmailRequest(@Size(max = 4000) String recipients, LocalDate from, LocalDate to, UUID projectId) {}

    @PostMapping("/{type}/email")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAuthority('REPORT_EXPORT')")
    public ReportEmailService.QueueResult email(@PathVariable String type, @Valid @RequestBody EmailRequest request) throws IOException {
        return email.queueManual(CurrentUser.get(), type, request.from(), request.to(), request.projectId(), request.recipients());
    }

    private static ResponseEntity<byte[]> file(byte[] content, String name, String type) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name).build().toString())
                .contentType(MediaType.parseMediaType(type)).body(content);
    }
}
