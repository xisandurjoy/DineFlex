package com.dineflex.dineflex.controller;

import com.dineflex.dineflex.service.QueueReports;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

@Controller
@RequestMapping("/ops/reports")
public class QueueReportPages {
    private final QueueReports reports;

    public QueueReportPages(QueueReports reports) {
        this.reports = reports;
    }

    @GetMapping
    String index(@RequestParam(defaultValue = "TODAY") QueueReports.Period period,
                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate start,
                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate end,
                 @RequestAttribute(name = "localDemoAccess", required = false) Boolean localDemo, Model model) {
        var result = reports.generate(period, start, end);
        model.addAttribute("restaurant", result.restaurant());
        model.addAttribute("localDemoAccess", localDemo);
        model.addAttribute("reportRange", result.range());
        model.addAttribute("report", result.report());
        model.addAttribute("period", period);
        model.addAttribute("periods", QueueReports.Period.values());
        return "serial/reports";
    }

    @GetMapping("/export.csv")
    ResponseEntity<byte[]> export(@RequestParam(defaultValue = "TODAY") QueueReports.Period period,
                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate start,
                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate end) {
        var result = reports.generate(period, start, end);
        var range = result.range();
        var report = result.report();
        var csv = new StringBuilder("section,key,groups,guests,average_wait_minutes,value\r\n");
        metric(csv, "start_date", range.start());
        metric(csv, "end_date", range.end());
        metric(csv, "registered_groups", report.groups());
        metric(csv, "registered_guests", report.guests());
        metric(csv, "completed_groups", report.completed());
        metric(csv, "currently_waiting_groups", report.waiting());
        metric(csv, "skipped_groups", report.skipped());
        metric(csv, "cancelled_groups", report.cancelled());
        metric(csv, "qr_registrations", report.qr());
        metric(csv, "manual_registrations", report.manual());
        metric(csv, "unknown_registration_source", report.unknown());
        metric(csv, "average_wait_minutes", decimal(report.averageWait()));
        metric(csv, "longest_wait_minutes", decimal(report.longestWait()));
        metric(csv, "completion_rate_percent", decimal(report.completionRate()));
        metric(csv, "cancellation_rate_percent", decimal(report.cancellationRate()));
        report.peakHours().forEach(hour -> metric(csv, "peak_hour", hour));
        points(csv, "hour", report.hours());
        points(csv, "business_day", report.days());
        points(csv, "group_size", report.groupSizes());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=queue-report-" + range.start() + "_" + range.end() + ".csv")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(csv.toString().getBytes(StandardCharsets.UTF_8));
    }

    private void metric(StringBuilder csv, String key, Object value) {
        csv.append("summary,").append(key).append(",,,,").append(value).append("\r\n");
    }

    private void points(StringBuilder csv, String section, List<QueueReports.Point> points) {
        for (var point : points) {
            csv.append(section).append(',').append(point.label()).append(',').append(point.groups()).append(',')
                    .append(point.guests()).append(',').append(decimal(point.averageWait())).append(",\r\n");
        }
    }

    private String decimal(Double value) {
        return value == null ? "" : String.format(Locale.ROOT, "%.1f", value);
    }
}
