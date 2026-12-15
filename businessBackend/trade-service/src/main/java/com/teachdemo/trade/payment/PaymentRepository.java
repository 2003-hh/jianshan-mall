package com.teachdemo.trade.payment;

import org.apache.ibatis.annotations.Mapper;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Param;

// MyBatis 为该接口生成代理，按接口全名找到 XML 的 namespace。
@Mapper
public interface PaymentRepository {
    int requestCancel(@Param("id") long id);
    int wake(@Param("id") long id, @Param("review") boolean review);
    boolean inReview(@Param("id") long id);
    int review(@Param("id") long id, @Param("error") String error);
    boolean clean(@Param("id") long id);
    int closed(@Param("id") long id, @Param("version") int version, @Param("tradeNo") String tradeNo);
    int closing(@Param("id") long id);
    // 执行 XML 的 latest，orderId 通过同名参数传给 SQL。
    PaymentRow latest(@Param("orderId") long orderId);
    // 执行 XML 的 insert，传入订单 ID、商城支付号和金额。
    void insert(@Param("orderId") long orderId, @Param("paymentNo") String paymentNo,
                @Param("amount") BigDecimal amount);
    // 执行 dueOrders，获取等待处理的商城订单号列表。
    List<String> dueOrders();
    // 领取查询。返回 SQL 影响的行数。
    int claim(@Param("id") long id, @Param("interactive") boolean interactive,
              @Param("checkout") boolean checkout);
    // 设置下次查询时间和错误原因，返回影响行数。
    int defer(@Param("id") long id, @Param("delay") int delay, @Param("error") String error);
    // 记录已付、支付宝交易号和付款时间，返回影响行数。
    int succeed(@Param("id") long id, @Param("tradeNo") String tradeNo, @Param("paidAt") LocalDateTime paidAt);
}
