package com.teachdemo.trade.aftersale;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class AfterSaleData {
    private AfterSaleData() {}

    public record Apply(String reason, String type, String reasonCode, String note) {}
    public record Review(String decision, String note, ReturnAddress returnAddress, String reasonCode) {}
    public record ReturnAddress(String name, String phone, String address) {}
    public record Supplement(String note) {}
    public record ReturnShipment(String carrier, String trackingNo) {}
    public record ConfirmReturn(Boolean restock, String note) {}
    public record Reason(String code, String label, boolean requiresNote) {}
    public record Option(String type, List<Reason> reasons) {}
    public record Options(Instant deadlineAt, List<Option> options) {}
    public record View(String requestId, String orderNo, String requestType, String status, String amount,
                       String reason, String handlingNote, Instant createdAt, Instant reviewedAt, Instant refundedAt,
                       String refundNo, String stockReleaseStatus, boolean canReview, boolean canRecheck,
                       String type, String reasonCode, String buyerNote, String supplementNote,
                       Instant requestedDeadlineAt, ReturnAddress returnAddress, String returnCarrier,
                       String returnTrackingNo, Instant returnReceivedAt, String returnNote, Boolean restock,
                       List<String> actions, List<String> reviewActions, Map<String,List<Reason>> reviewReasonOptions,
                       String source, Long conversationId, String workflowId) {}
    public record Page(List<View> items, long total, int page, int size) {}
}
