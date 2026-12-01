package com.example.demo.user.dto.response;

import com.example.demo.user.enums.AccountStatus;
import java.time.Instant;
import java.util.List;

public final class AdminCustomerResponse {
    private AdminCustomerResponse() {}

    public record Summary(long id, String username, String displayName, String email,
            AccountStatus status, Instant joinedAt) {}

    public record Detail(long id, String username, String displayName, String email, String phoneNumber,
            AccountStatus status, Instant joinedAt, Instant emailVerifiedAt) {}

    public record Page(List<Summary> items, int page, int size, long totalElements, long totalPages) {}
}
