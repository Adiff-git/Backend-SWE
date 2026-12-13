package com.example.demo.voucher.validator;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.demo.voucher.dto.request.AdminVoucherDefinition;
import com.example.demo.voucher.entity.VoucherDiscountType;
import com.example.demo.voucher.exception.AdminVoucherException;
import jakarta.validation.Validation;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class AdminVoucherValidatorTest {
    @Test
    void appliesTypeSpecificPrecisionAndCapRules() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = new AdminVoucherValidator(factory.getValidator());
            assertThatCode(() -> validator.validate(definition(VoucherDiscountType.PERCENTAGE, "99.99", BigDecimal.ZERO)))
                    .doesNotThrowAnyException();
            assertThatThrownBy(() -> validator.validate(definition(VoucherDiscountType.PERCENTAGE, "99.999", null)))
                    .isInstanceOf(AdminVoucherException.class);
            assertThatThrownBy(() -> validator.validate(definition(VoucherDiscountType.FIXED_AMOUNT, "1.01", null)))
                    .isInstanceOf(AdminVoucherException.class);
            assertThatThrownBy(() -> validator.validate(definition(VoucherDiscountType.FIXED_AMOUNT, "1", BigDecimal.ONE)))
                    .isInstanceOf(AdminVoucherException.class);
        }
    }

    private AdminVoucherDefinition definition(VoucherDiscountType type, String value, BigDecimal cap) {
        return new AdminVoucherDefinition("DEMO", "Test voucher", null, type, new BigDecimal(value), BigDecimal.ZERO,
                cap, null, null, null, null, true, false, null);
    }
}
