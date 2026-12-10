package com.teachdemo.trade.dto;

import com.teachdemo.trade.dto.TradeData.Mode;
import com.teachdemo.trade.dto.TradeData.Preview;
import com.teachdemo.trade.entity.OrderRow;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public final class OrderData {
    private OrderData() {}

    public record Submit(Mode mode, Long productId, Integer quantity, Long addressId, String checkoutToken) {}
    public record NewOrder(String orderNo, String userId, String key, String digest, Preview quote, int afterSaleWindowSeconds) {}
    public record Filter(String userId, String orderNo, String status, int size, long offset) {}
    public record StockLine(long productId, int quantity, BigDecimal unitPrice) {}
    public record StockResult(String status, String failureCode) {}
    public record Line(Long productId, String productCode, String name, String imageUrl, Integer quantity,
                       String unitPrice, String lineSubtotal) {}
    public record Address(Long id, String name, String phone, String region, String street) {}
    public record View(String orderNo, String status, String paymentStatus, String source, String subtotal,
                       String freight, String payable, Address address, List<Line> items, Instant createdAt,
                       Instant updatedAt, Instant paidAt, Instant expiresAt, Instant cancelledAt,
                       String closeReason, String failureCode, long version, boolean canCancel, boolean canPay,
                       String shipmentStage, String trackingNo, Instant shippedAt, Instant signedAt,
                       Instant receiptDueAt, Instant receiptConfirmedAt, String receiptSource,
                       boolean canShip, boolean canConfirmReceipt, boolean canRequestRefund, Instant afterSaleDeadlineAt,
                       boolean receiptAutoPaused) {}
    public record Page(List<View> items, long total, int page, int size) {}
    public record Submission(OrderRow order, boolean created) {}
}
