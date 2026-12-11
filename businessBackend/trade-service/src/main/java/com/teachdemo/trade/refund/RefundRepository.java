package com.teachdemo.trade.refund;

import org.apache.ibatis.annotations.Mapper;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface RefundRepository {
    int saleStatus(@Param("id") long id, @Param("old") String old, @Param("status") String status);
    void createTask(@Param("saleId") long saleId, @Param("paymentId") long paymentId, @Param("refundNo") String refundNo,
                    @Param("amount") BigDecimal amount);
    RefundTask task(@Param("id") long id);
    List<RefundTask> due(@Param("moneyEnabled") boolean moneyEnabled);
    int claim(@Param("task") RefundTask task);
    int completeOrder(@Param("id") long id, @Param("saleId") long saleId);
    void success(@Param("id") long id, @Param("ref") String ref, @Param("time") LocalDateTime time,
                 @Param("releaseStock") boolean releaseStock);
    void defer(@Param("id") long id, @Param("status") String status, @Param("action") String action,
               @Param("error") String error, @Param("delay") int delay);
    int recheck(@Param("saleId") long saleId);
    void stockReleased(@Param("id") long id);
}
