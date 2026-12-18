package com.teachdemo.trade.order;

import org.apache.ibatis.annotations.Mapper;
import com.teachdemo.trade.cart.TradeData.Line;
import com.teachdemo.trade.order.OrderData.Filter;
import com.teachdemo.trade.order.OrderData.NewOrder;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface OrderRepository {
    record Ticket(String id,long activity,long product,String user,String snapshot,String status) {}
    Ticket lockTicket(String id);
    int consumeQuota(Ticket ticket);
    void created(String id,String number);
    void failed(String id);
    void retryTicket(String id);
    int changeAddress(String number,String user,com.teachdemo.trade.cart.TradeData.Address address);
    int scheduleRelease(String number);
    // 调用方持有订单锁。只有原有安全关单条件通过，才能登记回补和冷却。
    default void closeSeckill(String number) {
        if (finishClose(number)!=1) return;
        if (scheduleRelease(number)!=1 && !returned(number))
            throw new IllegalStateException("Missing or already queued seckill ticket");
    }
    void requestReturn(String number);
    boolean returned(String number);
    OrderRow byNumber(@Param("orderNo") String orderNo);
    OrderRow lockByNumber(@Param("orderNo") String orderNo);
    int startPayment(@Param("id") long id);
    int confirmPayment(@Param("id") long id, @Param("paidAt") LocalDateTime paidAt);
    OrderRow byKey(@Param("user") String user, @Param("key") String key);
    List<OrderRow> list(@Param("q") Filter query);
    long count(@Param("q") Filter query);
    List<OrderItem> items(@Param("id") long id);
    void insert(@Param("order") NewOrder order);
    void insertItems(@Param("id") long id, @Param("lines") List<Line> lines);
    int reserved(@Param("orderNo") String orderNo, @Param("minutes") int minutes);
    int creationFailed(@Param("orderNo") String orderNo, @Param("failure") String failure);
    int beginClose(@Param("orderNo") String orderNo, @Param("reason") String reason, @Param("expired") boolean expired);
    boolean releaseAllowed(@Param("id") long id);
    int finishClose(@Param("orderNo") String orderNo);
    List<String> expired();
    List<String> recoverable();
    int defer(@Param("orderNo") String orderNo, @Param("status") String status);
}
