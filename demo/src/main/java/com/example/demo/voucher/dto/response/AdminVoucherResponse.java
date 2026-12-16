package com.example.demo.voucher.dto.response;

import com.example.demo.voucher.dto.request.AdminVoucherDefinition;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import lombok.Value;

@Value
public class AdminVoucherResponse {
    public enum Status { DISABLED, SCHEDULED, EXPIRED, EXHAUSTED, ACTIVE }
    public enum Sort { NEWEST, OLDEST, CODE_ASC, CODE_DESC }

    long id;
    AdminVoucherDefinition definition;
    Status status;
    long redeemedCount;
    Long remainingGlobalUsage;
    long grantCount;

    @Value
    @Schema(name = "AdminVoucherPage")
    public static class Page {
        List<AdminVoucherResponse> items;
        int page;
        int size;
        long totalElements;
        long totalPages;
    }

    @Value
    public static class Grant {
        long voucherId;
        long walletEntitlementId;
    }
}
