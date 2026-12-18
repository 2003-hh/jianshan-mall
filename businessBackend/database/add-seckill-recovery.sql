-- 第五步升级。保留旧的 REQUESTED / QUEUED / DONE 路径。
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
 AND table_name='seckill_order' AND column_name='active_slot'),'SELECT 1',
 'ALTER TABLE seckill_order DROP INDEX uk_sk_buyer,
 ADD COLUMN release_reason VARCHAR(32) NULL,
 ADD COLUMN release_due_at DATETIME(6) NULL,
 ADD COLUMN cooldown_until DATETIME(6) NULL,
 ADD COLUMN retry_at DATETIME(6) NULL,
 ADD COLUMN active_slot TINYINT GENERATED ALWAYS AS
   (CASE WHEN release_reason IN (''USER_CANCELLED'',''PAYMENT_EXPIRED'',''CREATE_FAILED'')
      AND release_state IN (''SYNC'',''POOL'',''DONE'') THEN NULL ELSE 1 END) STORED,
 ADD UNIQUE KEY uk_sk_buyer(activity_id,product_id,user_id,active_slot),
 ADD KEY idx_sk_due(release_state,retry_at,release_due_at),
 ADD KEY idx_sk_cooldown(activity_id,product_id,user_id,cooldown_until)');
PREPARE sk_upgrade FROM @ddl;
EXECUTE sk_upgrade;
DEALLOCATE PREPARE sk_upgrade;
