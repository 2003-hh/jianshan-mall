package com.teachdemo.trade.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.PongMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

@Component
class SupportSocket extends AbstractWebSocketHandler {
    private final Map<String, Connection> connections = new ConcurrentHashMap<>();
    private final SupportService support;
    private final ObjectMapper json;

    SupportSocket(SupportService support, ObjectMapper json) {
        this.support = support;
        this.json = json;
    }

    @EventListener(ApplicationReadyEvent.class)
    public synchronized void restore() { support.restoreSeats(); }

    @Override
    public synchronized void afterConnectionEstablished(WebSocketSession session) {
        String user = (String) session.getAttributes().get("user");
        boolean admin = Boolean.TRUE.equals(session.getAttributes().get("admin"));
        boolean first = admin && !hasSeat(user);
        connections.put(session.getId(), new Connection(user, admin, new ConcurrentWebSocketSessionDecorator(session, 2000, 65536)));
        if (first) support.presence(user, true);
    }

    @Override
    public synchronized void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        var removed = connections.remove(session.getId());
        if (removed != null && removed.admin && !hasSeat(removed.user)) support.presence(removed.user, false);
    }

    @Override
    protected void handlePongMessage(WebSocketSession session, PongMessage pong) {
        var connection = connections.get(session.getId());
        if (connection != null) connection.pongAt = Instant.now();
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage ignored) throws IOException {
        session.close(CloseStatus.POLICY_VIOLATION);
    }

    @Scheduled(fixedDelay = 20000)
    public void ping() {
        Instant stale = Instant.now().minusSeconds(65);
        for (var connection : connections.values()) {
            try {
                if (connection.pongAt.isBefore(stale)) connection.session.close(CloseStatus.GOING_AWAY);
                else connection.session.sendMessage(new PingMessage());
            } catch (IOException | IllegalStateException ex) {
                close(connection);
            }
        }
    }

    @Scheduled(fixedDelayString = "${trade.support.scan-delay-ms:5000}")
    public void recover() {
        // 先提交原恢复事务，逐个进入独立事务，避免整批占用队列锁。
        for (String seat : support.recover()) support.checkSeat(seat);
    }

    @TransactionalEventListener
    public void broadcast(SupportService.Notice notice) {
        TextMessage payload;
        try {
            payload = new TextMessage(json.writeValueAsString(notice.event()));
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
        for (var connection : connections.values()) {
            if (!notice.queue() && !(connection.admin ? connection.user.equals(notice.seatId())
                : connection.user.equals(notice.buyerId()))) continue;
            try {
                connection.session.sendMessage(payload);
            } catch (IOException | IllegalStateException ex) {
                close(connection);
            }
        }
    }

    private static void close(Connection connection) {
        try {
            connection.session.close(CloseStatus.SERVER_ERROR);
        } catch (IOException ignored) {
            // The connection lifecycle will remove this socket.
        }
    }

    private boolean hasSeat(String user) {
        return connections.values().stream().anyMatch(item -> item.admin && item.user.equals(user));
    }

    private static final class Connection {
        final String user;
        final boolean admin;
        final WebSocketSession session;
        volatile Instant pongAt = Instant.now();

        Connection(String user, boolean admin, WebSocketSession session) {
            this.user = user;
            this.admin = admin;
            this.session = session;
        }
    }
}
