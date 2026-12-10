package com.teachdemo.trade.repository;

import com.teachdemo.trade.dto.RefundData.ReturnAddress;
import com.teachdemo.trade.entity.RefundRows.Request;
import com.teachdemo.trade.entity.RefundRows.Task;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Param;

public interface RefundRepository {
    Request request(@Param("requestId") String requestId);
    Request requestByKey(@Param("user") String user, @Param("key") String key);
    Request active(@Param("orderNo") String orderNo);
    LocalDateTime now();
    List<Request> list(@Param("user") String user, @Param("status") String status,
                       @Param("offset") long offset, @Param("size") int size);
    long count(@Param("user") String user, @Param("status") String status);
    void apply(@Param("requestId") String requestId, @Param("orderNo") String orderNo, @Param("user") String user,
               @Param("amount") BigDecimal amount, @Param("reason") String reason, @Param("key") String key,
               @Param("type") String type, @Param("reasonCode") String reasonCode, @Param("note") String note,
               @Param("deadline") LocalDateTime deadline);
    int review(@Param("id") long id, @Param("reviewer") String reviewer, @Param("status") String status,
               @Param("note") String note, @Param("old") String old, @Param("decision") String decision,
               @Param("address") ReturnAddress address);
    int supplement(@Param("id") long id, @Param("note") String note);
    int returnShipment(@Param("id") long id, @Param("carrier") String carrier, @Param("trackingNo") String trackingNo);
    int confirmReturn(@Param("id") long id, @Param("reviewer") String reviewer, @Param("old") String old,
                      @Param("restock") boolean restock, @Param("note") String note);
    int saleStatus(@Param("id") long id, @Param("old") String old, @Param("status") String status);
    void createTask(@Param("saleId") long saleId, @Param("paymentId") long paymentId, @Param("refundNo") String refundNo,
                    @Param("amount") BigDecimal amount);
    Task task(@Param("id") long id);
    List<Task> due(@Param("moneyEnabled") boolean moneyEnabled);
    int claim(@Param("task") Task task);
    int completeOrder(@Param("id") long id, @Param("saleId") long saleId);
    void success(@Param("id") long id, @Param("ref") String ref, @Param("time") LocalDateTime time,
                 @Param("releaseStock") boolean releaseStock);
    void defer(@Param("id") long id, @Param("status") String status, @Param("action") String action,
               @Param("error") String error, @Param("delay") int delay);
    int recheck(@Param("saleId") long saleId);
    void stockReleased(@Param("id") long id);
}
