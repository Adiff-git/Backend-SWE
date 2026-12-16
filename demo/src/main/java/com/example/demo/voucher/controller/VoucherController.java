package com.example.demo.voucher.controller;
import com.example.demo.cart.service.CartVoucherService;
import com.example.demo.common.identity.CurrentUserIdProvider;
import com.example.demo.voucher.dto.response.VoucherWalletPage;
import com.example.demo.voucher.dto.response.VoucherWalletDetail;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
@RestController @RequestMapping("/api/me/vouchers") @RequiredArgsConstructor
public class VoucherController {
    private final CartVoucherService service;private final CurrentUserIdProvider identity;private final VoucherRequestReader reader;
    @GetMapping public VoucherWalletPage getWalletPage(HttpServletRequest request) {
        int[] page=reader.readPage(request);return service.getWalletPage(identity.getCurrentUserId(),page[0],page[1]);
    }
    @io.swagger.v3.oas.annotations.Operation(summary = "Add a voucher to the wallet by entering its code",
            description = "The code is trimmed and matched case-insensitively. Returns 201 when the voucher is added and 200 when it is already in the wallet. Unknown, non-claimable, inactive, expired or exhausted codes all return 422 VOUCHER_CODE_INVALID. Attempts are rate-limited per customer (429 with Retry-After).",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @io.swagger.v3.oas.annotations.media.Content(
                    mediaType = "application/json", schema = @io.swagger.v3.oas.annotations.media.Schema(implementation = ClaimRequest.class),
                    examples = @io.swagger.v3.oas.annotations.media.ExampleObject(value = "{\"code\":\"welcome10\"}"))))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "Voucher added to the wallet")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Voucher was already in the wallet")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Malformed request")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "VOUCHER_ALREADY_USED")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "422", description = "VOUCHER_CODE_INVALID")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "429", description = "VOUCHER_CODE_RATE_LIMITED")
    @org.springframework.web.bind.annotation.PostMapping("/claims")
    public org.springframework.http.ResponseEntity<VoucherWalletDetail> claimByCode(@io.swagger.v3.oas.annotations.Parameter(hidden = true) @org.springframework.web.bind.annotation.RequestBody(required = false) byte[] body,HttpServletRequest request) {
        var claimed=service.claimVoucherCode(identity.getCurrentUserId(),reader.readClaimCode(request,body));
        return org.springframework.http.ResponseEntity.status(claimed.created() ? 201 : 200).body(claimed.voucher());
    }
    public record ClaimRequest(String code) {}
    @GetMapping("/{walletEntitlementId}") public VoucherWalletDetail getWalletEntitlement(@PathVariable String walletEntitlementId,HttpServletRequest request) {
        return service.getWalletEntitlement(identity.getCurrentUserId(),reader.readDetail(request,walletEntitlementId));
    }
}
