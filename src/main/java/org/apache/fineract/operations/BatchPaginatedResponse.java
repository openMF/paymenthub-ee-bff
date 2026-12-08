package org.apache.fineract.operations;

import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.List;

@Getter
@Setter
public class BatchPaginatedResponse {

    long totalBatches, totalTransactions, totalApprovedCount, totalSubBatchesCreated;
    /**
     * The batches' total and approved amounts. Null when the batches are in more than one currency (or one of
     * them has no known currency): those amounts can't be added, so {@link #totalsByCurrency} gives them per currency
     * (PHEE-529).
     */
    BigDecimal totalAmount = BigDecimal.ZERO, totalApprovedAmount = BigDecimal.ZERO;
    List<CurrencyTotal> totalsByCurrency = List.of();
    List<Batch> data;

    public void setTotalBatches(Long totalBatches) {
        if (totalBatches != null) {
            this.totalBatches = totalBatches;
        } else {
            this.totalBatches = 0;
        }
    }

    public void setTotalTransactions(Long totalTransactions) {
        if (totalTransactions != null) {
            this.totalTransactions = totalTransactions;
        } else {
            this.totalTransactions = 0;
        }
    }

    public void setTotalApprovedCount(Long totalApprovedCount) {
        if (totalApprovedCount != null) {
            this.totalApprovedCount = totalApprovedCount;
        } else {
            this.totalApprovedCount = 0;
        }
    }

    /** Sets the per-currency totals, and the overall ones when there is a single currency. */
    public void setTotalsByCurrency(List<CurrencyTotal> totals) {
        this.totalsByCurrency = totals == null ? List.of() : List.copyOf(totals);
        if (totalsByCurrency.isEmpty()) {
            this.totalAmount = BigDecimal.ZERO;
            this.totalApprovedAmount = BigDecimal.ZERO;
        } else if (totalsByCurrency.size() == 1 && totalsByCurrency.get(0).currency() != null) {
            this.totalAmount = totalsByCurrency.get(0).totalAmount();
            this.totalApprovedAmount = totalsByCurrency.get(0).totalApprovedAmount();
        } else {
            this.totalAmount = null;
            this.totalApprovedAmount = null;
        }
    }

    public void setTotalSubBatchesCreated(Long totalSubBatchesCreated) {
        if (totalSubBatchesCreated != null) {
            this.totalSubBatchesCreated = totalSubBatchesCreated;
        } else {
            this.totalSubBatchesCreated = 0;
        }
    }
}
