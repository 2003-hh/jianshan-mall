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
