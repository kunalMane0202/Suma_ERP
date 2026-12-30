package com.suma.report;

import com.suma.attendance.AttendanceSettingsService;
import com.suma.notification.NotificationService;
import com.suma.security.AuthUser;
import com.suma.settings.SettingsService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.UUID;

@Service
public class ReportEmailService {
    private final OperationalReportService reports;
    private final ReportExportService exporter;
    private final ReportEmailSettingsService settings;
    private final AttendanceSettingsService attendanceSettings;
    private final NotificationService notifications;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public ReportEmailService(OperationalReportService reports, ReportExportService exporter, ReportEmailSettingsService settings,
                              AttendanceSettingsService attendanceSettings, NotificationService notifications, JdbcTemplate jdbc, Clock clock) {
        this.reports = reports;
        this.exporter = exporter;
        this.settings = settings;
        this.attendanceSettings = attendanceSettings;
        this.notifications = notifications;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public record QueueResult(int queued, String attachmentName) {}
    record Period(LocalDate from, LocalDate to, LocalDate key) {}

    @Transactional
    public QueueResult queueManual(AuthUser caller, String type, LocalDate from, LocalDate to, UUID projectId, String requestedRecipients)
            throws IOException {
        List<String> recipients = settings.recipientsForSend(requestedRecipients);
        var report = reports.run(caller, type, from, to, projectId, null, null);
        return queue(report, recipients, "manual");
    }

    /** Queues at most one report per period, even when the hourly scheduler runs on multiple nodes. */
    @Transactional
    public int runScheduled() {
        ReportEmailSettingsService.Config config = settings.get();
        if ("OFF".equals(config.frequency())) return 0;
        var recipients = settings.recipientsForSend(null);
        var now = Instant.now(clock).atZone(ZoneOffset.UTC);
        if (now.getHour() < config.hourUtc()) return 0;

        Period period = periodFor(config.frequency(), now.toLocalDate());
        int inserted = jdbc.update("""
                insert into report_email_runs (report_type, frequency, period_start, queued_at)
                values (?, ?, ?, ?)
                on conflict (report_type, frequency, period_start) do nothing
                """, config.reportType(), config.frequency(), period.key(), Timestamp.from(Instant.now(clock)));
        if (inserted == 0) return 0;

        var report = reports.runForOrganization(config.reportType(), period.from(), period.to());
        try {
            queue(report, recipients, "scheduled");
            return recipients.size();
        } catch (IOException e) {
            throw new IllegalStateException("Could not export scheduled operational report", e);
        }
    }

    static Period periodFor(String frequency, LocalDate today) {
        return switch (frequency) {
            case "DAILY" -> {
                LocalDate yesterday = today.minusDays(1);
                yield new Period(yesterday, yesterday, yesterday);
            }
            case "WEEKLY" -> {
                LocalDate thisMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
                LocalDate lastMonday = thisMonday.minusWeeks(1);
                yield new Period(lastMonday, lastMonday.plusDays(6), lastMonday);
            }
            case "MONTHLY" -> {
                YearMonth previousMonth = YearMonth.from(today).minusMonths(1);
                yield new Period(previousMonth.atDay(1), previousMonth.atEndOfMonth(), previousMonth.atDay(1));
            }
            default -> throw new IllegalArgumentException("Unsupported scheduled report frequency " + frequency);
        };
    }

    private QueueResult queue(OperationalReportService.Report report, List<String> recipients, String trigger) throws IOException {
        var attachment = exporter.export(report, "xlsx");
        String subject = "Report: " + report.title() + " (" + report.from() + " to " + report.to() + ")";
        String body = "Attached is the " + report.title() + " report for " + report.from() + " to " + report.to()
                + ".\n\nRequested " + trigger + " by SUMA Tracking Tool.";
        String relatedId = report.type() + ":" + report.from() + ":" + report.to();
        int maxAttempts = attendanceSettings.global().getEmailMaxAttempts();
        for (String recipient : recipients) {
            notifications.enqueueEmail(recipient, subject, body, attachment.filename(), attachment.contentType(), attachment.content(),
                    "OPERATIONAL_REPORT", relatedId, maxAttempts);
        }
        return new QueueResult(recipients.size(), attachment.filename());
    }
}
