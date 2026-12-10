package com.teachdemo.trade.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.teachdemo.trade.client.AlipaySandboxClient;
import com.teachdemo.trade.client.AlipaySandboxClient.Result;
import com.teachdemo.trade.client.AlipaySandboxClient.State;
import com.teachdemo.trade.dto.PaymentData.Action;
import com.teachdemo.trade.entity.OrderRow;
import com.teachdemo.trade.entity.PaymentRow;
import com.teachdemo.trade.repository.PaymentRepository;
import com.teachdemo.trade.repository.OrderRepository;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PaymentServiceTest {
    private final PaymentStore store = mock(PaymentStore.class);
    private final AlipaySandboxClient channel = mock(AlipaySandboxClient.class);
    private final PaymentService service = new PaymentService(store, mock(PaymentRepository.class),
        mock(OrderService.class), channel);
    private final OrderRow order = order("PENDING_PAYMENT", "UNPAID", 60, true);
    private final PaymentRow payment = new PaymentRow(1, 1, "JMP-TEST", null, new BigDecimal("59.70"),
        "CNY", "PENDING", 0, null);
    private final PaymentStore.Attempt attempt = new PaymentStore.Attempt(order, payment);

    @BeforeEach
    void channelEnabled() {
        when(channel.enabled()).thenReturn(true);
        when(store.start("buyer", "JM-TEST", true)).thenReturn(attempt);
        when(store.current("buyer", "JM-TEST")).thenReturn(attempt);
    }

    @Test
    void repeatedStartWithoutAnAvailableChannelCheckWithholdsCheckout() {
        var view = service.start("buyer", "JM-TEST");

        assertNull(view.checkoutUrl());
        assertEquals(Action.CHECK, view.paymentAction());
        verify(store, never()).issue(any(), any(), any(), anyLong(), any());
    }

    @Test
    void alreadyPaidDuringRepeatReturnsUpdatedStateWithoutCheckout() throws Exception {
        var result = new Result(State.PAID, "TRADE", LocalDateTime.now(ZoneOffset.UTC), null);
        when(store.claim("buyer", "JM-TEST")).thenReturn(payment);
        when(channel.query(payment)).thenReturn(result);
        when(store.current("buyer", "JM-TEST")).thenReturn(new PaymentStore.Attempt(
            order("PAID_PENDING_SHIPMENT", "PAID", 60, true),
            new PaymentRow(1, 1, "JMP-TEST", "TRADE", payment.amount(), "CNY", "SUCCEEDED", 0, null)));

        var view = service.start("buyer", "JM-TEST");

        assertNull(view.checkoutUrl());
        assertEquals(Action.NONE, view.paymentAction());
        assertEquals("SUCCEEDED", view.status());
        verify(store).reconcile("JM-TEST", payment, result);
    }

    @Test
    void explicitWaitingMakesStartSignTheSamePaymentButQueryNeverReturnsALink() throws Exception {
        var result = new Result(State.WAITING, "TRADE", null, null);
        when(store.claim("buyer", "JM-TEST")).thenReturn(payment);
        when(channel.query(payment)).thenReturn(result);
        when(store.reconcile("JM-TEST", payment, result)).thenReturn(true);
        when(store.issue(eq("buyer"), eq("JM-TEST"), same(payment), anyLong(), same(channel)))
            .thenReturn(new PaymentStore.Checkout(attempt, "https://example.test/checkout"));

        var start = service.start("buyer", "JM-TEST");
        var query = service.query("buyer", "JM-TEST");

        assertEquals("JMP-TEST", start.paymentNo());
        assertEquals(Action.CONTINUE, start.paymentAction());
        assertNotNull(start.checkoutUrl());
        assertEquals(Action.CONTINUE, query.paymentAction());
        assertNull(query.checkoutUrl());
    }

    @Test
    void missingUnknownAndTimeoutAllWithholdCheckout() throws Exception {
        when(store.claim("buyer", "JM-TEST")).thenReturn(payment);
        when(channel.query(payment)).thenReturn(new Result(State.MISSING, null, null, null),
            Result.defer("CHANNEL_SIGNATURE_UNVERIFIED")).thenThrow(new IOException());

        for (int i = 0; i < 3; i++) {
            var view = service.start("buyer", "JM-TEST");
            assertNull(view.checkoutUrl());
            assertEquals(Action.CHECK, view.paymentAction());
        }
        verify(store).reconcile("JM-TEST", payment, Result.defer("CHANNEL_QUERY_UNAVAILABLE"));
        verify(store, never()).issue(any(), any(), any(), anyLong(), any());
    }

    @Test
    void simultaneousStartsOnlyIssueForTheOneThatCreatedPaymentWhenCheckIsUnavailable() throws Exception {
        when(store.start("buyer", "JM-TEST", true))
            .thenReturn(new PaymentStore.Attempt(order, payment, true), attempt);
        var issuing = new CountDownLatch(1);
        var secondFinished = new CountDownLatch(1);
        when(store.issue(eq("buyer"), eq("JM-TEST"), same(payment), anyLong(), same(channel))).thenAnswer(call -> {
            issuing.countDown();
            assertTrue(secondFinished.await(5, TimeUnit.SECONDS));
            return new PaymentStore.Checkout(attempt, "https://example.test/checkout");
        });

        var executor = Executors.newSingleThreadExecutor();
        try {
            var first = executor.submit(() -> service.start("buyer", "JM-TEST"));
            assertTrue(issuing.await(5, TimeUnit.SECONDS));
            var second = service.start("buyer", "JM-TEST");
            assertNull(second.checkoutUrl());
            assertEquals(Action.CHECK, second.paymentAction());
            secondFinished.countDown();
            var initial = first.get(5, TimeUnit.SECONDS);
            assertNotNull(initial.checkoutUrl());
            assertEquals(Action.CHECK, initial.paymentAction());
            assertEquals(initial.paymentNo(), second.paymentNo());
        } finally {
            secondFinished.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void signingRevalidatesQueryGenerationDeadlineAndOrderStatus() {
        var orders = mock(OrderRepository.class);
        var payments = mock(PaymentRepository.class);
        var realStore = new PaymentStore(orders, payments);
        var newer = new PaymentRow(1, 1, "JMP-TEST", null, payment.amount(), "CNY", "PENDING", 1, null);
        long fresh = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        when(orders.lockByNumber("JM-TEST")).thenReturn(order);
        when(payments.latest(1)).thenReturn(newer);
        assertNull(realStore.issue("buyer", "JM-TEST", payment, fresh, channel).url());
        assertNull(realStore.issue("buyer", "JM-TEST", newer, System.nanoTime(), channel).url());

        when(orders.lockByNumber("JM-TEST")).thenReturn(order("PAID_PENDING_SHIPMENT", "PAID", 60, true));
        assertNull(realStore.issue("buyer", "JM-TEST", newer, fresh, channel).url());
        verifyNoInteractions(channel);
    }

    @Test
    void queryAdvertisesStartBeforeIssuingAnyPayment() {
        when(store.current("buyer", "JM-TEST")).thenReturn(new PaymentStore.Attempt(
            order("PENDING_PAYMENT", "UNPAID", 60, false), null));
        var view = service.query("buyer", "JM-TEST");
        assertEquals(Action.START, view.paymentAction());
        assertNull(view.checkoutUrl());
    }

    private static OrderRow order(String status, String paymentStatus, int secondsLeft, boolean started) {
        var now = LocalDateTime.now(ZoneOffset.UTC);
        return new OrderRow(1, "JM-TEST", "buyer", status, paymentStatus, "BUY_NOW", null, null, null,
            new BigDecimal("59.70"), null, null, null, null, null, now, now, null, now.plusSeconds(secondsLeft),
            null, null, null, 0, started ? now : null, null, null, null, null, null, null, null, false, false, null, false);
    }
}
