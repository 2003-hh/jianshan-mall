-- Apply after add-support-and-refunds.sql. New orders snapshot the configured window.
SET @after_sale_columns=CONCAT_WS(',',
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='order_header' AND column_name='after_sale_window_seconds'),NULL,'ADD COLUMN after_sale_window_seconds INT NOT NULL DEFAULT 604800'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='order_header' AND column_name='after_sale_deadline_at'),NULL,'ADD COLUMN after_sale_deadline_at DATETIME(6) DEFAULT NULL'));
SET @after_sale_ddl=IF(@after_sale_columns='','SELECT 1',CONCAT('ALTER TABLE order_header ',@after_sale_columns));
PREPARE after_sale_ddl FROM @after_sale_ddl;
EXECUTE after_sale_ddl;
DEALLOCATE PREPARE after_sale_ddl;

SET @after_sale_columns=CONCAT_WS(',',
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='after_sale_request' AND column_name='sale_type'),NULL,'ADD COLUMN sale_type VARCHAR(24) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='after_sale_request' AND column_name='reason_code'),NULL,'ADD COLUMN reason_code VARCHAR(32) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='after_sale_request' AND column_name='buyer_note'),NULL,'ADD COLUMN buyer_note VARCHAR(1000) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='after_sale_request' AND column_name='supplement_note'),NULL,'ADD COLUMN supplement_note VARCHAR(1000) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='after_sale_request' AND column_name='requested_deadline_at'),NULL,'ADD COLUMN requested_deadline_at DATETIME(6) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='after_sale_request' AND column_name='review_action'),NULL,'ADD COLUMN review_action VARCHAR(24) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='after_sale_request' AND column_name='return_name'),NULL,'ADD COLUMN return_name VARCHAR(64) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='after_sale_request' AND column_name='return_phone'),NULL,'ADD COLUMN return_phone VARCHAR(32) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='after_sale_request' AND column_name='return_address'),NULL,'ADD COLUMN return_address VARCHAR(255) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='after_sale_request' AND column_name='return_carrier'),NULL,'ADD COLUMN return_carrier VARCHAR(64) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='after_sale_request' AND column_name='return_tracking_no'),NULL,'ADD COLUMN return_tracking_no VARCHAR(64) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='after_sale_request' AND column_name='return_received_at'),NULL,'ADD COLUMN return_received_at DATETIME(6) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='after_sale_request' AND column_name='return_received_by'),NULL,'ADD COLUMN return_received_by VARCHAR(255) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='after_sale_request' AND column_name='return_note'),NULL,'ADD COLUMN return_note VARCHAR(255) DEFAULT NULL'),
  IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='after_sale_request' AND column_name='restock'),NULL,'ADD COLUMN restock BOOLEAN DEFAULT NULL'));
SET @after_sale_ddl=IF(@after_sale_columns='','SELECT 1',CONCAT('ALTER TABLE after_sale_request ',@after_sale_columns));
PREPARE after_sale_ddl FROM @after_sale_ddl;
EXECUTE after_sale_ddl;
DEALLOCATE PREPARE after_sale_ddl;

-- Only backfill where the original automatic confirmation timestamp was saved.
UPDATE order_header o JOIN order_shipment s ON s.order_id=o.id AND s.signed_at IS NOT NULL
SET o.after_sale_deadline_at=DATE_ADD(o.receipt_due_at,INTERVAL o.after_sale_window_seconds SECOND)
WHERE o.source IS NOT NULL AND o.after_sale_deadline_at IS NULL
  AND o.receipt_due_at IS NOT NULL AND o.receipt_due_at >= s.signed_at;
