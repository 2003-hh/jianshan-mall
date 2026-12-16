package com.teachdemo.seckill.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;

public final class ActivityData {
    public enum Status { DRAFT, PUBLISHING, SCHEDULED, ONGOING, ENDED, CANCELLED }
    public record Draft(String name, String description, OffsetDateTime startTime, OffsetDateTime endTime,
                        int paymentTimeoutMinutes, List<Input> items) {}
    public record Input(long productId, BigDecimal seckillPrice, int totalStock) {}
    public record Item(long productId, String productName, @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal seckillPrice,
                       int totalStock, int availableStock, int pendingReturnStock, int returnedStock, int limitPerUser) {}
    public record View(long id, String name, String description, Instant startTime, Instant endTime,
                       int paymentTimeoutMinutes, Status status, String failureReason, List<Item> items) {}
    public record Page(List<View> items, long total, int page, int size) {}
}
