package org.apache.fineract.operations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/** PHEE-529: amounts in different currencies are never added together. */
class BatchPaginatedResponseTest {

    @Test
    void oneCurrencyGivesTheOverallTotals() {
        BatchPaginatedResponse response = new BatchPaginatedResponse();

        response.setTotalsByCurrency(List.of(new CurrencyTotal("USD", 2L, new BigDecimal("26.75"), new BigDecimal("10.50"))));

        assertEquals(new BigDecimal("26.75"), response.getTotalAmount());
        assertEquals(new BigDecimal("10.50"), response.getTotalApprovedAmount());
        assertEquals(1, response.getTotalsByCurrency().size());
    }

    @Test
    void severalCurrenciesHaveNoOverallTotal() {
        BatchPaginatedResponse response = new BatchPaginatedResponse();

        response.setTotalsByCurrency(List.of(new CurrencyTotal("KES", 1L, new BigDecimal("1000"), BigDecimal.ZERO),
                new CurrencyTotal("USD", 2L, new BigDecimal("26.75"), BigDecimal.ZERO)));

        assertNull(response.getTotalAmount());
        assertNull(response.getTotalApprovedAmount());
        assertEquals(2, response.getTotalsByCurrency().size());
    }

    @Test
    void batchesOfUnknownCurrencyHaveNoOverallTotal() {
        BatchPaginatedResponse response = new BatchPaginatedResponse();

        response.setTotalsByCurrency(List.of(new CurrencyTotal(null, 3L, new BigDecimal("52"), BigDecimal.ZERO)));

        assertNull(response.getTotalAmount());
    }

    @Test
    void noBatchesTotalZero() {
        BatchPaginatedResponse response = new BatchPaginatedResponse();

        response.setTotalsByCurrency(List.of());

        assertEquals(BigDecimal.ZERO, response.getTotalAmount());
        assertEquals(BigDecimal.ZERO, response.getTotalApprovedAmount());
    }

    @Test
    void sumsOverNoRowsAreZero() {
        CurrencyTotal total = new CurrencyTotal("USD", (Long) null, null, null);

        assertEquals(0L, total.batches());
        assertEquals(BigDecimal.ZERO, total.totalAmount());
    }
}
