package com.teachdemo.trade.payment;

import com.teachdemo.trade.order.OrderData;
import java.time.Instant;

public final class PaymentData {
    private PaymentData() {}

    // START 首次付款，CONTINUE 继续付款，CHECK 查结果，NONE 无付款动作。
    public enum Action { START, CONTINUE, CHECK, NONE }

    // record 用于承载返回数据，第一行列出支付号、链接、截止时间、状态。
    public record View(String paymentNo, String checkoutUrl, Instant expiresAt, String status, Action paymentAction,
                       // 第二行补充说明码和完整订单视图。
                       String confirmationCode, OrderData.View order) {}
}
