package com.teachdemo.trade.aftersale;

import com.teachdemo.trade.aftersale.AfterSaleData.Option;
import com.teachdemo.trade.order.OrderRow;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AfterSalePolicyTest {
    @Test
    void activeWindowIsExclusiveAtDeadlineAndUnsignedOrdersRemainEligible() {
        var order = mock(OrderRow.class);
        when(order.source()).thenReturn("BUY_NOW");
        when(order.status()).thenReturn("COMPLETED");
        when(order.paymentStatus()).thenReturn("PAID");
        when(order.refundablePayment()).thenReturn(true);
        when(order.shipmentStage()).thenReturn("IN_TRANSIT");
        var deadline = LocalDateTime.of(2026, 12, 10, 10, 0);
        assertEquals(List.of("RETURN_REFUND"), AfterSalePolicy.options(order, deadline).stream().map(Option::type).toList());

        when(order.shipmentStage()).thenReturn("SIGNED");
        when(order.deliveredAt()).thenReturn(deadline.minusDays(17));
        when(order.afterSaleDeadlineAt()).thenReturn(deadline);
        assertFalse(AfterSalePolicy.options(order, deadline.minusNanos(1000)).isEmpty());
        assertTrue(AfterSalePolicy.options(order, deadline).isEmpty());
    }
}
