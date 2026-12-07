package org.apache.fineract.operations;

import static org.junit.jupiter.api.Assertions.assertEquals;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;

/**
 * Calls every {@link BatchRepository} query that takes the list filters, through Spring Data's repository proxy as the
 * bff does, against an in-memory database (PHEE-503). A filter left at {@link BatchRepository#ANY} has to match
 * a batch whose registering institution or payer FSP is NULL; a real filter value still filters. H2 stands in for
 * MySQL here; the change was also checked against MySQL on Gazelle.
 */
class BatchRepositoryFilterTest {

    private static final Date T0 = new Date(1_000_000_000_000L);

    private static EntityManagerFactory factory;

    @BeforeAll
    static void database() {
        factory = new Configuration().addAnnotatedClass(Batch.class)
                .setProperty("hibernate.connection.url", "jdbc:h2:mem:batches;MODE=MySQL;DB_CLOSE_DELAY=-1")
                .setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
        EntityManager em = factory.createEntityManager();
        em.getTransaction().begin();
        em.persist(batch("gov", "GOV-1", "greenbank"));
        em.persist(batch("plain", null, "greenbank"));
        em.persist(batch("nofsp", null, null));
        Batch sub = batch("plain", null, "greenbank");
        sub.setSubBatchId("sub-1");
        em.persist(sub);
        em.getTransaction().commit();
        em.close();
    }

    @AfterAll
    static void close() {
        factory.close();
    }

    private static Batch batch(String batchId, String institution, String payerFsp) {
        Batch b = new Batch();
        b.setBatchId(batchId);
        b.setRegisteringInstitutionId(institution);
        b.setPayerFsp(payerFsp);
        b.setStartedAt(T0);
        b.setTotalTransactions(1L);
        b.setTotalAmount(BigDecimal.TEN);
        b.setApprovedAmount(BigDecimal.TEN);
        b.setApprovedCount(1L);
        return b;
    }

    /** The filtering queries: each takes the batch ID filter. */
    private static List<Method> filterQueries() {
        List<Method> methods = new ArrayList<>();
        for (Method m : BatchRepository.class.getDeclaredMethods()) {
            Query q = m.getAnnotation(Query.class);
            if (q != null && q.value().contains("LIKE :batchId")) {
                methods.add(m);
            }
        }
        return methods;
    }

    /** A sum of amounts, where each batch holds 10, rather than a count. */
    private static boolean sumsAmounts(Method m) {
        String jpql = m.getAnnotation(Query.class).value();
        return !currencyTotals(m) && (jpql.contains("SUM(bt.totalAmount)") || jpql.contains("SUM(bt.approvedAmount)"));
    }

    /**
     * A per-currency total (PHEE-529): one row per currency, so its batch count and sums are checked through
     * {@link #run}, which adds the rows' batch counts up.
     */
    private static boolean currencyTotals(Method m) {
        return m.getName().startsWith("getCurrencyTotals");
    }

    /**
     * Calls the method on the repository proxy with these filters and a window around T0. Arguments go by position:
     * the dates (if any), the institution, the payer FSP, the batch ID, then the page. Returns the row count of a list,
     * or the value of a count or sum.
     */
    private static long run(Method method, String institution, String payerFsp) throws Exception {
        EntityManager em = factory.createEntityManager();
        try {
            BatchRepository repository = new JpaRepositoryFactory(em).getRepository(BatchRepository.class);
            Date from = new Date(T0.getTime() - 1000);
            Date to = new Date(T0.getTime() + 1000);
            List<Object> args = new ArrayList<>();
            long dates = Arrays.stream(method.getParameterTypes()).filter(Date.class::equals).count();
            if (dates == 2) {
                args.addAll(List.of(from, to));
            } else if (dates == 1) {
                args.add(method.getName().endsWith("DateTo") ? to : from);
            }
            args.addAll(List.of(institution, payerFsp, BatchRepository.ANY));
            if (method.getParameterCount() > args.size()) {
                args.add(PageRequest.of(0, 100));
            }
            Object result = method.invoke(repository, args.toArray());
            if (result instanceof List<?> rows) {
                if (currencyTotals(method)) {
                    // the batches counted, and their amounts must agree: every test batch holds 10, approved 10
                    long batches = rows.stream().mapToLong(r -> ((CurrencyTotal) r).batches()).sum();
                    BigDecimal total = rows.stream().map(r -> ((CurrencyTotal) r).totalAmount()).reduce(BigDecimal.ZERO, BigDecimal::add);
                    BigDecimal approved = rows.stream().map(r -> ((CurrencyTotal) r).totalApprovedAmount()).reduce(BigDecimal.ZERO,
                            BigDecimal::add);
                    assertEquals(0, BigDecimal.TEN.multiply(BigDecimal.valueOf(batches)).compareTo(total), method.getName() + " total");
                    assertEquals(0, total.compareTo(approved), method.getName() + " approved");
                    return batches;
                }
                return rows.size();
            }
            return ((Optional<?>) result).map(v -> ((Number) v).longValue()).orElse(0L);
        } finally {
            em.close();
        }
    }

    @Test
    void theDefaultFiltersCountEveryParentBatch_withANullInstitutionOrFsp() throws Exception {
        List<Method> queries = filterQueries();
        // PHEE-530: the eight amount sums became four per-currency totals
        assertEquals(20, queries.size(), "every list, count, sum and per-currency query");
        for (Method m : queries) {
            assertEquals(sumsAmounts(m) ? 30 : 3, run(m, BatchRepository.ANY, BatchRepository.ANY), m.getName());
        }
    }

    @Test
    void aRealFilterStillFilters() throws Exception {
        for (Method m : filterQueries()) {
            long one = sumsAmounts(m) ? 10 : 1;
            assertEquals(one, run(m, "GOV-%", BatchRepository.ANY), m.getName() + " by institution");
            assertEquals(2 * one, run(m, BatchRepository.ANY, "greenbank"), m.getName() + " by payer FSP");
        }
    }
}
