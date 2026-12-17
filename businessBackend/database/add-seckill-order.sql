
CREATE TABLE IF NOT EXISTS seckill_order (
 record_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 activity_id BIGINT NOT NULL, product_id BIGINT NOT NULL, user_id VARCHAR(255) NOT NULL,
 snapshot JSON NOT NULL, status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
 order_no VARCHAR(64) NULL, attempts INT NOT NULL DEFAULT 0,
 release_state VARCHAR(16) NULL, return_no VARCHAR(64) NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
 UNIQUE KEY uk_sk_order_no(order_no), UNIQUE KEY uk_sk_buyer(activity_id,product_id,user_id),
 KEY idx_sk_release(release_state,record_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
