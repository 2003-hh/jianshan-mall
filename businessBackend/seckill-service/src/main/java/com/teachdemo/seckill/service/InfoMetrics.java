package com.teachdemo.seckill.service;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/** 固定两组来源，每组只注册六个计数器，不将场次或商品编号作为标签。 */
@Component
final class InfoMetrics {
    final Counts request;
    final Counts warmup;

    InfoMetrics(MeterRegistry registry) {
        request = new Counts(registry, "request");
        warmup = new Counts(registry, "warmup");
    }

    record Counts(Counter localLookup, Counter localHit, Counter redisRead, Counter redisHit,
                  Counter origin, Counter productCall) {
        Counts(MeterRegistry registry, String source) {
            this(counter(registry, source, "local_lookup"), counter(registry, source, "local_hit"),
                 counter(registry, source, "redis_read"), counter(registry, source, "redis_hit"),
                 counter(registry, source, "origin"), counter(registry, source, "product_call"));
        }

        private static Counter counter(MeterRegistry registry, String source, String event) {
            // Prometheus 将 _info 视作保留后缀，增加 events 避免导出时丢失 info。
            return registry.counter("jianshan.seckill.info.events", "source", source, "event", event);
        }
    }
}
