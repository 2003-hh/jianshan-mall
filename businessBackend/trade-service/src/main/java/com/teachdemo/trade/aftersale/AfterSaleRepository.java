package com.teachdemo.trade.aftersale;

import org.apache.ibatis.annotations.Mapper;
import com.teachdemo.trade.aftersale.AfterSaleData.ReturnAddress;
import com.teachdemo.trade.aftersale.AfterSaleRows.Request;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AfterSaleRepository {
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
}
