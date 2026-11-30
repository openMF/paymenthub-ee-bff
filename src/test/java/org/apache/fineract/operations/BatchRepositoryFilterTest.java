package org.apache.fineract.operations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Query;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Runs every {@link BatchRepository} query that takes the list filters against an in-memory database (PHEE-503).
 * A filter left at its {@code "%"} default has to match a batch whose registering institution or payer FSP is
 * NULL; a real filter value still filters.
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
        b.setTotalAmount(10L);
        b.setApprovedAmount(10L);
        b.setApprovedCount(1L);
        return b;
    }

    /** The filtering queries: each takes the batch id filter. */
    private static List<Method> filterQueries() {
        List<Method> methods = new ArrayList<>();
        for (Method m : BatchRepository.class.getDeclaredMethods()) {
            org.springframework.data.jpa.repository.Query q = m.getAnnotation(org.springframework.data.jpa.repository.Query.class);
            if (q != null && q.value().contains("LIKE :batchId")) {
                methods.add(m);
            }
        }
        return methods;
    }

    /** Runs the method's JPQL with these filters and a window around T0; returns the row count or the sum. */
    private static long run(Method method, String institution, String payerFsp) {
        String jpql = method.getAnnotation(org.springframework.data.jpa.repository.Query.class).value();
        EntityManager em = factory.createEntityManager();
        try {
            Query query = em.createQuery(jpql);
            for (Parameter p : method.getParameters()) {
                switch (p.getName()) {
                    case "registeringInstitutionId", "registeringInstituteId" -> query.setParameter(p.getName(), institution);
                    case "payerFsp" -> query.setParameter(p.getName(), payerFsp);
                    case "batchId" -> query.setParameter(p.getName(), "%");
                    case "dateFrom" -> query.setParameter(p.getName(), new Date(T0.getTime() - 1000));
                    case "dateTo" -> query.setParameter(p.getName(), new Date(T0.getTime() + 1000));
                    default -> { } // the Pageable
                }
            }
            List<?> rows = query.getResultList();
            if (jpql.startsWith("SELECT bt ")) {
                return rows.size();
            }
            Object value = rows.get(0);
            return value == null ? 0 : ((Number) value).longValue();
        } finally {
            em.close();
        }
    }

    @Test
    void theParametersAreNamedInTheBytecode() {
        // the switch above matches on parameter names, as Spring Data's binding does
        assertTrue(filterQueries().stream().flatMap(m -> java.util.Arrays.stream(m.getParameters()))
                .anyMatch(p -> p.getName().equals("payerFsp")), "compile with -parameters");
    }

    @Test
    void theDefaultFiltersCountEveryParentBatch_withANullInstitutionOrFsp() {
        List<Method> queries = filterQueries();
        assertEquals(24, queries.size(), "every list, count and sum query");
        for (Method m : queries) {
            String jpql = m.getAnnotation(org.springframework.data.jpa.repository.Query.class).value();
            long expected = jpql.contains("SUM(bt.totalAmount)") || jpql.contains("SUM(bt.approvedAmount)") ? 30 : 3;
            assertEquals(expected, run(m, "%", "%"), m.getName());
        }
    }

    @Test
    void aRealFilterStillFilters() {
        for (Method m : filterQueries()) {
            String jpql = m.getAnnotation(org.springframework.data.jpa.repository.Query.class).value();
            long one = jpql.contains("SUM(bt.totalAmount)") || jpql.contains("SUM(bt.approvedAmount)") ? 10 : 1;
            assertEquals(one, run(m, "GOV-%", "%"), m.getName() + " by institution");
            assertEquals(2 * one, run(m, "%", "greenbank"), m.getName() + " by payer FSP");
        }
    }
}
