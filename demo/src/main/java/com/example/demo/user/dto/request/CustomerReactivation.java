package com.example.demo.user.dto.request;

import com.example.demo.user.exception.AdminCustomerException;

public record CustomerReactivation(boolean identityVerified, String verificationCaseReference)
        implements AdminCustomerStatusCommand {
    public CustomerReactivation {
        if (!identityVerified) throw new AdminCustomerException(400, "Identity verification attestation is required");
        if (verificationCaseReference == null) throw invalidReference();
        verificationCaseReference = verificationCaseReference.strip();
        if (verificationCaseReference.isBlank() || verificationCaseReference.codePointCount(0,
                verificationCaseReference.length()) > 128 || verificationCaseReference.codePoints().anyMatch(
                code -> Character.isISOControl(code) || (code >= Character.MIN_SURROGATE && code <= Character.MAX_SURROGATE))) {
            throw invalidReference();
        }
    }

    private static AdminCustomerException invalidReference() {
        return new AdminCustomerException(400, "Verification case reference must contain 1 to 128 characters without control characters");
    }
}
