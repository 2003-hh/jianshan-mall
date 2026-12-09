-- Apply after add-order-core.sql and add-order-payment.sql.
SET @receipt_columns = CONCAT_WS(',',
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='order_header' AND column_name='receipt_due_at'), NULL,'ADD COLUMN receipt_due_at DATETIME(6) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='order_header' AND column_name='receipt_confirmed_at'), NULL,'ADD COLUMN receipt_confirmed_at DATETIME(6) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='order_header' AND column_name='receipt_source'), NULL,'ADD COLUMN receipt_source VARCHAR(16) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE()
    AND table_name='order_header' AND index_name='idx_order_receipt_due'), NULL,
    'ADD KEY idx_order_receipt_due (status,receipt_due_at)'));
SET @fulfillment_ddl = IF(@receipt_columns='', 'SELECT 1', CONCAT('ALTER TABLE order_header ',@receipt_columns));
PREPARE fulfillment_ddl FROM @fulfillment_ddl;
EXECUTE fulfillment_ddl;
DEALLOCATE PREPARE fulfillment_ddl;

SET @fulfillment_ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE()
  AND table_name='after_sale_request' AND index_name='idx_after_sale_order'),
  'SELECT 1','ALTER TABLE after_sale_request ADD KEY idx_after_sale_order (order_no)');
PREPARE fulfillment_ddl FROM @fulfillment_ddl;
EXECUTE fulfillment_ddl;
DEALLOCATE PREPARE fulfillment_ddl;

CREATE TABLE IF NOT EXISTS order_shipment (
  id BIGINT NOT NULL AUTO_INCREMENT,
  order_id BIGINT NOT NULL,
  tracking_no VARCHAR(64) NOT NULL,
  carrier_code VARCHAR(16) NOT NULL,
  stage VARCHAR(24) NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  auto_enabled BOOLEAN NOT NULL,
  next_step_at DATETIME(6) DEFAULT NULL,
  signed_at DATETIME(6) DEFAULT NULL,
  created_at DATETIME(6) NOT NULL,
  updated_at DATETIME(6) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_shipment_order (order_id),
  UNIQUE KEY uk_shipment_tracking (tracking_no),
  KEY idx_shipment_next_step (auto_enabled,next_step_at),
  CONSTRAINT fk_shipment_order FOREIGN KEY (order_id) REFERENCES order_header (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS shipment_event (
  id BIGINT NOT NULL AUTO_INCREMENT,
  shipment_id BIGINT NOT NULL,
  step_no SMALLINT NOT NULL,
  stage VARCHAR(24) NOT NULL,
  description VARCHAR(255) NOT NULL,
  source VARCHAR(16) NOT NULL,
  occurred_at DATETIME(6) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_shipment_event_step (shipment_id,step_no),
  CONSTRAINT fk_shipment_event_shipment FOREIGN KEY (shipment_id) REFERENCES order_shipment (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
