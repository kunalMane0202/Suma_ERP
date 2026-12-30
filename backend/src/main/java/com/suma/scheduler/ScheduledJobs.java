package com.suma.scheduler;

import com.suma.attendance.AttendanceMaintenanceService;
import com.suma.attendance.AttendanceSettingsService;
import com.suma.attendance.MonthlyReportService;
import com.suma.notification.EmailDeliveryService;
import com.suma.report.ReportEmailService;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * All recurring jobs. ShedLock guarantees a single concurrent execution per job across instances; each job is
 * idempotent and derives its work from database state, so missed runs (e.g. during a restart) are caught up next time.
 */
@Component
@ConditionalOnProperty(name = "suma.scheduling-enabled", havingValue = "true", matchIfMissing = true)
public class ScheduledJobs {
    private final JobRunner runner;
    private final AttendanceMaintenanceService attendance;
    private final MonthlyReportService monthly;
    private final EmailDeliveryService email;
    private final ReportEmailService reportEmail;
    private final AttendanceSettingsService settings;
    private final RetentionService retention;
    private final com.suma.ticket.SlaMonitorService slaMonitor;
    private final com.suma.integration.IntegrationService integrations;
    private final com.suma.auth.TrustCenterService trust;

    public ScheduledJobs(JobRunner runner, AttendanceMaintenanceService attendance, MonthlyReportService monthly,
                         EmailDeliveryService email, ReportEmailService reportEmail, AttendanceSettingsService settings, RetentionService retention,
                         com.suma.ticket.SlaMonitorService slaMonitor, com.suma.integration.IntegrationService integrations,
                         com.suma.auth.TrustCenterService trust) {
        this.runner = runner;
        this.attendance = attendance;
        this.monthly = monthly;
        this.email = email;
        this.reportEmail = reportEmail;
        this.settings = settings;
        this.retention = retention;
        this.slaMonitor = slaMonitor;
        this.integrations = integrations;
        this.trust = trust;
    }

    @Scheduled(cron = "0 30 3 * * *", zone = "UTC")
    @SchedulerLock(name = "trust-center-retention", lockAtMostFor = "PT15M")
    public void trustRetention() {
        runner.run("trust-center-retention", () -> { trust.purgeExpired(); return 1; });
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 120_000)
    @SchedulerLock(name = "integration-sync", lockAtMostFor = "PT30M")
    public void integrationSync() {
        runner.run("integration-sync", integrations::syncDue);
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 40_000)
    @SchedulerLock(name = "sla-breach-detection", lockAtMostFor = "PT10M")
    public void slaBreaches() {
        runner.run("sla-breach-detection", slaMonitor::detectBreaches);
    }

    @Scheduled(cron = "0 40 * * * *", zone = "UTC")
    @SchedulerLock(name = "ticket-pending-reminders", lockAtMostFor = "PT30M")
    public void pendingReminders() {
        runner.run("ticket-pending-reminders", () -> slaMonitor.pendingReminders() + slaMonitor.autoClose());
    }

    @Scheduled(fixedDelay = 300_000, initialDelay = 60_000)
    @SchedulerLock(name = "attendance-reconciliation", lockAtMostFor = "PT10M")
    public void reconcile() {
        runner.run("attendance-reconciliation", attendance::reconcileSessions);
    }

    @Scheduled(fixedDelay = 120_000, initialDelay = 90_000)
    @SchedulerLock(name = "idle-processing", lockAtMostFor = "PT5M")
    public void idle() {
        runner.run("idle-processing", attendance::detectIdleFromHeartbeats);
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 45_000)
    @SchedulerLock(name = "break-reminders", lockAtMostFor = "PT5M")
    public void breakReminders() {
        runner.run("break-reminders", attendance::processBreakReminders);
    }

    @Scheduled(cron = "0 20 * * * *", zone = "UTC")
    @SchedulerLock(name = "daily-attendance-summary", lockAtMostFor = "PT30M")
    public void dailySummary() {
        runner.run("daily-attendance-summary", attendance::summariseYesterday);
    }

    @Scheduled(cron = "0 5 * * * *", zone = "UTC")
    @SchedulerLock(name = "monthly-attendance-report", lockAtMostFor = "PT30M")
    public void monthlyReport() {
        runner.run("monthly-attendance-report", monthly::runScheduledCycle);
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 30_000)
    @SchedulerLock(name = "email-delivery", lockAtMostFor = "PT10M")
    public void emailDelivery() {
        email.setBaseBackoff(Duration.ofMinutes(settings.global().getEmailRetryBackoffMinutes()));
        runner.run("email-delivery", () -> email.processDue(25));
    }

    @Scheduled(cron = "0 0 * * * *", zone = "UTC")
    @SchedulerLock(name = "operational-report-email", lockAtMostFor = "PT30M")
    public void operationalReportEmail() {
        runner.run("operational-report-email", reportEmail::runScheduled);
    }

    @Scheduled(cron = "0 15 3 * * *", zone = "UTC")
    @SchedulerLock(name = "retention-cleanup", lockAtMostFor = "PT1H")
    public void retentionCleanup() {
        runner.run("retention-cleanup", () -> attendance.retentionCleanup() + retention.cleanup());
    }
}
