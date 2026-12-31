package com.teachdemo.trade.refund;

import com.teachdemo.trade.integration.AlipaySandboxClient.RefundResult;
import com.teachdemo.trade.order.OrderData.StockLine;
import com.teachdemo.trade.order.OrderRepository;
import com.teachdemo.trade.order.OrderRow;
import com.teachdemo.trade.shared.TradeException;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
public class RefundExecution {
    @org.springframework.beans.factory.annotation.Autowired
    private com.teachdemo.trade.support.WorkflowRepository workflows;
    private static final String PROCESSING = "REFUNDING";
    private static final String REFUNDED = "REFUNDED";
    private static final String MANUAL = "NEEDS_REVIEW";
    private final OrderRepository orders;
    private final RefundRepository refunds;
    private final int attempts;

    RefundExecution(OrderRepository orders, RefundRepository refunds,
                  @Value("${trade.refund.max-attempts:8}") int attempts) {
        if (attempts < 2) throw new IllegalArgumentException("Invalid refund attempt limit");
        this.orders = orders;
        this.refunds = refunds;
        this.attempts = attempts;
    }

    // 在审核或验收的事务内保存退款任务，后续统一使用生成的退款号。
    public void enqueue(long saleId, long paymentId, BigDecimal amount) {
        refunds.createTask(saleId, paymentId, "JMR-" + UUID.randomUUID().toString().replace("-", ""), amount);
    }

    // 让原退款流水回到查款队列，同时恢复售后单的处理中状态。
    public void requestRecheck(long saleId) {
        if (refunds.recheck(saleId) != 1 || refunds.saleStatus(saleId, MANUAL, PROCESSING) != 1) throw stateConflict();
    }

    // 条件更新抢占任务，更新成功的一方才执行后续操作。
    public boolean claim(RefundTask task) {
        return refunds.claim(task) == 1;
    }

    public void refundResult(RefundTask task, RefundResult result) {
        var order = lockOrder(task.orderNo());
        if (!ownsClaim(task, "QUERY")) return;
        // 渠道查款成功后，在同一事务内更新订单、售后单和退款流水，再按需安排库存回补。
        if (result.succeeded()) {
            if (refunds.completeOrder(order.id(), task.saleId()) != 1
                || refunds.saleStatus(task.saleId(), PROCESSING, REFUNDED) != 1) throw stateConflict();
            refunds.success(task.id(), result.channelRef(), result.time(), task.releaseStock());
            workflows.transition(task.saleId(),"REFUND_COMPLETED",REFUNDED,null);
            return;
        }

        if (task.attempt() + 1 >= attempts && !"SUBMIT".equals(task.action())) {
            refunds.defer(task.id(), MANUAL, "NONE", result.error(), 0);
            if (refunds.saleStatus(task.saleId(), PROCESSING, MANUAL) != 1) throw stateConflict();
            workflows.transition(task.saleId(),"REFUND_NEEDS_REVIEW",MANUAL,null);
        } else {
            String action = result.retrySubmit() ? "SUBMIT" : "QUERY";
            refunds.defer(task.id(), PROCESSING, action, result.error(), delay(task.attempt()));
        }
    }

    @Transactional(readOnly = true)
    // 读取已退款订单的原商品明细，供商品服务按单回补。
    public Boolean seckillReturn(String number) {
        var order=orders.byNumber(number);
        if (order==null || !REFUNDED.equals(order.status())) return false;
        if (!"SECKILL".equals(order.source())) return null;
        orders.requestReturn(number);
        return orders.returned(number);
    }

    public List<StockLine> stockLines(String orderNo) {
        var order = orders.byNumber(orderNo);
        if (order == null || !REFUNDED.equals(order.status())) return List.of();
        return orders.items(order.id()).stream().map(line -> new StockLine(line.productId(), line.quantity(), line.unitPrice()))
            .toList();
    }

    // 记录库存回补结果；失败时只重试库存。
    public void releaseResult(RefundTask task, boolean released) {
        lockOrder(task.orderNo());
        if (!ownsClaim(task, "RELEASE")) return;
        if (released) refunds.stockReleased(task.id());
        else refunds.defer(task.id(), "SUCCEEDED", "RELEASE", "STOCK_RELEASE_PENDING", delay(task.attempt()));
    }

    private boolean ownsClaim(RefundTask task, String action) {
        var current = refunds.task(task.id());
        return current != null && current.attempt() == task.attempt() + 1 && action.equals(current.action());
    }

    private static int delay(int attempt) {
        return Math.min(120, 10 * (attempt + 1));
    }

    private OrderRow lockOrder(String orderNo) {
        var order = orders.lockByNumber(orderNo);
        if (order == null) throw orderMissing();
        return order;
    }

    private static TradeException stateConflict() {
        return new TradeException(HttpStatus.CONFLICT, "REFUND_STATE_CONFLICT", "订单或退款申请当前不可执行此操作");
    }

    private static TradeException orderMissing() {
        return new TradeException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "订单不存在");
    }
}
