package com.teachdemo.trade.support;

import org.apache.ibatis.annotations.Mapper;
import com.teachdemo.trade.support.SupportRows.*;
import java.util.List;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface SupportRepository {
    List<Long> overdueConversations();
    void leaveMessage(long id);
    void requeue(long id);
    void waitNumber(long id,long number);
    void claim(long id,String user);
    List<Conversation> left(long offset,int size);
    long leftCount();
    void startAi(long id);
    void pendingAi(long id);
    void finishAi(long id);
    void handoff(long id,String reason);
    void insertAi(long id,long seq,long trigger,String body,String trace,String intent,String workflow);
    List<Message> context(long id,long start,long trigger);
    List<Long> stalledAi(boolean enabled);
    long lockQueue();
    void incrementQueue();
    long queueNumber();
    Conversation buyerConversation(@Param("buyer") String buyer);
    Conversation conversation(@Param("id") long id);
    Conversation lockConversation(@Param("id") long id);
    void open(@Param("buyer") String buyer);
    void enqueue(@Param("id") long id, @Param("number") long number, @Param("newRound") boolean newRound);
    void assign(@Param("id") long id, @Param("owner") String owner);
    void end(@Param("id") long id);
    List<Conversation> waiting();
    Conversation firstWaiting();
    long ahead(@Param("row") Conversation row);
    List<Conversation> owned(@Param("owner") String owner, @Param("offset") long offset, @Param("size") int size);
    long ownedCount(@Param("owner") String owner);
    List<Conversation> serving(@Param("owner") String owner);
    List<Message> messages(@Param("id") long id, @Param("after") Long after, @Param("before") Long before,
                           @Param("size") int size);
    Message duplicate(@Param("id") long id, @Param("user") String user, @Param("key") String key);
    void addMessage(@Param("id") long id, @Param("seq") long seq, @Param("user") String user,
                    @Param("role") String role, @Param("key") String key, @Param("body") String body,
                    @Param("order") String order, @Param("sale") String sale);
    void advanceMessage(@Param("id") long id, @Param("seq") long seq, @Param("role") String role);
    long seatRead(@Param("id") long id, @Param("user") String user);
    long unread(@Param("id") long id, @Param("seq") long seq, @Param("role") String role);
    void readSeat(@Param("id") long id, @Param("user") String user, @Param("seq") long seq);
    void readBuyer(@Param("id") long id, @Param("seq") long seq);
    String nickname(@Param("user") String user);
    List<Seat> seats();
    Seat seat(@Param("user") String user);
    Seat candidate();
    void touchSeat(@Param("user") String user, @Param("capacity") int capacity);
    void availability(@Param("user") String user, @Param("mode") String mode, @Param("capacity") int capacity);
    void presence(@Param("user") String user, @Param("present") boolean present, @Param("grace") int grace);
    void recoverSeats(@Param("grace") int grace);
    void refreshOccupancy();
    int reconcile(String user);
    Long tryQueue();
    boolean checkDue();
    String seatCursor();
    List<String> onlineBatch(@Param("cursor") String cursor);
    void recordBatch(@Param("cursor") String cursor);
    boolean waitingBuyer();
    void occupancy(@Param("user") String user, @Param("delta") int delta);
    List<String> overdueSeats();
    void clearOfflineDue(@Param("user") String user);
    Stats stats();
    OrderCard orderCard(@Param("buyer") String buyer, @Param("id") String id);
    AfterSaleCard saleCard(@Param("buyer") String buyer, @Param("id") String id);
    Invitation invitation(@Param("id") long id);
    Invitation pending(@Param("conversationId") long conversationId);
    List<Invitation> invitations(@Param("user") String user);
    List<Invitation> expiredInvitations();
    void event(@Param("row") Conversation row, @Param("from") String from, @Param("to") String to,
               @Param("type") String type, @Param("status") String status, @Param("note") String note,
               @Param("seconds") Integer seconds);
    void closeInvitation(@Param("id") long id, @Param("status") String status);
}
