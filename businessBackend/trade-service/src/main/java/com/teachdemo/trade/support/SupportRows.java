package com.teachdemo.trade.support;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public final class SupportRows {
    private SupportRows() {}

    public record Conversation(long id, String buyerId, String ownerId, String status, long roundNo, Long queueNo,
                               LocalDateTime queuedAt, long lastSeq, long buyerReadSeq, boolean needsReply,
                               long version, LocalDateTime updatedAt,String lastHumanRole,
                               LocalDateTime lastHumanAt,LocalDateTime claimedAt,Long aiStartSeq,Long aiPendingSeq,
                               LocalDateTime aiPendingAt,String handoffReason,LocalDateTime handoffAt) {}
    public record Message(long seq, String senderRole, String senderId, String clientMessageId, String body, String orderNo,
                          String afterSaleRequestId, LocalDateTime createdAt,Long replyToSeq) {}
    public record Seat(String adminUserId, String displayName, String availability, boolean connected, int capacity,
                       int occupied, long version) {
        public boolean available() { return connected && "ONLINE".equals(availability) && occupied < capacity; }
    }
    public record Invitation(long id, long conversationId, long roundNo, long conversationVersion, String fromSeatId, String targetSeatId,
                             String status, String note, LocalDateTime expiresAt) {}
    public record Stats(long waitingCount, long onlineSeatCount, long servingSeatCount, long occupiedSlots) {}
    public record OrderCard(String orderNo, String status, BigDecimal total) {}
    public record AfterSaleCard(String requestId, String orderNo, String status) {}
}
