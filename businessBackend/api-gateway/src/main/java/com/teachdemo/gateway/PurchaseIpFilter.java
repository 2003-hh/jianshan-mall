package com.teachdemo.gateway;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import reactor.core.publisher.Mono;

@Component
final class PurchaseIpFilter implements WebFilter {
    private static final PathPattern PURCHASE = PathPatternParser.defaultInstance.parse(
        "/api/mall/seckill/activities/{activityId}/products/{productId}/purchase");
    private final Cache<String,Bucket> buckets;
    private final int capacity;
    private final double rate;

    PurchaseIpFilter(@Value("${seckill.ip-limit.capacity}") int capacity,
                     @Value("${seckill.ip-limit.rate}") double rate) {
        if (capacity < 1 || !Double.isFinite(rate) || rate <= 0) throw new IllegalArgumentException("Invalid IP limit");
        this.capacity = capacity;
        this.rate = rate;
        buckets = Caffeine.newBuilder().maximumSize(100_000)
            .expireAfterAccess(Duration.ofSeconds(Math.max(60,(long)Math.ceil(capacity/rate)))).build();
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        var request = exchange.getRequest();
        if (request.getMethod() != HttpMethod.POST || !PURCHASE.matches(request.getPath().pathWithinApplication()))
            return chain.filter(exchange);

        // 当前网关按直连地址计数，不采信客户端传入的转发头。
        var peer = request.getRemoteAddress();
        if (peer == null || peer.getAddress() == null)
            return reject(exchange,503,"IP_UNAVAILABLE","暂时无法确认请求来源");
        var bucket = buckets.get(peer.getAddress().getHostAddress(),key -> new Bucket());
        if (!bucket.take()) return reject(exchange,429,"IP_RATE_LIMITED","当前网络请求过于频繁，请稍后重试");
        return chain.filter(exchange);
    }

    private Mono<Void> reject(ServerWebExchange exchange,int status,String code,String message) {
        var response = exchange.getResponse();
        response.setRawStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        String body = """
            {"success":false,"code":"%s","message":"%s"}
            """.formatted(code,message);
        return response.writeWith(Mono.just(response.bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8))));
    }

    private final class Bucket {
        private double tokens = capacity;
        private long last = System.nanoTime();

        synchronized boolean take() {
            long now = System.nanoTime();
            tokens = Math.min(capacity,tokens+(now-last)*rate/1_000_000_000d);
            last = now;
            if (tokens < 1) return false;
            tokens--;
            return true;
        }
    }
}
