package com.teachdemo.trade.refund;

import com.alipay.api.AlipayApiException;
import com.teachdemo.trade.integration.AlipaySandboxClient;
import com.teachdemo.trade.integration.AlipaySandboxClient.RefundResult;
import com.teachdemo.trade.integration.UpstreamClient;
import com.teachdemo.trade.shared.TradeException;
import java.io.IOException;
import java.time.DateTimeException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class RefundRecovery {
    private static final Logger LOGGER = LoggerFactory.getLogger(RefundRecovery.class);
    private final RefundRepository repo;
    private final RefundExecution store;
    private final AlipaySandboxClient alipay;
    private final UpstreamClient product;
    private final boolean enabled;

    RefundRecovery(RefundRepository repo, RefundExecution store, AlipaySandboxClient alipay,
                   UpstreamClient product, @Value("${trade.refund.enabled:false}") boolean enabled) {
        this.repo = repo;
        this.store = store;
        this.alipay = alipay;
        this.product = product;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${trade.refund.scan-delay-ms:5000}")
    // 分批领取到期任务，外部调用在领取事务提交之后执行。
    public void run() {
        for (var task : repo.due(enabled && alipay.enabled())) {
            try {
                if (!store.claim(task)) continue;
                if ("RELEASE".equals(task.action())) release(task);
                else store.refundResult(task, funds(task));
            } catch (RuntimeException ex) {
                LOGGER.warn("Refund recovery deferred for {} ({})", task.refundNo(), ex.getClass().getSimpleName());
            }
        }
    }

    // 按任务动作提交退款或查询渠道结果，两步使用同一退款号。
    private RefundResult funds(RefundTask task) {
        try {
            if ("SUBMIT".equals(task.action())) {
                alipay.submitRefund(task);
                // 发起退款后先保留“退款处理中”，后续用同一退款号查款，确认成功再更新商城状态。
                return RefundResult.unknown("REFUND_AWAITING_QUERY");
            }
            return alipay.queryRefund(task);
        } catch (IOException | AlipayApiException | IllegalArgumentException | DateTimeException ex) {
            return RefundResult.unknown("REFUND_CHANNEL_UNAVAILABLE");
        }
    }

    // 让商品服务按原订单号回补库存，重试沿用原订单号。
    private void release(RefundTask task) {
        Boolean result=store.seckillReturn(task.orderNo());
        if (result!=null) {
            store.releaseResult(task,result);
            return;
        }
        var lines = store.stockLines(task.orderNo());
        boolean released = false;
        try {
            if (!lines.isEmpty()) released = "RELEASED".equals(product.stock(task.orderNo(), lines, true).status());
        } catch (TradeException ex) {
            LOGGER.warn("Refund inventory release pending for {} ({})", task.refundNo(), ex.code());
        }
        store.releaseResult(task, released);
    }
}
