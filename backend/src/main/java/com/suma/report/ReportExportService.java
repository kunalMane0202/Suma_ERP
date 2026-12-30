package com.suma.report;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;

@Service
public class ReportExportService {
    public record Export(byte[] content, String filename, String contentType) {}

    public Export export(OperationalReportService.Report report, String format) throws IOException {
        String base = "report-" + report.type() + "-" + report.from() + "_" + report.to();
        if ("xlsx".equals(format)) {
            try (var workbook = new XSSFWorkbook(); var out = new ByteArrayOutputStream()) {
                Sheet sheet = workbook.createSheet(report.title());
                Row header = sheet.createRow(0);
                for (int i = 0; i < report.columns().size(); i++) header.createCell(i).setCellValue(report.columns().get(i));
                int rowNumber = 1;
                for (var values : report.rows()) {
                    Row row = sheet.createRow(rowNumber++);
                    for (int i = 0; i < report.columns().size(); i++) {
                        Object value = values.get(report.columns().get(i));
                        if (value instanceof Number number) row.createCell(i).setCellValue(number.doubleValue());
                        else row.createCell(i).setCellValue(value == null ? "" : value.toString());
                    }
                }
                workbook.write(out);
                return new Export(out.toByteArray(), base + ".xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            }
        }
        try (var out = new ByteArrayOutputStream(); var writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
             var printer = new CSVPrinter(writer, CSVFormat.DEFAULT.builder().setHeader(report.columns().toArray(String[]::new)).build())) {
            for (var row : report.rows()) {
                printer.printRecord(report.columns().stream().map(column -> {
                    Object value = row.get(column);
                    String text = value == null ? "" : value.toString();
                    return value instanceof Number ? text : com.suma.common.SpreadsheetSafety.cell(text);
                }).toList());
            }
            printer.flush();
            return new Export(out.toByteArray(), base + ".csv", "text/csv");
        }
    }
}
