package com.teachdemo.trade.refund;

import com.alipay.api.AlipayApiException;
import com.teachdemo.trade.integration.AlipaySandboxClient;
import com.teachdemo.trade.integration.AlipaySandboxClient.RefundResult;
import com.teachdemo.trade.integration.UpstreamClient;
import com.teachdemo.trade.order.OrderData.StockLine;
import com.teachdemo.trade.order.OrderData.StockResult;
import com.teachdemo.trade.order.OrderRepository;
import com.teachdemo.trade.order.OrderRow;
import com.teachdemo.trade.shared.TradeException;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;

class RefundRecoveryTest {
    private final RefundRepository repository = mock(RefundRepository.class);
    private final RefundExecution store = mock(RefundExecution.class);
    private final AlipaySandboxClient channel = mock(AlipaySandboxClient.class);
    private final UpstreamClient products = mock(UpstreamClient.class);
    private final RefundRecovery worker = new RefundRecovery(repository, store, channel, products, true);

    @Test
    void lostSubmitResponseAndRestartUseSameRefundNumberForQuery() throws Exception {
        RefundTask submit = task("SUBMIT", 0);
        RefundTask query = task("QUERY", 1);
        var accepted = new RefundResult(true, false, "TRADE-1", null, null);
        when(channel.enabled()).thenReturn(true);
        when(repository.due(true)).thenReturn(List.of(submit)).thenReturn(List.of(query));
        when(store.claim(submit)).thenReturn(true);
        when(store.claim(query)).thenReturn(true);
        doThrow(new AlipayApiException("simulated timeout")).when(channel).submitRefund(submit);
        when(channel.queryRefund(query)).thenReturn(accepted);

        worker.run();
        new RefundRecovery(repository, store, channel, products, true).run();

        verify(channel).submitRefund(submit);
        verify(channel).queryRefund(query);
        verify(store).refundResult(submit, RefundResult.unknown("REFUND_CHANNEL_UNAVAILABLE"));
        verify(store).refundResult(query, accepted);
        verifyNoInteractions(products);
    }

    @Test
    void lostStockResponseRetriesReleaseWithoutCallingRefundChannel() throws Exception {
        RefundTask first = task("RELEASE", 0);
        RefundTask retry = task("RELEASE", 1);
        var lines = List.of(new StockLine(9, 3, new BigDecimal("19.90")));
        when(repository.due(false)).thenReturn(List.of(first)).thenReturn(List.of(retry));
        when(store.claim(first)).thenReturn(true);
        when(store.claim(retry)).thenReturn(true);
        when(store.stockLines("ORDER-1")).thenReturn(lines);
        when(products.stock("ORDER-1", lines, true)).thenThrow(TradeException.invalid("simulated response loss"))
            .thenReturn(new StockResult("RELEASED", null));

        worker.run();
        worker.run();

        verify(products, times(2)).stock("ORDER-1", lines, true);
        verify(store).releaseResult(first, false);
        verify(store).releaseResult(retry, true);
        verify(channel, never()).submitRefund(any());
    }

    private static RefundTask task(String action, int attempts) {
        return new RefundTask(1, 2, "ORDER-1", "REFUND-1", new BigDecimal("59.70"), action, attempts, "PAY-1", "TRADE-1", true);
    }
    @Test
    void verifiedRefundForUnsellableReturnCompletesOnceWithoutSchedulingStock() {
        var orders = mock(OrderRepository.class);
        var refunds = mock(RefundRepository.class);
        var store = new RefundExecution(orders, refunds, 8);
        var amount = new BigDecimal("59.70");
        var task = new RefundTask(1, 2, "ORDER", "REFUND", amount, "QUERY", 1, "PAY", "TRADE", false);
        var claim = new RefundTask(1, 2, "ORDER", "REFUND", amount, "QUERY", 2, "PAY", "TRADE", false);
        var done = new RefundTask(1, 2, "ORDER", "REFUND", amount, "NONE", 0, "PAY", "TRADE", false);
        var order = mock(OrderRow.class);
        when(order.id()).thenReturn(3L);
        when(orders.lockByNumber("ORDER")).thenReturn(order);
        when(refunds.task(1)).thenReturn(claim, done);
        when(refunds.completeOrder(3, 2)).thenReturn(1);
        when(refunds.saleStatus(2, "REFUNDING", "REFUNDED")).thenReturn(1);
        var result = new RefundResult(true, false, "TRADE", null, null);
        store.refundResult(task, result);
        store.refundResult(task, result);
        verify(refunds, times(1)).completeOrder(3, 2);
        verify(refunds, times(1)).success(1, "TRADE", null, false);
    }
}
