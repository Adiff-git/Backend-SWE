package com.example.demo.order.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;

/** A cancellation request as the buyer or an admin sees it. The deciding admin is never part of the buyer view. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CancellationRequestResponse(long id, long orderId, String orderNumber, String state, String reason,
        Instant requestedAt, Instant decidedAt, String rejectionReason, Long creditedVnd, Long decidedByAdminId) {

    public CancellationRequestResponse withoutAdmin() {
        return new CancellationRequestResponse(id, orderId, orderNumber, state, reason, requestedAt, decidedAt, rejectionReason,
                creditedVnd, null);
    }
}
