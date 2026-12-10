package com.teachdemo.trade.entity;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record OrderRow(long id, String orderNo, String userId, String status, String paymentStatus,
                       String source, String requestDigest, BigDecimal subtotal, BigDecimal freight,
                       BigDecimal totalAmount, Long addressId, String recipientName, String recipientPhone,
                       String recipientRegion, String recipientStreet, LocalDateTime createdAt,
                       LocalDateTime updatedAt, LocalDateTime paidAt, LocalDateTime expiresAt,
                       LocalDateTime cancelledAt, String closeReason, String failureCode, long version,
                       LocalDateTime paymentStartedAt, String logisticsNo, LocalDateTime shippedAt,
                       LocalDateTime deliveredAt, LocalDateTime receiptDueAt, LocalDateTime receiptConfirmedAt,
                       String receiptSource, String shipmentStage, boolean fulfillmentBlocked, boolean refundablePayment,
                       LocalDateTime afterSaleDeadlineAt, boolean activeAfterSale) {}
