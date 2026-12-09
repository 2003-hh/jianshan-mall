package com.teachdemo.trade.repository;

import com.teachdemo.trade.dto.OrderData.Filter;
import com.teachdemo.trade.dto.OrderData.NewOrder;
import com.teachdemo.trade.dto.TradeData.Line;
import com.teachdemo.trade.entity.OrderItem;
import com.teachdemo.trade.entity.OrderRow;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Param;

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
    int finishClose(@Param("orderNo") String orderNo);
    List<String> expired();
    List<String> recoverable();
    int defer(@Param("orderNo") String orderNo, @Param("status") String status);
}
