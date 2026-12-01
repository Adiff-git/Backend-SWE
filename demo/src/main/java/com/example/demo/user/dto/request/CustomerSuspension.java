package com.example.demo.user.dto.request;

import com.example.demo.user.exception.AdminCustomerException;

public record CustomerSuspension(String reason, String internalNote) implements AdminCustomerStatusCommand {
    public CustomerSuspension {
        reason = requireText(reason);
        internalNote = requireText(internalNote);
    }

    private static String requireText(String value) {
        if (value == null) throw new AdminCustomerException(400, "Reason and internal note are required");
        String text = value.strip();
        if (text.isBlank() || text.indexOf(0) >= 0 || text.codePointCount(0, text.length()) > 500) {
            throw new AdminCustomerException(400, "Reason and internal note must contain 1 to 500 characters");
        }
        return text;
    }
}
