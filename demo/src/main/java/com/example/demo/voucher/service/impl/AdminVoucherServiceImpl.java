package com.example.demo.voucher.service.impl;

import com.example.demo.user.service.AdminCustomerService;
import com.example.demo.voucher.dto.request.AdminVoucherDefinition;
import com.example.demo.voucher.dto.request.AdminVoucherFields;
import com.example.demo.voucher.dto.response.AdminVoucherResponse;
import com.example.demo.voucher.dto.response.AdminVoucherResponse.Sort;
import com.example.demo.voucher.dto.response.AdminVoucherResponse.Status;
import com.example.demo.voucher.entity.VoucherDiscountType;
import com.example.demo.voucher.exception.AdminVoucherException;
import com.example.demo.voucher.repository.AdminVoucherRepository;
import com.example.demo.voucher.repository.VoucherCustomerUsageRepository;
import com.example.demo.voucher.repository.VoucherRepository;
import com.example.demo.voucher.service.AdminVoucherService;
import com.example.demo.voucher.validator.AdminVoucherValidator;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

@Service
@RequiredArgsConstructor
public class AdminVoucherServiceImpl implements AdminVoucherService {
    private final AdminVoucherRepository admin;
    private final VoucherRepository vouchers;
    private final VoucherCustomerUsageRepository usages;
    private final AdminCustomerService customers;
    private final AdminVoucherValidator validator;
    private final AdminVoucherFields fields;
    private final Clock clock;

    @Override
    @Transactional
    public AdminVoucherResponse create(JsonNode body) {
        AdminVoucherDefinition definition = fields.read(body, null, false);
        validator.validate(definition);
        requireCategory(definition);
        try {
            return current(admin.insert(definition), now());
        } catch (DuplicateKeyException failure) {
            throw new AdminVoucherException(409, "Voucher code already exists");
        }
    }

    @Override
    @Transactional(readOnly = true)
    public AdminVoucherResponse detail(long id) {
        return current(id, now());
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AdminVoucherResponse.Page list(String query, VoucherDiscountType type, Status status, Sort sort, int page, int size) {
        if (page < 0 || size < 1 || size > 100 || (query != null && query.length() > 200)) {
            throw new AdminVoucherException(400, "Invalid voucher list parameters");
        }
        return admin.list(query, type, status, sort, PageRequest.of(page, size), now());
    }

    @Override
    @Transactional
    public AdminVoucherResponse update(long id, JsonNode body) {
        lock(id);
        Instant at = now();
        AdminVoucherResponse current = current(id, at);
        boolean frozen = current.getGrantCount() > 0 || current.getRedeemedCount() > 0;
        AdminVoucherDefinition definition = fields.read(body, current.getDefinition(), frozen);
        if (frozen) {
            validator.validateMetadata(definition, body.has("title"), body.has("description"));
            admin.updateMetadata(id, definition);
            return current(id, at);
        }
        validator.validate(definition);
        requireCategory(definition);
        try {
            admin.update(id, definition);
        } catch (DuplicateKeyException failure) {
            throw new AdminVoucherException(409, "Voucher code already exists");
        }
        return current(id, at);
    }

    @Override
    @Transactional
    public AdminVoucherResponse changeStatus(long id, boolean enabled) {
        lock(id);
        Instant at = now();
        AdminVoucherResponse current = current(id, at);
        if (current.getDefinition().getEnabled() == enabled) return current;
        if (enabled && ((current.getDefinition().getValidUntil() != null
                && !at.isBefore(current.getDefinition().getValidUntil()))
                || Long.valueOf(0).equals(current.getRemainingGlobalUsage()))) {
            throw new AdminVoucherException(409, "Expired or exhausted vouchers cannot be reactivated");
        }
        admin.setEnabled(id, enabled);
        return current(id, at);
    }

    @Override
    @Transactional
    public AdminVoucherResponse.Grant issue(long id, long customer) {
        requireId(id);
        customers.lockActiveCustomer(customer);
        lock(id);
        Instant at = now();
        AdminVoucherResponse current = current(id, at);
        if (current.getStatus() != Status.ACTIVE) throw new AdminVoucherException(409, "Voucher is unavailable for issuance");
        if (admin.hasGrant(id, customer)) throw new AdminVoucherException(409, "Customer already has a voucher grant");
        Long limit = current.getDefinition().getPerCustomerUsageLimit();
        if (limit != null && usages.findUsage(id, customer).map(VoucherCustomerUsageRepository.UsageRow::getRedeemedCount)
                .orElse(0L) >= limit) throw new AdminVoucherException(409, "Customer voucher usage limit reached");
        return new AdminVoucherResponse.Grant(id, admin.issue(id, customer, at));
    }

    private void requireCategory(AdminVoucherDefinition definition) {
        if (definition.getCategoryId() != null && !admin.categoryExists(definition.getCategoryId())) {
            throw new AdminVoucherException(400, "Invalid voucher definition");
        }
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private void lock(long id) {
        requireId(id);
        vouchers.lockDefinition(id).orElseThrow(this::notFound);
    }

    private AdminVoucherResponse current(long id, Instant at) {
        requireId(id);
        return admin.find(id, at).orElseThrow(this::notFound);
    }

    private void requireId(long id) {
        if (id <= 0) throw new AdminVoucherException(400, "Invalid voucher identifier");
    }

    private AdminVoucherException notFound() {
        return new AdminVoucherException(404, "Voucher definition not found");
    }
}
