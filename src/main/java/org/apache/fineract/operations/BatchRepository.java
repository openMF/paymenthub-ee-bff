package org.apache.fineract.operations;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

import java.util.Date;
import java.util.List;
import java.util.Optional;

/**
 * The batch list's filters default to {@link #ANY} (see {@code BatchApi}). {@code NULL LIKE '%'} is not true, so a
 * filter left at {@link #ANY} matches every row, NULL or not, instead of comparing (PHEE-503: non-GovStack
 * batches have no registering institution and were left out of the list and the totals). The queries spell it as the
 * literal {@code '%'}; a caller passing null or anything else gets a real comparison.
 */
public interface BatchRepository extends JpaRepository<Batch, Long>, JpaSpecificationExecutor<Batch> {

    /** "No filter" for the registering institution, payer FSP and batch ID: the queries' {@code '%'}. */
    String ANY = "%";

    Batch findByWorkflowInstanceKey(Long workflowInstanceKey);

    @Query("SELECT bt FROM Batch bt WHERE bt.batchId = :batchId and bt.subBatchId is null ORDER BY bt.id DESC")
    List<Batch> findParentsByBatchId(String batchId);

    default Batch findByBatchId(String batchId) {
        List<Batch> results = findParentsByBatchId(batchId);
        return results.isEmpty() ? null : results.get(0);
    }
    @Query("SELECT bt FROM Batch bt WHERE bt.batchId = :batchId and bt.subBatchId is not null")
    List<Batch> findAllSubBatchId(String batchId);

    List<Batch> findAllByBatchId(String batchId);
    Batch findBySubBatchId(String subBatchId);

    @Query("SELECT bt FROM Batch bt " +
            "WHERE (:registeringInstituteId = '%' OR bt.registeringInstitutionId LIKE :registeringInstituteId) AND (:payerFsp = '%' OR bt.payerFsp LIKE :payerFsp) AND " +
            "bt.batchId LIKE :batchId AND bt.subBatchId IS NULL")
    List<Batch> findAllBatch(String registeringInstituteId, String payerFsp, String batchId, Pageable pageable);

    @Query(value = "SELECT bt FROM Batch bt WHERE bt.startedAt >= :dateFrom AND " +
            "(:registeringInstitutionId = '%' OR bt.registeringInstitutionId LIKE :registeringInstitutionId) AND (:payerFsp = '%' OR bt.payerFsp LIKE :payerFsp) AND " +
            "bt.batchId LIKE :batchId AND bt.subBatchId IS NULL")
    List<Batch> findAllFilterDateFrom(Date dateFrom, String registeringInstitutionId, String payerFsp, String batchId, Pageable pageable);

    @Query(value = "SELECT bt FROM Batch bt WHERE bt.startedAt <= :dateTo AND " +
            "(:registeringInstitutionId = '%' OR bt.registeringInstitutionId LIKE :registeringInstitutionId) AND (:payerFsp = '%' OR bt.payerFsp LIKE :payerFsp) AND " +
            "bt.batchId LIKE :batchId AND bt.subBatchId IS NULL")
    List<Batch> findAllFilterDateTo(Date dateTo, String registeringInstitutionId, String payerFsp, String batchId, Pageable pageable);

    @Query(value = "SELECT bt FROM Batch bt WHERE bt.startedAt BETWEEN :dateFrom AND :dateTo AND " +
            "(:registeringInstitutionId = '%' OR bt.registeringInstitutionId LIKE :registeringInstitutionId) AND (:payerFsp = '%' OR bt.payerFsp LIKE :payerFsp) AND " +
            "bt.batchId LIKE :batchId AND bt.subBatchId IS NULL")
    List<Batch> findAllFilterDateBetween(Date dateFrom, Date dateTo, String registeringInstitutionId, String payerFsp, String batchId, Pageable pageable);


    @Query(value = "SELECT COUNT(bt) FROM Batch bt " +
            "WHERE (:registeringInstitutionId = '%' OR bt.registeringInstitutionId LIKE :registeringInstitutionId) AND (:payerFsp = '%' OR bt.payerFsp LIKE :payerFsp) AND " +
            "bt.batchId LIKE :batchId AND bt.subBatchId IS NULL")
    Optional<Long> getTotalBatches(String registeringInstitutionId, String payerFsp, String batchId);

    @Query(value = "SELECT COUNT(bt) FROM Batch bt " +
            "WHERE bt.startedAt >= :dateFrom AND " +
            "(:registeringInstitutionId = '%' OR bt.registeringInstitutionId LIKE :registeringInstitutionId) AND (:payerFsp = '%' OR bt.payerFsp LIKE :payerFsp) AND " +
            "bt.batchId LIKE :batchId AND bt.subBatchId IS NULL")
    Optional<Long> getTotalBatchesDateFrom(Date dateFrom, String registeringInstitutionId, String payerFsp, String batchId);

    @Query(value = "SELECT COUNT(bt) FROM Batch bt " +
            "WHERE bt.startedAt <= :dateTo AND " +
            "(:registeringInstitutionId = '%' OR bt.registeringInstitutionId LIKE :registeringInstitutionId) AND (:payerFsp = '%' OR bt.payerFsp LIKE :payerFsp) AND " +
            "bt.batchId LIKE :batchId AND bt.subBatchId IS NULL")
    Optional<Long> getTotalBatchesDateTo(Date dateTo, String registeringInstitutionId, String payerFsp, String batchId);

    @Query(value = "SELECT COUNT(bt) FROM Batch bt " +
            "WHERE bt.startedAt BETWEEN :dateFrom AND :dateTo AND " +
            "(:registeringInstitutionId = '%' OR bt.registeringInstitutionId LIKE :registeringInstitutionId) AND (:payerFsp = '%' OR bt.payerFsp LIKE :payerFsp) AND " +
            "bt.batchId LIKE :batchId AND bt.subBatchId IS NULL")
    Optional<Long> getTotalBatchesDateBetween(Date dateFrom, Date dateTo, String registeringInstitutionId, String payerFsp, String batchId);

    @Query(value = "SELECT SUM(bt.totalTransactions) FROM Batch bt " +
            "WHERE (:registeringInstitutionId = '%' OR bt.registeringInstitutionId LIKE :registeringInstitutionId) AND (:payerFsp = '%' OR bt.payerFsp LIKE :payerFsp) AND " +
            "bt.batchId LIKE :batchId AND bt.subBatchId IS NULL")
    Optional<Long> getTotalTransactions(String registeringInstitutionId, String payerFsp, String batchId);

    @Query(value = "SELECT SUM(bt.totalTransactions) FROM Batch bt " +
            "WHERE bt.startedAt >= :dateFrom AND " +
            "(:registeringInstitutionId = '%' OR bt.registeringInstitutionId LIKE :registeringInstitutionId) AND (:payerFsp = '%' OR bt.payerFsp LIKE :payerFsp) AND " +
            "bt.batchId LIKE :batchId AND bt.subBatchId IS NULL")
    Optional<Long> getTotalTransactionsDateFrom(Date dateFrom, String registeringInstitutionId, String payerFsp, String batchId);

    @Query(value = "SELECT SUM(bt.totalTransactions) FROM Batch bt " +
            "WHERE bt.startedAt <= :dateTo AND " +
            "(:registeringInstitutionId = '%' OR bt.registeringInstitutionId LIKE :registeringInstitutionId) AND (:payerFsp = '%' OR bt.payerFsp LIKE :payerFsp) AND " +
            "bt.batchId LIKE :batchId AND bt.subBatchId IS NULL")
    Optional<Long> getTotalTransactionsDateTo(Date dateTo, String registeringInstitutionId, String payerFsp, String batchId);

    @Query(value = "SELECT SUM(bt.totalTransactions) FROM Batch bt " +
            "WHERE bt.startedAt BETWEEN :dateFrom AND :dateTo AND " +
            "(:registeringInstitutionId = '%' OR bt.registeringInstitutionId LIKE :registeringInstitutionId) AND (:payerFsp = '%' OR bt.payerFsp LIKE :payerFsp) AND " +
            "bt.batchId LIKE :batchId AND bt.subBatchId IS NULL")
    Optional<Long> getTotalTransactionsDateBetween(Date dateFrom, Date dateTo, String registeringInstitutionId, String payerFsp, String batchId);

    @Query(value = "SELECT SUM(bt.approvedCount) FROM Batch bt " +
            "WHERE (:registeringInstitutionId = '%' OR bt.registeringInstitutionId LIKE :registeringInstitutionId) AND (:payerFsp = '%' OR bt.payerFsp LIKE :payerFsp) AND " +
            "bt.batchId LIKE :batchId AND bt.subBatchId IS NULL")
    Optional<Long> getTotalApprovedCount(String registeringInstitutionId, String payerFsp, String batchId);

    @Query(value = "SELECT SUM(bt.approvedCount) FROM Batch bt " +
            "WHERE bt.startedAt >= :dateFrom AND " +
            "(:registeringInstitutionId = '%' OR bt.registeringInstitutionId LIKE :registeringInstitutionId) AND (:payerFsp = '%' OR bt.payerFsp LIKE :payerFsp) AND " +
            "bt.batchId LIKE :batchId AND bt.subBatchId IS NULL")
    Optional<Long> getTotalApprovedCountDateFrom(Date dateFrom, String registeringInstitutionId, String payerFsp, String batchId);

    @Query(value = "SELECT SUM(bt.approvedCount) FROM Batch bt " +
            "WHERE bt.startedAt <= :dateTo AND " +
            "(:registeringInstitutionId = '%' OR bt.registeringInstitutionId LIKE :registeringInstitutionId) AND (:payerFsp = '%' OR bt.payerFsp LIKE :payerFsp) AND " +
            "bt.batchId LIKE :batchId AND bt.subBatchId IS NULL")
    Optional<Long> getTotalApprovedCountDateTo(Date dateTo, String registeringInstitutionId, String payerFsp, String batchId);

    @Query(value = "SELECT SUM(bt.approvedCount) FROM Batch bt " +
            "WHERE bt.startedAt BETWEEN :dateFrom AND :dateTo AND " +
            "(:registeringInstitutionId = '%' OR bt.registeringInstitutionId LIKE :registeringInstitutionId) AND (:payerFsp = '%' OR bt.payerFsp LIKE :payerFsp) AND " +
            "bt.batchId LIKE :batchId AND bt.subBatchId IS NULL")
    Optional<Long> getTotalApprovedCountDateBetween(Date dateFrom, Date dateTo, String registeringInstitutionId, String payerFsp, String batchId);

    // Totals per currency (PHEE-529): amounts in different currencies aren't added together.
    String CURRENCY_TOTALS = "SELECT NEW org.apache.fineract.operations.CurrencyTotal(bt.currency, COUNT(bt), "
            + "SUM(bt.totalAmount), SUM(bt.approvedAmount)) FROM Batch bt WHERE ";
    String CURRENCY_TOTALS_FILTER = "(:registeringInstitutionId = '%' OR bt.registeringInstitutionId LIKE :registeringInstitutionId) AND "
            + "(:payerFsp = '%' OR bt.payerFsp LIKE :payerFsp) AND "
            + "bt.batchId LIKE :batchId AND bt.subBatchId IS NULL GROUP BY bt.currency ORDER BY bt.currency";

    @Query(value = CURRENCY_TOTALS + CURRENCY_TOTALS_FILTER)
    List<CurrencyTotal> getCurrencyTotals(String registeringInstitutionId, String payerFsp, String batchId);

    @Query(value = CURRENCY_TOTALS + "bt.startedAt >= :dateFrom AND " + CURRENCY_TOTALS_FILTER)
    List<CurrencyTotal> getCurrencyTotalsDateFrom(Date dateFrom, String registeringInstitutionId, String payerFsp, String batchId);

    @Query(value = CURRENCY_TOTALS + "bt.startedAt <= :dateTo AND " + CURRENCY_TOTALS_FILTER)
    List<CurrencyTotal> getCurrencyTotalsDateTo(Date dateTo, String registeringInstitutionId, String payerFsp, String batchId);

    @Query(value = CURRENCY_TOTALS + "bt.startedAt BETWEEN :dateFrom AND :dateTo AND " + CURRENCY_TOTALS_FILTER)
    List<CurrencyTotal> getCurrencyTotalsDateBetween(Date dateFrom, Date dateTo, String registeringInstitutionId, String payerFsp, String batchId);
}
