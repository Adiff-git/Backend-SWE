package com.example.demo.order.controller.admin;

import com.example.demo.order.dto.response.AdminSalesOverview;
import com.example.demo.order.service.impl.AdminSalesService;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class AdminSalesController {
    private final AdminSalesRequestReader reader;
    private final AdminSalesService service;
    private final Clock clock;

    @GetMapping("/api/admin/sales/overview")
    public ResponseEntity<AdminSalesOverview> overview(HttpServletRequest request) {
        var asOf = clock.instant().truncatedTo(ChronoUnit.MICROS);
        return ResponseEntity.ok().header("Cache-Control", "private, no-store")
                .body(service.overview(reader.read(request, asOf), asOf));
    }
}
