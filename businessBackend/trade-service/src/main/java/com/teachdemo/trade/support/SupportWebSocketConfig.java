package com.teachdemo.trade.support;

import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.security.core.Authentication;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.HandshakeInterceptor;

@Configuration
@EnableWebSocket
class SupportWebSocketConfig implements WebSocketConfigurer {
    private final SupportSocket socket;
    private final String[] origins;

    SupportWebSocketConfig(SupportSocket socket, @Value("${trade.support.allowed-origins}") String[] origins) {
        this.socket = socket;
        this.origins = origins;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(socket, "/api/mall/support/ws", "/api/admin/support/ws")
            .setAllowedOrigins(origins).addInterceptors(new HandshakeInterceptor() {
                @Override
                public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
                                               Map<String, Object> attributes) {
                    if (!(request.getPrincipal() instanceof Authentication auth) || !auth.isAuthenticated()) {
                        response.setStatusCode(HttpStatus.UNAUTHORIZED);
                        return false;
                    }
                    String origin = request.getHeaders().getOrigin();
                    if (origin == null || java.util.Arrays.stream(origins).noneMatch(origin::equals)) {
                        response.setStatusCode(HttpStatus.FORBIDDEN);
                        return false;
                    }
                    attributes.put("user", auth.getName());
                    attributes.put("admin", auth.getAuthorities().stream().anyMatch(role -> "ROLE_ADMIN".equals(role.getAuthority())));
                    return true;
                }

                @Override
                public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
                                           Exception exception) {}
            });
    }
}
