package com.example.demo.voucher.controller;

import com.example.demo.voucher.dto.request.AdminVoucherFields;
import com.example.demo.voucher.dto.response.AdminVoucherResponse;
import com.example.demo.voucher.dto.response.AdminVoucherResponse.Sort;
import com.example.demo.voucher.dto.response.AdminVoucherResponse.Status;
import com.example.demo.voucher.entity.VoucherDiscountType;
import com.example.demo.voucher.service.AdminVoucherService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import jakarta.servlet.http.HttpServletRequest;

@RestController
@RequestMapping("/api/admin/vouchers")
@RequiredArgsConstructor
@io.swagger.v3.oas.annotations.security.SecurityRequirement(name = "bearerAuth")
public class AdminVoucherController {
    private final AdminVoucherService service;
    private final AdminVoucherFields fields;

    @Operation(summary = "Create an order-wide voucher", requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(
            required = true, content = @Content(schema = @Schema(implementation =
                    com.example.demo.voucher.dto.request.AdminVoucherDefinition.class), examples = @ExampleObject(value = """
                    {"code":"WELCOME","title":"Welcome","discountType":"PERCENTAGE","discountValue":10,
                     "minimumSubtotal":100000,"maximumDiscount":50000,"enabled":true,"claimableByCode":true}
                    """))))
    @ApiResponse(responseCode = "201", description = "Voucher created")
    @ApiResponse(responseCode = "400", description = "Invalid voucher definition")
    @ApiResponse(responseCode = "409", description = "Duplicate voucher code")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AdminVoucherResponse create(@RequestBody byte[] body, HttpServletRequest request) {
        return service.create(fields.body(body, request.getContentType()));
    }

    @Operation(summary = "List vouchers and usage")
    @GetMapping
    public AdminVoucherResponse.Page list(@RequestParam(required = false) String q,
            @RequestParam(required = false) VoucherDiscountType type, @RequestParam(required = false) Status status,
            @RequestParam(defaultValue = "NEWEST") Sort sort, @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "Page size from 1 to 100") @RequestParam(defaultValue = "20") int size) {
        return service.list(q, type, status, sort, page, size);
    }

    @Operation(summary = "Read a voucher and its usage")
    @ApiResponse(responseCode = "404", description = "Voucher not found")
    @GetMapping("/{id}")
    public AdminVoucherResponse detail(@PathVariable long id) {
        return service.detail(id);
    }

    @Operation(summary = "Update voucher fields",
            description = "Omitted fields are preserved. After issuance or redemption only title, description and claimableByCode are editable.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(type = "object"), examples = @ExampleObject(value = "{\"title\":\"Updated title\"}"))))
    @ApiResponse(responseCode = "400", description = "Invalid voucher fields")
    @ApiResponse(responseCode = "404", description = "Voucher not found")
    @ApiResponse(responseCode = "409", description = "Duplicate code or lifecycle conflict")
    @PatchMapping("/{id}")
    public AdminVoucherResponse update(@PathVariable long id, @RequestBody byte[] body, HttpServletRequest request) {
        return service.update(id, fields.body(body, request.getContentType()));
    }

    @Operation(summary = "Activate or deactivate a voucher",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = StatusRequest.class),
                            examples = @ExampleObject(value = "{\"enabled\":false}"))))
    @ApiResponse(responseCode = "409", description = "Expired or exhausted voucher cannot be reactivated")
    @PatchMapping("/{id}/status")
    public AdminVoucherResponse changeStatus(@PathVariable long id, @RequestBody byte[] body, HttpServletRequest request) {
        return service.changeStatus(id, fields.enabled(fields.body(body, request.getContentType())));
    }

    @Operation(summary = "Issue one voucher entitlement directly to a customer",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = GrantRequest.class),
                            examples = @ExampleObject(value = "{\"customerId\":42}"))))
    @ApiResponse(responseCode = "201", description = "Wallet entitlement created")
    @ApiResponse(responseCode = "404", description = "Voucher or customer not found")
    @ApiResponse(responseCode = "409", description = "Unavailable voucher, inactive customer or duplicate grant")
    @PostMapping("/{id}/grants")
    @ResponseStatus(HttpStatus.CREATED)
    public AdminVoucherResponse.Grant issue(@PathVariable long id, @RequestBody byte[] body, HttpServletRequest request) {
        return service.issue(id, fields.customer(fields.body(body, request.getContentType())));
    }
    public record StatusRequest(boolean enabled) {}
    public record GrantRequest(@jakarta.validation.constraints.Positive long customerId) {}
}
