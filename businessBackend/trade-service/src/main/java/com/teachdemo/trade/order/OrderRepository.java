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
