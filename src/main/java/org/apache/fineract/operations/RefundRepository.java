package org.apache.fineract.operations;

import java.util.Optional;
import org.springframework.data.repository.CrudRepository;

public interface RefundRepository extends CrudRepository<Refund, Long> {

    Optional<Refund> findByOriginalTransactionId(String originalTransactionId);
}
