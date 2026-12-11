package com.teachdemo.trade.refund;

import java.math.BigDecimal;

public record RefundTask(long id, long saleId, String orderNo, String refundNo, BigDecimal amount, String action,
                       int attempt, String paymentNo, String channelTradeNo, boolean releaseStock) {}
