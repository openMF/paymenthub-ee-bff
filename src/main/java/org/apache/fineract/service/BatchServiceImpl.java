package org.apache.fineract.service;

import lombok.extern.slf4j.Slf4j;
import org.apache.fineract.operations.*;
import org.apache.fineract.response.BatchAndSubBatchSummaryResponse;
import org.apache.fineract.response.SubBatchSummary;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.time.LocalDateTime;
import java.util.*;

@Slf4j
@Service
public class BatchServiceImpl implements BatchService{
    
    @Autowired
    private BatchRepository batchRepository;
    @Autowired
    private TransferRepository transferRepository;


    @Override
    public BatchAndSubBatchSummaryResponse getBatchAndSubBatchSummary(String batchId, String clientCorrelationId) {

        List<Batch> batchAndSubBatches = batchRepository.findAllByBatchId(batchId);

        if(CollectionUtils.isEmpty(batchAndSubBatches)){
            return null;
        }

        BatchAndSubBatchSummaryResponse response = new BatchAndSubBatchSummaryResponse();
        Long totalSubBatch = 0L;
        // per request: these were static fields shared by every request
        long approvedCount = 0;
        BigDecimal approvedAmount = BigDecimal.ZERO;

        for(Batch batch : batchAndSubBatches){
            if(StringUtils.isEmpty(batch.getSubBatchId())){
                updateResponseWithBatchInfo(batch, response);
            }
            else{
                SubBatchSummary subBatchSummary = updateResponseWithSubBatchInfo(batch, response);
                approvedCount += batch.getApprovedCount() != null ? batch.getApprovedCount() : 0;
                approvedAmount = approvedAmount.add(orZero(batch.getApprovedAmount()));
                totalSubBatch++;
                response.getSubBatchSummaryList().add(subBatchSummary);
            }
        }
        response.setApprovedTransactionCount(approvedCount);
        response.setApprovedAmount(approvedAmount);
        response.setTotalSubBatches(totalSubBatch);

        return response;
    }

    @Override
    public PaymentBatchDetail getPaymentBathDetail(String batchId, String clientCorrelationId, int offset, int limit, String orderBy, String sortBy) {
        List<Batch> batchAndSubBatches = batchRepository.findAllByBatchId(batchId);
        //List<Batch> subBatchList = batchRepository.findAllSubBatchId(batchId);
        //Batch batch = batchRepository.findByBatchId(batchId);
        if (CollectionUtils.isEmpty(batchAndSubBatches)) {
            return null;
        }
        List<Instruction> allInstructions =  new ArrayList<>();
        PaymentBatchDetail response = new PaymentBatchDetail();
        List<SubBatchSummary> subBatchSummaryList = new ArrayList<>();
        if (batchAndSubBatches.size() == 1) {
            //Batch batch = batchAndSubBatches.get(0);
            updatePaymentDetailBatchInfo(batchAndSubBatches.get(0), response);
            int pageNumber = (offset / limit) ;
            Page<Transfer> transferList =  transferRepository.findAllByBatchId(batchId, PageRequest.of(pageNumber, limit));
            List<Instruction>  instructionList = generateInstructionList(transferList.getContent(),orderBy,sortBy);
            response.setInstructionList(instructionList);
            response.setTotalInstruction(batchAndSubBatches.get(0).getTotalTransactions());
            return response;
        }
        Long totalInstruction = 0L;
        for(Batch batch : batchAndSubBatches) {
            if (StringUtils.isEmpty(batch.getSubBatchId())) {
                updatePaymentDetailBatchInfo(batch, response);
            } else {
                int pageNumber = (offset / limit);
                Page<Transfer> transferList =  transferRepository.findAllByBatchId(batch.getSubBatchId(), PageRequest.of(pageNumber, limit));

                log.info(transferList.toString());
                List<Instruction>  instructionList = generateInstructionList(transferList.getContent(),orderBy,sortBy);
                allInstructions.addAll(instructionList);

                SubBatchSummary subBatch = updateSubBatchPaymentDetail(batch, response, payeeFsps(transferList.getContent()));
                Long subBatchCount = transferRepository.countAllByBatchId(batch.getSubBatchId());
                totalInstruction += subBatchCount;
                subBatchSummaryList.add(subBatch);

            }
        }
/*        updatePaymentDetailBatchInfo(batch, response);
        for(Batch subBatches : subBatchList) {
            payeeFspSet = new HashSet<>();
            int pageNumber = (offset / limit);
            Page<Transfer> transferList =  transferRepository.findAllByBatchId(batch.getSubBatchId(), PageRequest.of(pageNumber, limit));
            log.info(subBatches.getBatchId());
            log.info(transferList.toString());
            List<Instruction>  instructionList = generateInstructionList(transferList.getContent(),orderBy,sortBy);
            allInstructions.addAll(instructionList);

            SubBatchSummary subBatch = updateSubBatchPaymentDetail(batch, response);
            Long subBatchCount = transferRepository.countAllByBatchId(batch.getSubBatchId());
            totalInstruction += subBatchCount;
            subBatchSummaryList.add(subBatch);
        }*/
        response.setInstructionList(allInstructions);
        // was the static approved count (reset to 0 above), not the instructions counted here
        response.setTotalInstruction(totalInstruction);
        response.setSubBatchList(subBatchSummaryList);
        return response;
    }
    public List<Instruction> generateInstructionList(List<Transfer> transferList, String orderBy, String sortBy){
        List<Instruction> instructionList = new ArrayList<>();

        for (Transfer transfer : transferList) {
            log.info(String.valueOf(transfer));
            Instruction instruction = new Instruction();
            instruction.setInstructionId(transfer.getTransactionId());
            instruction.setPayerFsp(transfer.getPayerDfspId() != null ? transfer.getPayerDfspId() : null);
            instruction.setPayeeFunctionalId(transfer.getPayeePartyId() != null ? transfer.getPayeePartyId() : null);
            instruction.setAmount(transfer.getAmount() != null ? transfer.getAmount() : BigDecimal.valueOf(0));
            instruction.setStatus(transfer.getStatus() != null ? transfer.getStatus() : null);
            instruction.setStartedAt(transfer.getStartedAt() != null ? transfer.getStartedAt() : null);
            instruction.setCompletedAt(transfer.getCompletedAt() != null ? transfer.getCompletedAt() : null);
            instruction.setSubBatchId(transfer.getBatchId() != null ? transfer.getBatchId() : null);
            instructionList.add(instruction);
        }
        Comparator<Instruction> comparator = null;
        Boolean validOrderBy = true;

        if ("instructionId".equals(orderBy)) {
            comparator = Comparator.comparing(Instruction::getPayerFsp);
        } else if ("payeeFunctionalId".equals(orderBy)) {
            comparator = Comparator.comparing(Instruction::getPayeeFunctionalId);
        } else if ("subBatchId".equals(orderBy)) {
            comparator = Comparator.comparing(Instruction::getAmount);
        } else {
            validOrderBy=false;
        }

        if ("desc".equalsIgnoreCase(sortBy)  && validOrderBy && comparator != null) {
            comparator = comparator.reversed();
        }
        return  instructionList;
    }

    @Override
    public SubBatchSummary getPaymentSubBatchDetail(String batchId, String subBatchId, String clientCorrelationId, int offset, int limit, String orderBy, String sortBy) {
        Batch batch = batchRepository.findBySubBatchId(subBatchId);
        SubBatchSummary subBatch = new SubBatchSummary();
        subBatch.setSubBatchId(subBatchId);
        subBatch.setPayerFsp(batch.getPayerFsp() != null ? batch.getPayerFsp() : null);
        subBatch.setGeneratedAt(LocalDateTime.now().toString());
        subBatch.setBatchId(batchId);

        Long totalInstructionCount = transferRepository.countAllByBatchId(subBatchId);
        //List<Transfer> transferList = transferRepository.findAllByBatchId(subBatchId);
        int pageNumber = (offset / limit) ;
        List<Transfer> transferList =  transferRepository.findAllByBatchId(subBatchId);


        List<Instruction> instructionList = new ArrayList<>();

        for (Transfer transfer : transferList) {
            Instruction instruction = new Instruction();
            instruction.setInstructionId(transfer.getTransactionId());
            instruction.setPayeeFunctionalId(transfer.getPayeePartyId() != null ? transfer.getPayerPartyId() : null);
            instruction.setPayerFsp(transfer.getPayerDfspId() != null ? transfer.getPayerDfspId() : null);
            instruction.setAmount(transfer.getAmount() != null ? transfer.getAmount() : null);
            instruction.setStatus(transfer.getStatus() != null ? transfer.getStatus() : null);
            instruction.setReason(transfer.getStatusDetail() != null ? transfer.getStatusDetail() : null);
            instruction.setStartedAt(transfer.getStartedAt() != null ? transfer.getStartedAt() : null);
            instruction.setCompletedAt(transfer.getCompletedAt() != null ? transfer.getCompletedAt() : null);
            instructionList.add(instruction);
        }
        Comparator<Instruction> comparator = null;
        Boolean validOrderBy = true;

        if ("instructionId".equals(orderBy)) {
            comparator = Comparator.comparing(Instruction::getPayerFsp);
        } else if ("payeeFunctionalId".equals(orderBy)) {
            comparator = Comparator.comparing(Instruction::getPayeeFunctionalId);
        } else if ("subBatchId".equals(orderBy)) {
            comparator = Comparator.comparing(Instruction::getAmount);
        } else {
            validOrderBy=false;
        }

        if ("desc".equalsIgnoreCase(sortBy)  && validOrderBy && comparator != null) {
            comparator = comparator.reversed();
        }

        subBatch.setInstructionList(instructionList);
        subBatch.setTotalInstructionCount(totalInstructionCount);
        subBatch.setTotalAmount(subBatch.getTotalAmount());

        return subBatch;
    }

    private void updatePaymentDetailBatchInfo( Batch batch, PaymentBatchDetail response){
        response.setBatchId(batch.getBatchId());
        response.setPayerFsp(batch.getPayerFsp());
        response.setTotalBatchAmount(batch.getTotalAmount());
        response.setCurrency(batch.getCurrency());
        response.setReportGeneratedAt(LocalDateTime.now().toString());
        response.setStartedAt(batch.getStartedAt());
        response.setCompletedAt(batch.getCompletedAt());
        response.setRegisteringInstitutionId(batch.getRegisteringInstitutionId());
        response.setStatus(BatchFlow.status(batch));
        response.setClientCorrelationId(batch.getCorrelationId());
        response.setFailed(batch.getFailed());
        response.setOngoing(batch.getOngoing());
        response.setSuccessful(batch.getCompleted());
        response.setTotal(batch.getTotalTransactions());
        response.setTotalAmount(orZero(batch.getTotalAmount()));
        response.setSuccessfulAmount(orZero(batch.getCompletedAmount()));
        response.setFailedAmount(orZero(batch.getFailedAmount()));
        response.setPendingAmount(orZero(batch.getOngoingAmount()));
    }
    /**
     * The payee DFSPs of a sub-batch's transfers. They were collected into a static field shared by every request
     * (PHEE-530), so concurrent requests could report each other's, and the single-batch path hit a null set.
     */
    static Set<String> payeeFsps(List<Transfer> transfers) {
        Set<String> payeeFsps = new HashSet<>();
        for (Transfer transfer : transfers) {
            if (transfer.getPayeeDfspId() != null) {
                payeeFsps.add(transfer.getPayeeDfspId());
            }
        }
        return payeeFsps;
    }

    private SubBatchSummary updateSubBatchPaymentDetail(Batch batch, PaymentBatchDetail response, Set<String> payeeFsps){
        SubBatchSummary subBatch = new SubBatchSummary();
        subBatch.setSubBatchId(batch.getSubBatchId());
        subBatch.setPayerFsp(batch.getPayerFsp());
        List<Transfer> transferList = transferRepository.findAllByBatchId(batch.getSubBatchId());
        if(!transferList.isEmpty()) {
            subBatch.setBudgetAccount(transferList.get(0).getPayerPartyId() != null ? transferList.get(0).getPayerPartyId() : null);
        }
        subBatch.setTotalAmount(orZero(batch.getTotalAmount()));
        subBatch.setCurrency(batch.getCurrency());
        subBatch.setTotal(batch.getTotalTransactions()!=null ? batch.getTotalTransactions(): 0 );
        subBatch.setPayeeFspSet(payeeFsps);
        return subBatch;
    }

    private SubBatchSummary updateResponseWithSubBatchInfo(Batch batch, BatchAndSubBatchSummaryResponse response) {
        double batchFailedPercent = 0;
        double batchSuccessPercent = 0;

        if (batch != null) {
            if (CollectionUtils.isEmpty(response.getSubBatchSummaryList())) {
                response.setSubBatchSummaryList(new ArrayList<>());
            }

            if (batch.getTotalTransactions() != null) {
                batchFailedPercent = ((double) batch.getFailed()) / batch.getTotalTransactions() * 100;
                batchSuccessPercent = ((double) batch.getCompleted()) / batch.getTotalTransactions() * 100;
            }

            DecimalFormat decimalFormat = new DecimalFormat("#.##");
            decimalFormat.setRoundingMode(RoundingMode.FLOOR);

            SubBatchSummary subBatchSummary = new SubBatchSummary();
            subBatchSummary.setBatchId(batch.getBatchId());
            subBatchSummary.setSubBatchId(batch.getSubBatchId());
            subBatchSummary.setRequestId(batch.getRequestId());

            subBatchSummary.setTotal(batch.getTotalTransactions() != null ? batch.getTotalTransactions() : 0);
            subBatchSummary.setTotalAmount(orZero(batch.getTotalAmount()));
            subBatchSummary.setCurrency(batch.getCurrency());
            subBatchSummary.setOngoing(batch.getOngoing() != null ? batch.getOngoing() : 0);
            subBatchSummary.setPendingAmount(orZero(batch.getOngoingAmount()));
            subBatchSummary.setSuccessful(batch.getCompleted() != null ? batch.getCompleted() : 0);
            subBatchSummary.setSuccessfulAmount(orZero(batch.getCompletedAmount()));
            subBatchSummary.setFailed(batch.getFailed() != null ? batch.getFailed() : 0);
            subBatchSummary.setFailedAmount(orZero(batch.getFailedAmount()));
            subBatchSummary.setFile(batch.getRequestFile());
            subBatchSummary.setNotes(batch.getNote());
            subBatchSummary.setCreatedAt(batch.getStartedAt() != null ? batch.getStartedAt().toString() : null);

            subBatchSummary.setModes(batch.getPaymentMode());
            subBatchSummary.setPurpose(null);
            subBatchSummary.setSuccessPercentage(decimalFormat.format(batchSuccessPercent));
            subBatchSummary.setFailedPercentage(decimalFormat.format(batchFailedPercent));
            subBatchSummary.setApprovedAmount(batch.getApprovedAmount());
            subBatchSummary.setApprovedTransactionCount(batch.getApprovedCount());
            subBatchSummary.setPayerFsp(batch.getPayerFsp());
            List<Transfer> transferList =  transferRepository.findAllByBatchId(batch.getSubBatchId());
            Set<String> payeeFspSet = new HashSet<>();
            for (Transfer transfer : transferList) {
                payeeFspSet.add(transfer.getPayeeDfspId());
            }
            subBatchSummary.setPayeeFspSet(payeeFspSet);
            subBatchSummary.setStartedAt(batch.getStartedAt());
            subBatchSummary.setCompletedAt(batch.getCompletedAt());
            subBatchSummary.setStatus(BatchFlow.status(batch));


            return subBatchSummary;
        } else {
            return null; // Return null if batch is null
        }
    }
    private void updateResponseWithBatchInfo(Batch batch, BatchAndSubBatchSummaryResponse response) {
        double batchFailedPercent = 0;
        double batchSuccessPercent = 0;

        if (batch != null) {
            if (batch.getTotalTransactions() != null) {
                batchFailedPercent = ((double) batch.getFailed()) / batch.getTotalTransactions() * 100;
                batchSuccessPercent = ((double) batch.getCompleted()) / batch.getTotalTransactions() * 100;
            }

            DecimalFormat decimalFormat = new DecimalFormat("#.##");
            decimalFormat.setRoundingMode(RoundingMode.FLOOR);

            response.setBatchId(batch.getBatchId());
            response.setRequestId(batch.getRequestId());

            response.setTotal(batch.getTotalTransactions() != null ? batch.getTotalTransactions() : 0);
            response.setTotalAmount(orZero(batch.getTotalAmount()));
            response.setCurrency(batch.getCurrency());
            response.setOngoing(batch.getOngoing() != null ? batch.getOngoing() : 0);
            response.setPendingAmount(orZero(batch.getOngoingAmount()));
            response.setSuccessful(batch.getCompleted() != null ? batch.getCompleted() : 0);
            response.setSuccessfulAmount(orZero(batch.getCompletedAmount()));
            response.setFailed(batch.getFailed() != null ? batch.getFailed() : 0);
            response.setFailedAmount(orZero(batch.getFailedAmount()));
            response.setFile(batch.getResult_file());
            response.setNotes(batch.getNote());

            response.setCreatedAt(batch.getStartedAt() != null ? batch.getStartedAt().toString() : null);

            response.setModes(batch.getPaymentMode());
            response.setPurpose(null);
            response.setSuccessPercentage(decimalFormat.format(batchSuccessPercent));
            response.setFailedPercentage(decimalFormat.format(batchFailedPercent));
            response.setApprovedTransactionCount(batch.getApprovedCount() != null ? batch.getApprovedCount() : 0);
            response.setApprovedAmount(orZero(batch.getApprovedAmount()));
            response.setPayerFsp(batch.getPayerFsp()!= null ? batch.getPayerFsp(): null);
            response.setGeneratedAt(LocalDateTime.now().toString());
            response.setTotalInstructionCount(transferRepository.countAllByBatchId(batch.getBatchId()));
            response.setStartedAt(batch.getStartedAt());
            response.setCompletedAt(batch.getCompletedAt());
            response.setRegisteringInstitutionId(batch.getRegisteringInstitutionId());
            response.setStatus(BatchFlow.status(batch));


        }
    }

    private static BigDecimal orZero(BigDecimal amount) {
        return amount == null ? BigDecimal.ZERO : amount;
    }
}
