package com.example.demo.order.controller.admin;

import com.example.demo.order.dto.response.AdminSalesOverview;
import com.example.demo.order.dto.response.AdminSalesStatistics;
import com.example.demo.order.service.impl.AdminSalesCsvExporter;
import com.example.demo.order.service.impl.AdminSalesService;
import com.example.demo.order.service.impl.AdminSalesStatisticsService;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class AdminSalesController {
    private final AdminSalesRequestReader reader;
    private final AdminSalesService service;
    private final AdminSalesStatisticsService statisticsService;
    private final AdminSalesCsvExporter csvExporter;
    private final Clock clock;

    @GetMapping("/api/admin/sales/overview")
    public ResponseEntity<AdminSalesOverview> overview(HttpServletRequest request) {
        var asOf = clock.instant().truncatedTo(ChronoUnit.MICROS);
        return ResponseEntity.ok().header("Cache-Control", "private, no-store")
                .body(service.overview(reader.read(request, asOf), asOf));
    }

    @GetMapping("/api/admin/sales/statistics")
    public ResponseEntity<AdminSalesStatistics> statistics(HttpServletRequest request) {
        var asOf = clock.instant().truncatedTo(ChronoUnit.MICROS);
        return ResponseEntity.ok().header("Cache-Control", "private, no-store")
                .body(statisticsService.statistics(reader.readStatistics(request, asOf), asOf));
    }

    @GetMapping(value = "/api/admin/sales/statistics/export", produces = "text/csv; charset=UTF-8")
    public ResponseEntity<byte[]> exportStatistics(HttpServletRequest request) {
        var asOf = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var parsed = reader.readStatistics(request, asOf);
        var stats = statisticsService.statistics(parsed, asOf);
        byte[] csv = csvExporter.export(stats);
        String filename = "sales-statistics-"
                + parsed.from().atZone(parsed.timezone()).toLocalDate()
                + "-to-"
                + parsed.to().minusNanos(1).atZone(parsed.timezone()).toLocalDate()
                + ".csv";
        return ResponseEntity.ok()
                .header("Cache-Control", "private, no-store")
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build().toString())
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .body(csv);
    }
}
