package org.apache.fineract.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.extern.slf4j.Slf4j;
import org.apache.fineract.config.PaymentModeConfiguration;
import org.apache.fineract.file.FileTransferService;
import org.apache.fineract.operations.*;
import org.apache.fineract.response.BatchAndSubBatchSummaryResponse;
import org.apache.fineract.response.SubBatchSummary;
import org.apache.fineract.service.BatchDbService;
import org.apache.fineract.service.BatchService;
import org.apache.fineract.utils.DateUtil;
import org.apache.fineract.config.properties.ApplicationProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.util.ObjectUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.apache.fineract.core.service.OperatorUtils.strip;

@Slf4j
@RestController
@SecurityRequirement(name = "auth")
@RequestMapping("/api/v1")
public class BatchApi {

    /** Note the importer writes on a batch whose flow failed (incident, or a "Failed" end event). */
    static final String FAILED_BATCH_NOTE = BatchFlow.FAILED_BATCH_NOTE;
    @Autowired
    private TransferRepository transferRepository;

    @Autowired
    private BatchRepository batchRepository;

    @Autowired
    private VariableRepository variableRepository;

    @Autowired
    @Qualifier("awsStorage")
    private FileTransferService fileTransferService;

    @Autowired
    private PaymentModeConfiguration paymentModeConfig;

    @Autowired
    private DateUtil dateUtil;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private BatchDbService batchDbService;

    @Autowired
    private ApplicationProperties applicationProperties;
    @Autowired
    private BatchService batchService;

    private static boolean isBatchField(String name) {
        for (Class<?> type = Batch.class; type != null && type != Object.class; type = type.getSuperclass()) {
            for (java.lang.reflect.Field field : type.getDeclaredFields()) {
                if (field.getName().equals(name) && !java.lang.reflect.Modifier.isStatic(field.getModifiers())
                        && !name.startsWith("_persistence")) {
                    return true;
                }
            }
        }
        return false;
    }

    private Sort getSortObject(String sort) {
        Sort.Direction sortDirection;
        String sortedBy;
        if (sort.contains("+") && sort.split("\\+").length == 2) {
            sortDirection = Sort.Direction.ASC;
            sortedBy = sort.split("\\+")[1];
        } else if (sort.contains("-") && sort.split("-").length == 2) {
            sortDirection = Sort.Direction.DESC;
            sortedBy = sort.split("-")[1];
        } else {
            sortDirection = Sort.Direction.ASC;
            sortedBy = sort;
        }
        sortedBy = sortedBy.replace(" ", "");
        // an unknown field failed when the query was compiled, as a 500 (PHEE-504)
        if (!isBatchField(sortedBy)) {
            throw QueryParams.badRequest("sort names no batch field: " + sortedBy);
        }
        log.info("Sorting by: {} and Sorting direction: {}", sortedBy, sortDirection.name());
        return Sort.by(sortDirection, sortedBy);
    }

    @GetMapping("/batches")
    public BatchPaginatedResponse getBatch(@RequestParam(value = "offset", required = false, defaultValue = "0")
                                           Integer offset,
                                           @RequestParam(value = "limit", required = false, defaultValue = "10")
                                           Integer limit,
                                           @RequestParam(value = "sort", required = false,
                                                   defaultValue = "-startedAt") String sort,
                                           @RequestParam(value = "dateFrom", required = false) String startFrom,
                                           @RequestParam(value = "dateTo", required = false) String startTo,
                                           @RequestParam(value = "registeringInstitutionId", required = false,
                                                   defaultValue = BatchRepository.ANY) String registeringInstituteId,
                                           @RequestParam(value = "payerFsp", required = false, defaultValue = BatchRepository.ANY)
                                               String payerFsp,
                                           @RequestParam(value = "batchId", required = false, defaultValue = BatchRepository.ANY)
                                               String batchId,
                                           HttpServletResponse httpServletResponse) {
        log.info("Registering Id: {}, PayerFsp: {}, batchId: {}", registeringInstituteId, payerFsp, batchId);
        // bad input is a 400 naming the parameter; anything else is a 500 (every exception was a 400 with no body,
        // and limit=0 divided by zero) (PHEE-504)
        if (offset < 0) {
            throw QueryParams.badRequest("offset must be 0 or more");
        }
        if (limit < 1 || limit > QueryParams.MAX_PAGE_SIZE) {
            throw QueryParams.badRequest("limit must be between 1 and " + QueryParams.MAX_PAGE_SIZE);
        }
        Sort sortObject = getSortObject(sort);
        PageRequest pager = QueryParams.page(Math.floorDiv(offset, limit), limit, sortObject);
        // checked here so a bad date is a 400; the queries below take the UTC string
        QueryParams.utcDate("dateFrom", startFrom, dateUtil);
        QueryParams.utcDate("dateTo", startTo, dateUtil);
        if (startFrom != null) {
            startFrom = dateUtil.getUTCFormat(startFrom);
        }
        if (startTo != null) {
            startTo = dateUtil.getUTCFormat(startTo);
        }
        String from = startFrom;
        String to = startTo;
        return QueryParams.query("sort", () -> {
            BatchPaginatedResponse batchPaginatedResponse;

            if (from != null && to != null) {
                batchPaginatedResponse = batchDbService.getBatch(from, to, registeringInstituteId, payerFsp, batchId, pager);
            } else if (from != null) {
                batchPaginatedResponse = batchDbService.getBatchDateFrom(from, registeringInstituteId, payerFsp, batchId, pager);
            } else if (to != null) {
                batchPaginatedResponse = batchDbService.getBatchDateTo(to, registeringInstituteId, payerFsp, batchId, pager);
            } else {
                batchPaginatedResponse = batchDbService.getBatch(registeringInstituteId, payerFsp, batchId, pager);
            }
            // the rows are the stored batches, whose status is written only when someone reads the batch: a batch whose
            // flow failed shows FAILED (PHEE-512)
            if (batchPaginatedResponse.getData() != null) {
                batchPaginatedResponse.getData().stream().filter(BatchFlow::failed).forEach(batch -> batch.setStatus(BatchStatus.FAILED));
            }
            return batchPaginatedResponse;
        });
    }

    @GetMapping("/batch")
    public ResponseEntity<Object> batchDetails(@RequestParam(value = "batchId", required = false) String batchId,
                                               @RequestParam(value = "requestId", required = false) String requestId) {
        Batch batch = batchRepository.findByBatchId(batchId);

        if (batch == null) {
            String errorMessage = "Batch corresponding to batchId: " + batchId + " does not exist.";
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(errorMessage);
        }
        return ResponseEntity.ok(generateBatchSummaryResponse(batch));
    }

    @GetMapping("/batch/{batchId}")
    public ResponseEntity<Object> batchAggregation(@PathVariable(value = "batchId") String batchId,
                                     @RequestParam(value = "requestId", required = false) String requestId,
                                     @RequestParam(value = "command", required = false, defaultValue = "aggregate") String command) {
        Batch batch = batchRepository.findByBatchId(batchId);

        if (batch == null) {
            String errorMessage = "Batch corresponding to batchId: " + batchId + " does not exist.";
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(errorMessage);
        }
        return ResponseEntity.ok(generateDetails(batch));
    }

    @GetMapping("/batch/detail")
    public Page<Transfer> batchDetails(HttpServletResponse httpServletResponse,
                                       @RequestParam(value = "batchId") String batchId,
                                       @RequestParam(value = "status", defaultValue = "ALL") String status,
                                       @RequestParam(value = "pageNo", defaultValue = "0") Integer pageNo,
                                       @RequestParam(value = "pageSize", defaultValue = "10") Integer pageSize,
                                       @RequestParam(value = "command", required = false, defaultValue = "json") String command) {

        if (command.equalsIgnoreCase("download")) {
            Batch batch = batchRepository.findByBatchId(batchId);
            if (batch != null && batch.getResult_file() != null) {
                httpServletResponse.setHeader("Location", batch.getResult_file());
                httpServletResponse.setStatus(302);
            } else {
                httpServletResponse.setStatus(404);
            }
            return null;
        }

        PageRequest pager = QueryParams.page(pageNo, pageSize, Sort.unsorted());
        String wanted = status.toUpperCase(java.util.Locale.ROOT);
        boolean all = "ALL".equals(wanted);
        if (!all && !List.of("COMPLETED", "IN_PROGRESS", "FAILED").contains(wanted)) {
            throw QueryParams.badRequest("status must be ALL, COMPLETED, IN_PROGRESS or FAILED");
        }
        // A Mojaloop batch has its transfers under the sub-batch IDs, a closedloop batch under the parent batchId even
        // when it has sub-batch rows. The status filter always queried the parent, so status=FAILED listed nothing for
        // a Mojaloop batch (PHEE-504); one query covers both.
        return all ? transferRepository.findAllInBatchOrSubBatches(batchId, pager)
                : transferRepository.findAllInBatchOrSubBatchesWithStatus(batchId, TransferStatus.valueOf(wanted), pager);
    }

    @GetMapping("/batch/transactions")
    public HashMap<String, String> batchTransactionDetails(@RequestParam String batchId) {
        Batch batch = batchRepository.findByBatchId(batchId);
        if (batch != null) {
            List<Transfer> transfers = transferRepository.findAllByBatchId(batch.getBatchId());
            HashMap<String, String> status = new HashMap<>();
            for (Transfer transfer : transfers) {
                status.put(transfer.getTransactionId(), transfer.getStatus().name());
            }
            return status;
        } else {
            return null;
        }
    }
    @GetMapping("/batches/{batchId}")
    public <T>ResponseEntity<T> getBatchAndSubBatchSummary(@PathVariable String batchId,
                                                                                      @RequestHeader(name = "X-Correlation-ID") String clientCorrelationId,
                                                                                      @RequestParam(value = "offset", required = false, defaultValue = "0")
                                                                                          Integer offset,
                                                                                      @RequestParam(value = "limit", required = false, defaultValue = "10")
                                                                                          Integer limit,
                                                                                      @RequestParam(value = "associations", required = false)
                                                                                          String associations,
                                                                                      @RequestParam(value = "orderBy", required = false, defaultValue = "instructionId")
                                                                                          String orderBy,
                                                                                      @RequestParam(value = "sortBy", required = false, defaultValue = "asc")
                                                                                          String sortBy){

        if (associations!=null && associations.equals("all")) {
            PaymentBatchDetail response = batchService.getPaymentBathDetail(batchId, clientCorrelationId, offset, limit, orderBy, sortBy);
            if (ObjectUtils.isEmpty(response)) {
                return new ResponseEntity<>(HttpStatus.NOT_FOUND);
            }

            return (ResponseEntity<T>) new ResponseEntity<>(response, HttpStatus.OK);

        } else {
            BatchAndSubBatchSummaryResponse response = batchService.getBatchAndSubBatchSummary(batchId, clientCorrelationId);

            if (ObjectUtils.isEmpty(response)) {
                return new ResponseEntity<>(HttpStatus.NOT_FOUND);
            }

            return (ResponseEntity<T>) new ResponseEntity<>(response, HttpStatus.OK);
        }
    }
    @GetMapping("/batches/{batchId}/subBatches/{subBatchId}")
    public <T>ResponseEntity<T> getSubBatchPaymentDetail(@PathVariable String batchId, @PathVariable String subBatchId,
                                                           @RequestHeader(name = "X-Correlation-ID") String clientCorrelationId,
                                                           @RequestParam(value = "offset", required = false, defaultValue = "0")
                                                           Integer offset,
                                                           @RequestParam(value = "limit", required = false, defaultValue = "10")
                                                           Integer limit,
                                                         @RequestParam(value = "orderBy", required = false, defaultValue = "instructionId")
                                                             String orderBy,
                                                         @RequestParam(value = "sortBy", required = false, defaultValue = "asc")
                                                             String sortBy){

        SubBatchSummary response = batchService.getPaymentSubBatchDetail(batchId, subBatchId, clientCorrelationId, offset, limit, orderBy, sortBy);

        if (ObjectUtils.isEmpty(response)) {
            return new ResponseEntity<>(HttpStatus.NOT_FOUND);
        }

        return (ResponseEntity<T>) new ResponseEntity<>(response, HttpStatus.OK);
    }
    private void saveBatch(Batch batch,Long completed,Long ongoing,Long failed,
                           Long totalTransfers,BigDecimal totalAmount,BigDecimal totalCompletedAmount,
                           BigDecimal totalOngoingAmount,BigDecimal totalFailedAmount){
        String before = figures(batch);
        saveFigures(batch, completed, ongoing, failed, totalTransfers, totalAmount, totalCompletedAmount, totalOngoingAmount, totalFailedAmount);
        saveIfChanged(batch, before);
    }

    /**
     * Saves the row if anything differs from {@code before}. This runs on every read of the batch (bulk-processor and
     * connector-bulk poll it): every read used to save the row, racing the importer's writes (PHEE-504).
     */
    private void saveIfChanged(Batch batch, String before) {
        if (!before.equals(figures(batch))) {
            batchRepository.save(batch);
        }
    }

    /** The counts and amounts, to tell whether the batch's outcome changed since the result file was written. */
    private static String countsOf(Batch batch) {
        return String.join("|", String.valueOf(batch.getCompleted()), String.valueOf(batch.getFailed()), String.valueOf(batch.getOngoing()),
                String.valueOf(batch.getTotalTransactions()), plain(batch.getCompletedAmount()), plain(batch.getFailedAmount()));
    }

    /**
     * An amount without trailing zeros, so a row read back from decimal(19,4) (26.7500) compares equal to the same
     * figure worked out from the transfers (26.75), and a read that changes nothing doesn't save the row.
     */
    static String plain(BigDecimal amount) {
        return amount == null ? "null" : amount.stripTrailingZeros().toPlainString();
    }

    /** An amount at the scale of the decimal(19,4) columns (PHEE-530). */
    static BigDecimal stored(BigDecimal amount) {
        return amount == null ? null : amount.setScale(4, RoundingMode.HALF_EVEN);
    }

    private static BigDecimal orZero(BigDecimal amount) {
        return amount == null ? BigDecimal.ZERO : amount;
    }

    private void saveFigures(Batch batch,Long completed,Long ongoing,Long failed,
                           Long totalTransfers,BigDecimal totalAmount,BigDecimal totalCompletedAmount,
                           BigDecimal totalOngoingAmount,BigDecimal totalFailedAmount){
        batch.setCompleted(completed);
        batch.setFailed(failed);
        batch.setOngoing(ongoing);
        batch.setTotalTransactions(totalTransfers);
        // the scale the columns store, so a batch reads the same whether its figures were just worked out or read back
        batch.setTotalAmount(stored(totalAmount));
        batch.setCompletedAmount(stored(totalCompletedAmount));
        batch.setOngoingAmount(stored(totalOngoingAmount));
        batch.setFailedAmount(stored(totalFailedAmount));
        // This runs on every read of a batch, so "now" is only a completed time once no transfer is
        // still ongoing, and an earlier one is kept. A batch row the importer owns gets its flow's
        // real end time from the importer when the flow completes.
        if (batch.getCompletedAt() == null && totalTransfers > 0 && ongoing == 0) {
            batch.setCompletedAt(new Date());
        }
        batch.setStatus(statusOf(batch, completed, ongoing, failed, totalTransfers));
    }

    /**
     * A batch whose flow ended at a failure (the importer's note) is FAILED, whatever its transfers say: one that failed
     * before any transfer started has 0 of 0 completed, and was stored as COMPLETED (PHEE-512). Otherwise as
     * before: all completed, some ongoing, or some failed; with none of those, the status is left as it is.
     */
    static BatchStatus statusOf(Batch batch, Long completed, Long ongoing, Long failed, Long totalTransfers) {
        if (BatchFlow.failed(batch)) {
            return BatchStatus.FAILED;
        }
        if (completed.equals(totalTransfers)) {
            return BatchStatus.COMPLETED;
        } else if (ongoing > 0) {
            return BatchStatus.IN_PROGRESS;
        } else if (failed > 0) {
            return BatchStatus.FAILED;
        }
        return batch.getStatus();
    }

    /** What saveBatch can change, to tell whether a read changed anything. */
    private static String figures(Batch batch) {
        return String.join("|", String.valueOf(batch.getCompleted()), String.valueOf(batch.getFailed()), String.valueOf(batch.getOngoing()),
                String.valueOf(batch.getTotalTransactions()), plain(batch.getTotalAmount()), plain(batch.getCompletedAmount()),
                plain(batch.getOngoingAmount()), plain(batch.getFailedAmount()), String.valueOf(batch.getCompletedAt()),
                String.valueOf(batch.getStatus()), String.valueOf(batch.getResult_file()));
    }

    /** Every transfer's paymentMode variable, by workflow instance key, in chunks of 1,000 keys. */
    private Map<Long, String> paymentModesOf(List<Transfer> transfers) {
        List<Long> keys = transfers.stream().map(Transfer::getWorkflowInstanceKey).filter(java.util.Objects::nonNull).distinct().toList();
        Map<Long, String> modes = new HashMap<>();
        for (int from = 0; from < keys.size(); from += 1000) {
            for (Object[] row : variableRepository.findValuesByNameAndWorkflowInstanceKeyIn("paymentMode",
                    keys.subList(from, Math.min(from + 1000, keys.size())))) {
                modes.putIfAbsent((Long) row[0], (String) row[1]);
            }
        }
        return modes;
    }
    /**
     * When the batch's result file was written, as an ISO 8601 instant; null while there is no file (PHEE-492). Rows
     * stored before this kept the time of their last change, so a time without a file isn't reported.
     */
    static String resultGeneratedAt(Batch batch) {
        java.util.Date at = batch.getResultGeneratedAt();
        boolean noFile = batch.getResult_file() == null || batch.getResult_file().isEmpty();
        return at == null || noFile ? null : java.time.Instant.ofEpochMilli(at.getTime()).toString();
    }

    private BatchDTO getBatchSummary(Batch batch,String modes) {
        Double batchCompletedPercent = 0.0;
        Double batchFailedPercent = 0.0;
        if (batch.getCompleted() != null){
            batchCompletedPercent = (double) batch.getCompleted() / batch.getTotalTransactions() * 100;
        }
        if(batch.getFailed() != null){
            batchFailedPercent = (double) batch.getFailed() / batch.getTotalTransactions() * 100;
        }

        BatchDTO response = new BatchDTO(batch.getBatchId(),
                batch.getRequestId(), batch.getTotalTransactions(), batch.getOngoing(),
                batch.getFailed(), batch.getCompleted(),orZero(batch.getTotalAmount()),orZero(batch.getCompletedAmount()),
                orZero(batch.getOngoingAmount()), orZero(batch.getFailedAmount()), batch.getResult_file(), batch.getNote(),
                batchFailedPercent.toString(),batchCompletedPercent.toString(), batch.getRegisteringInstitutionId(),
                batch.getPayerFsp(), batch.getCorrelationId());

        response.setCreatedAt("" + batch.getStartedAt());
        response.setCurrency(batch.getCurrency());
        response.setResultGeneratedAt(resultGeneratedAt(batch));
        response.setModes(modes);
        response.setPurpose("Unknown purpose");

        if (BatchFlow.failed(batch)) {
            // the batch flow itself failed (importer note), whatever its transfers say
            response.setStatus("Failed");
        } else if (batch.getCompleted().longValue() == batch.getTotalTransactions().longValue()) {
            response.setStatus("COMPLETED");
        } else if (batch.getOngoing() != 0 && batch.getCompletedAt() == null) {
            response.setStatus("Pending");
        } else if (batch.getFailed() != null && batch.getFailed() > 0) {
            response.setStatus("Failed");
        } else {
            response.setStatus("UNKNOWN");
        }

        return response;
    }
    /**
     * Recomputes and saves the batch row's figures from its transfers.
     *
     * @param parentHoldsThePayments the batch's payment transfers are filed under the parent batch ID, not their
     *            sub-batches' (closedloop before PHEE-489): a sub-batch is then counted from the parent's transfers
     * @return true if this is a sub-batch that was counted from the parent batch's transfers
     */
    private boolean evaluateBatchSummary(Batch batch, boolean parentHoldsThePayments) {
        // taken before the result file is set, so a newly written file is saved even when no count changed
        String before = figures(batch);
        boolean countedFromParent = false;
        boolean anyUnfinished = false;
        Long completed = 0L;
        Long failed = 0L;
        Long total = 0L;
        Long ongoing = 0L;
        BigDecimal totalAmount = BigDecimal.ZERO;
        BigDecimal completedAmount = BigDecimal.ZERO;
        BigDecimal ongoingAmount = BigDecimal.ZERO;
        BigDecimal failedAmount = BigDecimal.ZERO;
        List<Transfer> transfers = null;
        if(batch.getSubBatchId()!=null){
            transfers = transferRepository.findAllByBatchId(batch.getSubBatchId());
            if (transfers.isEmpty() && parentHoldsThePayments) {
                // closedloop before PHEE-489: the transfers are under the parent batchId, not the sub-batch ID
                transfers = transferRepository.findAllByBatchId(batch.getBatchId());
                countedFromParent = true;
            }
        }else{
            transfers = transferRepository.findAllByBatchId(batch.getBatchId());
        }

            // one query for every transfer's paymentMode, not one per transfer (PHEE-504)
            Map<Long, String> paymentModes = paymentModesOf(transfers);
            for (Transfer transfer : transfers) {
                String paymentMode = paymentModes.get(transfer.getWorkflowInstanceKey());
                if (paymentMode != null) {
                    // this will prevent 2x count of variables by eliminating data from transfers table
                    if (paymentModeConfig.getByMode(strip(paymentMode))
                            .getType().equalsIgnoreCase("BATCH")) {
                        continue;
                    }
                }
                total++;
                if (transfer.getStatus() == null || !(TransferStatus.COMPLETED.equals(transfer.getStatus())
                        || TransferStatus.FAILED.equals(transfer.getStatus())
                        || TransferStatus.IN_PROGRESS.equals(transfer.getStatus()))) {
                    // UNKNOWN, EXCEPTION (a Zeebe incident, which can be resolved) or none yet: not final
                    anyUnfinished = true;
                }
                // a transfer with no amount (yet) still counts, with amount 0, instead of failing the whole summary
                BigDecimal amount = transfer.getAmount() != null ? transfer.getAmount() : BigDecimal.ZERO;
                totalAmount = totalAmount.add(amount);
                if (TransferStatus.COMPLETED.equals(transfer.getStatus())) {
                    completed++;
                    completedAmount = completedAmount.add(amount);
                } else if (TransferStatus.FAILED.equals(transfer.getStatus())) {
                    failed++;
                    failedAmount = failedAmount.add(amount);
                } else if (TransferStatus.IN_PROGRESS.equals(transfer.getStatus())) {
                    if (transfer.getCompletedAt() == null || transfer.getCompletedAt().toString().isEmpty()) {
                        ongoing++;
                        ongoingAmount = ongoingAmount.add(amount);
                    } else {
                        completed++;
                        completedAmount = completedAmount.add(amount);
                    }
                }
            }
        // Written when the batch has finished, and again whenever its figures change after that: it was written the first
        // time anyone read the batch, even mid-run, and never again. A closedloop batch's transfers all have a
        // completedAt, so a read during the importer's insert loop looks finished; the next read, with more
        // transfers, rewrites the file (PHEE-504).
        boolean finished = total > 0 && ongoing == 0 && !anyUnfinished;
        String countsBefore = countsOf(batch);
        saveFigures(batch, completed, ongoing, failed, total, totalAmount, completedAmount, ongoingAmount, failedAmount);
        boolean noFile = batch.getResult_file() == null || batch.getResult_file().isEmpty();
        if (finished && (noFile || !countsBefore.equals(countsOf(batch)))) {
            String file = createDetailsFile(transfers);
            if (file != null) {
                batch.setResult_file(file);
                // when the file was written, nothing else: it was stamped on every change of the figures (PHEE-492)
                batch.setResultGeneratedAt(new Date());
            }
        }
        saveIfChanged(batch, before);
        return countedFromParent;
    }
    private Batch getParentBatchSummary(List<Batch> batches){
        StringBuilder modes = new StringBuilder();

        Long subBatchFailed = 0L;
        Long subBatchCompleted = 0L;
        Long subBatchOngoing = 0L;
        Long subBatchTotal = 0L;

        BigDecimal totalAmount = BigDecimal.ZERO;
        BigDecimal completedAmount = BigDecimal.ZERO;
        BigDecimal ongoingAmount = BigDecimal.ZERO;
        BigDecimal failedAmount = BigDecimal.ZERO;
        Batch parentBatch = null;

        for (Batch bt : batches) {
            if (bt.getPaymentMode() != null && !modes.toString().contains(bt.getPaymentMode())) {
                if (!modes.toString().equals("")) {
                    modes.append(",");
                }
                modes.append(bt.getPaymentMode());
            }
            if (bt.getSubBatchId() == null || bt.getSubBatchId().isEmpty()) {
                parentBatch = bt;
                continue;
            }
            if (bt.getFailed() != null) {
                subBatchFailed += bt.getFailed();
                failedAmount = failedAmount.add(orZero(bt.getFailedAmount()));
            }
            if (bt.getCompleted() != null) {
                subBatchCompleted += bt.getCompleted();
                completedAmount = completedAmount.add(orZero(bt.getCompletedAmount()));
            }
            if (bt.getOngoing() != null) {
                subBatchOngoing += bt.getOngoing();
                ongoingAmount = ongoingAmount.add(orZero(bt.getOngoingAmount()));
            }
            if (bt.getTotalTransactions() != null) {
                subBatchTotal += bt.getTotalTransactions();
                totalAmount = totalAmount.add(orZero(bt.getTotalAmount()));
            }
        }
        if (parentBatch != null) {
            // transfers filed under the parent itself, not a sub-batch: the payees the account lookup left out
            // (PHEE-542), so they count as failed in the batch's figures
            OwnTransfers own = OwnTransfers.of(transferRepository.findAllByBatchId(parentBatch.getBatchId()));
            subBatchFailed += own.failed();
            subBatchCompleted += own.completed();
            subBatchOngoing += own.ongoing();
            subBatchTotal += own.total();
            failedAmount = failedAmount.add(own.failedAmount());
            completedAmount = completedAmount.add(own.completedAmount());
            ongoingAmount = ongoingAmount.add(own.ongoingAmount());
            totalAmount = totalAmount.add(own.totalAmount());
        }
        saveBatch(parentBatch,subBatchCompleted,subBatchOngoing,subBatchFailed,subBatchTotal,
                totalAmount,completedAmount,ongoingAmount,failedAmount);
        return  parentBatch;
    }

    /** Counts and amounts of transfers by status: FAILED, COMPLETED, and the rest as ongoing (PHEE-542). */
    record OwnTransfers(long completed, long failed, long ongoing, BigDecimal completedAmount, BigDecimal failedAmount,
            BigDecimal ongoingAmount) {

        long total() {
            return completed + failed + ongoing;
        }

        BigDecimal totalAmount() {
            return completedAmount.add(failedAmount).add(ongoingAmount);
        }

        static OwnTransfers of(List<Transfer> transfers) {
            long completed = 0;
            long failed = 0;
            long ongoing = 0;
            BigDecimal completedAmount = BigDecimal.ZERO;
            BigDecimal failedAmount = BigDecimal.ZERO;
            BigDecimal ongoingAmount = BigDecimal.ZERO;
            for (Transfer transfer : transfers == null ? List.<Transfer>of() : transfers) {
                BigDecimal amount = transfer.getAmount() == null ? BigDecimal.ZERO : transfer.getAmount();
                if (transfer.getStatus() == TransferStatus.FAILED) {
                    failed++;
                    failedAmount = failedAmount.add(amount);
                } else if (transfer.getStatus() == TransferStatus.COMPLETED) {
                    completed++;
                    completedAmount = completedAmount.add(amount);
                } else {
                    ongoing++;
                    ongoingAmount = ongoingAmount.add(amount);
                }
            }
            return new OwnTransfers(completed, failed, ongoing, completedAmount, failedAmount, ongoingAmount);
        }
    }
    /**
     * A batch with sub-batches (Mojaloop) has its transfers under the sub-batch IDs, and the download link reads the
     * parent's result file. That file was written from the parent's own transfers, so it had no rows; it is written
     * from all the sub-batches' transfers once they have all finished, and again if the totals change (PHEE-504).
     */
    private void writeParentResultFile(Batch parent, List<Batch> batches, String countsBefore) {
        if (parent == null) {
            return;
        }
        // finished when every sub-batch is (each has its result file, written only when all its transfers are final)
        boolean finished = parent.getTotalTransactions() != null && parent.getTotalTransactions() > 0 && parent.getOngoing() != null
                && parent.getOngoing() == 0 && batches.stream().filter(b -> b.getSubBatchId() != null && !b.getSubBatchId().isEmpty())
                        .allMatch(b -> b.getResult_file() != null && !b.getResult_file().isEmpty());
        boolean noFile = parent.getResult_file() == null || parent.getResult_file().isEmpty();
        if (!finished || (!noFile && countsBefore.equals(countsOf(parent)))) {
            return;
        }
        // the parent's own rows too: the payees the account lookup left out, which the figures count (PHEE-542)
        List<Transfer> transfers = new ArrayList<>(transferRepository.findAllByBatchId(parent.getBatchId()));
        for (Batch subBatch : batches) {
            if (subBatch.getSubBatchId() != null && !subBatch.getSubBatchId().isEmpty()) {
                transfers.addAll(transferRepository.findAllByBatchId(subBatch.getSubBatchId()));
            }
        }
        String file = createDetailsFile(transfers);
        if (file != null) {
            parent.setResult_file(file);
            parent.setResultGeneratedAt(new Date());
            batchRepository.save(parent);
        }
    }

    /**
     * Whether a split batch's payment transfers are filed under the parent batch ID (closedloop before PHEE-489)
     * rather than under their sub-batches. Only then is a sub-batch with no transfers counted from the parent's. The
     * parent also holds transfers of its own that are not payments: the payees the account lookup left out and the
     * rows dedup failed (PHEE-542), filed under the batch's own workflow. Counting a sub-batch from those read
     * a running Mojaloop batch as "1 of 1, Failed", and stamped it completed.
     */
    private boolean parentHoldsThePayments(Batch parent, List<Batch> batches) {
        if (parent == null) {
            return false;
        }
        for (Batch subBatch : batches) {
            if (subBatch.getSubBatchId() != null && !subBatch.getSubBatchId().isEmpty()
                    && !transferRepository.findAllByBatchId(subBatch.getSubBatchId()).isEmpty()) {
                return false;
            }
        }
        Long batchWorkflow = parent.getWorkflowInstanceKey();
        return transferRepository.findAllByBatchId(parent.getBatchId()).stream()
                .anyMatch(t -> batchWorkflow == null || !batchWorkflow.equals(t.getWorkflowInstanceKey()));
    }

    private BatchDTO generateDetails(Batch batch){

        StringBuilder modes = new StringBuilder();
        List<Batch> batches = batchRepository.findAllByBatchId(batch.getBatchId());
        boolean subBatchCountedFromParent = false;
        Batch parentBatch = null;
        for (Batch subBatch:batches){
            if (subBatch.getPaymentMode() != null && !modes.toString().contains(subBatch.getPaymentMode())) {
                if (!modes.toString().equals("")) {
                    modes.append(",");
                }
                modes.append(subBatch.getPaymentMode());
            }
            if (subBatch.getSubBatchId() == null || subBatch.getSubBatchId().isEmpty()) {
                parentBatch = subBatch;
            }
        }
        boolean parentHoldsThePayments = batches.size() > 1 && parentHoldsThePayments(parentBatch, batches);
        for (Batch subBatch : batches) {
            if (subBatch.getSubBatchId() != null && !subBatch.getSubBatchId().isEmpty()) {
                subBatchCountedFromParent |= evaluateBatchSummary(subBatch, parentHoldsThePayments);
            }
        }
        // The parent is evaluated from its own transfers only when it has some: alone, or when a sub-batch was counted
        // from it (closedloop). A Mojaloop parent has none; evaluating it saved "COMPLETED, 0 of 0" before its
        // summed totals were saved, two writes per read (PHEE-504).
        if (parentBatch != null && (batches.size() == 1 || subBatchCountedFromParent)) {
            evaluateBatchSummary(parentBatch, false);
        }
        Batch parentBatchSummary = null;
        if(batches.size()==1){
            parentBatchSummary = batch;
        } else if (subBatchCountedFromParent && parentBatch != null) {
            // Each such sub-batch counted all of the parent's transfers, so adding the sub-batches up would count every
            // transfer once per sub-batch. The parent row was evaluated from its own transfers above: use that.
            // Interim: nothing yet links a transfer to its sub-batch (PHEE-421).
            parentBatchSummary = parentBatch;
        }else{
            String parentCountsBefore = parentBatch == null ? "" : countsOf(parentBatch);
            parentBatchSummary = getParentBatchSummary(batches);
            writeParentResultFile(parentBatchSummary, batches, parentCountsBefore);
        }


        return getBatchSummary(parentBatchSummary, modes.toString());
    }

    private String createDetailsFile(List<Transfer> transfers) {
        // The file used to be created in the working directory and left there after the
        // upload, so every export grew the container filesystem until the pod restarted.
        File tempFile;
        try {
            tempFile = File.createTempFile(System.currentTimeMillis() + "_response", ".csv");
        } catch (IOException e) {
            log.error("Could not create the batch details file", e);
            return null;
        }
        try (
                // FileWriter without a charset uses the platform default, which decides how
                // party names are written into a CSV an operator downloads.
                Writer writer = new OutputStreamWriter(new FileOutputStream(tempFile), StandardCharsets.UTF_8);
                BufferedWriter bw = new BufferedWriter(writer)) {
            BatchResultFile.write(transfers, bw);
            bw.flush();
            return fileTransferService.uploadFile(tempFile, applicationProperties.bucketName());
        } catch (Exception e) {
            log.error("Could not write the batch details file", e);
        } finally {
            if (!tempFile.delete()) {
                log.warn("Could not delete the temporary batch details file {}", tempFile.getAbsolutePath());
            }
        }
        return null;
    }

    private BatchDTO generateBatchSummaryResponse(Batch batch) {
        double batchFailedPercent = 0;
        double batchCompletedPercent = 0;

        if(batch.getTotalTransactions() != null){
            batchFailedPercent = ((double) batch.getFailed()) / batch.getTotalTransactions() * 100;
            batchCompletedPercent = ((double) batch.getCompleted()) / batch.getTotalTransactions() * 100;
        }

        DecimalFormat decimalFormat = new DecimalFormat("#.##");
        decimalFormat.setRoundingMode(RoundingMode.FLOOR);

        BatchDTO batchDTO = new BatchDTO(batch.getBatchId(),
                batch.getRequestId(), batch.getTotalTransactions(), batch.getOngoing(),
                batch.getFailed(), batch.getCompleted(),
                orZero(batch.getTotalAmount()),
                orZero(batch.getCompletedAmount()),
                orZero(batch.getOngoingAmount()),
                orZero(batch.getFailedAmount()),
                batch.getResult_file(), batch.getNote(),
                decimalFormat.format(batchFailedPercent), decimalFormat.format(batchCompletedPercent),
                batch.getRegisteringInstitutionId(), batch.getPayerFsp(), batch.getCorrelationId());
        batchDTO.setCurrency(batch.getCurrency());
        batchDTO.setResultGeneratedAt(resultGeneratedAt(batch));

        // the same rule as GET /batch/{batchId}: a batch whose flow failed is Failed, even with 0 of 0 completed
        if (BatchFlow.failed(batch)) {
            batchDTO.setStatus("Failed");
        } else if (batch.getTotalTransactions() != null &&
                batch.getCompleted() != null &&
                batch.getTotalTransactions().longValue() == batch.getCompleted().longValue()) {
            batchDTO.setStatus("COMPLETED");
        } else if (batch.getOngoing() != null && batch.getOngoing() != 0 && batch.getCompletedAt() == null) {
            batchDTO.setStatus("Pending");
        } else {
            batchDTO.setStatus("UNKNOWN");
        }

        return batchDTO;
    }

}
