package com.teachdemo.product.service;

import java.net.http.HttpClient;
import java.time.Duration;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
class DisplayNotifier {
    record ProductChanged(long id) {}
    private final RestClient client;
    private final String url;
    private final String token;

    DisplayNotifier(@Value("${product.seckill-display-url}") String url,
                    @Value("${SECKILL_INTERNAL_TOKEN:${TRADE_INTERNAL_TOKEN:}}") String token) {
        this.url = url;
        this.token = token;
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(500)).build());
        factory.setReadTimeout(Duration.ofSeconds(1));
        client = RestClient.builder().requestFactory(factory).build();
    }

    // 商品事务提交后再通知。通知失败时由展示缓存自身过期兜底。
    @TransactionalEventListener
    public void changed(ProductChanged event) {
        if (token.isBlank()) return;
        try {
            client.post().uri(url + "/" + event.id()).header("X-Seckill-Token",token).retrieve().toBodilessEntity();
        } catch (RestClientException ex) {
            LoggerFactory.getLogger(DisplayNotifier.class).warn("秒杀展示更新通知失败，商品 {}", event.id());
        }
    }
}
