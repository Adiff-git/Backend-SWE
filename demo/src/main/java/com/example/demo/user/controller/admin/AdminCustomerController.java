package com.example.demo.user.controller.admin;

import com.example.demo.common.identity.CurrentUserIdProvider;
import com.example.demo.user.dto.request.CustomerReactivation;
import com.example.demo.user.dto.request.CustomerSuspension;
import com.example.demo.user.dto.response.AdminCustomerResponse.Detail;
import com.example.demo.user.dto.response.AdminCustomerResponse.Page;
import com.example.demo.user.service.AdminCustomerService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/customers")
@RequiredArgsConstructor
public class AdminCustomerController {
    private static final String CACHE = "private, no-store";
    private final AdminCustomerService service;
    private final CurrentUserIdProvider identity;
    private final AdminCustomerRequestReader requests;

    @GetMapping
    public ResponseEntity<Page> list(HttpServletRequest request) {
        return ResponseEntity.ok().header("Cache-Control", CACHE).body(service.list(requests.filter(request)));
    }

    @GetMapping("/{customerId}")
    public ResponseEntity<Detail> detail(@PathVariable String customerId, HttpServletRequest request) {
        requests.noQuery(request);
        requests.noBody(request);
        return ResponseEntity.ok().header("Cache-Control", CACHE).body(service.detail(requests.id(customerId)));
    }

    @PatchMapping(value = "/{customerId}/status", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> updateStatus(@PathVariable String customerId, HttpServletRequest request) {
        long actor = identity.getCurrentUserId();
        long id = requests.id(customerId);
        switch (requests.status(request)) {
            case CustomerSuspension command -> service.suspend(actor, id, command);
            case CustomerReactivation command -> service.reactivate(actor, id, command);
        }
        return ResponseEntity.noContent().header("Cache-Control", CACHE).build();
    }
}
