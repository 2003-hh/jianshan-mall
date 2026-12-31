package com.teachdemo.trade.support;

import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface WorkflowRepository {
    record Row(long id,String workflow,long conversation,long round,String buyer,String orderNo,String product,
               String type,String code,String label,String note,String amount,long payment,String key,String status,
               long version,LocalDateTime expires,String request,boolean expired) {
        SupportData.Draft card() {
            return new SupportData.Draft(id,version,orderNo,product,type,code,label,note,amount,
                expired && pending() ? "EXPIRED":status,expires.toInstant(java.time.ZoneOffset.UTC),request);
        }
        boolean pending() { return "PENDING_CONFIRMATION".equals(status); }
    }
    String ROW = """
        SELECT id,workflow_id,conversation_id,round_no,buyer_id,order_no,product_name,type,reason_code,
        reason_label,note,CAST(amount AS CHAR),payment_id,submission_key,status,version,expires_at,request_id,
        expires_at<=UTC_TIMESTAMP(6) FROM support_after_sale_draft WHERE
        """;
    @Select(ROW+"id=#{id} FOR UPDATE") Row lock(long id);
    @Select(ROW+"conversation_id=#{id} AND message_seq=#{seq}") Row message(long id,long seq);
    @Select(ROW+"bound_request=#{request}") Row linked(String request);
    @Select("SELECT id FROM support_after_sale_draft WHERE workflow_id=#{workflow}") Long existing(String workflow);
    @Select("SELECT id FROM support_after_sale_draft WHERE conversation_id=#{id} AND status='PENDING_CONFIRMATION' AND (#{orderNo} IS NULL OR order_no=#{orderNo})")
    List<Long> pending(long id,String orderNo);
    @Select("SELECT id FROM support_after_sale_draft WHERE status='PENDING_CONFIRMATION' AND expires_at<=UTC_TIMESTAMP(6) ORDER BY expires_at LIMIT 30")
    List<Long> overdue();
    @Insert("""
        INSERT INTO support_after_sale_draft(workflow_id,conversation_id,round_no,message_seq,buyer_id,order_no,
        product_name,type,reason_code,reason_label,note,amount,payment_id,submission_key,expires_at,created_at)
        VALUES(#{workflow},#{row.id},#{row.roundNo},#{row.lastSeq}+1,#{row.buyerId},#{input.order},#{quote.product},
        #{input.type},#{input.reason},#{quote.label},#{input.note},#{quote.amount},#{quote.payment},UUID(),
        LEAST(UTC_TIMESTAMP(6)+INTERVAL 15 MINUTE,COALESCE(#{quote.deadline},'9999-12-31 23:59:59')),UTC_TIMESTAMP(6))
        """)
    void create(SupportRows.Conversation row,String workflow,SupportAgent.Draft input,
                com.teachdemo.trade.aftersale.AfterSaleService.Quote quote);
    @Update("""
        UPDATE support_after_sale_draft SET status=#{status},version=version+1,request_id=#{request},bound_request=#{bound}
        WHERE id=#{id} AND status='PENDING_CONFIRMATION' AND (#{status}='EXPIRED' OR expires_at>UTC_TIMESTAMP(6))
        """)
    int finish(long id,String status,String request,String bound);
    @Select("""
        SELECT seq,sender_role,sender_user_id,client_message_id,body,order_no,after_sale_request_id,created_at,reply_to_seq
        FROM support_message WHERE conversation_id=#{id} AND support_round=#{round} ORDER BY seq DESC LIMIT 50
        """)
    List<SupportRows.Message> history(long id,long round);
    @Update("UPDATE support_conversation SET version=version+1 WHERE id=#{id}") void touch(long id);
    @Update("UPDATE support_conversation SET last_seq=last_seq+1,updated_at=updated_at WHERE id=#{id}")
    void advance(long id);
    @Insert("""
        INSERT INTO support_message(conversation_id,support_round,seq,sender_role,body,after_sale_request_id,created_at,workflow_event_id)
        VALUES(#{id},#{round},#{seq},'SYSTEM',#{body},#{request},UTC_TIMESTAMP(6),#{event})
        """)
    void notifyBuyer(long id,long round,long seq,String body,String request,String event);

    @Select("""
        SELECT d.workflow_id FROM support_after_sale_draft d JOIN after_sale_request a ON BINARY a.request_id=BINARY d.bound_request
        WHERE a.id=#{sale} FOR UPDATE
        """)
    String workflow(long sale);
    @Update("UPDATE support_after_sale_draft SET event_seq=event_seq+1 WHERE workflow_id=#{workflow}")
    void increment(String workflow);
    @Insert("""
        INSERT INTO support_workflow_event(event_id,workflow_id,event_seq,event_type,request_id,request_status,review_note,next_at,created_at)
        SELECT CONCAT('evt-',UUID()),workflow_id,event_seq,#{type},bound_request,#{status},#{note},UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)
        FROM support_after_sale_draft WHERE workflow_id=#{workflow}
        """)
    void append(String workflow,String type,String status,String note);
    default void emit(String workflow,String type,String status,String note) {
        increment(workflow);
        append(workflow,type,status,note);
    }
    default void transition(long sale,String type,String status,String note) {
        var workflow=workflow(sale);
        if (workflow!=null) emit(workflow,type,status,note);
    }

    record Event(String workflow,String event,long seq,String type,long conversation,long round,String orderNo,
                 String request,String status,String note,int attempts) {}
    @Select("""
        SELECT e.workflow_id,e.event_id,e.event_seq,e.event_type,d.conversation_id,d.round_no,d.order_no,
          e.request_id,e.request_status,e.review_note,e.attempts
        FROM support_workflow_event e JOIN support_after_sale_draft d ON d.workflow_id=e.workflow_id
        WHERE e.delivery IN ('PENDING','SENDING') AND e.next_at<=UTC_TIMESTAMP(6)
        AND NOT EXISTS(SELECT 1 FROM support_workflow_event p WHERE p.workflow_id=e.workflow_id
          AND p.event_seq<e.event_seq AND p.delivery<>'DELIVERED')
        ORDER BY e.next_at,e.id LIMIT 10
        """)
    List<Event> ready();
    @Update("""
        UPDATE support_workflow_event SET delivery='SENDING',attempts=attempts+1,next_at=UTC_TIMESTAMP(6)+INTERVAL 90 SECOND
        WHERE event_id=#{event} AND attempts=#{attempts} AND delivery IN ('PENDING','SENDING') AND next_at<=UTC_TIMESTAMP(6)
        """)
    int claim(Event event);
    @Update("""
        UPDATE support_workflow_event SET delivery=#{state},last_error=#{error},
          delivered_at=IF(#{state}='DELIVERED',UTC_TIMESTAMP(6),NULL),
          next_at=TIMESTAMPADD(SECOND,LEAST(600,POW(2,LEAST(attempts,10))),UTC_TIMESTAMP(6))
        WHERE event_id=#{e.event} AND delivery='SENDING' AND attempts=#{e.attempts}+1
        """)
    int result(Event e,String state,String error);
}
