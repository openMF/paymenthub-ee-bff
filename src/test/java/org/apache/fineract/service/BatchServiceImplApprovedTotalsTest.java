package org.apache.fineract.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.springframework.data.domain.PageImpl;
import org.apache.fineract.operations.Batch;
import org.apache.fineract.operations.BatchRepository;
import org.apache.fineract.operations.TransferRepository;
import org.apache.fineract.operations.PaymentBatchDetail;
import org.apache.fineract.operations.Transfer;
import org.apache.fineract.response.BatchAndSubBatchSummaryResponse;
import org.junit.jupiter.api.Test;

/**
 * PHEE-530: the approved amount was a long, kept in a static field shared by every request. It loses the cents,
 * and a second summary added to the first's figure if they overlapped.
 */
class BatchServiceImplApprovedTotalsTest {

    @Test
    void approvedAmountsKeepTheirCentsAndTheCurrency() throws Exception {
        BatchAndSubBatchSummaryResponse response = service(List.of(parent(), subBatch("S1", "10.50", 1L), subBatch("S2", "16.25", 2L)))
                .getBatchAndSubBatchSummary("B1", null);

        assertEquals(0, new BigDecimal("26.75").compareTo(response.getApprovedAmount()));
        assertEquals(3L, response.getApprovedTransactionCount());
        assertEquals("USD", response.getCurrency());
        assertEquals("USD", response.getSubBatchSummaryList().get(0).getCurrency());
    }

    /**
     * Two summaries at once, both inside their loops together: with the totals in shared static fields, the second
     * request's reset and additions changed the first's.
     */
    @Test
    void twoSummariesAtOnceEachCountOnlyTheirOwnBatch() throws Exception {
        CyclicBarrier bothInside = new CyclicBarrier(2);
        BatchServiceImpl service = new BatchServiceImpl();
        set(service, "batchRepository", proxy(BatchRepository.class, (method, args) -> "findAllByBatchId".equals(method)
                ? ("B1".equals(args[0]) ? List.of(parent(), subBatch("S1", "10.50", 1L)) : List.of(parent(), subBatch("S2", "1000", 4L)))
                : null));
        set(service, "transferRepository", proxy(TransferRepository.class, (method, args) -> {
            if ("findAllByBatchId".equals(method)) {
                bothInside.await(5, TimeUnit.SECONDS); // each request has added its sub-batch, and waits for the other
                return List.of();
            }
            return null;
        }));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<BatchAndSubBatchSummaryResponse> first = pool.submit(() -> service.getBatchAndSubBatchSummary("B1", null));
            Future<BatchAndSubBatchSummaryResponse> second = pool.submit(() -> service.getBatchAndSubBatchSummary("B2", null));

            assertEquals(0, new BigDecimal("10.50").compareTo(first.get(10, TimeUnit.SECONDS).getApprovedAmount()));
            assertEquals(1L, first.get().getApprovedTransactionCount());
            assertEquals(0, new BigDecimal("1000").compareTo(second.get(10, TimeUnit.SECONDS).getApprovedAmount()));
            assertEquals(4L, second.get().getApprovedTransactionCount());
        } finally {
            pool.shutdownNow();
        }
    }

    /** It answered the shared approved count (always 0 here) instead of the instructions counted. */
    @Test
    void aBatchDetailCountsEverySubBatchsInstructions() throws Exception {
        PaymentBatchDetail detail = detailService().getPaymentBathDetail("B1", null, 0, 10, null, null);

        assertEquals(5L, detail.getTotalInstruction());
    }

    /** PHEE-530: each sub-batch reports its own payee DFSPs, not a set shared by every request. */
    @Test
    void eachSubBatchReportsItsOwnPayeeDfsps() throws Exception {
        PaymentBatchDetail detail = detailService().getPaymentBathDetail("B1", null, 0, 10, null, null);

        assertEquals(Set.of("bluebank"), detail.getSubBatchList().get(0).getPayeeFspSet());
        assertEquals(Set.of("greenbank"), detail.getSubBatchList().get(1).getPayeeFspSet());
    }

    private static BatchServiceImpl detailService() throws Exception {
        BatchServiceImpl service = new BatchServiceImpl();
        List<Batch> rows = List.of(parent(), subBatch("S1", "0", 0L), subBatch("S2", "0", 0L));
        set(service, "batchRepository", proxy(BatchRepository.class, (method, args) -> "findAllByBatchId".equals(method) ? rows : null));
        set(service, "transferRepository", proxy(TransferRepository.class, (method, args) -> switch (method) {
            case "findAllByBatchId" -> {
                // the page of instructions (and, as before, the payee DFSPs come from it); the list form, for the budget account
                List<Transfer> transfers = List.of(transfer("S1".equals(args[0]) ? "bluebank" : "greenbank"));
                yield args.length == 2 ? new PageImpl<>(transfers) : transfers;
            }
            case "countAllByBatchId" -> "S1".equals(args[0]) ? 2L : 3L;
            default -> null;
        }));
        return service;
    }

    private static Transfer transfer(String payeeDfspId) {
        Transfer transfer = new Transfer();
        transfer.setPayeeDfspId(payeeDfspId);
        return transfer;
    }

    private static Batch parent() {
        Batch batch = new Batch();
        batch.setBatchId("B1");
        batch.setCurrency("USD");
        return batch;
    }

    private static Batch subBatch(String id, String approved, Long count) {
        Batch batch = parent();
        batch.setSubBatchId(id);
        batch.setApprovedAmount(new BigDecimal(approved));
        batch.setApprovedCount(count);
        return batch;
    }

    private static BatchServiceImpl service(List<Batch> rows) throws Exception {
        BatchServiceImpl service = new BatchServiceImpl();
        set(service, "batchRepository", proxy(BatchRepository.class, (method, args) -> "findAllByBatchId".equals(method) ? rows : null));
        set(service, "transferRepository", proxy(TransferRepository.class, (method, args) -> switch (method) {
            case "findAllByBatchId" -> List.of();
            case "countAllByBatchId" -> 0L;
            default -> null;
        }));
        return service;
    }

    private static void set(Object target, String field, Object value) throws Exception {
        Field f = BatchServiceImpl.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(target, value);
    }

    private interface Answer {

        Object answer(String method, Object[] args) throws Exception;
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, Answer answer) {
        InvocationHandler handler = (proxy, method, args) -> method.isDefault() ? InvocationHandler.invokeDefault(proxy, method, args)
                : answer.answer(method.getName(), args);
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, handler);
    }
}
