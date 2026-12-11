package com.teachdemo.trade.payment;

import com.teachdemo.trade.order.OrderData;
import java.time.Instant;

public final class PaymentData {
    private PaymentData() {}

    public enum Action { START, CONTINUE, CHECK, NONE }

    public record View(String paymentNo, String checkoutUrl, Instant expiresAt, String status, Action paymentAction,
                       String confirmationCode, OrderData.View order) {}
}
