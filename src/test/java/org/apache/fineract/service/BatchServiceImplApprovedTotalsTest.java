package org.apache.fineract.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.List;
import org.apache.fineract.operations.Batch;
import org.apache.fineract.operations.BatchRepository;
import org.apache.fineract.operations.TransferRepository;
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

    @Test
    void eachSummaryCountsOnlyItsOwnBatch() throws Exception {
        BatchServiceImpl service = service(List.of(parent(), subBatch("S1", "5", 1L)));

        service.getBatchAndSubBatchSummary("B1", null);
        BatchAndSubBatchSummaryResponse second = service.getBatchAndSubBatchSummary("B1", null);

        assertEquals(0, new BigDecimal("5").compareTo(second.getApprovedAmount()));
        assertEquals(1L, second.getApprovedTransactionCount());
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

        Object answer(String method, Object[] args);
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, Answer answer) {
        InvocationHandler handler = (proxy, method, args) -> method.isDefault() ? InvocationHandler.invokeDefault(proxy, method, args)
                : answer.answer(method.getName(), args);
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, handler);
    }
}
