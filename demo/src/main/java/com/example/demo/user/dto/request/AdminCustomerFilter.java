package com.example.demo.user.dto.request;

import com.example.demo.user.enums.AccountStatus;
import java.time.Instant;

public record AdminCustomerFilter(int page, int size, boolean oldest, Long id, String username,
        String email, String displayName, String phone, AccountStatus status, Instant from, Instant to) {}
