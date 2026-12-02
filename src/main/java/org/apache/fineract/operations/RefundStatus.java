package org.apache.fineract.operations;

/** Where a refund is. */
public enum RefundStatus {
    /**
     * Claimed, and the transfer request to connector-channel is being sent, or its outcome is unknown (the bff
     * stopped between the two). Either way a second refund must not be sent.
     */
    PENDING,
    /** connector-channel accepted the refund transfer. */
    SENT
}
