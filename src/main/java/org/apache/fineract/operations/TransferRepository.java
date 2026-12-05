package org.apache.fineract.operations;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface TransferRepository extends JpaRepository<Transfer, Long>, JpaSpecificationExecutor {

    Transfer findFirstByWorkflowInstanceKey(Long workflowInstanceKey);

    Transfer findFirstByTransactionIdAndDirection(String transactionId, String direction);

    Optional<Transfer> findFirstByTransactionId(String transactionId);

    List<Transfer> findAllByBatchId(String batchId);


    Page<Transfer> findAllByBatchId(String batchId, Pageable pageable);
    Long countAllByBatchId(String batchId);
    Page<Transfer> findAll(Pageable pageable);
    @Query("SELECT t FROM Transfer t WHERE t.batchId IN (SELECT b.subBatchId FROM Batch b WHERE b.batchId = :batchId AND b.subBatchId IS NOT NULL)")
    Page<Transfer>findAllByBatchIdMatchSubBatchId(String batchId, Pageable pageable);

    /**
     * A batch's transfers, under the batch ID (closedloop, single batches) or its sub-batch IDs (Mojaloop).
     */
    @Query("SELECT t FROM Transfer t WHERE t.batchId = :batchId OR t.batchId IN (SELECT b.subBatchId FROM Batch b WHERE b.batchId = :batchId AND b.subBatchId IS NOT NULL)")
    Page<Transfer> findAllInBatchOrSubBatches(@Param("batchId") String batchId, Pageable pageable);

    /** As {@link #findAllInBatchOrSubBatches}, with the given status. */
    @Query("SELECT t FROM Transfer t WHERE t.status = :status AND (t.batchId = :batchId OR t.batchId IN (SELECT b.subBatchId FROM Batch b WHERE b.batchId = :batchId AND b.subBatchId IS NOT NULL))")
    Page<Transfer> findAllInBatchOrSubBatchesWithStatus(@Param("batchId") String batchId, @Param("status") TransferStatus status,
            Pageable pageable);

}
