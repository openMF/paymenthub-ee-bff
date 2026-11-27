package org.apache.fineract.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.fineract.operations.Refund;
import org.apache.fineract.operations.RefundRepository;
import org.apache.fineract.operations.RefundStatus;
import org.apache.fineract.operations.Transfer;
import org.apache.fineract.operations.TransferRepository;
import org.apache.fineract.operations.TransferStatus;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

/**
 * PHEE-517: a refund must be sent at most once per transfer. The refunds table's UNIQUE key is emulated by
 * {@link FakeRefunds}; the repositories are plain proxies, as elsewhere in this module (no Mockito).
 */
class RefundServiceTest {

    private static final String TENANT = "bluebank";
    private static final String TXN = "txn-1";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-27T10:00:00Z"), ZoneOffset.UTC);

    private final FakeRefunds refunds = new FakeRefunds();
    private final List<String> sentToChannel = new ArrayList<>();

    @Test
    void firstRefundIsSentAndRecorded() {
        RefundService service = service(completedIncoming(), accepting("refund-txn-9"));

        RefundService.Result result = service.refund(TENANT, TXN, "{\"comment\":\"wrong payee\"}");

        assertEquals(202, result.status());
        assertEquals(1, sentToChannel.size());
        JSONObject sent = new JSONObject(sentToChannel.get(0));
        assertEquals("BOB", sent.getJSONObject("payer").getJSONObject("partyIdInfo").getString("partyIdentifier"));
        assertEquals("ALICE", sent.getJSONObject("payee").getJSONObject("partyIdInfo").getString("partyIdentifier"));
        assertEquals("wrong payee",
                sent.getJSONObject("extensionList").getJSONArray("extension").getJSONObject(0).getString("value"));
        Refund recorded = refunds.find(TXN).orElseThrow();
        assertEquals(RefundStatus.SENT, recorded.getStatus());
        assertEquals("refund-txn-9", recorded.getRefundTransactionId());
    }

    @Test
    void aRepeatedRefundIsRefusedWithoutCallingChannelAgain() {
        RefundService service = service(completedIncoming(), accepting("refund-txn-9"));
        service.refund(TENANT, TXN, null);

        RefundService.Result second = service.refund(TENANT, TXN, null);

        assertEquals(HttpStatus.CONFLICT.value(), second.status());
        assertEquals(1, sentToChannel.size());
        JSONObject body = new JSONObject(second.body());
        assertEquals("SENT", body.getString("refundStatus"));
        assertEquals("refund-txn-9", body.getString("refundTransactionId"));
    }

    @Test
    void concurrentRefundsOfOneTransferSendOneRefund() throws Exception {
        CountDownLatch bothClaiming = new CountDownLatch(2);
        AtomicInteger channelCalls = new AtomicInteger();
        refunds.beforeInsert = () -> {
            bothClaiming.countDown();
            await(bothClaiming);
        };
        RefundService service = service(completedIncoming(), (tenant, correlationId, body) -> {
            channelCalls.incrementAndGet();
            return ResponseEntity.accepted().body("{\"transactionId\":\"refund-txn-9\"}");
        });

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<RefundService.Result> a = pool.submit(() -> service.refund(TENANT, TXN, null));
            Future<RefundService.Result> b = pool.submit(() -> service.refund(TENANT, TXN, null));
            List<Integer> statuses = List.of(a.get(10, TimeUnit.SECONDS).status(), b.get(10, TimeUnit.SECONDS).status());

            assertEquals(1, channelCalls.get());
            assertTrue(statuses.contains(202) && statuses.contains(409), "one sent, one refused: " + statuses);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aRefundChannelRejectedWith4xxCanBeRetried() {
        AtomicInteger calls = new AtomicInteger();
        RefundService service = service(completedIncoming(), (tenant, correlationId, body) -> {
            if (calls.incrementAndGet() == 1) {
                throw HttpClientErrorException.create(HttpStatus.BAD_REQUEST, "bad", null,
                        "{\"error\":\"invalid\"}".getBytes(), null);
            }
            return ResponseEntity.accepted().body("{\"transactionId\":\"refund-txn-9\"}");
        });

        RefundService.Result first = service.refund(TENANT, TXN, null);
        assertEquals(400, first.status());
        assertTrue(refunds.find(TXN).isEmpty(), "the claim is released after a 4xx");

        RefundService.Result retry = service.refund(TENANT, TXN, null);
        assertEquals(202, retry.status());
        assertEquals(2, calls.get());
    }

    @Test
    void a5xxKeepsTheClaimBecauseChannelMayHaveStartedTheRefund() {
        AtomicInteger calls = new AtomicInteger();
        RefundService service = service(completedIncoming(), (tenant, correlationId, body) -> {
            calls.incrementAndGet();
            throw HttpServerErrorException.create(HttpStatus.INTERNAL_SERVER_ERROR, "boom", null, new byte[0], null);
        });

        RefundService.Result first = service.refund(TENANT, TXN, null);
        assertEquals(HttpStatus.BAD_GATEWAY.value(), first.status());
        assertEquals("refund-" + TXN, new JSONObject(first.body()).getString("clientCorrelationId"));
        assertEquals(RefundStatus.PENDING, refunds.find(TXN).orElseThrow().getStatus());
        assertEquals(HttpStatus.CONFLICT.value(), service.refund(TENANT, TXN, null).status());
        assertEquals(1, calls.get());
    }

    @Test
    void a2xxWithoutATransactionIdIsNotRecordedAsSent() {
        RefundService service = service(completedIncoming(),
                (tenant, correlationId, body) -> ResponseEntity.ok("{\"transactionId\":null}"));

        assertEquals(HttpStatus.BAD_GATEWAY.value(), service.refund(TENANT, TXN, null).status());
        assertEquals(RefundStatus.PENDING, refunds.find(TXN).orElseThrow().getStatus());
    }

    @Test
    void anOperatorCanReleaseAPendingClaimButNotASentRefund() {
        AtomicInteger calls = new AtomicInteger();
        RefundService service = service(completedIncoming(), (tenant, correlationId, body) -> {
            if (calls.incrementAndGet() == 1) {
                throw new ResourceAccessException("Read timed out", new SocketTimeoutException("Read timed out"));
            }
            return ResponseEntity.accepted().body("{\"transactionId\":\"refund-txn-9\"}");
        });
        service.refund(TENANT, TXN, null);

        assertEquals(200, service.release(TXN).status());
        assertEquals(202, service.refund(TENANT, TXN, null).status());
        assertEquals(HttpStatus.CONFLICT.value(), service.release(TXN).status(), "a SENT refund can't be released");
        assertEquals(404, service.release("unknown").status());
    }

    @Test
    void channelGetsADeterministicCorrelationId() {
        List<String> ids = new ArrayList<>();
        service(completedIncoming(), (tenant, correlationId, body) -> {
            ids.add(correlationId);
            return ResponseEntity.accepted().body("{\"transactionId\":\"r\"}");
        }).refund(TENANT, TXN, null);

        assertEquals(List.of("refund-" + TXN), ids);
    }

    @Test
    void anUnreachableChannelReleasesTheClaim() {
        RefundService refused = service(completedIncoming(), (tenant, correlationId, body) -> {
            throw new ResourceAccessException("I/O error", new ConnectException("Connection refused"));
        });
        assertEquals(HttpStatus.BAD_GATEWAY.value(), refused.refund(TENANT, TXN, null).status());
        assertTrue(refunds.find(TXN).isEmpty());

        RefundService unknownHost = service(completedIncoming(), (tenant, correlationId, body) -> {
            throw new ResourceAccessException("I/O error", new java.net.UnknownHostException("channel"));
        });
        assertEquals(HttpStatus.BAD_GATEWAY.value(), unknownHost.refund(TENANT, TXN, null).status());
        assertTrue(refunds.find(TXN).isEmpty());
    }

    @Test
    void aTimeoutKeepsTheClaimSoTheRefundIsNotSentTwice() {
        AtomicInteger calls = new AtomicInteger();
        RefundService service = service(completedIncoming(), (tenant, correlationId, body) -> {
            calls.incrementAndGet();
            throw new ResourceAccessException("Read timed out", new SocketTimeoutException("Read timed out"));
        });

        assertEquals(HttpStatus.GATEWAY_TIMEOUT.value(), service.refund(TENANT, TXN, null).status());
        assertEquals(RefundStatus.PENDING, refunds.find(TXN).orElseThrow().getStatus());
        assertEquals(HttpStatus.CONFLICT.value(), service.refund(TENANT, TXN, null).status());
        assertEquals(1, calls.get());
    }

    @Test
    void anIncompleteOrUnknownTransferIsNotRefunded() {
        Transfer inProgress = completedIncoming();
        inProgress.setStatus(TransferStatus.IN_PROGRESS);

        assertEquals(404, service(inProgress, accepting("x")).refund(TENANT, TXN, null).status());
        assertEquals(404, service(null, accepting("x")).refund(TENANT, TXN, null).status());
        assertTrue(sentToChannel.isEmpty());
        assertTrue(refunds.find(TXN).isEmpty());
    }

    // ---------------------------------------------------------------- fixtures

    private RefundService service(Transfer incoming, ChannelTransferClient channel) {
        TransferRepository transfers = (TransferRepository) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {TransferRepository.class}, (proxy, method, args) -> {
                    if (method.getName().equals("findFirstByTransactionIdAndDirection")) {
                        return TXN.equals(args[0]) && "INCOMING".equals(args[1]) ? incoming : null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        return new RefundService(transfers, refunds.proxy(), channel, CLOCK);
    }

    private ChannelTransferClient accepting(String refundTransactionId) {
        return (tenant, correlationId, body) -> {
            sentToChannel.add(body);
            return ResponseEntity.accepted().body("{\"transactionId\":\"" + refundTransactionId + "\"}");
        };
    }

    private static Transfer completedIncoming() {
        Transfer t = new Transfer();
        t.setTransactionId(TXN);
        t.setDirection("INCOMING");
        t.setStatus(TransferStatus.COMPLETED);
        t.setPayerPartyIdType("MSISDN");
        t.setPayerPartyId("ALICE");
        t.setPayeePartyIdType("MSISDN");
        t.setPayeePartyId("BOB");
        t.setAmount(new BigDecimal("10.50"));
        t.setCurrency("USD");
        return t;
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** RefundRepository over a map, with the table's UNIQUE (original_transaction_id) key. */
    private static final class FakeRefunds {
        private final Map<String, Refund> rows = new ConcurrentHashMap<>();
        private final AtomicLong ids = new AtomicLong();
        volatile Runnable beforeInsert = () -> { };

        Optional<Refund> find(String txn) {
            return Optional.ofNullable(rows.get(txn));
        }

        RefundRepository proxy() {
            return (RefundRepository) Proxy.newProxyInstance(RefundRepository.class.getClassLoader(),
                    new Class<?>[] {RefundRepository.class}, (p, method, args) -> switch (method.getName()) {
                        case "save" -> save((Refund) args[0]);
                        case "delete" -> rows.remove(((Refund) args[0]).getOriginalTransactionId());
                        case "findByOriginalTransactionId" -> find((String) args[0]);
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
        }

        private Refund save(Refund refund) {
            if (refund.getId() == null) {
                beforeInsert.run();
                if (rows.putIfAbsent(refund.getOriginalTransactionId(), refund) != null) {
                    throw new DataIntegrityViolationException("Duplicate entry for key 'uk_refunds_original_transaction_id'");
                }
                refund.setId(ids.incrementAndGet());
            } else {
                rows.put(refund.getOriginalTransactionId(), refund);
            }
            return refund;
        }
    }
}
