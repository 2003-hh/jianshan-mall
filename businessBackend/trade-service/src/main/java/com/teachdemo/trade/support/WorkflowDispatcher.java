package com.teachdemo.trade.support;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.teachdemo.trade.support.WorkflowRepository.Event;
import jakarta.annotation.PreDestroy;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class WorkflowDispatcher {
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Payload(String event_id,long event_seq,String event_type,long conversation_id,long round_no,
                   String order_no,String request_id,String request_status,String review_note) {}

    private final WorkflowRepository repo;
    private final SupportService support;
    private final ObjectMapper json;
    private final HttpClient client=HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(Duration.ofSeconds(3)).build();
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final AtomicBoolean busy=new AtomicBoolean();
    @Value("${SUPPORT_AGENT_URL:http://127.0.0.1:8000/internal/support/chat}") private String url;
    @Value("${SUPPORT_AGENT_TOKEN:}") private String token;
    @Value("${SUPPORT_AI_ENABLED:false}") private boolean enabled;

    WorkflowDispatcher(WorkflowRepository repo,SupportService support,ObjectMapper json) {
        this.repo=repo;
        this.support=support;
        this.json=json;
    }

    @PreDestroy void stop() { worker.shutdownNow(); }

    // 独立线程读取已提交的事件，HTTP 等待不占用商城调度线程或数据库锁。
    @Scheduled(fixedDelay=2000)
    void poll() {
        if (!enabled || token.isBlank() || !busy.compareAndSet(false,true)) return;
        worker.execute(()->{
            try {
                for (var e:repo.ready()) {
                    if (Thread.currentThread().isInterrupted()) break;
                    if (repo.claim(e)==1) deliver(e);
                }
            } finally {
                busy.set(false);
            }
        });
    }

    private void deliver(Event e) {
        try {
            var payload=new Payload(e.event(),e.seq(),e.type(),e.conversation(),e.round(),e.orderNo(),
                e.request(),e.status(),e.note());
            var endpoint=URI.create(url).resolve("/internal/support/workflows/"+e.workflow()+"/resume");
            var request=HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(60))
                .header("Content-Type","application/json").header("X-Support-Agent-Token",token)
                .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(payload))).build();
            var response=client.send(request,HttpResponse.BodyHandlers.ofByteArray());
            int code=response.statusCode();
            if (code!=200) {
                boolean retry=code>=500 || code==408 || code==429;
                repo.result(e,retry?"PENDING":"REVIEW","HTTP_"+code);
                return;
            }
            var data=json.readTree(response.body());
            boolean closed=e.type().startsWith("DRAFT_");
            String reply=data.path("reply").textValue();
            String next=switch (Objects.toString(e.status(),"")) {
                case "WAITING_RETURN" -> "SUBMIT_RETURN_SHIPMENT";
                case "NEEDS_INFO" -> "SUPPLEMENT_INFO";
                default -> closed ? "NONE":"VIEW_AFTER_SALE";
            };
            if (!e.workflow().equals(data.path("workflow_id").textValue())
                || !e.event().equals(data.path("event_id").textValue())
                || !Objects.equals(e.request(),data.path("request_id").textValue())
                || !(closed?"NOOP":"NOTIFY_USER").equals(data.path("action").textValue())
                || !next.equals(data.path("next_action").textValue())
                || (!closed && (reply==null || reply.isBlank() || reply.length()>2000))) {
                repo.result(e,"REVIEW","INVALID_RESPONSE");
                return;
            }
            // 提交提示已与申请一并写入，恢复工作流时不能再发一次。
            support.delivered(e,closed || "APPLICATION_SUBMITTED".equals(e.type()) ? null:reply);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Exception failure) {
            repo.result(e,"PENDING","DELIVERY_FAILED");
        }
    }
}
