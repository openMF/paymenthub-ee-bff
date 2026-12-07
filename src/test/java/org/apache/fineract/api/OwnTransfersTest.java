package org.apache.fineract.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.util.List;
import org.apache.fineract.operations.Transfer;
import org.apache.fineract.operations.TransferStatus;
import org.junit.jupiter.api.Test;

/** A batch's own transfers (the payees its account lookup left out) count in its figures (PHEE-542). */
class OwnTransfersTest {

    private static Transfer transfer(TransferStatus status, String amount) {
        Transfer t = new Transfer();
        t.setStatus(status);
        t.setAmount(amount == null ? null : new BigDecimal(amount));
        return t;
    }

    @Test
    void transfersAreCountedByStatus() {
        BatchApi.OwnTransfers own = BatchApi.OwnTransfers.of(List.of(transfer(TransferStatus.FAILED, "16"),
                transfer(TransferStatus.COMPLETED, "10"), transfer(TransferStatus.IN_PROGRESS, "5"), transfer(TransferStatus.FAILED, null)));

        assertEquals(2, own.failed());
        assertEquals(1, own.completed());
        assertEquals(1, own.ongoing());
        assertEquals(4, own.total());
        assertEquals(new BigDecimal("16"), own.failedAmount());
        assertEquals(new BigDecimal("31"), own.totalAmount());
    }

    @Test
    void noOwnTransfersAddNothing() {
        assertEquals(0, BatchApi.OwnTransfers.of(List.of()).total());
        assertEquals(0, BatchApi.OwnTransfers.of(null).total());
    }
}
