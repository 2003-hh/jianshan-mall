package com.teachdemo.trade.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.teachdemo.trade.support.SupportRows.Message;
import jakarta.annotation.PreDestroy;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
class SupportAgent {
    record Job(long id,long round,long seq,String buyer,String cookie) {
        @Override public String toString() { return "SupportJob["+id+","+round+","+seq+"]"; }
    }
    record Draft(String order,String type,String reason,String note) {}
    record Answer(String body,String reason,String trace,String intent,String workflow,Draft draft) {
        Answer(String body,String reason,String trace,String intent,String workflow) {
            this(body,reason,trace,intent,workflow,null);
        }
        static Answer unavailable(String reason) {
            return new Answer("智能客服暂时无法回复，正在为您转接人工客服。",reason,null,null,null);
        }
    }

    private final ThreadPoolExecutor workers=new ThreadPoolExecutor(4,4,0,TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(32),Executors.defaultThreadFactory(),new ThreadPoolExecutor.AbortPolicy());
    private final Map<Long,Job> latest=new HashMap<>();
    private final SupportService service;
    private final SupportRepository repo;
    private final ObjectMapper json;
    private final HttpClient delegation;
    private final HttpClient agent;
    @Value("${SUPPORT_DELEGATION_URL:http://127.0.0.1:8082/internal/agent/delegations}") private String delegationUrl;
    @Value("${SUPPORT_AGENT_URL:http://127.0.0.1:8000/internal/support/chat}") private String agentUrl;
    @Value("${SUPPORT_DELEGATION_TOKEN:}") private String delegationToken;
    @Value("${SUPPORT_AGENT_TOKEN:}") private String agentToken;
    @Value("${SUPPORT_DELEGATION_TIMEOUT_SECONDS:5}") private int grantSeconds;
    @Value("${SUPPORT_AGENT_TIMEOUT_SECONDS:60}") private int chatSeconds;

    SupportAgent(SupportService service,SupportRepository repo,ObjectMapper json,
                 @Value("${SUPPORT_DELEGATION_CONNECT_SECONDS:3}") int grantConnect,
                 @Value("${SUPPORT_AGENT_CONNECT_SECONDS:3}") int chatConnect) {
        this.service=service;
        this.repo=repo;
        this.json=json;
        delegation=HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(grantConnect)).build();
        agent=HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(chatConnect)).build();
    }

    @PreDestroy void stop() { workers.shutdownNow(); }

    // 每个会话最多一个工作线程，等待中的多条追问只保留最大序号。
    @TransactionalEventListener
    public void submit(Job job) {
        synchronized (latest) {
            Job old=latest.get(job.id());
            if (old!=null && old.seq()>=job.seq()) return;
            latest.put(job.id(),job);
            if (old!=null) return;
            try { workers.execute(() -> drain(job.id())); return; }
            catch (RejectedExecutionException ex) { latest.remove(job.id()); }
        }
        service.complete(job,Answer.unavailable("AGENT_UNAVAILABLE"));
    }

    private void drain(long id) {
        while (true) {
            Job job;
            synchronized (latest) { job=latest.get(id); }
            try {
                var row=repo.conversation(id);
                if (SupportService.current(row,job)) service.complete(job,request(job,row.aiStartSeq()));
            } catch (RuntimeException ex) {
                // 提交结果未知，交给原恢复任务。不得重发推理或输出含凭证的异常。
                org.slf4j.LoggerFactory.getLogger(getClass()).warn("客服回复等待恢复 conversation={} seq={}",id,job.seq());
            } finally {
                synchronized (latest) {
                    if (latest.remove(id,job)) return;
                }
            }
        }
    }

    private record History(long seq,String role,String content,String order_no,String after_sale_request_id) {}
    private record Input(long conversation_id,long round_no,long message_seq,String user_message,
                         String order_no,String after_sale_request_id,@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS) List<History> history_messages) {}

    private Input input(Job job,long start) {
        List<Message> rows=new ArrayList<>(repo.context(job.id(),start,job.seq()));
        Message question=rows.remove(0);
        if (question.seq()!=job.seq() || !"BUYER".equals(question.senderRole())) throw new IllegalStateException();
        Collections.reverse(rows);
        var history=rows.stream().map(m -> new History(m.seq(),"AI".equals(m.senderRole())?"assistant":"user",
            m.body(),m.orderNo(),m.afterSaleRequestId())).toList();
        return new Input(job.id(),job.round(),job.seq(),question.body(),question.orderNo(),question.afterSaleRequestId(),history);
    }

    private static String field(JsonNode node,String key,int max,boolean optional) {
        var value=node.path(key);
        if (optional && (value.isMissingNode() || value.isNull())) return null;
        if (!value.isTextual() || value.textValue().isBlank() || value.textValue().length()>max)
            throw new IllegalArgumentException();
        return value.textValue();
    }

    private static Answer expired() {
        return new Answer("登录状态已失效，请重新登录后再咨询。",null,null,null,null);
    }

    private Answer request(Job job,long start) {
        try {
            if (delegationToken.isBlank() || agentToken.isBlank()) return Answer.unavailable("AGENT_UNAVAILABLE");
            var grantRequest=HttpRequest.newBuilder(URI.create(delegationUrl)).timeout(Duration.ofSeconds(grantSeconds))
                .header("Cookie",job.cookie()).header("X-Support-Delegation-Token",delegationToken)
                .POST(HttpRequest.BodyPublishers.noBody()).build();
            var signed=delegation.send(grantRequest,HttpResponse.BodyHandlers.ofByteArray());
            if (signed.statusCode()==401) return expired();
            if (signed.statusCode()!=200) return Answer.unavailable("BUSINESS_UNAVAILABLE");
            var envelope=json.readTree(signed.body());
            var data=envelope.path("data");
            if (!envelope.path("success").asBoolean() || data.path("expiresIn").asLong()<=0)
                return Answer.unavailable("BUSINESS_UNAVAILABLE");
            if (!job.buyer().equals(data.path("userId").textValue())) return expired();
            var chat=HttpRequest.newBuilder(URI.create(agentUrl)).timeout(Duration.ofSeconds(chatSeconds))
                .header("Content-Type","application/json").header("X-Support-Agent-Token",agentToken)
                .header("X-Agent-Grant",field(data,"grant",8192,false))
                .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(input(job,start)))).build();
            var response=agent.send(chat,HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode()==401) return expired();
            if (response.statusCode()!=200) return Answer.unavailable("AGENT_UNAVAILABLE");
            var body=json.readTree(response.body());
            String action=field(body,"action",32,false), reason=field(body,"handoff_reason",32,true);
            if ("TRANSFER_TO_HUMAN".equals(action)) {
                if (reason==null || !Set.of("USER_REQUEST","LOW_CONFIDENCE","POLICY_EXCEPTION",
                        "HIGH_RISK_OPERATION","BUSINESS_UNAVAILABLE").contains(reason)) throw new IllegalArgumentException();
            } else if ("SHOW_AFTER_SALE_CONFIRMATION".equals(action)) {
                String workflow=field(body,"workflow_id",35,false);
                if (reason!=null || !workflow.matches("wf-[0-9a-f]{32}")) throw new IllegalArgumentException();
                var draft=body.path("after_sale_draft");
                return new Answer(field(body,"reply",2000,false),null,field(body,"trace_id",255,false),
                    field(body,"intent",255,false),workflow,new Draft(field(draft,"order_no",255,false),
                    field(draft,"type",32,false),field(draft,"reason_code",64,false),field(draft,"note",1000,true)));
            } else if (!"REPLY".equals(action) || reason!=null) throw new IllegalArgumentException();
            return new Answer(field(body,"reply",2000,false),reason,field(body,"trace_id",255,false),
                field(body,"intent",255,false),field(body,"workflow_id",255,true));
        } catch (HttpTimeoutException ex) {
            return Answer.unavailable("AGENT_TIMEOUT");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return Answer.unavailable("AGENT_UNAVAILABLE");
        } catch (Exception ex) {
            return Answer.unavailable("AGENT_UNAVAILABLE");
        }
    }
}
