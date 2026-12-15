package com.teachdemo.trade.payment;

import com.alipay.api.AlipayApiException;
import com.teachdemo.trade.integration.AlipaySandboxClient;
import com.teachdemo.trade.integration.AlipaySandboxClient.Result;
import com.teachdemo.trade.order.OrderService;
import com.teachdemo.trade.order.OrderRow;
import com.teachdemo.trade.integration.AlipaySandboxClient.State;
import com.teachdemo.trade.payment.PaymentData.Action;
import com.teachdemo.trade.payment.PaymentData.View;
import java.io.IOException;
import java.time.ZoneOffset;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

// 让 Spring 创建并注入此业务对象。
@Service
public class PaymentService {
    // 记录恢复任务异常，方便按订单号排查。
    private static final Logger LOGGER = LoggerFactory.getLogger(PaymentService.class);
    private final PaymentStore store;
    private final PaymentRepository payments;
    private final OrderService orders;
    private final AlipaySandboxClient alipay;

    PaymentService(PaymentStore store, PaymentRepository payments, OrderService orders, AlipaySandboxClient alipay) {
        // 保存负责数据库短事务的对象。
        this.store = store;
        // 保存查找待处理支付单用的 MyBatis 接口。
        this.payments = payments;
        // 保存订单服务，用来生成页面可显示的订单视图。
        this.orders = orders;
        // 保存支付宝 SDK 的包装对象。
        this.alipay = alipay;
    }

    // 第一次发起直接签收银台链接。再次进入先用原支付号查单，避免已付款时继续展示入口。
    public View start(String user, String number) {
        // 读或创建支付单。attempt 同时包含订单和支付记录。
        var attempt = store.start(user, number, alipay.enabled());
        // 已经付款直接返回当前结果，第二个参数 null 表示没有收银台链接。
        if ("PAID".equals(attempt.order().paymentStatus())) return describe(attempt, null, false);

        // 给本次生成链接的过程设置时限。
        long deadline = checkDeadline();
        // 新单直接取本次创建的记录。旧单则先尝试查支付宝。
        PaymentRow observed = attempt.created() ? attempt.payment() : check(user, number, true);
        // 无法确认还可付款时，重读数据库状态并返回页面。
        if (observed == null) return describe(store.current(user, number), null, false);
        // 在短事务中检查订单及查询版本，满足条件才签链接。
        var checkout = store.issue(user, number, observed, deadline, alipay);
        // 重新签发旧单链接时才把 canContinue 设为 true。
        return describe(checkout.attempt(), checkout.url(), !attempt.created() && checkout.url() != null);
    }

    // 页面主动刷新。只返回当前状态和可用操作，不直接签发收银台链接。
    public View query(String user, String number) {
        // 给本次生成链接的过程设置时限。
        long deadline = checkDeadline();
        // 支付启用时尝试查询。关闭配置时仍可读取本地状态。
        PaymentRow observed = alipay.enabled() ? check(user, number, false) : null;
        // 查单可能推进订单，重新读取避免返回查单前的状态。
        var attempt = store.current(user, number);
        // 查询接口不给链接，只判断页面此时是否可以继续支付。
        return describe(attempt, null, attempt.canIssue(observed, deadline));
    }

    public OrderRow cancel(String user, String number) {
        if (!store.requestCancel(user, number)) return orders.cancel(user, number);
        if (alipay.enabled()) check(null, number, false);
        var order = store.current(user, number).order();
        if ("PAID".equals(order.paymentStatus())) throw PaymentStore.cancelConflict();
        return order;
    }

    public record Review(String orderNo, String paymentNo, String status, String paymentStatus,
                         String lastErrorCode, boolean needsReview) {}

    public Review review(String number) {
        var attempt = store.current(null, number);
        var payment = attempt.payment();
        return new Review(number, payment == null ? null : payment.paymentNo(), attempt.order().status(),
            attempt.order().paymentStatus(), payment == null ? null : payment.lastErrorCode(),
            payment != null && payments.inReview(payment.id()));
    }

    public Review retry(String number) {
        if (!alipay.enabled()) throw PaymentStore.unavailable();
        store.retry(number);
        check(null, number, false);
        return review(number);
    }

    // 后台也会主动查单。买家关掉浏览器后，商城仍可确认付款。
    @Scheduled(fixedDelayString = "${trade.alipay.query-delay-ms:3000}")
    public void recover() {
        // 沙箱未启用时跳过本轮后台任务。
        if (!alipay.enabled()) return;
        // 一次挑出一批到达下次查询时间的订单号。
        for (String number : payments.dueOrders()) {
            try {
                // null 表示后台内部调用，订单号来自数据库。
                check(null, number, false);
            } catch (RuntimeException ex) {
                // 单笔失败记录订单号和异常类型，后续订单仍继续处理。
                LOGGER.warn("Payment query deferred for {} ({})", number, ex.getClass().getSimpleName());
            }
        }
    }

    // 先在短事务里领取查询，再请求支付宝，最后用另一笔事务写回。网络等待期间不持有订单锁。
    // 仅当渠道确认仍可付款且结果成功写回时，返回可用于签发链接的查询版本。
    private PaymentRow check(String user, String number, boolean checkout) {
        // 先领取查询资格，短事务结束后才会去调用支付宝。
        var claim = store.claim(user, number, checkout);
        // 没有需要查的支付记录，或还未到可领取时间。
        if (claim == null) return null;
        PaymentRow payment = claim.payment();
        // 后面统一用这个变量传递渠道结果或查询失败原因。
        Result result;
        boolean closing = false;
        try {
            // 这里才进行远程请求。
            result = alipay.query(payment);
            if (claim.closing() && result.state() == State.WAITING) {
                closing = true;
                result = store.canClose(number, payment)
                    ? alipay.close(payment, result.tradeNo()) : Result.defer("CHANNEL_DATA_MISMATCH");
                // 关单失败可能是付款抢先完成，下一次仍从原号查单开始。
            }
        } catch (AlipayApiException | IOException | IllegalArgumentException | java.time.DateTimeException ex) {
            // 查询失败转成 UNKNOWN，留给后续查询，商城不据此判定付款失败。
            result = Result.defer(closing ? "CHANNEL_CLOSE_UNCONFIRMED" : "CHANNEL_QUERY_UNAVAILABLE");
        }
        try {
            // 仅本次可信查单允许复用原号且写回成功时才返回对应版本。
            return store.reconcile(number, payment, result) ? payment : null;
        } catch (DuplicateKeyException ex) {
            // 同一渠道流水已被其他支付单使用时，记录冲突并延后查询。
            store.reconcile(number, payment, Result.defer("CHANNEL_TRADE_NO_CONFLICT"));
            return null;
        }
    }

    private View describe(PaymentStore.Attempt attempt, String checkoutUrl, boolean canContinue) {
        var order = attempt.order();
        var payment = attempt.payment();
        // 有支付单用支付单状态。无支付单时，从订单区分已付与未发起。
        String state = payment == null ? ("PAID".equals(order.paymentStatus()) ? "SUCCEEDED" : "NOT_STARTED")
            : payment.status();
        // 按 DTO 的字段顺序组装支付号、链接、期限、状态、动作、提示码和订单视图。
        return new View(payment == null ? null : payment.paymentNo(), checkoutUrl,
            order.expiresAt() == null ? null : order.expiresAt().toInstant(ZoneOffset.UTC),
            state, action(attempt, canContinue), canContinue ? null : confirmationCode(attempt), orders.describe(order, true, false));
    }

    private Action action(PaymentStore.Attempt attempt, boolean canContinue) {
        var order = attempt.order();
        var payment = attempt.payment();
        // 渠道未启用或订单已付，页面无付款动作。
        if (!alipay.enabled() || "PAID".equals(order.paymentStatus())) return Action.NONE;
        // 没有需要查的支付记录，或还未到可领取时间。
        // 没有支付单的订单只有通过可支付检查，才显示首次付款。
        if (payment == null) return OrderService.payable(order) ? Action.START : Action.NONE;
        // 支付单须仍待确认，订单也须在下行限定的状态中，才给查询或继续入口。
        if (!"PENDING".equals(payment.status())
            || (!"PENDING_PAYMENT".equals(order.status()) && !"CLOSING".equals(order.status()))) return Action.NONE;
        // 已确认仍可付款给 CONTINUE，否则给 CHECK。
        return canContinue ? Action.CONTINUE : Action.CHECK;
    }

    private static String confirmationCode(PaymentStore.Attempt attempt) {
        var payment = attempt.payment();
        // 只有待确认支付单显示这类提示。
        if (payment == null || !"PENDING".equals(payment.status())) return null;
        if (PaymentStore.cancelRequested(attempt.order())) return "CANCEL_PROCESSING";
        // 优先显示最近一次渠道异常。
        if (payment.lastErrorCode() != null) return payment.lastErrorCode();
        // 本地不再允许付款时，返回付款期限提示。
        if (!OrderService.payable(attempt.order())) return "PAYMENT_WINDOW_EXPIRED";
        return null;
    }

    // 这个 12 秒窗口限制本次请求签发链接的时效。订单自身的付款截止时间另行检查。
    private static long checkDeadline() {
        // 使用单调计时计算当前进程中的相对截止点，单位转换为纳秒。
        return System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
    }
}
