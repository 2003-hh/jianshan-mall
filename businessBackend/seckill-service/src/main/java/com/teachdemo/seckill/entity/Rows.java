package com.teachdemo.seckill.entity;

import com.teachdemo.seckill.dto.ActivityData.Status;
import java.math.BigDecimal;
import java.time.LocalDateTime;

public final class Rows {
    public record Activity(long id, String name, String description, LocalDateTime startTime, LocalDateTime endTime,
                           int paymentTimeoutMinutes, Status status, String allocationNo, String failureReason) {}
    public record Product(String name, BigDecimal price, Boolean active) {}
    public record Task(String businessNo, long activityId, String direction, String snapshot, int attempts) {}
}
