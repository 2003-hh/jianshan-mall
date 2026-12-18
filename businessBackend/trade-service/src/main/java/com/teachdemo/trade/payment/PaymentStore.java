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
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class PaymentStore {
    @Value("${trade.alipay.close-review-minutes:30}")
    private int reviewMinutes = 30;
    private final OrderRepository orders;
    private final PaymentRepository payments;

    PaymentStore(OrderRepository orders, PaymentRepository payments) {
        this.orders = orders;
        this.payments = payments;
    }

    // Spring 在方法调用边界管理本地数据库事务。运行时异常会触发回滚。
    @Transactional
    public Attempt start(String user, String number, boolean enabled) {
        // 锁住订单再读取支付单。并发发起时，后拿到锁的请求会复用已创建的支付号。
        // 按订单号读取并锁行，同时检查登录用户是否拥有这笔订单。
        OrderRow order = load(user, number, true);
        // 按订单数据库 ID 找最新一条支付记录。
        PaymentRow payment = payments.latest(order.id());
        // 已付款只返回现状，避免再次创建支付单。
        if ("PAID".equals(order.paymentStatus())) return new Attempt(order, payment);
        // 沙箱关闭时返回支付不可用。
        if (!enabled) throw unavailable();
        // 已有支付单直接复用，created 默认为 false。
        if (payment != null) return new Attempt(order, payment);
        // 检查订单属于商城、状态待付款、尚未付款且未到期。
        if (!OrderService.payable(order)) throw stateConflict();
        // 金额为空或不大于零时拒绝创建支付单。
        if (order.totalAmount() == null || order.totalAmount().signum() <= 0) throw stateConflict();
        // 标记已发起支付与插入支付单在同一事务内完成，失败会一起回滚。
        // 条件更新必须影响一行，零行意味着状态已不符合发起条件。
        if (orders.startPayment(order.id()) != 1) throw stateConflict();
        // UUID 去掉连字符再加 JMP 前缀，订单应付金额写入支付单。
        payments.insert(order.id(), "JMP-" + UUID.randomUUID().toString().replace("-", ""), order.totalAmount());
        // 重读两张表并标记 created 为 true，让业务层知道是首次发起。
        return new Attempt(orders.byNumber(number), payments.latest(order.id()), true);
    }

    // Spring 在方法调用边界管理本地数据库事务。运行时异常会触发回滚。
    @Transactional
    public Checkout issue(String user, String number, PaymentRow observed, long deadline, AlipaySandboxClient channel) {
        // 按订单号读取并锁行，同时检查登录用户是否拥有这笔订单。
        OrderRow order = load(user, number, true);
        // 在锁内重新读订单对应的支付记录，避免按过期快照操作。
        var attempt = new Attempt(order, payments.latest(order.id()));
        // 最新状态不允许签链接时，继续返回页面需要的订单快照。
        if (!attempt.canIssue(observed, deadline) || !clean(order, attempt.payment())) return new Checkout(attempt, null);
        try {
            // pageExecute 在本地签名。重查订单和查询版本后，持锁直到链接签好。
            return new Checkout(attempt, channel.checkout(order, attempt.payment()));
        } catch (AlipayApiException ex) {
            // SDK 签链接失败时映射为业务层的支付不可用。
            throw unavailable();
        }
    }

    // Spring 在方法调用边界管理本地数据库事务。运行时异常会触发回滚。
    // 标记为只读事务，本方法只读取订单和支付单。
    @Transactional(readOnly = true)
    public Attempt current(String user, String number) {
        // 这里读订单快照，无需用于写入的行锁。
        OrderRow order = load(user, number, false);
        return new Attempt(order, payments.latest(order.id()));
    }

    // Spring 在方法调用边界管理本地数据库事务。运行时异常会触发回滚。
    @Transactional
    public boolean requestCancel(String user, String number) {
        var order = load(user, number, true);
        if (order.paymentStartedAt() == null) {
            // 在同一把订单锁内抢占关闭，避免退出事务后首次发起支付插队。
            if ("PENDING_PAYMENT".equals(order.status()) && orders.beginClose(number, "USER_CANCELLED", false) != 1)
                throw cancelConflict();
            if ("SECKILL".equals(order.source()) && "PENDING_PAYMENT".equals(order.status()))
                orders.closeSeckill(number);
            return false;
        }
        if ("CANCELLED".equals(order.status()) || "CLOSING".equals(order.status())) return true;
        if (!pending(order)) throw cancelConflict();
        if (cancelRequested(order) || !OrderService.payable(order)) return true;
        var payment = payments.latest(order.id());
        // 同一事务登记意图并废弃在途页面查询版本。重复取消不重置退避。
        if (payment == null || payments.requestCancel(order.id()) != 1
            || payments.wake(payment.id(), false) != 1) throw cancelConflict();
        return true;
    }

    static TradeException cancelConflict() {
        return new TradeException(HttpStatus.CONFLICT, "ORDER_STATE_CONFLICT", "当前订单状态不支持取消");
    }

    static boolean cancelRequested(OrderRow row) {
        return "USER_CANCELLED".equals(row.closeReason());
    }

    private static boolean pending(OrderRow row) {
        return row.source() != null && row.paymentStartedAt() != null && row.expiresAt() != null
            && "PENDING_PAYMENT".equals(row.status()) && "UNPAID".equals(row.paymentStatus());
    }

    private static LocalDateTime cutoff(OrderRow row) {
        return cancelRequested(row) && row.updatedAt().isBefore(row.expiresAt()) ? row.updatedAt() : row.expiresAt();
    }

    @Transactional
    public void retry(String number) {
        var row = load(null, number, true);
        var payment = payments.latest(row.id());
        if (!pending(row) || OrderService.payable(row) || payment == null || payments.wake(payment.id(), true) != 1)
            throw new TradeException(HttpStatus.CONFLICT, "NOT_IN_REVIEW", "该订单不在待核查状态");
    }

    record Claim(PaymentRow payment, boolean closing) {}

    @Transactional
    public Claim claim(String user, String number, boolean checkout) {
        // 按订单号读取并锁行，同时检查登录用户是否拥有这笔订单。
        OrderRow order = load(user, number, true);
        // 只允许对待付款且未付的订单领取查单资格。
        if (!pending(order)) return null;
        boolean closing = !OrderService.payable(order);
        // 到期或已申请取消后，页面只读，避免抢占后台查关单。
        if (closing && user != null) return null;
        // SQL 按下次查询时间决定谁能领取，并递增查询版本。页面和定时任务共用这道检查。
        // 按订单数据库 ID 找最新一条支付记录。
        PaymentRow payment = payments.latest(order.id());
        // 查到支付单且更新恰好影响一行，才重读并返回递增后的查询版本。
        if (payment == null || payments.claim(payment.id(), user != null, checkout) != 1) return null;
        return new Claim(payments.latest(order.id()), closing);
    }

    // Spring 在方法调用边界管理本地数据库事务。运行时异常会触发回滚。
    @Transactional
    public boolean reconcile(String number, PaymentRow claimed, Result result) {
        // 结果来自内部查单，用订单号定位并锁行。
        OrderRow order = load(null, number, true);
        // 读取当前支付单，与发起远程查询时的记录比较。
        PaymentRow latest = payments.latest(order.id());
        // 查询期间可能已有更新的请求领取或处理支付单，旧结果不能覆盖新状态。
        // 找不到、换了支付单、查询版本已更新，都会丢弃本次旧结果。
        if (latest == null || latest.id() != claimed.id() || latest.queryCount() != claimed.queryCount()
            // 已经完成的支付单也不再处理。
            || !"PENDING".equals(latest.status())) return false;

        // 只有支付宝报告已付款，才走成功分支。
        if (result.state() == State.PAID
            // 订单还要处于可被确认的待付款状态。
            && "PENDING_PAYMENT".equals(order.status()) && "UNPAID".equals(order.paymentStatus())
            // 按数值比较金额，20.0 和 20.00 视为相同。
            && order.totalAmount().compareTo(latest.amount()) == 0) {
            // 订单转待发货和支付单记成功必须一起提交，任一更新失败就抛异常回滚。
            // 先推进订单，再更新支付单。前一步失败时，短路运算会跳过后一步。
            if (orders.confirmPayment(order.id(), result.paidAt()) != 1
                // 保存支付宝流水号和付款时间。更新不到一行就使整个事务回滚。
                || payments.succeed(latest.id(), result.tradeNo(), result.paidAt()) != 1) {
                throw new IllegalStateException("Concurrent payment state change");
            }
            // 布尔返回值表示能否继续打开收银台，false 在这里表示已付款、无需继续。
            return false;
        }

        if (!pending(order)) return false;
        var now = LocalDateTime.now(ZoneOffset.UTC);
        var cutoff = cutoff(order);
        boolean closing = !now.isBefore(cutoff);
        // 正常付款窗口内查无交易仍可继续查款。仅主动取消或超时才允许结束本地流水。
        boolean missing = result.state() == State.MISSING;
        boolean confirmedClosed = result.state() == State.UNPAID_CLOSED
            && result.tradeNo() != null && !result.tradeNo().isBlank();
        if (closing && (missing || confirmedClosed) && clean(order, latest)) {
            // 两表必须一起提交。释放任务只能在提交之后看到 CLOSING。
            if (payments.closed(latest.id(), claimed.queryCount(), missing ? null : result.tradeNo()) != 1
                || payments.closing(order.id()) != 1) throw new IllegalStateException("Close conflict");
            if ("SECKILL".equals(order.source())) orders.closeSeckill(order.orderNo());
            return false;
        }

        String code = switch (result.state()) {
            // 支付宝暂时找不到此支付号，记录原因供后续查询。
            case MISSING -> closing ? "CHANNEL_DATA_MISMATCH" : "CHANNEL_TRADE_NOT_FOUND";
            // 支付宝确认在等买家付款，清除旧错误。
            case WAITING -> null;
            // 记录渠道关闭待核查。当前实现下本地不会在这里取消订单或释放库存。
            case UNPAID_CLOSED -> "CHANNEL_DATA_MISMATCH";
            case CLOSED -> "CHANNEL_CLOSED_NEEDS_REVIEW";
            // 已付结果没通过本地成功分支的校验，记录异常。
            case PAID -> "CHANNEL_DATA_MISMATCH";
            // 沿用渠道适配层提供的错误码。
            case UNKNOWN -> result.error();
        };
        if (closing) {
            // 到期前领取的查询可能跨过截止点，交由下一轮后台重新领取并关单。
            if (result.state() == State.WAITING) {
                payments.defer(latest.id(), 0, null);
            } else if (missing || result.state() == State.CLOSED || result.state() == State.UNPAID_CLOSED
                || !now.isBefore(cutoff.plusMinutes(Math.max(1, reviewMinutes)))) {
                payments.review(latest.id(), code);
            } else {
                long elapsed = java.time.Duration.between(cutoff, now).getSeconds();
                int delay = elapsed < 30 ? 5 : elapsed < 180 ? 15 : 120;
                payments.defer(latest.id(), (int)Math.min(delay, Math.max(1, reviewMinutes) * 60L - elapsed), code);
            }
            return false;
        }
        // 未扫码可能尚无渠道交易，核对本地资金记录后只允许复用原支付号。
        boolean resumable = missing || result.state() == State.WAITING;
        if (resumable && (!OrderService.payable(order) || !clean(order, latest))) {
            resumable = false;
            code = "CHANNEL_DATA_MISMATCH";
        }
        // 普通轮询和异常退避都不能推迟到期核查。到期后的重试走上面的独立分支。
        long remaining = java.time.Duration.between(now, cutoff).getSeconds();
        int seconds = (int) Math.min(remaining, resumable ? 15 : delay(latest.queryCount()));
        return payments.defer(latest.id(), seconds, code) == 1 && resumable;
    }

    private boolean clean(OrderRow order, PaymentRow payment) {
        return order.paidAt() == null && order.totalAmount().compareTo(payment.amount()) == 0
            && payments.clean(payment.id());
    }

    @Transactional
    public boolean canClose(String number, PaymentRow claimed) {
        var order = load(null, number, true);
        var latest = payments.latest(order.id());
        return pending(order) && !OrderService.payable(order) && latest != null && latest.id() == claimed.id()
            && latest.queryCount() == claimed.queryCount() && clean(order, latest);
    }

    private OrderRow load(String user, String number, boolean lock) {
        // lock 为 true 走带 FOR UPDATE 的查询，否则走普通查询。
        OrderRow order = lock ? orders.lockByNumber(number) : orders.byNumber(number);
        // 无订单或用户不匹配时统一返回 404。
        if (order == null || (user != null && !user.equals(order.userId()))) {
            throw new TradeException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "订单不存在");
        }
        return order;
    }

    private static int delay(int attempts) {
        // 前六次按 5 秒设置下次查询时间。
        if (attempts <= 6) return 5;
        // 第 7 次到第 20 次按 15 秒设置。
        if (attempts <= 20) return 15;
        // 之后按 120 秒设置，控制持续查单频率。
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
            // 两个参数的构造方法委托给 record 的三个参数构造器。
            this(order, payment, false);
        }

        // 查询到的必须还是当前支付单的最新版本，并且订单和本次签发窗口都未过期。
        boolean canIssue(PaymentRow observed, long deadline) {
            // 必须同时有本次查到的记录和当前记录，并且当前仍待确认。
            return observed != null && payment != null && "PENDING".equals(payment.status())
                // 不仅要同一条支付单，还要同一个查询版本。
                && payment.id() == observed.id() && payment.queryCount() == observed.queryCount()
                // 最后检查订单本身还能付款，以及本次请求的签发窗口仍有效。
                && OrderService.payable(order) && deadline - System.nanoTime() > 0;
        }
    }

    record Checkout(Attempt attempt, String url) {}
}
