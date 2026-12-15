package com.teachdemo.trade.payment;

import java.math.BigDecimal;

// 支付表的查询结果。id 是支付表主键，orderId 是订单表主键。
public record PaymentRow(long id, long orderId, String paymentNo, String channelTradeNo,
                         // 金额用十进制定点表示，同时保存币种、支付状态和查询版本。
                         BigDecimal amount, String currency, String status, int queryCount,
                         // 最近一次渠道检查错误。没有错误时可为空。
                         String lastErrorCode) {}
