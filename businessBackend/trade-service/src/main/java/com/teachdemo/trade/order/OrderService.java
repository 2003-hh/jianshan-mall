package com.teachdemo.trade.order;

import com.teachdemo.trade.aftersale.AfterSalePolicy;
import com.teachdemo.trade.cart.CheckoutService;
import com.teachdemo.trade.cart.CheckoutTokens;
import com.teachdemo.trade.cart.TradeData.Preview;
import com.teachdemo.trade.cart.TradeData.PreviewRequest;
import com.teachdemo.trade.integration.AlipaySandboxClient;
import com.teachdemo.trade.integration.UpstreamClient;
import com.teachdemo.trade.order.OrderData.*;
import com.teachdemo.trade.shared.Money;
import com.teachdemo.trade.shared.TradeException;
import com.teachdemo.trade.shipment.ShipmentService;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderService {
    private static final Logger LOGGER = LoggerFactory.getLogger(OrderService.class);
    private static final Set<String> STATES = Set.of("CREATING", "CREATE_FAILED", "PENDING_PAYMENT", "CLOSING",
        "CANCELLED", "PAID_PENDING_SHIPMENT", "SHIPPED", "DELIVERED", "COMPLETED", "REFUNDED");
    private static final ZoneId LEGACY_ZONE = ZoneId.of("Asia/Shanghai");
    private final OrderRepository orders;
    private final OrderStore store;
    private final CheckoutService checkout;
    private final CheckoutTokens tokens;
    private final UpstreamClient upstream;
    private final AlipaySandboxClient alipay;
    private final int paymentMinutes;
    private final int afterSaleWindowSeconds;

    OrderService(OrderRepository orders, OrderStore store, CheckoutService checkout,
                 CheckoutTokens tokens, UpstreamClient upstream, AlipaySandboxClient alipay,
                 @Value("${trade.order-payment-minutes:30}") int paymentMinutes,
                 @Value("${trade.refund.window-seconds:604800}") int afterSaleWindowSeconds) {
        if (paymentMinutes < 1) throw new IllegalArgumentException("trade.order-payment-minutes must be positive");
        this.orders = orders;
        this.store = store;
        this.checkout = checkout;
        this.tokens = tokens;
        this.upstream = upstream;
        this.alipay = alipay;
        this.paymentMinutes = paymentMinutes;
        if (afterSaleWindowSeconds < 1) throw new IllegalArgumentException("Invalid after-sale window");
        this.afterSaleWindowSeconds = afterSaleWindowSeconds;
    }

    public Submission submit(String user, String key, Submit input, HttpServletRequest request) {
        if (key == null || !key.matches("[A-Za-z0-9._:-]{1,64}")) {
            throw TradeException.invalid("Idempotency-Key 格式无效");
        }
        if (input.checkoutToken() == null || input.checkoutToken().length() > 160) throw CheckoutTokens.changed();
        String digest = tokens.digest(input);
        OrderRow existing = orders.byKey(user, key);
        if (existing != null) return replay(existing, digest);

        OrderRow order;
        try {
            String expected = tokens.read(input.checkoutToken());
            Preview quote = checkout.quote(user, new PreviewRequest(input.mode(), input.productId(),
                input.quantity(), input.addressId()), request);
            if (!quote.canSubmit() || !expected.equals(tokens.quoteDigest(user, quote))) throw CheckoutTokens.changed();
            String number = "JM-" + UUID.randomUUID().toString().replace("-", "");
            order = store.create(new NewOrder(number, user, key, digest, quote, afterSaleWindowSeconds));
        } catch (DuplicateKeyException ex) {
            existing = orders.byKey(user, key);
            if (existing != null) return replay(existing, digest);
            throw ex;
        } catch (TradeException ex) {
            existing = orders.byKey(user, key);
            if (existing != null) return replay(existing, digest);
            if ("ADDRESS_NOT_FOUND".equals(ex.code())) throw CheckoutTokens.changed();
            throw ex;
        }
        return new Submission(advance(order), true);
    }

    public View detail(String user, String number) {
        return describe(find(user, number), true, false);
    }

    public void changeAddress(String user,String number,Long addressId,HttpServletRequest request) {
        if (addressId==null || addressId<1) throw TradeException.invalid("地址编号无效");
        find(user,number);
        var address=upstream.address(request,user,addressId);
        if (address==null || address.id()!=addressId)
            throw new TradeException(HttpStatus.NOT_FOUND,"ADDRESS_NOT_FOUND","收货地址不存在");
        if (orders.changeAddress(number,user,address)!=1)
            throw new TradeException(HttpStatus.CONFLICT,"ORDER_STATE_CONFLICT","仅限秒杀订单首次支付前更换地址");
    }

    public View adminDetail(String number) {
        return describe(find(null, number), true, true);
    }

    public View describe(OrderRow row, boolean detail, boolean admin) {
        List<Line> items = detail ? orders.items(row.id()).stream().map(OrderService::line).toList() : null;
        Address address = detail ? address(row) : admin ? maskedAddress(row) : null;
        return new View(row.orderNo(), displayState(row.status()), row.paymentStatus(), row.source(),
            money(row.subtotal()), money(row.freight()), money(row.totalAmount()), address, items,
            timestamp(row, row.createdAt()), timestamp(row, row.updatedAt()), timestamp(row, row.paidAt()),
            timestamp(row, row.expiresAt()), timestamp(row, row.cancelledAt()), row.closeReason(), row.failureCode(),
            row.version(), canCancel(row), alipay.enabled() && payable(row), row.shipmentStage(), row.logisticsNo(),
            timestamp(row, row.shippedAt()), timestamp(row, row.deliveredAt()), timestamp(row, row.receiptDueAt()),
            timestamp(row, row.receiptConfirmedAt()), row.receiptSource(),
            admin && ShipmentService.shippable(row) && !row.fulfillmentBlocked(),
            !admin && ShipmentService.confirmable(row),
            !admin && !AfterSalePolicy.options(row, LocalDateTime.now(ZoneOffset.UTC)).isEmpty(),
            timestamp(row, row.afterSaleDeadlineAt()), "SHIPPED".equals(row.status()) && row.activeAfterSale(),"SECKILL".equals(row.source()));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page list(String user, String number, String state, int page, int size) {
        if (page < 1 || size < 1 || size > 100) throw TradeException.invalid("页码或每页数量无效");
        String clean = number == null || number.isBlank() ? null : number.strip();
        if ((clean != null && clean.length() > 255) || (state != null && !STATES.contains(state))) {
            throw TradeException.invalid("订单号或状态筛选无效");
        }
        long offset = (page - 1L) * size;
        Filter query = new Filter(user, clean, state, size, offset);
        long total = orders.count(query);
        return new Page(offset >= total ? List.of()
            : orders.list(query).stream().map(row -> describe(row, false, user == null)).toList(), total, page, size);
    }

    public OrderRow cancel(String user, String number) {
        OrderRow row = find(user, number);
        if ("CANCELLED".equals(row.status())) return row;
        requireNoPayment(row);
        if (canCancel(row)) {
            orders.beginClose(number, "USER_CANCELLED", false);
            row = find(user, number);
        }
        if ("CANCELLED".equals(row.status())) return row;
        requireNoPayment(row);
        if (row.source() == null || !"CLOSING".equals(row.status())) throw stateConflict();
        return advance(row);
    }

    @Scheduled(fixedDelayString = "${trade.order-recovery-delay-ms:5000}")
    public void recover() {
        for (String number : orders.expired()) {
            safely(number, () -> {
                if (orders.beginClose(number, "PAYMENT_EXPIRED", true) == 1) advance(find(null, number));
            });
        }
        for (String number : orders.recoverable()) {
            safely(number, () -> {
                OrderRow row = find(null, number);
                if (orders.defer(number, row.status()) == 1) advance(row);
            });
        }
    }

    private Submission replay(OrderRow order, String digest) {
        if (!Objects.equals(order.requestDigest(), digest)) {
            throw new TradeException(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT", "该幂等键已用于另一份提交");
        }
        return new Submission(advance(order), false);
    }

    private OrderRow advance(OrderRow row) {
        boolean creating = "CREATING".equals(row.status());
        boolean closing = "CLOSING".equals(row.status()) && "UNPAID".equals(row.paymentStatus())
            && (row.paymentStartedAt() == null || orders.releaseAllowed(row.id()));
        if (row.source() == null || (!creating && !closing)) return row;

        if ("SECKILL".equals(row.source())) {
            if (closing) {
                orders.requestReturn(row.orderNo());
                if (orders.returned(row.orderNo())) orders.finishClose(row.orderNo());
            }
            return find(null,row.orderNo());
        }
        List<OrderItem> items = orders.items(row.id());
        List<StockLine> request = items.stream().map(item ->
            new StockLine(item.productId(), item.quantity(), item.unitPrice())).toList();
        StockResult result;
        try {
            result = upstream.stock(row.orderNo(), request, closing);
        } catch (TradeException ex) {
            return find(null, row.orderNo());
        }
        if (creating && "RESERVED".equals(result.status())) {
            store.reserved(row, items, paymentMinutes);
        } else if (creating && "REJECTED".equals(result.status())) {
            orders.creationFailed(row.orderNo(), result.failureCode());
        } else if (creating && "RELEASED".equals(result.status())) {
            orders.creationFailed(row.orderNo(), "STOCK_RELEASED");
        } else if (closing && "RELEASED".equals(result.status())) {
            orders.finishClose(row.orderNo());
        }
        return find(null, row.orderNo());
    }

    private OrderRow find(String user, String number) {
        OrderRow row = orders.byNumber(number);
        if (row == null || (user != null && !user.equals(row.userId()))) {
            throw new TradeException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "订单不存在");
        }
        return row;
    }

    private static boolean canCancel(OrderRow row) {
        return row.source() != null && "PENDING_PAYMENT".equals(row.status()) && "UNPAID".equals(row.paymentStatus())
            && row.closeReason() == null && (row.paymentStartedAt() == null || payable(row));
    }

    public static boolean payable(OrderRow row) {
        return row.source() != null && "PENDING_PAYMENT".equals(row.status()) && "UNPAID".equals(row.paymentStatus())
            && row.closeReason() == null && row.expiresAt() != null && row.expiresAt().isAfter(LocalDateTime.now(ZoneOffset.UTC));
    }

    private static void requireNoPayment(OrderRow row) {
        if ("PAID".equals(row.paymentStatus())) throw stateConflict();
        if (row.paymentStartedAt() != null) {
            throw new TradeException(HttpStatus.CONFLICT, "PAYMENT_REQUIRES_RECONCILIATION", "已发起支付，须核对渠道后处理");
        }
    }

    private static TradeException stateConflict() {
        return new TradeException(HttpStatus.CONFLICT, "ORDER_STATE_CONFLICT", "当前订单状态不支持取消");
    }

    private static void safely(String orderNo, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException ex) {
            LOGGER.warn("Order recovery deferred for {} ({})", orderNo, ex.getClass().getSimpleName());
        }
    }

    private static Line line(OrderItem item) {
        return new Line(item.productId(), item.productCode(), item.name(), item.imageUrl(), item.quantity(),
            money(item.unitPrice()), money(item.lineSubtotal()));
    }

    private static Address address(OrderRow row) {
        return row.recipientName() == null ? null : new Address(row.addressId(), row.recipientName(),
            row.recipientPhone(), row.recipientRegion(), row.recipientStreet());
    }

    private static Address maskedAddress(OrderRow row) {
        var name = row.recipientName();
        if (name == null || name.isBlank()) return null;
        var phone = row.recipientPhone();
        String masked = phone == null ? null : phone.length() > 4 ? "***" + phone.substring(phone.length() - 4) : "***";
        return new Address(null, name.substring(0, name.offsetByCodePoints(0, 1)) + "*", masked, null, null);
    }

    public static String displayState(String status) {
        if ("PENDING_SHIPMENT".equals(status)) return "PAID_PENDING_SHIPMENT";
        if ("CANCELED".equals(status)) return "CANCELLED";
        return status;
    }

    private static String money(BigDecimal value) {
        return value == null ? null : Money.format(value);
    }

    public static Instant timestamp(OrderRow row, LocalDateTime value) {
        return value == null ? null : value.atZone(row.source() == null ? LEGACY_ZONE : ZoneOffset.UTC).toInstant();
    }
}
