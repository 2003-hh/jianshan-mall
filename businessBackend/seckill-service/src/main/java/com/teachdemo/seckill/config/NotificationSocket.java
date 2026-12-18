package com.teachdemo.seckill.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.teachdemo.seckill.integration.InternalClient;
import com.teachdemo.seckill.repository.ReminderRepository;
import com.teachdemo.seckill.service.ReminderService;
import com.teachdemo.seckill.service.ReminderService.Delivery;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.*;
import org.springframework.web.socket.config.annotation.*;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

@Configuration
@EnableWebSocket
class NotificationSocket extends TextWebSocketHandler implements WebSocketConfigurer, HandshakeInterceptor {
    private static final String TOPIC="jianshan:seckill:v1:notice";
    private final Map<String,WebSocketSession> sockets=new ConcurrentHashMap<>();
    private final InternalClient client;
    private final ReminderRepository db;
    private final ObjectMapper json;
    private final RedissonClient redis;
    private final String[] origins;
    private boolean listening;

    NotificationSocket(InternalClient client,ReminderRepository db,ObjectMapper json,RedissonClient redis,
            @Value("${SECKILL_ALLOWED_ORIGINS:http://127.0.0.1:5174,http://localhost:5174,http://127.0.0.1:5175,http://localhost:5175}") String[] origins) {
        this.client=client;
        this.db=db;
        this.json=json;
        this.redis=redis;
        this.origins=origins;
    }

    @Override public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(this,"/api/mall/seckill/notifications/ws").setAllowedOrigins(origins).addInterceptors(this);
    }

    @Override public boolean beforeHandshake(ServerHttpRequest request,ServerHttpResponse response,
            WebSocketHandler handler,Map<String,Object> attributes) {
        String origin=request.getHeaders().getOrigin();
        if (origin==null || !Arrays.asList(origins).contains(origin)) {
            response.setStatusCode(HttpStatus.FORBIDDEN);
            return false;
        }
        if (request.getPrincipal()!=null && request instanceof ServletServerHttpRequest servlet) {
            var cookies=servlet.getServletRequest().getCookies();
            if (cookies!=null) for (var cookie:cookies) {
                if ("MALL_SESSION".equals(cookie.getName()) && cookie.getValue().matches("[A-Za-z0-9.-]+")) {
                    attributes.put("user",request.getPrincipal().getName());
                    attributes.put("session",cookie.getValue());
                    return true;
                }
            }
        }
        response.setStatusCode(HttpStatus.UNAUTHORIZED);
        return false;
    }

    @Override public void afterHandshake(ServerHttpRequest request,ServerHttpResponse response,
            WebSocketHandler handler,Exception exception) {}
    @Override public void afterConnectionEstablished(WebSocketSession session) { sockets.put(session.getId(),session); }
    @Override public void afterConnectionClosed(WebSocketSession session,CloseStatus status) { sockets.remove(session.getId()); }

    @Scheduled(fixedDelay=15000)
    public synchronized void listen() {
        if (listening) return;
        redis.getTopic(TOPIC).addListener(String.class,(channel,data) -> {
            try { push(json.readValue(data,Delivery.class)); }
            catch (Exception ignored) { /* 站内信已提交，重连后可读。 */ }
        });
        listening=true;
    }

    // 跨实例只广播通知编号和归属，正文由持有在线连接的实例按本人权限读取。
    @TransactionalEventListener
    public void committed(Delivery event) {
        try { redis.getTopic(TOPIC).publishAsync(json.writeValueAsString(event)); }
        catch (Exception ignored) { /* 在线提示失败不回滚站内消息。 */ }
    }

    private void push(Delivery event) {
        for (var session:sockets.values()) {
            if (!event.user().equals(session.getAttributes().get("user"))) continue;
            try {
                synchronized (session) {
                    if (!client.connectedBuyer((String)session.getAttributes().get("session"),event.user())) {
                        session.close(CloseStatus.POLICY_VIOLATION);
                        continue;
                    }
                    var notice=db.notice(event.user(),event.id());
                    if (notice!=null && session.isOpen())
                        session.sendMessage(new TextMessage(json.writeValueAsString(ReminderService.message(notice))));
                }
            } catch (Exception ex) {
                sockets.remove(session.getId());
                try { session.close(); } catch (Exception ignored) {}
            }
        }
    }
}
