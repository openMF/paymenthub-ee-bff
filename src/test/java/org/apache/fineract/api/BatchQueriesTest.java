package org.apache.fineract.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.StringReader;
import java.io.StringWriter;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.fineract.operations.TransferResponse;
import org.apache.fineract.operations.Batch;
import org.apache.fineract.operations.BatchRepository;
import org.apache.fineract.operations.Transfer;
import org.apache.fineract.operations.TransferRepository;
import org.apache.fineract.operations.TransferStatus;
import org.apache.fineract.operations.VariableRepository;
import org.apache.fineract.utils.DateUtil;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.supercsv.io.CsvListReader;
import org.supercsv.prefs.CsvPreference;

/**
 * PHEE-504 (wrong pages and filters, bad input accepted) and PHEE-504 (the result file and the per-read
 * recomputation). The repositories are plain proxies; this module deliberately has no Mockito.
 */
class BatchQueriesTest {

    // ---- PHEE-504: page totals

    @Test
    void transferPagesReportTheElementCountNotThePageCount() throws Exception {
        OperationsDetailedApi api = new OperationsDetailedApi();
        List<Transfer> twenty = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            twenty.add(transfer("B1", TransferStatus.COMPLETED, "1"));
        }
        set(api, OperationsDetailedApi.class, "transferRepository", proxy(TransferRepository.class, (method, args) -> {
            Pageable pageable = (Pageable) args[args.length - 1];
            return new PageImpl<>(twenty, pageable, 36);
        }));
        set(api, OperationsDetailedApi.class, "objectMapper", new ObjectMapper());
        set(api, OperationsDetailedApi.class, "dateUtil", dateUtil());

        Page<TransferResponse> page = api.transfers(0, 20, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, "desc");

        assertEquals(36, page.getTotalElements(), "it was the page count (2), so clients never reached the older transfers");
        assertEquals(2, page.getTotalPages());
    }

    // ---- PHEE-504: bad input is a 400 naming the parameter

    @Test
    void badQueryParametersAre400sNamingTheParameter() {
        assertEquals(org.springframework.data.domain.Sort.Direction.DESC, QueryParams.direction("sortedOrder", "desc"));
        assertBadRequest("sortedOrder", () -> QueryParams.direction("sortedOrder", "sideways"));
        assertBadRequest("size", () -> QueryParams.page(0, 0, org.springframework.data.domain.Sort.unsorted()));
        assertBadRequest("size", () -> QueryParams.page(0, QueryParams.MAX_PAGE_SIZE + 1, org.springframework.data.domain.Sort.unsorted()));
        assertBadRequest("page", () -> QueryParams.page(-1, 10, org.springframework.data.domain.Sort.unsorted()));
        assertBadRequest("startFrom", () -> QueryParams.utcDate("startFrom", "yesterday", dateUtil()));
        assertNotNull(QueryParams.utcDate("startFrom", "2026-11-28 10:00:00", dateUtil()));
        assertNull(QueryParams.utcDate("startFrom", null, dateUtil()));
    }

    @Test
    void theStatusCheckRefusesAnUnknownFilterOrNoFilter() throws Exception {
        OperationsDetailedApi api = new OperationsDetailedApi();
        set(api, OperationsDetailedApi.class, "transferRepository", proxy(TransferRepository.class, (method, args) -> {
            throw new AssertionError("no query should run");
        }));
        set(api, OperationsDetailedApi.class, "dateUtil", dateUtil());

        // an unknown key or empty lists returned every transfer of the tenant
        assertBadRequest("unknown filter", () -> api.transfersStatusCheck("greenbank", 0, 100, "DESC", null, null, null,
                Map.of("payeeIds", List.of("x"))));
        assertBadRequest("non-empty filter", () -> api.transfersStatusCheck("greenbank", 0, 100, "DESC", null, null, null,
                Map.of("requestIds", List.of())));
    }

    @Test
    void theStatusCheckQueriesWhenGivenAKnownFilter() throws Exception {
        OperationsDetailedApi api = new OperationsDetailedApi();
        AtomicInteger queries = new AtomicInteger();
        set(api, OperationsDetailedApi.class, "transferRepository", proxy(TransferRepository.class, (method, args) -> {
            queries.incrementAndGet();
            return new PageImpl<>(List.of(), (Pageable) args[args.length - 1], 0);
        }));
        set(api, OperationsDetailedApi.class, "objectMapper", new ObjectMapper());
        set(api, OperationsDetailedApi.class, "dateUtil", dateUtil());

        api.transfersStatusCheck("greenbank", 0, 100, "desc", "2026-11-01 00:00:00", null, null,
                Map.of("payeePartyIds", List.of("0495822412"), "requestIds", List.of("r1")));

        assertEquals(1, queries.get());
    }

    // ---- PHEE-504: /batch/detail?status= for a batch with sub-batches

    @Test
    void theStatusFilterOfABatchWithSubBatchesQueriesTheSubBatches() throws Exception {
        BatchApi api = new BatchApi();
        List<String> called = new ArrayList<>();
        set(api, BatchApi.class, "batchRepository", proxy(BatchRepository.class,
                (method, args) -> "findAllByBatchId".equals(method) ? List.of(batch("B1", null), batch("B1", "S1")) : null));
        set(api, BatchApi.class, "transferRepository", proxy(TransferRepository.class, (method, args) -> {
            called.add(method);
            return Page.empty();
        }));

        api.batchDetails(null, "B1", "failed", 0, 10, "json");

        assertEquals(List.of("findAllInBatchOrSubBatchesWithStatus"), called, "it always queried the parent batchId, which a Mojaloop batch has none under");
        assertBadRequest("status", () -> api.batchDetails(null, "B1", "lost", 0, 10, "json"));
    }

    @Test
    void theBatchListRefusesBadInput() throws Exception {
        BatchApi api = new BatchApi();
        set(api, BatchApi.class, "dateUtil", dateUtil());

        assertBadRequest("limit", () -> api.getBatch(0, 0, "-startedAt", null, null, "%", "%", "%", null));
        assertBadRequest("dateFrom", () -> api.getBatch(0, 10, "-startedAt", "nope", null, "%", "%", "%", null));
        assertBadRequest("sort", () -> api.getBatch(0, 10, "-nosuch", null, null, "%", "%", "%", null));
    }

    @Test
    void aStatusExceptionIsAnsweredWithItsReasonAsJson() {
        var response = new BadRequestResponses().statusException(QueryParams.badRequest("limit must be 1 or more"));

        assertEquals(400, response.getStatusCode().value());
        assertEquals("limit must be 1 or more", response.getBody().get("error"));
    }

    @Test
    void thePhoneNumberOfAPartyIsNotEscapedButAFormulaIs() {
        assertEquals("+254712345678", BatchResultFile.text("+254712345678"));
        assertEquals("-12.50", BatchResultFile.text("-12.50"));
        assertEquals("'+cmd|' /C calc'!A0", BatchResultFile.text("+cmd|' /C calc'!A0"));
        assertEquals("'@SUM(1)", BatchResultFile.text("@SUM(1)"));
    }

    // ---- PHEE-504: the result file

    @Test
    void aFailedRowWithJsonErrorTextIsOneCsvRow() throws Exception {
        Transfer failed = transfer("B1", TransferStatus.FAILED, null);
        failed.setTransactionId("t1");
        failed.setPayeePartyId("=HYPERLINK(\"http://x\")");
        failed.setErrorInformation("{\"errorCode\":\"3208\",\"errorDescription\":\"Transfer ID not found, \\\"really\\\"\"}");
        StringWriter out = new StringWriter();

        BatchResultFile.write(List.of(failed), out);

        try (CsvListReader reader = new CsvListReader(new StringReader(out.toString()), CsvPreference.STANDARD_PREFERENCE)) {
            List<String> row = reader.read();
            assertEquals(11, row.size(), "the commas in the JSON spread the row over extra columns");
            assertEquals("FAILED", row.get(1));
            assertTrue(row.get(3).startsWith("'="), "a formula is neutralised");
            assertNull(row.get(6), "a null amount is empty (it threw, and the file was never written)");
            assertTrue(row.get(8).contains("3208"));
            assertNull(reader.read());
        }
    }

    @Test
    void theResultFileWaitsUntilTheBatchHasFinished() throws Exception {
        Batch parent = batch("B1", null);
        AtomicInteger uploads = new AtomicInteger();
        List<Transfer> transfers = new ArrayList<>(List.of(transfer("B1", TransferStatus.COMPLETED, "10"), transfer("B1", TransferStatus.IN_PROGRESS, "5")));
        BatchApi api = batchApi(List.of(parent), transfers, uploads, new AtomicInteger(), new AtomicInteger());

        api.batchAggregation("B1", null, "aggregate");
        assertNull(parent.getResult_file(), "written mid-run, it never changed again");
        assertEquals(0, uploads.get());

        transfers.set(1, transfer("B1", TransferStatus.FAILED, "5"));
        api.batchAggregation("B1", null, "aggregate");
        assertNotNull(parent.getResult_file());
        assertEquals(1, uploads.get());
    }

    @Test
    void theParentOfABatchWithSubBatchesGetsAResultFileWithTheSubBatchesTransfers() throws Exception {
        Batch parent = batch("B1", null);
        Batch s1 = batch("B1", "S1");
        Batch s2 = batch("B1", "S2");
        AtomicInteger uploads = new AtomicInteger();
        List<Integer> rowsWritten = new ArrayList<>();
        BatchApi api = new BatchApi();
        set(api, BatchApi.class, "batchRepository", proxy(BatchRepository.class, (method, args) -> switch (method) {
            case "findAllByBatchId" -> List.of(parent, s1, s2);
            case "findParentsByBatchId" -> List.of(parent);
            case "save" -> args[0];
            default -> null;
        }));
        Map<String, List<Transfer>> byBatch = Map.of("S1", List.of(transfer("S1", TransferStatus.COMPLETED, "10")), "S2",
                List.of(transfer("S2", TransferStatus.FAILED, "5"), transfer("S2", TransferStatus.COMPLETED, "1")));
        set(api, BatchApi.class, "transferRepository", proxy(TransferRepository.class,
                (method, args) -> "findAllByBatchId".equals(method) ? byBatch.getOrDefault((String) args[0], List.of()) : null));
        set(api, BatchApi.class, "variableRepository", proxy(VariableRepository.class, (method, args) -> List.of()));
        set(api, BatchApi.class, "fileTransferService", proxy(org.apache.fineract.file.FileTransferService.class, (method, args) -> {
            uploads.incrementAndGet();
            try (var lines = java.nio.file.Files.lines(((java.io.File) args[0]).toPath())) {
                rowsWritten.add((int) lines.count());
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
            return "http://minio/result-" + uploads.get() + ".csv";
        }));
        set(api, BatchApi.class, "applicationProperties", proxyOrNull(BatchApi.class, "applicationProperties"));

        api.batchAggregation("B1", null, "aggregate");

        assertNotNull(parent.getResult_file(), "the download link reads the parent's file");
        assertTrue(rowsWritten.contains(3), "the parent's file has the three sub-batch transfers: " + rowsWritten);
    }

    @Test
    void aReadIssuesOneVariableQueryAndNoWriteWhenNothingChanged() throws Exception {
        Batch parent = batch("B1", null);
        AtomicInteger saves = new AtomicInteger();
        AtomicInteger variableQueries = new AtomicInteger();
        List<Transfer> transfers = List.of(transfer("B1", TransferStatus.COMPLETED, "10"), transfer("B1", TransferStatus.COMPLETED, "5"),
                transfer("B1", TransferStatus.FAILED, "1"));
        BatchApi api = batchApi(List.of(parent), transfers, new AtomicInteger(), saves, variableQueries);

        api.batchAggregation("B1", null, "aggregate");
        assertEquals(1, variableQueries.get(), "it was one query per transfer");
        assertEquals(1, saves.get());

        api.batchAggregation("B1", null, "aggregate");
        assertEquals(1, saves.get(), "a read that changes nothing writes nothing (every read saved the row)");
        assertFalse(parent.getResult_file().isEmpty());
    }

    @Test
    void aBatchWithATransferNotYetFinalGetsNoFile() throws Exception {
        Batch parent = batch("B1", null);
        AtomicInteger uploads = new AtomicInteger();
        Transfer unknown = transfer("B1", TransferStatus.UNKNOWN, "5");
        BatchApi api = batchApi(List.of(parent), List.of(transfer("B1", TransferStatus.COMPLETED, "10"), unknown), uploads, new AtomicInteger(),
                new AtomicInteger());

        api.batchAggregation("B1", null, "aggregate");

        assertNull(parent.getResult_file(), "UNKNOWN (or EXCEPTION) isn't final");
        assertEquals(0, uploads.get());
    }

    @Test
    void aNewlyWrittenFileIsSavedEvenWhenNoCountChanged() throws Exception {
        // a finished batch whose counts were saved before, but with no file (the old code, a null amount)
        Batch parent = batch("B1", null);
        AtomicInteger saves = new AtomicInteger();
        List<Transfer> transfers = List.of(transfer("B1", TransferStatus.COMPLETED, "10"));
        BatchApi api = batchApi(List.of(parent), transfers, new AtomicInteger(), saves, new AtomicInteger());
        api.batchAggregation("B1", null, "aggregate");
        int savesAfterFirst = saves.get();
        parent.setResult_file(null);

        api.batchAggregation("B1", null, "aggregate");

        assertNotNull(parent.getResult_file());
        assertEquals(savesAfterFirst + 1, saves.get(), "the file was uploaded on every poll and never saved");
    }

    @Test
    void theResultFileIsRewrittenWhenMoreTransfersArriveAfterItWasWritten() throws Exception {
        // closedloop: every transfer has a completedAt, so a read during the importer's insert loop looks finished
        Batch parent = batch("B1", null);
        AtomicInteger uploads = new AtomicInteger();
        List<Transfer> transfers = new ArrayList<>(List.of(transfer("B1", TransferStatus.COMPLETED, "10")));
        BatchApi api = batchApi(List.of(parent), transfers, uploads, new AtomicInteger(), new AtomicInteger());
        api.batchAggregation("B1", null, "aggregate");
        String first = parent.getResult_file();

        transfers.add(transfer("B1", TransferStatus.COMPLETED, "5"));
        api.batchAggregation("B1", null, "aggregate");
        assertEquals(2, uploads.get());
        assertFalse(first.equals(parent.getResult_file()));

        api.batchAggregation("B1", null, "aggregate");
        assertEquals(2, uploads.get(), "unchanged figures, no new upload");
    }

    @Test
    void aMojaloopParentIsWrittenOncePerChangeNotTwicePerRead() throws Exception {
        Batch parent = batch("B1", null);
        Batch s1 = batch("B1", "S1");
        AtomicInteger parentSaves = new AtomicInteger();
        BatchApi api = new BatchApi();
        set(api, BatchApi.class, "batchRepository", proxy(BatchRepository.class, (method, args) -> switch (method) {
            case "findAllByBatchId" -> List.of(parent, s1);
            case "findParentsByBatchId" -> List.of(parent);
            case "save" -> {
                if (args[0] == parent) {
                    parentSaves.incrementAndGet();
                    // the summed totals, never "COMPLETED, 0 of 0"
                    assertEquals(Long.valueOf(2), parent.getTotalTransactions());
                }
                yield args[0];
            }
            default -> null;
        }));
        Map<String, List<Transfer>> byBatch = Map.of("S1", List.of(transfer("S1", TransferStatus.COMPLETED, "10"), transfer("S1", TransferStatus.IN_PROGRESS, "1")));
        set(api, BatchApi.class, "transferRepository", proxy(TransferRepository.class,
                (method, args) -> "findAllByBatchId".equals(method) ? byBatch.getOrDefault((String) args[0], List.of()) : null));
        set(api, BatchApi.class, "variableRepository", proxy(VariableRepository.class, (method, args) -> List.of()));

        api.batchAggregation("B1", null, "aggregate");
        api.batchAggregation("B1", null, "aggregate");

        assertEquals(1, parentSaves.get());
    }

    // ---- helpers

    private static BatchApi batchApi(List<Batch> rows, List<Transfer> transfers, AtomicInteger uploads, AtomicInteger saves,
            AtomicInteger variableQueries) throws Exception {
        BatchApi api = new BatchApi();
        set(api, BatchApi.class, "batchRepository", proxy(BatchRepository.class, (method, args) -> switch (method) {
            case "findAllByBatchId" -> rows;
            case "findParentsByBatchId" -> rows.stream().filter(b -> b.getSubBatchId() == null).toList();
            case "save" -> {
                saves.incrementAndGet();
                yield args[0];
            }
            default -> null;
        }));
        set(api, BatchApi.class, "transferRepository",
                proxy(TransferRepository.class, (method, args) -> "findAllByBatchId".equals(method) ? transfers : null));
        set(api, BatchApi.class, "variableRepository", proxy(VariableRepository.class, (method, args) -> {
            variableQueries.incrementAndGet();
            return List.of();
        }));
        set(api, BatchApi.class, "fileTransferService", proxy(org.apache.fineract.file.FileTransferService.class, (method, args) -> {
            uploads.incrementAndGet();
            return "http://minio/result-" + uploads.get() + ".csv";
        }));
        set(api, BatchApi.class, "applicationProperties", proxyOrNull(BatchApi.class, "applicationProperties"));
        return api;
    }

    /** applicationProperties is a record in some versions and an interface in none: build one with a bucket name if needed. */
    private static Object proxyOrNull(Class<?> owner, String field) throws Exception {
        Class<?> type = owner.getDeclaredField(field).getType();
        if (type.isInterface()) {
            return proxy(type, (method, args) -> "bucketName".equals(method) ? "bucket" : null);
        }
        for (var constructor : type.getDeclaredConstructors()) {
            Object[] values = new Object[constructor.getParameterCount()];
            Class<?>[] types = constructor.getParameterTypes();
            for (int i = 0; i < values.length; i++) {
                values[i] = types[i] == String.class ? "bucket" : types[i].isPrimitive() ? defaultOf(types[i]) : null;
            }
            constructor.setAccessible(true);
            return constructor.newInstance(values);
        }
        return null;
    }

    private static Object defaultOf(Class<?> type) {
        return type == boolean.class ? false : type == int.class ? 0 : type == long.class ? 0L : null;
    }

    private static void assertBadRequest(String mentioned, org.junit.jupiter.api.function.Executable call) {
        ResponseStatusException e = assertThrows(ResponseStatusException.class, call);
        assertEquals(HttpStatus.BAD_REQUEST, e.getStatusCode());
        assertTrue(e.getReason().contains(mentioned), e.getReason());
    }

    private static DateUtil dateUtil() {
        DateUtil util = new DateUtil();
        util.interfaceTimezone = "UTC";
        return util;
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
            return answer.answer(method.getName(), args == null ? new Object[0] : args);
        };
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, handler);
    }

    private static void set(Object target, Class<?> owner, String field, Object value) throws Exception {
        Field f = owner.getDeclaredField(field);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static Batch batch(String batchId, String subBatchId) {
        Batch batch = new Batch();
        batch.setBatchId(batchId);
        batch.setSubBatchId(subBatchId);
        return batch;
    }

    private static final java.util.concurrent.atomic.AtomicLong KEYS = new java.util.concurrent.atomic.AtomicLong(2251799813685248L);

    private static Transfer transfer(String batchId, TransferStatus status, String amount) {
        Transfer transfer = new Transfer();
        transfer.setWorkflowInstanceKey(KEYS.incrementAndGet());
        transfer.setBatchId(batchId);
        transfer.setStatus(status);
        transfer.setAmount(amount == null ? null : new BigDecimal(amount));
        return transfer;
    }
}
