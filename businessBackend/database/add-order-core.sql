-- Select the database before running. Existing orders remain readable; new fields are nullable for legacy rows.
SET @parts = CONCAT_WS(', ',
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_header' AND column_name='source'), NULL,
     'ADD COLUMN source VARCHAR(16) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_header' AND column_name='idempotency_key'), NULL,
     'ADD COLUMN idempotency_key VARCHAR(64) COLLATE utf8mb4_0900_as_cs DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_header' AND column_name='request_digest'), NULL,
     'ADD COLUMN request_digest CHAR(64) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_header' AND column_name='subtotal'), NULL,
     'ADD COLUMN subtotal DECIMAL(38,2) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_header' AND column_name='freight'), NULL,
     'ADD COLUMN freight DECIMAL(38,2) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_header' AND column_name='address_id'), NULL,
     'ADD COLUMN address_id BIGINT DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_header' AND column_name='recipient_name'), NULL,
     'ADD COLUMN recipient_name VARCHAR(128) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_header' AND column_name='recipient_phone'), NULL,
     'ADD COLUMN recipient_phone VARCHAR(32) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_header' AND column_name='recipient_region'), NULL,
     'ADD COLUMN recipient_region VARCHAR(512) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_header' AND column_name='recipient_street'), NULL,
     'ADD COLUMN recipient_street VARCHAR(512) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_header' AND column_name='expires_at'), NULL,
     'ADD COLUMN expires_at DATETIME(6) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_header' AND column_name='cancelled_at'), NULL,
     'ADD COLUMN cancelled_at DATETIME(6) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_header' AND column_name='updated_at'), NULL,
     'ADD COLUMN updated_at DATETIME(6) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_header' AND column_name='close_reason'), NULL,
     'ADD COLUMN close_reason VARCHAR(64) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_header' AND column_name='failure_code'), NULL,
     'ADD COLUMN failure_code VARCHAR(64) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_header' AND column_name='next_action_at'), NULL,
     'ADD COLUMN next_action_at DATETIME(6) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_header' AND column_name='payment_started_at'), NULL,
     'ADD COLUMN payment_started_at DATETIME(6) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_header' AND column_name='version'), NULL,
     'ADD COLUMN version BIGINT NOT NULL DEFAULT 0'),
  IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='order_header' AND index_name='uk_order_user_idempotency'), NULL,
     'ADD UNIQUE KEY uk_order_user_idempotency (user_id,idempotency_key)'),
  IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='order_header' AND index_name='idx_order_user_id'), NULL,
     'ADD KEY idx_order_user_id (user_id,id)'),
  IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='order_header' AND index_name='idx_order_status_id'), NULL,
     'ADD KEY idx_order_status_id (status,id)'),
  IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='order_header' AND index_name='idx_order_status_expires'), NULL,
     'ADD KEY idx_order_status_expires (status,expires_at)'),
  IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='order_header' AND index_name='idx_order_status_action'), NULL,
     'ADD KEY idx_order_status_action (status,next_action_at)'));
SET @ddl = IF(@parts='', 'DO 0', CONCAT('ALTER TABLE order_header ', @parts));
PREPARE upgrade_orders FROM @ddl;
EXECUTE upgrade_orders;
DEALLOCATE PREPARE upgrade_orders;

SET @parts = CONCAT_WS(', ',
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_item' AND column_name='product_code'), NULL,
     'ADD COLUMN product_code VARCHAR(255) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_item' AND column_name='image_url'), NULL,
     'ADD COLUMN image_url VARCHAR(512) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_item' AND column_name='line_subtotal'), NULL,
     'ADD COLUMN line_subtotal DECIMAL(38,2) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_item' AND column_name='cart_item_id'), NULL,
     'ADD COLUMN cart_item_id BIGINT DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_item' AND column_name='cart_item_version'), NULL,
     'ADD COLUMN cart_item_version BIGINT DEFAULT NULL'));
SET @ddl = IF(@parts='', 'DO 0', CONCAT('ALTER TABLE order_item ', @parts));
PREPARE upgrade_orders FROM @ddl;
EXECUTE upgrade_orders;
DEALLOCATE PREPARE upgrade_orders;

CREATE TABLE IF NOT EXISTS order_stock_operation (
  id BIGINT NOT NULL AUTO_INCREMENT,
  order_no VARCHAR(255) NOT NULL,
  product_id BIGINT NOT NULL,
  quantity INT NOT NULL,
  unit_price DECIMAL(38,2) NOT NULL,
  request_digest CHAR(64) NOT NULL,
  status VARCHAR(16) NOT NULL,
  failure_code VARCHAR(64) DEFAULT NULL,
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uk_order_stock_product (order_no,product_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
