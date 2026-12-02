-- One row per refunded incoming transfer. The UNIQUE key is what makes
-- POST /api/v1/transfer/{transactionId}/refund idempotent: a second request for the
-- same transfer, sequential or concurrent, can't insert a second row, so it can't send
-- a second refund.
CREATE TABLE `refunds` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `original_transaction_id` varchar(100) NOT NULL,
  `status` varchar(20) NOT NULL,
  `refund_transaction_id` varchar(100) DEFAULT NULL,
  `created_at` datetime NOT NULL,
  `updated_at` datetime DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_refunds_original_transaction_id` (`original_transaction_id`)
);
