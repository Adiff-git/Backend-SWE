package com.example.demo.user.dto.request;

public sealed interface AdminCustomerStatusCommand permits CustomerSuspension, CustomerReactivation {}
