-- 停止旧版 trade-service 后执行。仅重建当前轮次可确定的活跃会话。
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
 AND table_name='support_conversation' AND column_name='last_human_role'),'SELECT 1',
 'ALTER TABLE support_conversation ADD last_human_role VARCHAR(16) NULL,
  ADD last_human_at DATETIME(6) NULL,
  ADD claimed_at DATETIME(6) NULL,
  ADD KEY idx_support_timeout (status,last_human_at)');
PREPARE support_upgrade FROM @ddl;
EXECUTE support_upgrade;
DEALLOCATE PREPARE support_upgrade;

-- 每轮 QUEUED 事件先于首条买家消息，REQUEUED 与系统通知不构成新轮次。
WITH starts AS (
 SELECT conversation_id,round_no,MIN(created_at) AS started
 FROM support_assignment_event WHERE event_type='QUEUED'
 GROUP BY conversation_id,round_no HAVING COUNT(*)=1
), human AS (
 SELECT b.conversation_id,b.round_no,m.seq,m.created_at,m.sender_role,
   ROW_NUMBER() OVER(PARTITION BY b.conversation_id,b.round_no ORDER BY m.seq DESC) AS rn,
   MAX(IF(m.sender_role='SEAT',m.seq,0)) OVER(PARTITION BY b.conversation_id,b.round_no) AS last_seat
 FROM starts b JOIN support_conversation c ON c.id=b.conversation_id AND c.round_no=b.round_no
 JOIN support_message m ON m.conversation_id=c.id AND m.created_at>=b.started
 WHERE c.status IN ('WAITING','SERVING') AND c.last_human_at IS NULL AND m.sender_role IN ('BUYER','SEAT')
), summary AS (
 SELECT conversation_id,round_no,MAX(IF(rn=1,sender_role,NULL)) AS who,
 MAX(IF(rn=1,created_at,NULL)) AS spoken,MIN(IF(seq>last_seat,created_at,NULL)) AS waiting_since
 FROM human GROUP BY conversation_id,round_no
)
UPDATE support_conversation c JOIN summary h ON c.id=h.conversation_id AND c.round_no=h.round_no
SET c.last_human_role=h.who,c.last_human_at=h.spoken,c.needs_reply=(h.who='BUYER'),
 c.queued_at=COALESCE(h.waiting_since,c.queued_at)
WHERE c.last_human_at IS NULL AND c.status IN ('WAITING','SERVING');

-- 无可靠轮次的记录单独核查，不自动分配或清理。
SELECT id,round_no,status FROM support_conversation WHERE status IN ('WAITING','SERVING') AND last_human_at IS NULL;
