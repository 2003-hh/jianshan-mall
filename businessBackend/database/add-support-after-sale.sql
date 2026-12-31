-- 在 add-support-ai.sql 之后执行
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
 AND table_name='support_message' AND column_name='support_round'),'SELECT 1',
 'ALTER TABLE support_message ADD support_round BIGINT NULL, ADD workflow_event_id VARCHAR(64) NULL,
 ADD UNIQUE KEY uk_notification(workflow_event_id), ADD KEY idx_history(conversation_id,support_round,seq)');
PREPARE workflow_upgrade FROM @ddl;
EXECUTE workflow_upgrade;
DEALLOCATE PREPARE workflow_upgrade;
CREATE TABLE IF NOT EXISTS support_after_sale_draft (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 workflow_id VARCHAR(35) NOT NULL UNIQUE,
 conversation_id BIGINT NOT NULL, round_no BIGINT NOT NULL, message_seq BIGINT NOT NULL,
 buyer_id VARCHAR(255) NOT NULL, order_no VARCHAR(255) NOT NULL, product_name TEXT NOT NULL,
 type VARCHAR(32) NOT NULL, reason_code VARCHAR(64) NOT NULL, reason_label VARCHAR(255) NOT NULL,
 note VARCHAR(1000), amount DECIMAL(19,2) NOT NULL, payment_id BIGINT NOT NULL,
 submission_key VARCHAR(64) NOT NULL UNIQUE, status VARCHAR(32) NOT NULL DEFAULT 'PENDING_CONFIRMATION',
 version BIGINT NOT NULL DEFAULT 1, expires_at DATETIME(6) NOT NULL,
 request_id VARCHAR(255), bound_request VARCHAR(255) UNIQUE, event_seq BIGINT NOT NULL DEFAULT 0,
 created_at DATETIME(6) NOT NULL, UNIQUE KEY uk_draft_message(conversation_id,message_seq),
 KEY idx_draft_expiry(status,expires_at), KEY idx_draft_order(conversation_id,status,order_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS support_workflow_event (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, event_id VARCHAR(64) NOT NULL UNIQUE,
 workflow_id VARCHAR(35) NOT NULL, event_seq BIGINT NOT NULL, event_type VARCHAR(40) NOT NULL,
 request_id VARCHAR(255), request_status VARCHAR(32), review_note VARCHAR(255),
 delivery VARCHAR(16) NOT NULL DEFAULT 'PENDING', attempts INT NOT NULL DEFAULT 0,
 next_at DATETIME(6) NOT NULL, created_at DATETIME(6) NOT NULL, delivered_at DATETIME(6), last_error VARCHAR(64),
 UNIQUE KEY uk_workflow_sequence(workflow_id,event_seq), KEY idx_delivery(delivery,next_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
