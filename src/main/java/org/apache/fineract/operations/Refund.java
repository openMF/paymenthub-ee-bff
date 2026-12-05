package org.apache.fineract.operations;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.Temporal;
import jakarta.persistence.TemporalType;
import java.time.Instant;
import java.util.Date;
import org.apache.fineract.organisation.parent.AbstractPersistableCustom;

/**
 * A refund of one incoming transfer. {@code original_transaction_id} is unique, so at most one refund can exist per
 * transfer: see {@link org.apache.fineract.api.RefundService}.
 */
@Entity
@Table(name = "refunds")
public class Refund extends AbstractPersistableCustom<Long> {

    @Column(name = "original_transaction_id", nullable = false, unique = true)
    private String originalTransactionId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private RefundStatus status;

    @Column(name = "refund_transaction_id")
    private String refundTransactionId;

    @Temporal(TemporalType.TIMESTAMP)
    @Column(name = "created_at", nullable = false)
    private Date createdAt;

    @Temporal(TemporalType.TIMESTAMP)
    @Column(name = "updated_at")
    private Date updatedAt;

    protected Refund() {
    }

    public Refund(String originalTransactionId, Instant createdAt) {
        this.originalTransactionId = originalTransactionId;
        this.status = RefundStatus.PENDING;
        this.createdAt = Date.from(createdAt);
    }

    public void markSent(String refundTransactionId, Instant at) {
        this.status = RefundStatus.SENT;
        this.refundTransactionId = refundTransactionId;
        this.updatedAt = Date.from(at);
    }

    public String getOriginalTransactionId() {
        return originalTransactionId;
    }

    public RefundStatus getStatus() {
        return status;
    }

    public String getRefundTransactionId() {
        return refundTransactionId;
    }
}
