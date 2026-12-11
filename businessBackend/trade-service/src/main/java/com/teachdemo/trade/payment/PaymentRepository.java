package com.teachdemo.trade.payment;

import org.apache.ibatis.annotations.Mapper;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface PaymentRepository {
    PaymentRow latest(@Param("orderId") long orderId);
    void insert(@Param("orderId") long orderId, @Param("paymentNo") String paymentNo,
                @Param("amount") BigDecimal amount);
    List<String> dueOrders();
    int claim(@Param("id") long id);
    int defer(@Param("id") long id, @Param("delay") int delay, @Param("error") String error);
    int succeed(@Param("id") long id, @Param("tradeNo") String tradeNo, @Param("paidAt") LocalDateTime paidAt);
}
