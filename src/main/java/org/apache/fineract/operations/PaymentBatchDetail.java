package org.apache.fineract.operations;

import lombok.Getter;
import lombok.Setter;
import org.apache.fineract.response.SubBatchSummary;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;

@Getter
@Setter
public class PaymentBatchDetail {
    private String batchId;
    private String payerFsp;
    private String reportGeneratedBy;
    private String reportGeneratedAt;
    private Date startedAt;
    private Date completedAt;
    private String registeringInstitutionId;
    private String status;
    private List<SubBatchSummary> subBatchList;
    private List<Instruction> instructionList;
    private Long total;
    private Long ongoing;
    private Long successful;
    private Long failed;
    private BigDecimal totalAmount;
    private BigDecimal pendingAmount;
    private BigDecimal successfulAmount;
    private BigDecimal failedAmount;
    private Long totalInstruction;
    private BigDecimal totalBatchAmount;
    /** ISO 4217 code of every amount in this detail (PHEE-529). */
    private String currency;
    private String clientCorrelationId;
}