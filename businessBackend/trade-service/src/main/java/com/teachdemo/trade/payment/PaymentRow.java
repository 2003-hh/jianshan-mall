package com.teachdemo.trade.payment;

import java.math.BigDecimal;

public record PaymentRow(long id, long orderId, String paymentNo, String channelTradeNo,
                         BigDecimal amount, String currency, String status, int queryCount,
                         String lastErrorCode) {}
