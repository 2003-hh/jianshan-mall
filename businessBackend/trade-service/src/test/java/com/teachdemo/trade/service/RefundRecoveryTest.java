package com.teachdemo.trade.service;

import static org.mockito.Mockito.*;

import com.alipay.api.AlipayApiException;
import com.teachdemo.trade.client.AlipaySandboxClient;
import com.teachdemo.trade.client.AlipaySandboxClient.RefundResult;
import com.teachdemo.trade.client.UpstreamClient;
import com.teachdemo.trade.dto.OrderData.StockLine;
import com.teachdemo.trade.dto.OrderData.StockResult;
import com.teachdemo.trade.entity.RefundRows.Task;
import com.teachdemo.trade.repository.RefundRepository;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class RefundRecoveryTest {
    private final RefundRepository repository = mock(RefundRepository.class);
    private final RefundService store = mock(RefundService.class);
    private final AlipaySandboxClient channel = mock(AlipaySandboxClient.class);
    private final UpstreamClient products = mock(UpstreamClient.class);
    private final RefundRecovery worker = new RefundRecovery(repository, store, channel, products, true);

    @Test
    void lostSubmitResponseAndRestartUseSameRefundNumberForQuery() throws Exception {
        Task submit = task("SUBMIT", 0);
        Task query = task("QUERY", 1);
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
        Task first = task("RELEASE", 0);
        Task retry = task("RELEASE", 1);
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

    private static Task task(String action, int attempts) {
        return new Task(1, 2, "ORDER-1", "REFUND-1", new BigDecimal("59.70"), action, attempts, "PAY-1", "TRADE-1", true);
    }
}
