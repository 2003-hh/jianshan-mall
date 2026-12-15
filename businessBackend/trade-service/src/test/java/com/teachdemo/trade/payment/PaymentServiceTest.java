package com.teachdemo.trade.payment;

import com.teachdemo.trade.integration.AlipaySandboxClient;
import com.teachdemo.trade.integration.AlipaySandboxClient.Result;
import com.teachdemo.trade.integration.AlipaySandboxClient.State;
import com.teachdemo.trade.order.OrderRepository;
import com.teachdemo.trade.order.OrderRow;
import com.teachdemo.trade.order.OrderService;
import com.teachdemo.trade.payment.PaymentData.Action;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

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
        when(store.claim(eq("buyer"), eq("JM-TEST"), anyBoolean())).thenReturn(new PaymentStore.Claim(payment, false));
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
        when(store.claim(eq("buyer"), eq("JM-TEST"), anyBoolean())).thenReturn(new PaymentStore.Claim(payment, false));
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
    void unconfirmedMissingUnknownAndTimeoutAllWithholdCheckout() throws Exception {
        when(store.claim(eq("buyer"), eq("JM-TEST"), anyBoolean())).thenReturn(new PaymentStore.Claim(payment, false));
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
    void verifiedMissingAllowsImmediateRecheckAndReusesOriginalNumber() throws Exception {
        var orders = mock(OrderRepository.class);
        var repo = mock(PaymentRepository.class);
        var real = new PaymentStore(orders, repo);
        var api = new PaymentService(real, repo, mock(OrderService.class), channel);
        when(orders.lockByNumber("JM-TEST")).thenReturn(order);
        when(orders.byNumber("JM-TEST")).thenReturn(order);
        when(repo.latest(1)).thenReturn(payment);
        when(repo.clean(1)).thenReturn(true);
        when(repo.claim(1, true, false)).thenReturn(1);
        when(repo.claim(1, true, true)).thenReturn(1);
        when(repo.defer(1, 15, "CHANNEL_TRADE_NOT_FOUND")).thenReturn(1);
        when(channel.query(payment)).thenReturn(new Result(State.MISSING, null, null, null));
        when(channel.checkout(order, payment)).thenReturn("https://example.test/checkout");
        var query = api.query("buyer", "JM-TEST");
        assertEquals(Action.CONTINUE, query.paymentAction());
        assertNull(query.checkoutUrl());
        var resumed = api.start("buyer", "JM-TEST");
        assertEquals(query.paymentNo(), resumed.paymentNo());
        assertEquals(Action.CONTINUE, resumed.paymentAction());
        assertNotNull(resumed.checkoutUrl());
        verify(channel, times(2)).query(payment);
        verify(repo, never()).insert(anyLong(), anyString(), any());
        when(repo.clean(1)).thenReturn(false);
        assertNull(api.start("buyer", "JM-TEST").checkoutUrl());
        verify(channel).checkout(order, payment);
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

    @Test
    void cancelledBeforeDeadlineBlocksIssuingAndPageClaim() {
        var orders = mock(OrderRepository.class);
        var repo = mock(PaymentRepository.class);
        var real = new PaymentStore(orders, repo);
        var cancelled = order("PENDING_PAYMENT", "UNPAID", 60, true, "USER_CANCELLED");
        when(orders.lockByNumber("JM-TEST")).thenReturn(order, cancelled);
        when(repo.latest(1)).thenReturn(payment);
        when(repo.requestCancel(1)).thenReturn(1);
        when(repo.wake(1, false)).thenReturn(1);
        assertTrue(real.requestCancel("buyer", "JM-TEST"));
        assertTrue(real.requestCancel("buyer", "JM-TEST"));
        verify(repo).wake(1, false);
        assertNull(real.claim("buyer", "JM-TEST", true));
        assertFalse(OrderService.payable(cancelled));
        when(repo.claim(1, false, false)).thenReturn(1);
        assertTrue(real.claim(null, "JM-TEST", false).closing());
    }

    @Test
    void recoveryClosesOnlyVerifiedWaitingAndWritesBothRows() throws Exception {
        var orders = mock(OrderRepository.class);
        var repo = mock(PaymentRepository.class);
        var real = new PaymentStore(orders, repo);
        when(orders.lockByNumber("JM-TEST")).thenReturn(order("PENDING_PAYMENT", "UNPAID", -1, true));
        when(repo.dueOrders()).thenReturn(java.util.List.of("JM-TEST"));
        when(repo.latest(1)).thenReturn(payment);
        when(repo.claim(1, false, false)).thenReturn(1);
        when(repo.clean(1)).thenReturn(true);
        when(channel.query(payment)).thenReturn(new Result(State.WAITING, "TRADE", null, null));
        when(channel.close(payment, "TRADE")).thenReturn(new Result(State.UNPAID_CLOSED, "TRADE", null, null));
        when(repo.closed(1, 0, "TRADE")).thenReturn(1);
        when(repo.closing(1)).thenReturn(1);
        new PaymentService(real, repo, mock(OrderService.class), channel).recover();
        verify(repo).closed(1, 0, "TRADE");
        verify(repo).closing(1);
    }

    @Test
    void unavailableBacksOffThenStopsAndAmbiguousClosedNeverReleases() {
        var orders = mock(OrderRepository.class);
        var repo = mock(PaymentRepository.class);
        var real = new PaymentStore(orders, repo);
        when(orders.lockByNumber("JM-TEST")).thenReturn(order("PENDING_PAYMENT", "UNPAID", -2, true),
            order("PENDING_PAYMENT", "UNPAID", -1801, true));
        when(repo.latest(1)).thenReturn(payment);
        var unknown = Result.defer("CHANNEL_QUERY_UNAVAILABLE");
        real.reconcile("JM-TEST", payment, unknown);
        verify(repo).defer(1, 5, "CHANNEL_QUERY_UNAVAILABLE");
        real.reconcile("JM-TEST", payment, unknown);
        verify(repo).review(1, "CHANNEL_QUERY_UNAVAILABLE");
        real.reconcile("JM-TEST", payment, new Result(State.CLOSED, "TRADE", null, null));
        verify(repo).review(1, "CHANNEL_CLOSED_NEEDS_REVIEW");
        verify(repo, never()).closing(anyLong());
        assertThrows(com.teachdemo.trade.shared.TradeException.class, () -> real.retry("JM-TEST"));
        when(repo.wake(1, true)).thenReturn(1);
        real.retry("JM-TEST");
    }

    @Test
    void missingTradeClosesOnlyOnCancellationOrExpiryWithoutConflictingEvidence() {
        var orders = mock(OrderRepository.class);
        var repo = mock(PaymentRepository.class);
        var real = new PaymentStore(orders, repo);
        var cancelled = order("PENDING_PAYMENT", "UNPAID", 60, true, "USER_CANCELLED");
        var expired = order("PENDING_PAYMENT", "UNPAID", -1, true);
        when(orders.lockByNumber("JM-TEST")).thenReturn(order, cancelled, expired, expired);
        when(repo.latest(1)).thenReturn(payment);
        when(repo.clean(1)).thenReturn(true, true, true, false);
        when(repo.closed(1, 0, null)).thenReturn(1);
        when(repo.closing(1)).thenReturn(1);
        var missing = new Result(State.MISSING, null, null, null);
        when(repo.defer(1, 15, "CHANNEL_TRADE_NOT_FOUND")).thenReturn(1);
        assertTrue(real.reconcile("JM-TEST", payment, missing));
        verify(repo).defer(1, 15, "CHANNEL_TRADE_NOT_FOUND");
        verify(repo, never()).closing(1);
        real.reconcile("JM-TEST", payment, missing);
        verify(repo).closing(1);
        real.reconcile("JM-TEST", payment, missing);
        verify(repo, times(2)).closing(1);
        real.reconcile("JM-TEST", payment, missing);
        verify(repo).review(1, "CHANNEL_DATA_MISMATCH");
        verify(repo, times(2)).closed(1, 0, null);
    }

    @Test
    void backgroundPollingAndErrorBackoffNeverSkipExpiry() {
        var orders = mock(OrderRepository.class);
        var repo = mock(PaymentRepository.class);
        var real = new PaymentStore(orders, repo);
        when(orders.lockByNumber("JM-TEST")).thenReturn(order, order("PENDING_PAYMENT", "UNPAID", 4, true));
        when(repo.latest(1)).thenReturn(payment);
        when(repo.clean(1)).thenReturn(true);
        var waiting = new Result(State.WAITING, "TRADE", null, null);
        real.reconcile("JM-TEST", payment, waiting);
        verify(repo).defer(1, 15, null);
        real.reconcile("JM-TEST", payment, waiting);
        verify(repo).defer(eq(1L), intThat(seconds -> seconds >= 0 && seconds <= 4), isNull());
        real.reconcile("JM-TEST", payment, Result.defer("CHANNEL_QUERY_UNAVAILABLE"));
        verify(repo).defer(eq(1L), intThat(seconds -> seconds >= 0 && seconds <= 4), eq("CHANNEL_QUERY_UNAVAILABLE"));
    }

    @Test
    void paidWinsAndStaleClosureIsDiscarded() {
        var orders = mock(OrderRepository.class);
        var repo = mock(PaymentRepository.class);
        var real = new PaymentStore(orders, repo);
        var next = new PaymentRow(1, 1, "JMP-TEST", null, payment.amount(), "CNY", "PENDING", 1, null);
        when(orders.lockByNumber("JM-TEST")).thenReturn(order("PENDING_PAYMENT", "UNPAID", 60, true, "USER_CANCELLED"));
        when(repo.latest(1)).thenReturn(next);
        var now = LocalDateTime.now(ZoneOffset.UTC);
        when(orders.confirmPayment(1, now)).thenReturn(1);
        when(repo.succeed(1, "TRADE", now)).thenReturn(1);
        real.reconcile("JM-TEST", next, new Result(State.PAID, "TRADE", now, null));
        real.reconcile("JM-TEST", payment, new Result(State.UNPAID_CLOSED, "TRADE", null, null));
        verify(repo).succeed(1, "TRADE", now);
        verify(repo, never()).closing(anyLong());
    }

    private static OrderRow order(String status, String paymentStatus, int secondsLeft, boolean started) {
        return order(status, paymentStatus, secondsLeft, started, null);
    }

    private static OrderRow order(String status, String paymentStatus, int secondsLeft, boolean started, String reason) {
        var now = LocalDateTime.now(ZoneOffset.UTC);
        return new OrderRow(1, "JM-TEST", "buyer", status, paymentStatus, "BUY_NOW", null, null, null,
            new BigDecimal("59.70"), null, null, null, null, null, now, now, null, now.plusSeconds(secondsLeft),
            null, reason, null, 0, started ? now : null, null, null, null, null, null, null, null, false, false, null, false);
    }
}
