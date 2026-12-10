package com.teachdemo.trade.service;

import com.alipay.api.AlipayApiException;
import com.teachdemo.trade.client.AlipaySandboxClient;
import com.teachdemo.trade.client.AlipaySandboxClient.RefundResult;
import com.teachdemo.trade.client.UpstreamClient;
import com.teachdemo.trade.entity.RefundRows.Task;
import com.teachdemo.trade.repository.RefundRepository;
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
    private final RefundService store;
    private final AlipaySandboxClient alipay;
    private final UpstreamClient product;
    private final boolean enabled;

    RefundRecovery(RefundRepository repo, RefundService store, AlipaySandboxClient alipay,
                   UpstreamClient product, @Value("${trade.refund.enabled:false}") boolean enabled) {
        this.repo = repo;
        this.store = store;
        this.alipay = alipay;
        this.product = product;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${trade.refund.scan-delay-ms:5000}")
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

    private RefundResult funds(Task task) {
        try {
            if ("SUBMIT".equals(task.action())) {
                alipay.submitRefund(task);
                // The query response echoes the merchant refund number and confirms final settlement.
                return RefundResult.unknown("REFUND_AWAITING_QUERY");
            }
            return alipay.queryRefund(task);
        } catch (IOException | AlipayApiException | IllegalArgumentException | DateTimeException ex) {
            return RefundResult.unknown("REFUND_CHANNEL_UNAVAILABLE");
        }
    }

    private void release(Task task) {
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
