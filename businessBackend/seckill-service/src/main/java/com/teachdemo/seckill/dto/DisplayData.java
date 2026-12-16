package com.teachdemo.seckill.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

public final class DisplayData {
    public record Page(Instant serverTime, List<Scene> items, long total, int page, int size) {}
    public record Detail(Instant serverTime, @JsonUnwrapped Scene scene) {}
    public record Scene(long id, String name, String description, String status,
                        Instant startTime, Instant endTime, List<Card> items) {}
    public record Card(long productId, String productName, String imageUrl, String originalPrice,
                       String seckillPrice, int purchaseLimit,
                       @JsonInclude(JsonInclude.Include.ALWAYS) Integer progressPercent, boolean soldOut) {}

    // 两层缓存只共享展示资料。状态、配额和余量不进入实例内缓存。
    public record Index(List<Long> ids, long total) {}
    public record Info(long id, String name, String description, Instant start, Instant end, List<Item> items) {}
    public record Item(long id, String name, String image, String price, String deal, int limit) {}
    public record Fact(long productId, String name, String imageUrl, BigDecimal price) {}
    public record Row(long id, String name, String description, LocalDateTime start, LocalDateTime end,
                      long productId, String productName, BigDecimal price, int limit) {}
    public record Balance(long id, String status, long productId, int quota, int available, int pending, int returned) {}
    public record State(String status, List<Balance> balances) {}
    public record Changed(long id, boolean published, boolean immediate) {}
}
