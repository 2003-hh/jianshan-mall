package com.teachdemo.trade.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.teachdemo.trade.client.AlipaySandboxClient.RefundResult;
import com.teachdemo.trade.dto.RefundData.Option;
import com.teachdemo.trade.entity.OrderRow;
import com.teachdemo.trade.entity.RefundRows.Task;
import com.teachdemo.trade.repository.OrderRepository;
import com.teachdemo.trade.repository.PaymentRepository;
import com.teachdemo.trade.repository.RefundRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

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

    @Test
    void verifiedRefundForUnsellableReturnCompletesOnceWithoutSchedulingStock() {
        var orders = mock(OrderRepository.class);
        var refunds = mock(RefundRepository.class);
        var store = new RefundService(orders, mock(PaymentRepository.class), refunds, 8);
        var amount = new BigDecimal("59.70");
        var task = new Task(1, 2, "ORDER", "REFUND", amount, "QUERY", 1, "PAY", "TRADE", false);
        var claim = new Task(1, 2, "ORDER", "REFUND", amount, "QUERY", 2, "PAY", "TRADE", false);
        var done = new Task(1, 2, "ORDER", "REFUND", amount, "NONE", 0, "PAY", "TRADE", false);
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
