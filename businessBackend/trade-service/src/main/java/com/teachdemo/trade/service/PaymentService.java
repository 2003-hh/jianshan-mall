package com.teachdemo.trade.service;

import com.alipay.api.AlipayApiException;
import com.teachdemo.trade.client.AlipaySandboxClient;
import com.teachdemo.trade.client.AlipaySandboxClient.Result;
import com.teachdemo.trade.dto.PaymentData.Action;
import com.teachdemo.trade.dto.PaymentData.View;
import com.teachdemo.trade.entity.PaymentRow;
import com.teachdemo.trade.repository.PaymentRepository;
import java.io.IOException;
import java.time.ZoneOffset;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class PaymentService {
    private static final Logger LOGGER = LoggerFactory.getLogger(PaymentService.class);
    private final PaymentStore store;
    private final PaymentRepository payments;
    private final OrderService orders;
    private final AlipaySandboxClient alipay;

    PaymentService(PaymentStore store, PaymentRepository payments, OrderService orders, AlipaySandboxClient alipay) {
        this.store = store;
        this.payments = payments;
        this.orders = orders;
        this.alipay = alipay;
    }

    public View start(String user, String number) {
        var attempt = store.start(user, number, alipay.enabled());
        if ("PAID".equals(attempt.order().paymentStatus())) return describe(attempt, null, false);

        long deadline = checkDeadline();
        PaymentRow observed = attempt.created() ? attempt.payment() : check(user, number);
        if (observed == null) return describe(store.current(user, number), null, false);
        var checkout = store.issue(user, number, observed, deadline, alipay);
        return describe(checkout.attempt(), checkout.url(), !attempt.created() && checkout.url() != null);
    }

    public View query(String user, String number) {
        long deadline = checkDeadline();
        PaymentRow observed = alipay.enabled() ? check(user, number) : null;
        var attempt = store.current(user, number);
        return describe(attempt, null, attempt.canIssue(observed, deadline));
    }

    @Scheduled(fixedDelayString = "${trade.alipay.query-delay-ms:3000}")
    public void recover() {
        if (!alipay.enabled()) return;
        for (String number : payments.dueOrders()) {
            try {
                check(null, number);
            } catch (RuntimeException ex) {
                LOGGER.warn("Payment query deferred for {} ({})", number, ex.getClass().getSimpleName());
            }
        }
    }

    private PaymentRow check(String user, String number) {
        PaymentRow payment = store.claim(user, number);
        if (payment == null) return null;
        Result result;
        try {
            result = alipay.query(payment);
        } catch (AlipayApiException | IOException | IllegalArgumentException | java.time.DateTimeException ex) {
            result = Result.defer("CHANNEL_QUERY_UNAVAILABLE");
        }
        try {
            return store.reconcile(number, payment, result) ? payment : null;
        } catch (DuplicateKeyException ex) {
            store.reconcile(number, payment, Result.defer("CHANNEL_TRADE_NO_CONFLICT"));
            return null;
        }
    }

    private View describe(PaymentStore.Attempt attempt, String checkoutUrl, boolean confirmedWaiting) {
        var order = attempt.order();
        var payment = attempt.payment();
        String state = payment == null ? ("PAID".equals(order.paymentStatus()) ? "SUCCEEDED" : "NOT_STARTED")
            : payment.status();
        return new View(payment == null ? null : payment.paymentNo(), checkoutUrl,
            order.expiresAt() == null ? null : order.expiresAt().toInstant(ZoneOffset.UTC),
            state, action(attempt, confirmedWaiting), confirmationCode(attempt), orders.describe(order, true, false));
    }

    private Action action(PaymentStore.Attempt attempt, boolean confirmedWaiting) {
        var order = attempt.order();
        var payment = attempt.payment();
        if (!alipay.enabled() || "PAID".equals(order.paymentStatus())) return Action.NONE;
        if (payment == null) return OrderService.payable(order) ? Action.START : Action.NONE;
        if (!"PENDING".equals(payment.status())
            || (!"PENDING_PAYMENT".equals(order.status()) && !"CLOSING".equals(order.status()))) return Action.NONE;
        return confirmedWaiting ? Action.CONTINUE : Action.CHECK;
    }

    private static String confirmationCode(PaymentStore.Attempt attempt) {
        var payment = attempt.payment();
        if (payment == null || !"PENDING".equals(payment.status())) return null;
        if (payment.lastErrorCode() != null) return payment.lastErrorCode();
        if (!OrderService.payable(attempt.order())) return "PAYMENT_WINDOW_EXPIRED";
        return null;
    }

    private static long checkDeadline() {
        return System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
    }
}
