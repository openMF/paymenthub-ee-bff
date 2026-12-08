package org.apache.fineract.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.fineract.operations.Batch;
import org.apache.fineract.operations.BatchDTO;
import org.apache.fineract.operations.BatchRepository;
import org.apache.fineract.operations.Transfer;
import org.apache.fineract.operations.TransferRepository;
import org.apache.fineract.operations.TransferStatus;
import org.apache.fineract.operations.VariableRepository;
import org.junit.jupiter.api.Test;

/**
 * PHEE-421: closedloop stores every transfer under the parent batchId, and a sub-batch with no transfers of its own is
 * counted from the parent's. The parent summary then added the sub-batches up, so a 4-transfer batch split into two
 * sub-batches was reported as Total 8. The repositories are plain proxies; this module deliberately has no Mockito.
 */
class BatchApiSubBatchTotalsTest {

    private static final String BATCH_ID = "B1";
    private static final Long BATCH_WORKFLOW = 99L;

    @Test
    void closedloopBatchSplitIntoSubBatchesReportsEachTransferOnce() throws Exception {
        List<Transfer> parentTransfers = List.of(transfer(TransferStatus.COMPLETED, "10"), transfer(TransferStatus.COMPLETED, "20"),
                transfer(TransferStatus.FAILED, "30"), transfer(TransferStatus.COMPLETED, null));
        List<Batch> rows = List.of(batch(null), batch("S1"), batch("S2"));

        BatchDTO summary = summarise(rows, Map.of(BATCH_ID, parentTransfers));

        assertEquals(4L, summary.getTotal());
        assertEquals(3L, summary.getSuccessful());
        assertEquals(1L, summary.getFailed());
        assertEquals(0, new BigDecimal("60").compareTo(summary.getTotalAmount()));
    }

    @Test
    void subBatchesWithTheirOwnTransfersAreStillAddedUp() throws Exception {
        List<Batch> rows = List.of(batch(null), batch("S1"), batch("S2"));
        Map<String, List<Transfer>> transfersByBatchId = Map.of("S1",
                List.of(transfer(TransferStatus.COMPLETED, "10"), transfer(TransferStatus.COMPLETED, "20")), "S2",
                List.of(transfer(TransferStatus.FAILED, "30")), BATCH_ID, List.of());

        BatchDTO summary = summarise(rows, transfersByBatchId);

        assertEquals(3L, summary.getTotal());
        assertEquals(2L, summary.getSuccessful());
        assertEquals(1L, summary.getFailed());
    }

    /**
     * PHEE-542 review: the parent holds only a payee the account lookup left out, S1 has its transfers and S2
     * has none imported yet. S2 must not be counted from the parent, nor the batch read as "1 of 1, Failed".
     */
    @Test
    void aRejectedPayeeUnderTheParentIsCountedOnceWhileASubBatchIsStillEmpty() throws Exception {
        Batch parent = batch(null);
        parent.setWorkflowInstanceKey(BATCH_WORKFLOW);
        Transfer rejected = transfer(TransferStatus.FAILED, "5");
        rejected.setWorkflowInstanceKey(BATCH_WORKFLOW);
        Batch s2 = batch("S2");
        Map<String, List<Transfer>> transfers = Map.of(BATCH_ID, List.of(rejected), "S1",
                List.of(transfer(TransferStatus.COMPLETED, "10"), transfer(TransferStatus.IN_PROGRESS, "20")));

        BatchDTO summary = summarise(List.of(parent, batch("S1"), s2), transfers);

        assertEquals(3L, summary.getTotal());
        assertEquals(1L, summary.getSuccessful());
        assertEquals(1L, summary.getFailed());
        assertEquals(1L, summary.getOngoing());
        assertNull(parent.getCompletedAt(), "a transfer is still ongoing");
        assertNull(s2.getCompletedAt(), "S2 has no transfers yet");
    }

    /** Before any sub-batch's transfers are imported, the rejected payee alone doesn't finish the batch. */
    @Test
    void aRejectedPayeeAloneDoesNotFinishABatchWhoseSubBatchesAreEmpty() throws Exception {
        Batch parent = batch(null);
        parent.setWorkflowInstanceKey(BATCH_WORKFLOW);
        Transfer rejected = transfer(TransferStatus.FAILED, "5");
        rejected.setWorkflowInstanceKey(BATCH_WORKFLOW);
        Batch s1 = batch("S1");

        summarise(List.of(parent, s1), Map.of(BATCH_ID, List.of(rejected)));

        assertNull(s1.getCompletedAt(), "S1 wasn't counted from the parent's rejected payee");
        assertTrue(s1.getTotalTransactions() == null || s1.getTotalTransactions() == 0, "S1 counted nothing");
    }

    /** PHEE-476: a batch whose own flow failed (for example "Merge Failed") is Failed, whatever its transfers say. */
    @Test
    void batchWithAFailedFlowIsFailedEvenIfItsTransfersCompleted() throws Exception {
        Batch parent = batch(null);
        parent.setNote("Failed Batch Request: Event_MergeFailed");

        BatchDTO summary = summarise(List.of(parent), Map.of(BATCH_ID, List.of(transfer(TransferStatus.COMPLETED, "10"))));

        assertEquals(1L, summary.getSuccessful());
        assertEquals("Failed", summary.getStatus());
    }

    @Test
    void allCompletedIsCompleted() throws Exception {
        BatchDTO summary = summarise(List.of(batch(null)), Map.of(BATCH_ID, List.of(transfer(TransferStatus.COMPLETED, "10"))));

        assertEquals("COMPLETED", summary.getStatus());
    }

    /** PHEE-480: reading a batch used to stamp it completed "now", even with transfers still ongoing. */
    @Test
    void readingARunningBatchDoesNotGiveItACompletedTime() throws Exception {
        List<Batch> rows = List.of(batch(null), batch("S1"));

        summarise(rows, Map.of(BATCH_ID, List.of(transfer(TransferStatus.COMPLETED, "10"), transfer(TransferStatus.IN_PROGRESS, "16"))));

        rows.forEach(row -> assertNull(row.getCompletedAt(), "row " + row.getSubBatchId()));
    }

    @Test
    void aFinishedBatchGetsACompletedTimeOnceAndKeepsIt() throws Exception {
        Batch parent = batch(null);
        Date flowEnd = new Date(1_000);
        parent.setCompletedAt(flowEnd);
        Batch subBatch = batch("S1");
        Map<String, List<Transfer>> transfers = Map.of(BATCH_ID, List.of(transfer(TransferStatus.COMPLETED, "10"), transfer(TransferStatus.FAILED, "16")));

        summarise(List.of(parent, subBatch), transfers);
        Date first = subBatch.getCompletedAt();
        assertNotNull(first, "no transfer ongoing: the sub-batch is complete");
        assertSame(flowEnd, parent.getCompletedAt(), "the importer's flow end time is kept");

        summarise(List.of(parent, subBatch), transfers);
        assertSame(first, subBatch.getCompletedAt(), "a later read keeps the first completed time");
    }

    @Test
    void aBatchWithNoTransfersYetHasNoCompletedTime() throws Exception {
        Batch parent = batch(null);

        summarise(List.of(parent), Map.of());

        assertNull(parent.getCompletedAt());
    }

    /** PHEE-530: a batch of 10.50 and 16.25 totals 26.75; the figures were saved with longValue() (26). */
    @Test
    void decimalAmountsKeepTheirCents() throws Exception {
        Batch parent = batch(null);
        parent.setCurrency("USD");
        Map<String, List<Transfer>> transfers = Map.of(BATCH_ID,
                List.of(transfer(TransferStatus.COMPLETED, "10.50"), transfer(TransferStatus.FAILED, "16.25")));

        BatchDTO summary = summarise(List.of(parent), transfers);

        assertEquals(0, new BigDecimal("26.75").compareTo(summary.getTotalAmount()), "summary total");
        assertEquals(0, new BigDecimal("10.50").compareTo(summary.getSuccessfulAmount()), "summary completed");
        assertEquals(0, new BigDecimal("16.25").compareTo(summary.getFailedAmount()), "summary failed");
        assertEquals(0, new BigDecimal("26.75").compareTo(parent.getTotalAmount()), "saved total");
        assertEquals("USD", summary.getCurrency(), "PHEE-529: the batch's currency goes with its amounts");
    }

    @Test
    void subBatchAmountsWithCentsAddUpExactly() throws Exception {
        List<Batch> rows = List.of(batch(null), batch("S1"), batch("S2"));
        Map<String, List<Transfer>> transfers = Map.of("S1", List.of(transfer(TransferStatus.COMPLETED, "0.10")),
                "S2", List.of(transfer(TransferStatus.COMPLETED, "0.20")), BATCH_ID, List.of());

        BatchDTO summary = summarise(rows, transfers);

        assertEquals(0, new BigDecimal("0.30").compareTo(summary.getTotalAmount()));
    }

    /**
     * The row comes back from decimal(19,4) as 26.7500, and the figures worked out from the transfers are 26.75. A
     * read that changes nothing must not save the row (PHEE-504), whatever the scale.
     */
    @Test
    void aReadThatChangesNothingDoesNotSaveTheRowWhateverTheAmountsScale() throws Exception {
        Batch parent = batch(null);
        Map<String, List<Transfer>> transfers = Map.of(BATCH_ID,
                List.of(transfer(TransferStatus.COMPLETED, "10.50"), transfer(TransferStatus.COMPLETED, "16.25")));
        summarise(List.of(parent), transfers, new AtomicInteger());
        parent.setTotalAmount(new BigDecimal("26.7500"));
        parent.setCompletedAmount(new BigDecimal("26.7500"));
        parent.setOngoingAmount(new BigDecimal("0.0000"));
        parent.setFailedAmount(new BigDecimal("0.0000"));

        AtomicInteger saves = new AtomicInteger();
        summarise(List.of(parent), transfers, saves);

        assertEquals(0, saves.get());
    }

    private static BatchDTO summarise(List<Batch> rows, Map<String, List<Transfer>> transfersByBatchId) throws Exception {
        return summarise(rows, transfersByBatchId, new AtomicInteger());
    }

    private static BatchDTO summarise(List<Batch> rows, Map<String, List<Transfer>> transfersByBatchId, AtomicInteger saves)
            throws Exception {
        BatchApi api = new BatchApi();
        set(api, "batchRepository", proxy(BatchRepository.class, (method, args) -> switch (method) {
            case "findAllByBatchId" -> rows;
            case "findParentsByBatchId" -> rows.stream().filter(b -> b.getSubBatchId() == null).toList();
            case "findAll" -> new ArrayList<>(rows);
            case "save" -> {
                saves.incrementAndGet();
                yield args[0];
            }
            default -> null;
        }));
        set(api, "transferRepository", proxy(TransferRepository.class,
                (method, args) -> "findAllByBatchId".equals(method) ? transfersByBatchId.getOrDefault((String) args[0], List.of()) : null));
        set(api, "variableRepository", proxy(VariableRepository.class,
                (method, args) -> "findValuesByNameAndWorkflowInstanceKeyIn".equals(method) ? List.of() : null));

        Object body = api.batchAggregation(BATCH_ID, null, "aggregate").getBody();
        return (BatchDTO) body;
    }

    private interface Answer {

        Object answer(String method, Object[] args);
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, Answer answer) {
        InvocationHandler handler = (proxy, method, args) -> {
            if (method.isDefault()) {
                return InvocationHandler.invokeDefault(proxy, method, args);
            }
            return answer.answer(method.getName(), args);
        };
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, handler);
    }

    private static void set(Object target, String field, Object value) throws Exception {
        Field f = BatchApi.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static Batch batch(String subBatchId) {
        Batch batch = new Batch();
        batch.setBatchId(BATCH_ID);
        batch.setSubBatchId(subBatchId);
        batch.setResult_file("already-generated.csv"); // skip the result-file upload
        return batch;
    }

    private static Transfer transfer(TransferStatus status, String amount) {
        Transfer transfer = new Transfer();
        transfer.setBatchId(BATCH_ID);
        transfer.setStatus(status);
        transfer.setAmount(amount == null ? null : new BigDecimal(amount));
        return transfer;
    }
}
