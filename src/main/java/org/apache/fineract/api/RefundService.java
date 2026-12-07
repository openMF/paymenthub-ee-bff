package org.apache.fineract.api;

import java.net.ConnectException;
import java.net.UnknownHostException;
import java.time.Clock;
import java.util.Optional;
import org.apache.fineract.operations.Refund;
import org.apache.fineract.operations.RefundRepository;
import org.apache.fineract.operations.RefundStatus;
import org.apache.fineract.operations.Transfer;
import org.apache.fineract.operations.TransferRepository;
import org.apache.fineract.operations.TransferStatus;
import org.json.JSONArray;
import org.json.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

/**
 * Refunds a completed incoming transfer by sending the reverse transfer to connector-channel, at most once per
 * transfer.
 *
 * <p>
 * Before calling channel, the refund is claimed by inserting a {@link Refund} row; {@code original_transaction_id}
 * is unique, so a second request for the same transfer, sequential or concurrent, can't claim it and gets a 409.
 * Channel gets {@code X-CorrelationID: refund-<transactionId>}, so the refund transfer can be found by that ID.
 *
 * <p>
 * The claim is released only when channel <em>certainly</em> didn't start the transfer: it answered 4xx, or it
 * couldn't be reached at all. Anything else (a 5xx, which channel also answers when its Zeebe call times out after
 * the broker may have started the flow; no answer; a 2xx without a transaction ID) leaves the claim PENDING and answers
 * "outcome unknown". An operator then checks channel for the correlation ID and, if no refund was started, releases
 * the claim with {@link #release(String)} so the refund can be requested again.
 */
@Service
public class RefundService {

    /** What to answer the caller: an HTTP status and a JSON body. */
    public record Result(int status, String body) {
    }

    private static final Logger logger = LoggerFactory.getLogger(RefundService.class);

    private final TransferRepository transferRepository;
    private final RefundRepository refundRepository;
    private final ChannelTransferClient channel;
    private final Clock clock;

    @Autowired
    public RefundService(TransferRepository transferRepository, RefundRepository refundRepository,
            ChannelTransferClient channel) {
        this(transferRepository, refundRepository, channel, Clock.systemUTC());
    }

    RefundService(TransferRepository transferRepository, RefundRepository refundRepository, ChannelTransferClient channel,
            Clock clock) {
        this.transferRepository = transferRepository;
        this.refundRepository = refundRepository;
        this.channel = channel;
        this.clock = clock;
    }

    /** The {@code X-CorrelationID} the refund of {@code transactionId} is sent with. */
    static String correlationId(String transactionId) {
        return "refund-" + transactionId;
    }

    public Result refund(String tenantId, String transactionId, String requestBody) {
        Transfer incoming = transferRepository.findFirstByTransactionIdAndDirection(transactionId, "INCOMING");
        if (incoming == null || !TransferStatus.COMPLETED.equals(incoming.getStatus())) {
            return message(HttpStatus.NOT_FOUND, "Requested incoming transfer does not exist or not yet completed!");
        }
        // The common repeat (a second click, a retry) is answered here; the UNIQUE key in claim() covers the race.
        if (refundRepository.findByOriginalTransactionId(transactionId).isPresent()) {
            return alreadyRefunded(transactionId);
        }
        Optional<Refund> claimed = claim(transactionId);
        if (claimed.isEmpty()) {
            return alreadyRefunded(transactionId);
        }
        Refund refund = claimed.get();
        String correlationId = correlationId(transactionId);

        ResponseEntity<String> answer;
        try {
            answer = channel.postTransfer(tenantId, correlationId, reverseTransfer(incoming, requestBody).toString());
        } catch (HttpClientErrorException e) {
            logger.warn("Refund of {} refused by channel with {}; it can be retried", transactionId, e.getStatusCode());
            refundRepository.delete(refund);
            return new Result(e.getStatusCode().value(), e.getResponseBodyAsString());
        } catch (HttpServerErrorException e) {
            logger.error("Refund of {}: channel answered {}; outcome unknown, refund left PENDING", transactionId,
                    e.getStatusCode());
            return outcomeUnknown(HttpStatus.BAD_GATEWAY, transactionId, "Payment Hub channel answered " + e.getStatusCode().value());
        } catch (ResourceAccessException e) {
            if (e.getCause() instanceof ConnectException || e.getCause() instanceof UnknownHostException) {
                logger.warn("Refund of {} not sent: channel unreachable ({}); it can be retried", transactionId, e.getMessage());
                refundRepository.delete(refund);
                return message(HttpStatus.BAD_GATEWAY, "Payment Hub channel unreachable; the refund was not sent and can be retried");
            }
            logger.error("Refund of {}: no answer from channel ({}); outcome unknown, refund left PENDING", transactionId,
                    e.getMessage());
            return outcomeUnknown(HttpStatus.GATEWAY_TIMEOUT, transactionId, "No answer from Payment Hub channel");
        }

        if (answer.getStatusCode().is4xxClientError()) {
            refundRepository.delete(refund);
            return new Result(answer.getStatusCode().value(), answer.getBody());
        }
        String refundTransactionId = refundTransactionId(answer.getBody());
        if (!answer.getStatusCode().is2xxSuccessful() || refundTransactionId == null) {
            logger.error("Refund of {}: channel answered {} without a transaction ID; outcome unknown, refund left PENDING",
                    transactionId, answer.getStatusCode());
            return outcomeUnknown(HttpStatus.BAD_GATEWAY, transactionId,
                    "Payment Hub channel answered " + answer.getStatusCode().value() + " without a transaction ID");
        }
        refund.markSent(refundTransactionId, clock.instant());
        refundRepository.save(refund);
        logger.info("Refund of {} sent as transaction {}", transactionId, refundTransactionId);
        return new Result(answer.getStatusCode().value(), answer.getBody());
    }

    /**
     * Releases a PENDING refund claim, after an operator has checked that channel holds no transfer with its
     * correlation ID. A SENT refund can't be released.
     */
    public Result release(String transactionId) {
        Optional<Refund> existing = refundRepository.findByOriginalTransactionId(transactionId);
        if (existing.isEmpty()) {
            return message(HttpStatus.NOT_FOUND, "No refund recorded for this transfer");
        }
        if (existing.get().getStatus() != RefundStatus.PENDING) {
            return alreadyRefunded(transactionId);
        }
        refundRepository.delete(existing.get());
        logger.warn("Refund claim for {} released by an operator; the refund can be requested again", transactionId);
        return message(HttpStatus.OK, "Refund claim released; the refund can be requested again");
    }

    /**
     * Inserts the claim; empty if a refund for this transfer already exists. With EclipseLink's batch writing a unique
     * key violation can surface at commit and in more than one exception type, so the outcome is decided by reading the
     * row back rather than by the exception.
     */
    private Optional<Refund> claim(String transactionId) {
        try {
            return Optional.of(refundRepository.save(new Refund(transactionId, clock.instant())));
        } catch (DataAccessException | TransactionException e) {
            if (refundRepository.findByOriginalTransactionId(transactionId).isPresent()) {
                return Optional.empty();
            }
            throw e;
        }
    }

    private Result alreadyRefunded(String transactionId) {
        JSONObject body = new JSONObject();
        body.put("response", "A refund for this transfer was already requested");
        body.put("clientCorrelationId", correlationId(transactionId));
        refundRepository.findByOriginalTransactionId(transactionId).ifPresent(existing -> {
            body.put("refundStatus", existing.getStatus().name());
            body.put("refundTransactionId", existing.getRefundTransactionId() == null ? JSONObject.NULL
                    : existing.getRefundTransactionId());
        });
        return new Result(HttpStatus.CONFLICT.value(), body.toString());
    }

    private static Result outcomeUnknown(HttpStatus status, String transactionId, String what) {
        JSONObject body = new JSONObject();
        body.put("response", what + "; the refund may have been started. Look for a transfer with client correlation ID "
                + correlationId(transactionId) + ". If there is none, release the claim with POST /api/v1/transfer/"
                + transactionId + "/refund/release and request the refund again.");
        body.put("refundStatus", RefundStatus.PENDING.name());
        body.put("clientCorrelationId", correlationId(transactionId));
        return new Result(status.value(), body.toString());
    }

    /** The reverse of {@code incoming}: its payee pays its payer the same amount, with the caller's optional comment. */
    static JSONObject reverseTransfer(Transfer incoming, String requestBody) {
        JSONObject request = new JSONObject();
        request.put("payer", party(incoming.getPayeePartyIdType(), incoming.getPayeePartyId()));
        request.put("payee", party(incoming.getPayerPartyIdType(), incoming.getPayerPartyId()));
        JSONObject amount = new JSONObject();
        amount.put("amount", incoming.getAmount());
        amount.put("currency", incoming.getCurrency());
        request.put("amount", amount);
        String comment = comment(requestBody);
        if (comment != null) {
            JSONObject extension = new JSONObject();
            extension.put("key", "comment");
            extension.put("value", comment);
            request.put("extensionList", new JSONObject().put("extension", new JSONArray().put(extension)));
        }
        return request;
    }

    private static JSONObject party(String idType, String id) {
        JSONObject info = new JSONObject();
        info.put("partyIdType", idType);
        info.put("partyIdentifier", id);
        return new JSONObject().put("partyIdInfo", info);
    }

    private static String comment(String requestBody) {
        if (requestBody == null || requestBody.isBlank()) {
            return null;
        }
        try {
            return new JSONObject(requestBody).optString("comment", null);
        } catch (Exception e) {
            logger.warn("Refund request body is not JSON; refunding without a comment");
            return null;
        }
    }

    /** Channel's {@code transactionId}, or null if the answer has none. */
    private static String refundTransactionId(String channelAnswer) {
        try {
            String id = channelAnswer == null ? null : new JSONObject(channelAnswer).optString("transactionId", null);
            return id == null || id.isBlank() || "null".equals(id) ? null : id;
        } catch (Exception e) {
            return null;
        }
    }

    private static Result message(HttpStatus status, String text) {
        return new Result(status.value(), new JSONObject().put("response", text).toString());
    }
}
