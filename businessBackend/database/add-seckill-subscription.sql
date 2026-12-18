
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
