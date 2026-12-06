package com.example.demo.checkout.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Value;

@Value
public class CheckoutRequest {
    public static final int MAX_NOTE_LENGTH = 500;

    @NotNull @Positive Long addressId;
    @NotNull @Positive Long paymentMethodId;
    @Schema(maxLength = MAX_NOTE_LENGTH, description = "Optional customer note.")
    String note;

    public boolean hasValidNote() {
        return note == null || (note.codePointCount(0, note.length()) <= MAX_NOTE_LENGTH && note.indexOf(0) < 0
                && java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(note));
    }
}
