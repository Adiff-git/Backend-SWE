package com.example.demo.voucher.validator;

import com.example.demo.voucher.dto.request.AdminVoucherDefinition;
import com.example.demo.voucher.entity.VoucherDiscountType;
import com.example.demo.voucher.exception.AdminVoucherException;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class AdminVoucherValidator {
    private final Validator beans;

    public void validate(AdminVoucherDefinition definition) {
        if (!beans.validate(definition).isEmpty()) throw invalid();
        BigDecimal discount = definition.getDiscountValue();
        BigDecimal cap = definition.getMaximumDiscount();
        boolean percentage = definition.getDiscountType() == VoucherDiscountType.PERCENTAGE;
        if (percentage ? discount.compareTo(BigDecimal.valueOf(100)) > 0 || discount.stripTrailingZeros().scale() > 2
                : !money(discount) || cap != null) throw invalid();
        if (!money(definition.getMinimumSubtotal()) || (cap != null && !money(cap))) throw invalid();
        if (definition.getValidFrom() != null && definition.getValidUntil() != null
                && !definition.getValidFrom().isBefore(definition.getValidUntil())) throw invalid();
    }

    public void validateMetadata(AdminVoucherDefinition definition, boolean title, boolean description) {
        if (definition.getClaimableByCode() == null) throw invalid();
        if ((title && !beans.validateProperty(definition, "title").isEmpty())
                || (description && !beans.validateProperty(definition, "description").isEmpty())) throw invalid();
    }

    private boolean money(BigDecimal value) {
        return value.signum() >= 0 && value.stripTrailingZeros().scale() <= 0
                && value.precision() - (long) value.scale() <= 30;
    }

    private AdminVoucherException invalid() {
        return new AdminVoucherException(400, "Invalid voucher definition");
    }
}
