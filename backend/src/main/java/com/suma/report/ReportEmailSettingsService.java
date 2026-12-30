package com.suma.report;

import com.suma.common.ApiException;
import com.suma.settings.SettingsService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

@Service
public class ReportEmailSettingsService {
    private static final Pattern EMAIL = Pattern.compile("^[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+$");
    private static final List<String> FREQUENCIES = List.of("OFF", "DAILY", "WEEKLY", "MONTHLY");
    private static final List<String> REPORT_TYPES = List.of("productivity", "sla", "pending", "ageing", "client", "project", "team", "daily", "weekly", "monthly");
    private static final int MAX_RECIPIENTS = 20;

    private final SettingsService settings;

    public ReportEmailSettingsService(SettingsService settings) {
        this.settings = settings;
    }

    public record Config(String recipients, String frequency, int hourUtc, String reportType) {}

    public Config get() {
        return new Config(settings.get("reports.email.recipients", ""),
                settings.get("reports.email.frequency", "OFF").toUpperCase(Locale.ROOT),
                Integer.parseInt(settings.get("reports.email.hour_utc", "8")),
                settings.get("reports.email.report_type", "daily"));
    }

    @Transactional
    public Config update(String recipients, String frequency, int hourUtc, String reportType) {
        List<String> parsedRecipients = parseRecipients(recipients);
        String normalizedFrequency = frequency == null ? "" : frequency.trim().toUpperCase(Locale.ROOT);
        if (!FREQUENCIES.contains(normalizedFrequency)) {
            throw ApiException.badRequest("Report email frequency must be OFF, DAILY, WEEKLY, or MONTHLY");
        }
        String normalizedReportType = reportType == null ? "" : reportType.trim().toLowerCase(Locale.ROOT);
        if (!REPORT_TYPES.contains(normalizedReportType)) {
            throw ApiException.badRequest("Select a valid operational report type");
        }
        if (hourUtc < 0 || hourUtc > 23) {
            throw ApiException.badRequest("Report email hour must be between 0 and 23 UTC");
        }
        if (!"OFF".equals(normalizedFrequency) && parsedRecipients.isEmpty()) {
            throw ApiException.badRequest("Add at least one recipient before enabling scheduled reports");
        }

        String savedRecipients = String.join(", ", parsedRecipients);
        settings.update("reports.email.recipients", savedRecipients);
        settings.update("reports.email.frequency", normalizedFrequency);
        settings.update("reports.email.hour_utc", String.valueOf(hourUtc));
        settings.update("reports.email.report_type", normalizedReportType);
        return get();
    }

    public List<String> recipientsForSend(String requestedRecipients) {
        String source = requestedRecipients == null || requestedRecipients.isBlank() ? get().recipients() : requestedRecipients;
        List<String> recipients = parseRecipients(source);
        if (recipients.isEmpty()) {
            throw ApiException.badRequest("Enter report recipients or configure default recipients in System settings");
        }
        return recipients;
    }

    static List<String> parseRecipients(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        Map<String, String> unique = new LinkedHashMap<>();
        for (String item : raw.split("[,;\\r\\n]+")) {
            String address = item.trim();
            if (address.isEmpty()) continue;
            if (address.length() > 200 || !EMAIL.matcher(address).matches()) {
                throw ApiException.badRequest("Invalid report email address: " + address);
            }
            unique.putIfAbsent(address.toLowerCase(Locale.ROOT), address);
            if (unique.size() > MAX_RECIPIENTS) {
                throw ApiException.badRequest("A report can be sent to at most " + MAX_RECIPIENTS + " recipients");
            }
        }
        return new ArrayList<>(unique.values());
    }
}
