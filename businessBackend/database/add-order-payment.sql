-- Apply after add-order-core.sql to the selected database.
-- 创建支付记录表，已存在时跳过。
CREATE TABLE IF NOT EXISTS payment_transaction (
  -- 支付记录内部主键，由数据库自增。
  id BIGINT NOT NULL AUTO_INCREMENT,
  -- 对应订单表的内部主键。
  order_id BIGINT NOT NULL,
  -- 商城支付号，向支付宝发起支付与查询都用它。
  payment_no VARCHAR(64) NOT NULL,
  -- 渠道标识，当前代码写入 ALIPAY_SANDBOX。
  channel VARCHAR(32) NOT NULL,
  -- 支付宝侧的流水号，尚未确认时为空。
  channel_trade_no VARCHAR(128) DEFAULT NULL,
  -- 应付金额，固定保留两位小数。
  amount DECIMAL(38,2) NOT NULL,
  -- 币种，当前写入 CNY。
  currency CHAR(3) NOT NULL,
  -- 支付单状态，如 PENDING 和 SUCCEEDED。
  status VARCHAR(16) NOT NULL,
  -- 创建时间。
  created_at DATETIME(6) NOT NULL,
  -- 最近更新时间。
  updated_at DATETIME(6) NOT NULL,
  -- 付款时间。
  paid_at DATETIME(6) DEFAULT NULL,
  -- 支付表预留关闭时间，当前查单流程未填写。
  closed_at DATETIME(6) DEFAULT NULL,
  -- 最早允许下一次查单的时间。
  next_query_at DATETIME(6) DEFAULT NULL,
  -- 领取查单的次数，也用作防止旧结果覆盖新记录的版本。
  query_count INT NOT NULL DEFAULT 0,
  -- 最近一次查询未确认的原因。
  last_error_code VARCHAR(64) DEFAULT NULL,
  -- 保证内部主键唯一。
  PRIMARY KEY (id),
  -- 保证每个商城支付号唯一。
  UNIQUE KEY uk_payment_no (payment_no),
  -- 限制同一渠道流水号只能归给一条支付记录。
  UNIQUE KEY uk_payment_channel_trade (channel, channel_trade_no),
  -- 给按订单找最新支付单的查询使用。
  KEY idx_payment_order (order_id, id),
  -- 给按状态和到期时间筛选的恢复查询使用。
  KEY idx_payment_recovery (status, next_query_at),
  -- 引用已存在的订单记录。
  CONSTRAINT fk_payment_order FOREIGN KEY (order_id) REFERENCES order_header (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
