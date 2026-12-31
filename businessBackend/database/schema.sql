-- Run once to initialize an empty project database.
CREATE DATABASE IF NOT EXISTS `Ecommerce` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
USE `Ecommerce`;

CREATE TABLE `after_sale_request` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `amount` decimal(38,2) DEFAULT NULL,
  `approval_id` varchar(255) DEFAULT NULL,
  `created_at` datetime(6) DEFAULT NULL,
  `handling_note` varchar(255) DEFAULT NULL,
  `order_no` varchar(255) DEFAULT NULL,
  `reason` varchar(255) DEFAULT NULL,
  `request_id` varchar(255) NOT NULL,
  `request_type` varchar(255) DEFAULT NULL,
  `status` varchar(255) DEFAULT NULL,
  `updated_at` datetime(6) DEFAULT NULL,
  `user_confirmed` bit(1) DEFAULT NULL,
  `user_id` varchar(255) DEFAULT NULL,
  `reviewed_by` VARCHAR(255) DEFAULT NULL,
  `reviewed_at` DATETIME(6) DEFAULT NULL,
  `submit_key` VARCHAR(64) COLLATE utf8mb4_0900_as_cs DEFAULT NULL,
  sale_type VARCHAR(24) DEFAULT NULL,
  reason_code VARCHAR(32) DEFAULT NULL,
  buyer_note VARCHAR(1000) DEFAULT NULL,
  supplement_note VARCHAR(1000) DEFAULT NULL,
  requested_deadline_at DATETIME(6) DEFAULT NULL,
  review_action VARCHAR(24) DEFAULT NULL,
  return_name VARCHAR(64) DEFAULT NULL,
  return_phone VARCHAR(32) DEFAULT NULL,
  return_address VARCHAR(255) DEFAULT NULL,
  return_carrier VARCHAR(64) DEFAULT NULL,
  return_tracking_no VARCHAR(64) DEFAULT NULL,
  return_received_at DATETIME(6) DEFAULT NULL,
  return_received_by VARCHAR(255) DEFAULT NULL,
  return_note VARCHAR(255) DEFAULT NULL,
  restock BOOLEAN DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `UK31de4o88qgik8b0s5k0ao2ump` (`request_id`),
  KEY idx_after_sale_order (order_no),
  UNIQUE KEY uk_after_sale_submit (user_id,submit_key),
  KEY idx_after_sale_status (status,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `order_header` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `cancel_allowed` bit(1) DEFAULT NULL,
  `created_at` datetime(6) DEFAULT NULL,
  `customer_name` varchar(255) DEFAULT NULL,
  `delivered_at` datetime(6) DEFAULT NULL,
  `fulfillment_status` varchar(255) DEFAULT NULL,
  `has_after_sale_request` bit(1) DEFAULT NULL,
  `logistics_no` varchar(255) DEFAULT NULL,
  `order_no` varchar(255) NOT NULL,
  `paid_at` datetime(6) DEFAULT NULL,
  `payment_status` varchar(255) DEFAULT NULL,
  `remark` varchar(255) DEFAULT NULL,
  `shipped_at` datetime(6) DEFAULT NULL,
  `status` varchar(255) DEFAULT NULL,
  `total_amount` decimal(38,2) DEFAULT NULL,
  `user_id` varchar(255) DEFAULT NULL,
  `source` VARCHAR(16) DEFAULT NULL,
  `idempotency_key` VARCHAR(64) COLLATE utf8mb4_0900_as_cs DEFAULT NULL,
  `request_digest` CHAR(64) DEFAULT NULL,
  `subtotal` DECIMAL(38,2) DEFAULT NULL,
  `freight` DECIMAL(38,2) DEFAULT NULL,
  `address_id` BIGINT DEFAULT NULL,
  `recipient_name` VARCHAR(128) DEFAULT NULL,
  `recipient_phone` VARCHAR(32) DEFAULT NULL,
  `recipient_region` VARCHAR(512) DEFAULT NULL,
  `recipient_street` VARCHAR(512) DEFAULT NULL,
  `expires_at` DATETIME(6) DEFAULT NULL,
  `cancelled_at` DATETIME(6) DEFAULT NULL,
  `updated_at` DATETIME(6) DEFAULT NULL,
  `close_reason` VARCHAR(64) DEFAULT NULL,
  `failure_code` VARCHAR(64) DEFAULT NULL,
  `next_action_at` DATETIME(6) DEFAULT NULL,
  `payment_started_at` DATETIME(6) DEFAULT NULL,
  `receipt_due_at` DATETIME(6) DEFAULT NULL,
  `receipt_confirmed_at` DATETIME(6) DEFAULT NULL,
  `receipt_source` VARCHAR(16) DEFAULT NULL,
  after_sale_window_seconds INT NOT NULL DEFAULT 604800,
  after_sale_deadline_at DATETIME(6) DEFAULT NULL,
  `version` BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `UK6far9r5vfw0lhiwxuqlfstsj2` (`order_no`),
  UNIQUE KEY uk_order_user_idempotency (user_id,idempotency_key),
  KEY idx_order_user_id (user_id,id),
  KEY idx_order_status_id (status,id),
  KEY idx_order_status_expires (status,expires_at),
  KEY idx_order_status_action (status,next_action_at),
  KEY idx_order_receipt_due (status,receipt_due_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `order_item` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `product_id` bigint DEFAULT NULL,
  `product_name` varchar(255) DEFAULT NULL,
  `quantity` int DEFAULT NULL,
  `unit_price` decimal(38,2) DEFAULT NULL,
  `order_id` bigint NOT NULL,
  `product_code` VARCHAR(255) DEFAULT NULL,
  `image_url` VARCHAR(512) DEFAULT NULL,
  `line_subtotal` DECIMAL(38,2) DEFAULT NULL,
  `cart_item_id` BIGINT DEFAULT NULL,
  `cart_item_version` BIGINT DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `fk_order_item_order_header` (`order_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE payment_transaction (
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

CREATE TABLE order_shipment (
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

CREATE TABLE shipment_event (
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

CREATE TABLE support_queue_state (
  id TINYINT PRIMARY KEY,
  last_queue_no BIGINT NOT NULL DEFAULT 0,
  seat_check_at DATETIME(6) NULL,
  seat_cursor VARCHAR(255) COLLATE utf8mb4_0900_ai_ci NULL
) ENGINE=InnoDB;
INSERT IGNORE INTO support_queue_state(id) VALUES (1);

CREATE TABLE support_conversation (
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
  last_human_role VARCHAR(16) NULL,
  last_human_at DATETIME(6) NULL,
  claimed_at DATETIME(6) NULL,
  ai_start_seq BIGINT NULL,
  ai_pending_seq BIGINT NULL,
  ai_pending_at DATETIME(6) NULL,
  handoff_reason VARCHAR(32) NULL,
  handoff_at DATETIME(6) NULL,
  KEY idx_support_ai(status,ai_pending_at,updated_at),
  KEY idx_support_timeout (status,last_human_at),
  KEY idx_support_queue (status,queued_at,queue_no),
  KEY idx_support_owner (owner_id,status,needs_reply,updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE support_message (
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
  support_round BIGINT NULL, workflow_event_id VARCHAR(64) NULL,
  UNIQUE KEY uk_notification(workflow_event_id), KEY idx_history(conversation_id,support_round,seq),
  reply_to_seq BIGINT NULL,
  agent_trace_id VARCHAR(255) NULL,
  agent_intent VARCHAR(255) NULL,
  workflow_id VARCHAR(255) NULL,
  UNIQUE KEY uk_support_reply(conversation_id,reply_to_seq),
  UNIQUE KEY uk_support_message_seq (conversation_id,seq),
  UNIQUE KEY uk_support_message_client (conversation_id,sender_user_id,client_message_id),
  CONSTRAINT fk_support_message_conversation FOREIGN KEY (conversation_id) REFERENCES support_conversation(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE support_seat (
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

CREATE TABLE support_assignment_event (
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

CREATE TABLE support_seat_read (
  conversation_id BIGINT NOT NULL,
  admin_user_id VARCHAR(255) NOT NULL,
  last_read_seq BIGINT NOT NULL,
  PRIMARY KEY (conversation_id,admin_user_id),
  CONSTRAINT fk_support_read_conversation FOREIGN KEY (conversation_id) REFERENCES support_conversation(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE refund_transaction (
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

CREATE TABLE `product_category` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `name` varchar(255) NOT NULL,
  `version` bigint NOT NULL DEFAULT 0,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_product_category_name` (`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `product` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `active` bit(1) DEFAULT NULL,
  `after_sale_limit` varchar(255) DEFAULT NULL,
  `category` varchar(255) DEFAULT NULL,
  `code` varchar(255) NOT NULL,
  `created_at` datetime(6) DEFAULT NULL,
  `description` varchar(1000) DEFAULT NULL,
  `highlights` varchar(255) DEFAULT NULL,
  `image_url` varchar(255) DEFAULT NULL,
  `name` varchar(255) NOT NULL,
  `price` decimal(38,2) DEFAULT NULL,
  `returnable` bit(1) DEFAULT NULL,
  `scenario_tags` varchar(255) DEFAULT NULL,
  `stock` int DEFAULT NULL,
  `updated_at` datetime(6) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT 0,
  `category_id` bigint DEFAULT NULL,
  `deleted_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `UKh3w5r1mx6d0e5c6um32dgyjej` (`code`),
  CONSTRAINT `fk_product_category` FOREIGN KEY (`category_id`) REFERENCES `product_category` (`id`) ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `product_promotion` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `active` bit(1) DEFAULT NULL,
  `condition_summary` varchar(255) DEFAULT NULL,
  `discount_summary` varchar(255) DEFAULT NULL,
  `end_at` datetime(6) DEFAULT NULL,
  `product_id` bigint NOT NULL,
  `promotion_name` varchar(255) NOT NULL,
  `promotion_price` decimal(38,2) DEFAULT NULL,
  `promotion_type` varchar(255) DEFAULT NULL,
  `required_member_level` varchar(255) DEFAULT NULL,
  `start_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `user_preference` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `budget_max` decimal(38,2) DEFAULT NULL,
  `budget_min` decimal(38,2) DEFAULT NULL,
  `invoice_required` bit(1) DEFAULT NULL,
  `preferred_categories` varchar(255) DEFAULT NULL,
  `preferred_delivery` varchar(255) DEFAULT NULL,
  `user_id` varchar(255) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `UKs5oeayykfc7bpkpdwyrffwcqx` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `user_profile` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `member_level` varchar(255) DEFAULT NULL,
  `mobile` varchar(255) DEFAULT NULL,
  `nickname` varchar(255) DEFAULT NULL,
  `risk_level` varchar(255) DEFAULT NULL,
  `user_id` varchar(255) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `UKebc21hy5j7scdvcjt0jy6xxrv` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

ALTER TABLE order_item ADD CONSTRAINT fk_order_item_order FOREIGN KEY (order_id) REFERENCES order_header(id);
CREATE INDEX idx_orders_user_created ON order_header (user_id, created_at);
CREATE INDEX idx_after_sale_order_user ON after_sale_request (order_no, user_id);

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

CREATE TABLE IF NOT EXISTS cart_item (
  id BIGINT NOT NULL AUTO_INCREMENT,
  user_id VARCHAR(255) NOT NULL,
  product_id BIGINT NOT NULL,
  quantity INT NOT NULL,
  selected TINYINT NOT NULL DEFAULT 1,
  version BIGINT NOT NULL DEFAULT 0,
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uk_cart_user_product (user_id, product_id),
  KEY idx_cart_user_id (user_id, id),
  CONSTRAINT chk_cart_quantity CHECK (quantity BETWEEN 1 AND 99),
  CONSTRAINT chk_cart_selected CHECK (selected IN (0, 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `role` (
  `role_id` smallint unsigned NOT NULL,
  `role_code` varchar(32) NOT NULL,
  PRIMARY KEY (`role_id`),
  UNIQUE KEY `uk_role_code` (`role_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT INTO `role` (`role_id`, `role_code`) VALUES (0, 'CUSTOMER'), (1, 'ADMIN');

CREATE TABLE `user_account` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` varchar(255) NOT NULL,
  `username` varchar(30) COLLATE utf8mb4_0900_as_ci NOT NULL,
  `password_hash` varchar(255) NOT NULL,
  `status` varchar(16) COLLATE utf8mb4_0900_as_cs NOT NULL DEFAULT 'ACTIVE',
  `role_id` smallint unsigned NOT NULL DEFAULT 0,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user_account_user_id` (`user_id`),
  UNIQUE KEY `uk_user_account_username` (`username`),
  CONSTRAINT `fk_user_account_role` FOREIGN KEY (`role_id`) REFERENCES `role` (`role_id`),
  CONSTRAINT `chk_user_account_status` CHECK (`status` IN ('ACTIVE', 'DISABLED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `user_address` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` varchar(255) NOT NULL,
  `recipient_name` varchar(64) NOT NULL,
  `recipient_phone` varchar(32) NOT NULL,
  `region` varchar(128) NOT NULL,
  `detail_address` varchar(255) NOT NULL,
  `is_default` tinyint unsigned NOT NULL DEFAULT 0,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  KEY `idx_user_address_user_default` (`user_id`, `is_default`),
  CONSTRAINT `fk_user_address_account` FOREIGN KEY (`user_id`) REFERENCES `user_account` (`user_id`),
  CONSTRAINT `chk_user_address_is_default` CHECK (`is_default` IN (0, 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 秒杀第 1 步。在商城数据库执行，可重复运行。业务时间统一 UTC。
CREATE TABLE IF NOT EXISTS seckill_activity (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 name VARCHAR(100) NOT NULL, description VARCHAR(1000) NOT NULL DEFAULT '',
 start_time DATETIME(6) NOT NULL, end_time DATETIME(6) NOT NULL,
 payment_timeout_minutes INT NOT NULL, status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
 allocation_no VARCHAR(64), failure_reason VARCHAR(512), created_by VARCHAR(255) NOT NULL,
 created_at DATETIME(6) NOT NULL, updated_at DATETIME(6) NOT NULL,
 KEY idx_sk_end(status,end_time,id), KEY idx_sk_start(status,start_time,id),
 CHECK (start_time < end_time AND payment_timeout_minutes > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS seckill_activity_item (
 activity_id BIGINT NOT NULL, product_id BIGINT NOT NULL, product_name VARCHAR(255) NOT NULL,
 seckill_price DECIMAL(38,2) NOT NULL, total_stock INT NOT NULL, available_stock INT NOT NULL DEFAULT 0,
 pending_return_stock INT NOT NULL DEFAULT 0, returned_stock INT NOT NULL DEFAULT 0,
 limit_per_user INT NOT NULL DEFAULT 1, version BIGINT NOT NULL DEFAULT 0,
 PRIMARY KEY(activity_id,product_id), KEY idx_sk_product(product_id,activity_id),
 CONSTRAINT fk_sk_item FOREIGN KEY(activity_id) REFERENCES seckill_activity(id) ON DELETE CASCADE,
 CHECK (total_stock>0 AND seckill_price>0 AND limit_per_user=1 AND available_stock>=0
    AND pending_return_stock>=0 AND returned_stock>=0 AND available_stock+pending_return_stock+returned_stock<=total_stock)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS seckill_stock_transfer (
 business_no VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 original_no VARCHAR(64), activity_id BIGINT NOT NULL, direction VARCHAR(12) NOT NULL,
 snapshot JSON NOT NULL, status VARCHAR(16) NOT NULL, attempts INT NOT NULL DEFAULT 0,
 next_retry_at DATETIME(6), failure_reason VARCHAR(512),
 created_at DATETIME(6) NOT NULL, updated_at DATETIME(6) NOT NULL,
 KEY idx_sk_retry(status,next_retry_at,business_no), KEY idx_sk_activity(activity_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS product_stock_operation (
 business_no VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, product_id BIGINT NOT NULL,
 original_no VARCHAR(64), direction VARCHAR(12) NOT NULL, quantity INT NOT NULL,
 returned_quantity INT NOT NULL DEFAULT 0, request_digest CHAR(64) NOT NULL,
 status VARCHAR(16) NOT NULL, failure_reason VARCHAR(512), created_at DATETIME(6) NOT NULL,
 PRIMARY KEY(business_no,product_id), KEY idx_sk_original(original_no,product_id),
 CHECK (quantity>=0 AND returned_quantity>=0 AND returned_quantity<=quantity)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS seckill_order (
 record_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 activity_id BIGINT NOT NULL, product_id BIGINT NOT NULL, user_id VARCHAR(255) NOT NULL,
 snapshot JSON NOT NULL, status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
 order_no VARCHAR(64) NULL, attempts INT NOT NULL DEFAULT 0,
 release_state VARCHAR(16) NULL, return_no VARCHAR(64) NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
 UNIQUE KEY uk_sk_order_no(order_no), 
 COLUMN release_reason VARCHAR(32) NULL,
 COLUMN release_due_at DATETIME(6) NULL,
 COLUMN cooldown_until DATETIME(6) NULL,
 COLUMN retry_at DATETIME(6) NULL,
 COLUMN active_slot TINYINT GENERATED ALWAYS AS
   (CASE WHEN release_reason IN ('USER_CANCELLED','PAYMENT_EXPIRED','CREATE_FAILED')
      AND release_state IN ('SYNC','POOL','DONE') THEN NULL ELSE 1 END) STORED,
 UNIQUE KEY uk_sk_buyer(activity_id,product_id,user_id,active_slot),
 KEY idx_sk_due(release_state,retry_at,release_due_at),
 KEY idx_sk_cooldown(activity_id,product_id,user_id,cooldown_until),
 KEY idx_sk_release(release_state,record_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS seckill_subscription (
 activity_id BIGINT NOT NULL, product_id BIGINT NOT NULL, user_id VARCHAR(255) NOT NULL,
 active TINYINT NOT NULL DEFAULT 1, effective_at DATETIME(6) NOT NULL,
 PRIMARY KEY(activity_id,product_id,user_id),
 KEY idx_sub_buyer(user_id,active,activity_id),
 KEY idx_sub_scene(activity_id,active,user_id,effective_at),
 FOREIGN KEY(activity_id,product_id) REFERENCES seckill_activity_item(activity_id,product_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS user_notification (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id VARCHAR(255) NOT NULL,
 activity_id BIGINT NOT NULL, notice_type VARCHAR(24) NOT NULL, content VARCHAR(512) NOT NULL,
 is_read TINYINT NOT NULL DEFAULT 0, created_at DATETIME(6) NOT NULL,
 UNIQUE KEY uk_notice_scene(user_id,activity_id,notice_type),
 KEY idx_notice_page(user_id,id), KEY idx_notice_unread(user_id,is_read)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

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
