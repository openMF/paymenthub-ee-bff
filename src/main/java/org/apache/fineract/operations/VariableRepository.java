package org.apache.fineract.operations;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface VariableRepository extends CrudRepository<Variable, Long> {

    List<Variable> findByWorkflowInstanceKeyOrderByTimestamp(Long workflowInstanceKey);


    /**
     * The named variable's value for many workflow instances, in one query: rows of {workflowInstanceKey, value}. A
     * projection, not entities: a Variable loads its transaction request eagerly, which would be one more query each.
     */
    @Query("SELECT v.workflowInstanceKey, v.value FROM Variable v WHERE v.name = :name AND v.workflowInstanceKey IN :keys")
    List<Object[]> findValuesByNameAndWorkflowInstanceKeyIn(@Param("name") String name, @Param("keys") Collection<Long> keys);

}
