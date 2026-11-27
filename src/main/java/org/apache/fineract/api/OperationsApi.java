package org.apache.fineract.api;


import com.amazonaws.services.fms.model.InvalidInputException;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import org.apache.fineract.operations.BatchRepository;
import org.apache.fineract.operations.BusinessKey;
import org.apache.fineract.operations.BusinessKeyRepository;
import org.apache.fineract.operations.Task;
import org.apache.fineract.operations.TaskRepository;
import org.apache.fineract.operations.TransactionRequest;
import org.apache.fineract.operations.TransactionRequestDetail;
import org.apache.fineract.operations.TransactionRequestRepository;
import org.apache.fineract.operations.Transfer;
import org.apache.fineract.operations.TransferDetail;
import org.apache.fineract.operations.TransferRepository;
import org.apache.fineract.operations.Variable;
import org.apache.fineract.operations.VariableRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletResponse;
import java.util.HashMap;import java.util.List;
import java.util.Map;import java.util.stream.Collectors;

@RestController
@SecurityRequirement(name = "auth")
@RequestMapping("/api/v1")
public class OperationsApi {
    private Logger logger = LoggerFactory.getLogger(this.getClass());

    @Autowired
    private BusinessKeyRepository businessKeyRepository;

    @Autowired
    private TaskRepository taskRepository;

    @Autowired
    private VariableRepository variableRepository;

    @Autowired
    private TransferRepository transferRepository;

    @Autowired
    private TransactionRequestRepository transactionRequestRepository;

    @Autowired
    private BatchRepository batchRepository;

    @Autowired
    private RefundService refundService;

    /**
     * Refunds a completed incoming transfer, at most once: a repeated request for the same transfer answers 409. See
     * {@link RefundService}.
     */
    @PostMapping("/transfer/{transactionId}/refund")
    public String refundTransfer(@RequestHeader("Platform-TenantId") String tenantId,
                                 @PathVariable("transactionId") String transactionId,
                                 @RequestBody(required = false) String requestBody,
                                 HttpServletResponse response) {
        RefundService.Result result = refundService.refund(tenantId, transactionId, requestBody);
        response.setStatus(result.status());
        return result.body();
    }

    /**
     * Releases a refund left PENDING because its outcome was unknown, so it can be requested again. Use it only after
     * checking that channel holds no transfer with client correlation ID {@code refund-<transactionId>}. A SENT refund
     * answers 409.
     */
    @PostMapping("/transfer/{transactionId}/refund/release")
    public String releaseRefund(@RequestHeader("Platform-TenantId") String tenantId,
                                @PathVariable("transactionId") String transactionId,
                                HttpServletResponse response) {
        RefundService.Result result = refundService.release(transactionId);
        response.setStatus(result.status());
        return result.body();
    }

    @GetMapping("/transfer/{workflowInstanceKey}")
    public TransferDetail transferDetails(@PathVariable Long workflowInstanceKey) {
        Transfer transfer = transferRepository.findFirstByWorkflowInstanceKey(workflowInstanceKey);
        List<Task> tasks = taskRepository.findByWorkflowInstanceKeyOrderByTimestamp(workflowInstanceKey);
        List<Variable> variables = variableRepository.findByWorkflowInstanceKeyOrderByTimestamp(workflowInstanceKey);
        return new TransferDetail(transfer, tasks, variables);
    }

    @GetMapping("/transactionRequest/{workflowInstanceKey}")
    public TransactionRequestDetail transactionRequestDetails(@PathVariable Long workflowInstanceKey) {
        TransactionRequest transactionRequest = transactionRequestRepository.findFirstByWorkflowInstanceKey(workflowInstanceKey);
        List<Task> tasks = taskRepository.findByWorkflowInstanceKeyOrderByTimestamp(workflowInstanceKey);
        List<Variable> variables = variableRepository.findByWorkflowInstanceKeyOrderByTimestamp(workflowInstanceKey);
        return new TransactionRequestDetail(transactionRequest, tasks, variables);
    }

    @GetMapping("/variables")
    public List<List<Variable>> variables(
            @RequestParam(value = "businessKey") String businessKey,
            @RequestParam(value = "businessKeyType") String businessKeyType
    ) {
        return loadTransfers(businessKey, businessKeyType).stream()
                .map(transfer -> variableRepository.findByWorkflowInstanceKeyOrderByTimestamp(transfer.getWorkflowInstanceKey()))
                .collect(Collectors.toList());
    }

    @GetMapping("/variables/{transactionId}")
    public Map<String, String> variablesList( @PathVariable String transactionId) {
        Long workflowInstanceKey = transferRepository.findFirstByTransactionId(transactionId)
                .map(Transfer::getWorkflowInstanceKey)
                .orElseGet(() -> Long.valueOf(transactionRequestRepository.findFirstByTransactionId(transactionId)
                        .map(TransactionRequest::getWorkflowInstanceKey)
                        .orElseThrow(() -> new InvalidInputException("Transaction Id does not exist"))));
        HashMap<String, String> variables = new HashMap<>();
        variableRepository.findByWorkflowInstanceKeyOrderByTimestamp(workflowInstanceKey).forEach(variable -> {
            variables.put(variable.getName(), variable.getValue());
        });
        return variables;
    }

    @GetMapping("/tasks")
    public List<List<Task>> tasks(
            @RequestParam(value = "businessKey") String businessKey,
            @RequestParam(value = "businessKeyType") String businessKeyType
    ) {
        return loadTransfers(businessKey, businessKeyType).stream()
                .map(transfer -> taskRepository.findByWorkflowInstanceKeyOrderByTimestamp(transfer.getWorkflowInstanceKey()))
                .collect(Collectors.toList());
    }

    private List<BusinessKey> loadTransfers(@RequestParam("businessKey") String
                                                    businessKey, @RequestParam("businessKeyType") String businessKeyType) {
        List<BusinessKey> businessKeys = businessKeyRepository.findByBusinessKeyAndBusinessKeyType(businessKey, businessKeyType);
        logger.debug("loaded {} transfer(s) for business key {} of type {}", businessKeys.size(), businessKey, businessKeyType);
        return businessKeys;
    }

}
