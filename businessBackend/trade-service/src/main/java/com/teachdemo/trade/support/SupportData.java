package com.teachdemo.trade.support;

import java.time.Instant;
import java.util.List;

public final class SupportData {
    private SupportData() {}

    public record Send(String clientMessageId, String body, String orderNo, String afterSaleRequestId) {}
    public record Read(Long lastReadSeq) {}
    public record Availability(String availability, Integer capacity) {}
    public record Transfer(String targetSeatId, String note, Long version) {}
    public record Conversation(long id, String status, String ownerId, String ownerName, String buyerName,
                               long roundNo, Instant queuedAt, long lastSeq, long lastReadSeq, long unreadCount,
                               boolean needsReply, long version, Instant updatedAt,boolean aiEnabled,boolean aiReplyPending,
                               String handoffReason,Instant handoffAt) {}
    public record Handoff(Long roundNo) {}
    public record OrderCard(String orderNo, String status, String payable) {}
    public record AfterSaleCard(String requestId, String orderNo, String status) {}
    public record Message(long seq, String senderRole, String senderName, String clientMessageId, String body, Instant createdAt,
                          OrderCard orderCard, AfterSaleCard afterSaleCard,Long replyToSeq,Draft afterSaleDraft) {}
    public record Draft(long draftId,long version,String orderNo,String productName,String type,String reasonCode,
                        String reasonLabel,String note,String amount,String status,Instant expiresAt,String requestId) {}
    public record Messages(List<Message> items, boolean hasMore) {}
    public record Seat(String adminUserId, String displayName, String availability, int capacity, int occupied,
                       long version) {}
    public record QueueStatus(String status, Long position, Long peopleAhead, String ownerName, long waitingCount,
                              long onlineSeatCount, long servingSeatCount, long occupiedSlots, Instant serverTime,
                              @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
                              Instant autoEndAt) {}
    public record QueueItem(long conversationId, String buyerName, Instant queuedAt, long position) {}
    public record Queue(List<QueueItem> items, long waitingCount, long onlineSeatCount, long servingSeatCount,
                        long occupiedSlots) {}
    public record Invitation(long id, long conversationId, String fromSeatId, String targetSeatId, String note,
                             String status, Instant expiresAt) {}
    public record Page(List<Conversation> items, long total, int page, int size) {}
    public record Event(String type, Long conversationId, Long seq, Long version, Long transferId) {}
}
