-- 多实例共用队列行的校正时间与轮换游标，不修改现有排队号。
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
 AND table_name='support_queue_state' AND column_name='seat_check_at'),'SELECT 1',
 'ALTER TABLE support_queue_state ADD COLUMN seat_check_at DATETIME(6) NULL,
  ADD COLUMN seat_cursor VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL');
PREPARE seat_upgrade FROM @ddl;
EXECUTE seat_upgrade;
DEALLOCATE PREPARE seat_upgrade;
