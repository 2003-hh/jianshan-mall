package com.teachdemo.trade.payment;

import com.alipay.api.AlipayApiException;
import com.teachdemo.trade.integration.AlipaySandboxClient;
import com.teachdemo.trade.integration.AlipaySandboxClient.Result;
import com.teachdemo.trade.integration.AlipaySandboxClient.State;
import com.teachdemo.trade.order.OrderRepository;
import com.teachdemo.trade.order.OrderRow;
import com.teachdemo.trade.order.OrderService;
import com.teachdemo.trade.shared.TradeException;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class PaymentStore {
    private final OrderRepository orders;
    private final PaymentRepository payments;

    PaymentStore(OrderRepository orders, PaymentRepository payments) {
        this.orders = orders;
        this.payments = payments;
    }

    @Transactional
    public Attempt start(String user, String number, boolean enabled) {
        OrderRow order = load(user, number, true);
        PaymentRow payment = payments.latest(order.id());
        if ("PAID".equals(order.paymentStatus())) return new Attempt(order, payment);
        if (!enabled) throw unavailable();
        if (payment != null) return new Attempt(order, payment);
        if (!OrderService.payable(order)) throw stateConflict();
        if (order.totalAmount() == null || order.totalAmount().signum() <= 0) throw stateConflict();
        if (orders.startPayment(order.id()) != 1) throw stateConflict();
        payments.insert(order.id(), "JMP-" + UUID.randomUUID().toString().replace("-", ""), order.totalAmount());
        return new Attempt(orders.byNumber(number), payments.latest(order.id()), true);
    }

    @Transactional
    public Checkout issue(String user, String number, PaymentRow observed, long deadline, AlipaySandboxClient channel) {
        OrderRow order = load(user, number, true);
        var attempt = new Attempt(order, payments.latest(order.id()));
        if (!attempt.canIssue(observed, deadline)) return new Checkout(attempt, null);
        try {
            // pageExecute signs locally. Keep the order locked until the URL has been signed.
            return new Checkout(attempt, channel.checkout(order, attempt.payment()));
        } catch (AlipayApiException ex) {
            throw unavailable();
        }
    }

    @Transactional(readOnly = true)
    public Attempt current(String user, String number) {
        OrderRow order = load(user, number, false);
        return new Attempt(order, payments.latest(order.id()));
    }

    @Transactional
    public PaymentRow claim(String user, String number) {
        OrderRow order = load(user, number, true);
        if (!"PENDING_PAYMENT".equals(order.status()) || !"UNPAID".equals(order.paymentStatus())) return null;
        PaymentRow payment = payments.latest(order.id());
        return payment != null && payments.claim(payment.id()) == 1 ? payments.latest(order.id()) : null;
    }

    @Transactional
    public boolean reconcile(String number, PaymentRow claimed, Result result) {
        OrderRow order = load(null, number, true);
        PaymentRow latest = payments.latest(order.id());
        if (latest == null || latest.id() != claimed.id() || latest.queryCount() != claimed.queryCount()
            || !"PENDING".equals(latest.status())) return false;

        if (result.state() == State.PAID
            && "PENDING_PAYMENT".equals(order.status()) && "UNPAID".equals(order.paymentStatus())
            && order.totalAmount().compareTo(latest.amount()) == 0) {
            if (orders.confirmPayment(order.id(), result.paidAt()) != 1
                || payments.succeed(latest.id(), result.tradeNo(), result.paidAt()) != 1) {
                throw new IllegalStateException("Concurrent payment state change");
            }
            return false;
        }

        String code = switch (result.state()) {
            case MISSING -> "CHANNEL_TRADE_NOT_FOUND";
            case WAITING -> null;
            case CLOSED -> "CHANNEL_CLOSED_NEEDS_REVIEW";
            case PAID -> "CHANNEL_DATA_MISMATCH";
            case UNKNOWN -> result.error();
        };
        boolean waiting = result.state() == State.WAITING;
        return payments.defer(latest.id(), waiting ? 1 : delay(latest.queryCount()), code) == 1 && waiting;
    }

    private OrderRow load(String user, String number, boolean lock) {
        OrderRow order = lock ? orders.lockByNumber(number) : orders.byNumber(number);
        if (order == null || (user != null && !user.equals(order.userId()))) {
            throw new TradeException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "订单不存在");
        }
        return order;
    }

    private static int delay(int attempts) {
        if (attempts <= 6) return 5;
        if (attempts <= 20) return 15;
        return 120;
    }

    static TradeException unavailable() {
        return new TradeException(HttpStatus.SERVICE_UNAVAILABLE, "PAYMENT_UNAVAILABLE", "沙箱支付暂不可用");
    }

    private static TradeException stateConflict() {
        return new TradeException(HttpStatus.CONFLICT, "ORDER_STATE_CONFLICT", "当前订单状态不支持发起支付");
    }

    record Attempt(OrderRow order, PaymentRow payment, boolean created) {
        Attempt(OrderRow order, PaymentRow payment) {
            this(order, payment, false);
        }

        boolean canIssue(PaymentRow observed, long deadline) {
            return observed != null && payment != null && "PENDING".equals(payment.status())
                && payment.id() == observed.id() && payment.queryCount() == observed.queryCount()
                && OrderService.payable(order) && deadline - System.nanoTime() > 0;
        }
    }

    record Checkout(Attempt attempt, String url) {}
}
