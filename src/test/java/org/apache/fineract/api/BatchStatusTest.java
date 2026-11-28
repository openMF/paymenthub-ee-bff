package org.apache.fineract.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.apache.fineract.operations.Batch;
import org.apache.fineract.operations.BatchStatus;
import org.junit.jupiter.api.Test;

/**
 * PHEE-512: a batch whose flow failed before any transfer started (its party lookup, ordering, splitting...)
 * has 0 of 0 transfers completed, and was stored as COMPLETED.
 */
class BatchStatusTest {

    private static Batch batch(String note) {
        Batch batch = new Batch();
        batch.setNote(note);
        return batch;
    }

    @Test
    void aBatchWhoseFlowFailedIsFailedEvenWithNoTransfers() {
        assertEquals(BatchStatus.FAILED, BatchApi.statusOf(batch(BatchApi.FAILED_BATCH_NOTE + ": Event_BatchFailed"), 0L, 0L, 0L, 0L));
    }

    @Test
    void aBatchWhoseFlowFailedIsFailedEvenIfSomeTransfersCompleted() {
        assertEquals(BatchStatus.FAILED, BatchApi.statusOf(batch(BatchApi.FAILED_BATCH_NOTE + ": Event_MergeFailed"), 4L, 0L, 0L, 4L));
    }

    @Test
    void otherwiseTheTransfersDecideAsBefore() {
        assertEquals(BatchStatus.COMPLETED, BatchApi.statusOf(batch(null), 4L, 0L, 0L, 4L));
        assertEquals(BatchStatus.IN_PROGRESS, BatchApi.statusOf(batch(null), 2L, 2L, 0L, 4L));
        assertEquals(BatchStatus.FAILED, BatchApi.statusOf(batch("some other note"), 2L, 0L, 2L, 4L));
    }
}
