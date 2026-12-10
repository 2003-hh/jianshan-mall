-- Apply after add-order-fulfillment.sql.
SET @after_sale_columns=CONCAT_WS(',',
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='after_sale_request' AND column_name='reviewed_by'),NULL,'ADD COLUMN reviewed_by VARCHAR(255) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='after_sale_request' AND column_name='reviewed_at'),NULL,'ADD COLUMN reviewed_at DATETIME(6) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='after_sale_request' AND column_name='submit_key'),NULL,'ADD COLUMN submit_key VARCHAR(64) COLLATE utf8mb4_0900_as_cs DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE()
    AND table_name='after_sale_request' AND index_name='uk_after_sale_submit'),NULL,'ADD UNIQUE KEY uk_after_sale_submit (user_id,submit_key)'),
  IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE()
    AND table_name='after_sale_request' AND index_name='idx_after_sale_status'),NULL,'ADD KEY idx_after_sale_status (status,id)'));
SET @support_ddl=IF(@after_sale_columns='','SELECT 1',CONCAT('ALTER TABLE after_sale_request ',@after_sale_columns));
PREPARE support_ddl FROM @support_ddl;
EXECUTE support_ddl;
DEALLOCATE PREPARE support_ddl;

CREATE TABLE IF NOT EXISTS support_queue_state (
  id TINYINT PRIMARY KEY,
  last_queue_no BIGINT NOT NULL DEFAULT 0
) ENGINE=InnoDB;
INSERT IGNORE INTO support_queue_state(id) VALUES (1);

CREATE TABLE IF NOT EXISTS support_conversation (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  buyer_user_id VARCHAR(255) NOT NULL,
  owner_id VARCHAR(255) DEFAULT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'ENDED',
  round_no BIGINT NOT NULL DEFAULT 0,
  queue_no BIGINT DEFAULT NULL,
  queued_at DATETIME(6) DEFAULT NULL,
  last_seq BIGINT NOT NULL DEFAULT 0,
  buyer_read_seq BIGINT NOT NULL DEFAULT 0,
  needs_reply BOOLEAN NOT NULL DEFAULT FALSE,
  version BIGINT NOT NULL DEFAULT 0,
  updated_at DATETIME(6) NOT NULL,
  UNIQUE KEY uk_support_buyer (buyer_user_id),
  KEY idx_support_queue (status,queued_at,queue_no),
  KEY idx_support_owner (owner_id,status,needs_reply,updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS support_message (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  conversation_id BIGINT NOT NULL,
  seq BIGINT NOT NULL,
  sender_user_id VARCHAR(255) DEFAULT NULL,
  sender_role VARCHAR(16) NOT NULL,
  client_message_id VARCHAR(64) COLLATE utf8mb4_0900_as_cs DEFAULT NULL,
  body VARCHAR(2000) NOT NULL,
  order_no VARCHAR(255) DEFAULT NULL,
  after_sale_request_id VARCHAR(255) DEFAULT NULL,
  created_at DATETIME(6) NOT NULL,
  UNIQUE KEY uk_support_message_seq (conversation_id,seq),
  UNIQUE KEY uk_support_message_client (conversation_id,sender_user_id,client_message_id),
  CONSTRAINT fk_support_message_conversation FOREIGN KEY (conversation_id) REFERENCES support_conversation(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS support_seat (
  admin_user_id VARCHAR(255) PRIMARY KEY,
  availability VARCHAR(16) NOT NULL DEFAULT 'AWAY',
  connected BOOLEAN NOT NULL DEFAULT FALSE,
  capacity INT NOT NULL,
  occupied INT NOT NULL DEFAULT 0,
  last_assigned_at DATETIME(6) DEFAULT NULL,
  offline_due_at DATETIME(6) DEFAULT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  KEY idx_support_offline (connected,offline_due_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS support_assignment_event (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  conversation_id BIGINT NOT NULL,
  round_no BIGINT NOT NULL,
  conversation_version BIGINT NOT NULL,
  from_seat VARCHAR(255) DEFAULT NULL,
  to_seat VARCHAR(255) DEFAULT NULL,
  event_type VARCHAR(16) NOT NULL,
  status VARCHAR(16) DEFAULT NULL,
  note VARCHAR(1000) DEFAULT NULL,
  created_at DATETIME(6) NOT NULL,
  expires_at DATETIME(6) DEFAULT NULL,
  processed_at DATETIME(6) DEFAULT NULL,
  KEY idx_support_invitation_target (to_seat,status,expires_at),
  KEY idx_support_invitation_expiry (status,expires_at),
  KEY idx_support_assignment_conversation (conversation_id,status),
  CONSTRAINT fk_support_assignment_conversation FOREIGN KEY (conversation_id) REFERENCES support_conversation(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS support_seat_read (
  conversation_id BIGINT NOT NULL,
  admin_user_id VARCHAR(255) NOT NULL,
  last_read_seq BIGINT NOT NULL,
  PRIMARY KEY (conversation_id,admin_user_id),
  CONSTRAINT fk_support_read_conversation FOREIGN KEY (conversation_id) REFERENCES support_conversation(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS refund_transaction (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  after_sale_request_id BIGINT NOT NULL,
  payment_id BIGINT NOT NULL,
  refund_no VARCHAR(64) NOT NULL,
  amount DECIMAL(38,2) NOT NULL,
  status VARCHAR(20) NOT NULL,
  action VARCHAR(16) NOT NULL,
  channel_ref VARCHAR(128) DEFAULT NULL,
  next_action_at DATETIME(6) DEFAULT NULL,
  attempt_count INT NOT NULL DEFAULT 0,
  last_error_code VARCHAR(64) DEFAULT NULL,
  stock_release_status VARCHAR(16) NOT NULL DEFAULT 'NONE',
  refunded_at DATETIME(6) DEFAULT NULL,
  updated_at DATETIME(6) NOT NULL,
  UNIQUE KEY uk_refund_request (after_sale_request_id),
  UNIQUE KEY uk_refund_payment (payment_id),
  UNIQUE KEY uk_refund_no (refund_no),
  KEY idx_refund_due (action,next_action_at),
  CONSTRAINT fk_refund_request FOREIGN KEY (after_sale_request_id) REFERENCES after_sale_request(id),
  CONSTRAINT fk_refund_payment FOREIGN KEY (payment_id) REFERENCES payment_transaction(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
