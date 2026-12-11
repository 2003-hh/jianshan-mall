package com.teachdemo.trade.aftersale;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public final class AfterSaleRows {
    private AfterSaleRows() {}

    public record Request(long id, String requestId, String orderNo, String userId, String requestType, String status,
                          BigDecimal amount, String reason, String note, LocalDateTime createdAt, LocalDateTime reviewedAt,
                          LocalDateTime refundedAt, String refundNo, String stockReleaseStatus, String submitKey,
                          String saleType, String reasonCode, String buyerNote, String supplementNote,
                          LocalDateTime requestedDeadlineAt, String reviewAction, String returnName,
                          String returnPhone, String returnAddress, String returnCarrier, String returnTrackingNo,
                          LocalDateTime returnReceivedAt, String returnNote, Boolean restock) {
        public boolean createdByMall() { return submitKey != null; }
    }
}
