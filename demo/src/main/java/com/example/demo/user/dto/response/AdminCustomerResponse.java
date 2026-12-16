package com.example.demo.user.dto.response;

import com.example.demo.user.enums.AccountStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

public final class AdminCustomerResponse {
    private AdminCustomerResponse() {}

    @Schema(name = "AdminCustomerSummary")
    public record Summary(long id, String username, String displayName, String email,
            AccountStatus status, Instant joinedAt) {}

    @Schema(name = "AdminCustomerDetail")
    public record Detail(long id, String username, String displayName, String email, String phoneNumber,
            AccountStatus status, Instant joinedAt, Instant emailVerifiedAt) {}

    @Schema(name = "AdminCustomerPage")
    public record Page(List<Summary> items, int page, int size, long totalElements, long totalPages) {}
}
