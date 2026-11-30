package org.apache.fineract.operations;

import java.math.BigDecimal;

/**
 * The batches of one currency in a batch list, and their totals (PHEE-529). Amounts in different currencies
 * aren't added together. {@code currency} is null for batches whose currency isn't known (rows from before V48 whose
 * transfers didn't agree on one).
 */
public record CurrencyTotal(String currency, long batches, BigDecimal totalAmount, BigDecimal totalApprovedAmount) {

    /** The constructor the repository's {@code SELECT NEW} uses: COUNT is a Long, and SUM is null over no rows. */
    public CurrencyTotal(String currency, Long batches, BigDecimal totalAmount, BigDecimal totalApprovedAmount) {
        this(currency, batches == null ? 0L : batches.longValue(),
                totalAmount == null ? BigDecimal.ZERO : totalAmount,
                totalApprovedAmount == null ? BigDecimal.ZERO : totalApprovedAmount);
    }
}
