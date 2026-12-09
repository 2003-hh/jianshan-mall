-- Apply after add-order-core.sql to the selected database.
CREATE TABLE IF NOT EXISTS payment_transaction (
  id BIGINT NOT NULL AUTO_INCREMENT,
  order_id BIGINT NOT NULL,
  payment_no VARCHAR(64) NOT NULL,
  channel VARCHAR(32) NOT NULL,
  channel_trade_no VARCHAR(128) DEFAULT NULL,
  amount DECIMAL(38,2) NOT NULL,
  currency CHAR(3) NOT NULL,
  status VARCHAR(16) NOT NULL,
  created_at DATETIME(6) NOT NULL,
  updated_at DATETIME(6) NOT NULL,
  paid_at DATETIME(6) DEFAULT NULL,
  closed_at DATETIME(6) DEFAULT NULL,
  next_query_at DATETIME(6) DEFAULT NULL,
  query_count INT NOT NULL DEFAULT 0,
  last_error_code VARCHAR(64) DEFAULT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_payment_no (payment_no),
  UNIQUE KEY uk_payment_channel_trade (channel, channel_trade_no),
  KEY idx_payment_order (order_id, id),
  KEY idx_payment_recovery (status, next_query_at),
  CONSTRAINT fk_payment_order FOREIGN KEY (order_id) REFERENCES order_header (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
