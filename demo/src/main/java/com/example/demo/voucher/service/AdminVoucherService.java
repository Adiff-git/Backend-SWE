package com.example.demo.voucher.service;

import com.example.demo.voucher.dto.response.AdminVoucherResponse;
import com.example.demo.voucher.dto.response.AdminVoucherResponse.Sort;
import com.example.demo.voucher.dto.response.AdminVoucherResponse.Status;
import com.example.demo.voucher.entity.VoucherDiscountType;
import tools.jackson.databind.JsonNode;

public interface AdminVoucherService {
    AdminVoucherResponse create(JsonNode body);
    AdminVoucherResponse detail(long id);
    AdminVoucherResponse.Page list(String query, VoucherDiscountType type, Status status, Sort sort, int page, int size);
    AdminVoucherResponse update(long id, JsonNode body);
    AdminVoucherResponse changeStatus(long id, boolean enabled);
    AdminVoucherResponse.Grant issue(long id, long customer);
}
