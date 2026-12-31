SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
 AND table_name='support_conversation' AND column_name='ai_start_seq'),'SELECT 1',
 'ALTER TABLE support_conversation ADD ai_start_seq BIGINT NULL,
 ADD ai_pending_seq BIGINT NULL,
 ADD ai_pending_at DATETIME(6) NULL,
 ADD handoff_reason VARCHAR(32) NULL,
 ADD handoff_at DATETIME(6) NULL,
 ADD KEY idx_support_ai(status,ai_pending_at,updated_at)');
PREPARE ai_upgrade FROM @ddl;
EXECUTE ai_upgrade;
DEALLOCATE PREPARE ai_upgrade;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
 AND table_name='support_message' AND column_name='reply_to_seq'),'SELECT 1',
 'ALTER TABLE support_message ADD reply_to_seq BIGINT NULL,
 ADD agent_trace_id VARCHAR(255) NULL,
 ADD agent_intent VARCHAR(255) NULL,
 ADD workflow_id VARCHAR(255) NULL,
 ADD UNIQUE KEY uk_support_reply(conversation_id,reply_to_seq)');
PREPARE ai_upgrade FROM @ddl;
EXECUTE ai_upgrade;
DEALLOCATE PREPARE ai_upgrade;
