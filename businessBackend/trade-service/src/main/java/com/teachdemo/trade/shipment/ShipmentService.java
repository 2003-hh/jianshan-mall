package com.teachdemo.trade.shipment;

import com.teachdemo.trade.order.OrderData;
import com.teachdemo.trade.order.OrderRepository;
import com.teachdemo.trade.order.OrderRow;
import com.teachdemo.trade.order.OrderService;
import com.teachdemo.trade.shared.TradeException;
import com.teachdemo.trade.shipment.ShipmentData.Event;
import com.teachdemo.trade.shipment.ShipmentData.Stage;
import com.teachdemo.trade.shipment.ShipmentData.View;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
public class ShipmentService {
    private final OrderRepository orders;
    private final ShipmentRepository shipments;
    private final OrderService orderService;
    private final long stepSeconds;
    private final long receiptSeconds;
    private final boolean controlsEnabled;

    ShipmentService(OrderRepository orders, ShipmentRepository shipments, OrderService orderService,
                    @Value("${trade.fulfillment.step-seconds:60}") long stepSeconds,
                    @Value("${trade.fulfillment.receipt-seconds:864000}") long receiptSeconds,
                    @Value("${trade.fulfillment.controls-enabled:false}") boolean controlsEnabled) {
        if (stepSeconds < 1 || receiptSeconds < 1) throw new IllegalArgumentException("Invalid fulfillment timing");
        this.orders = orders;
        this.shipments = shipments;
        this.orderService = orderService;
        this.stepSeconds = stepSeconds;
        this.receiptSeconds = receiptSeconds;
        this.controlsEnabled = controlsEnabled;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public View detail(String user, String number) {
        OrderRow order = order(user, number, false);
        return view(order, shipments.byOrder(order.id()), user == null);
    }

    public View create(String number, String carrierCode) {
        if (!"SF".equals(carrierCode) && !"STO".equals(carrierCode)) {
            throw TradeException.invalid("承运商必须为 SF 或 STO");
        }
        OrderRow order = order(null, number, true);
        ShipmentRow existing = shipments.lockByOrder(order.id());
        if (existing != null) {
            if (!existing.carrierCode().equals(carrierCode)) {
                throw conflict("SHIPMENT_CARRIER_CONFLICT", "该订单已有其他承运商的运单");
            }
            return view(order, existing, true);
        }
        if (!shippable(order)) throw stateConflict();
        if (order.fulfillmentBlocked()) throw blocked();
        String trackingNo = "DEMO-" + UUID.randomUUID().toString().replace("-", "");
        LocalDateTime now = shipments.now();
        // Ship and refund decisions serialize on the order row before either writes its own records.
        if (shipments.shipOrder(order.id(), trackingNo, now) != 1) throw blocked();
        shipments.insert(order.id(), trackingNo, carrierCode, now, now.plusSeconds(stepSeconds));
        ShipmentRow created = shipments.byOrder(order.id());
        recordEvent(created.id(), Stage.WAITING_PICKUP, "SHIPMENT", now);
        return view(orders.byNumber(number), created, true);
    }

    public View advance(String number, Long version) {
        requireControls(version);
        OrderRow order = order(null, number, true);
        ShipmentRow shipment = shipment(order, version);
        move(order, shipment, false);
        return view(orders.byNumber(number), shipments.byOrder(order.id()), true);
    }

    public View simulation(String number, Boolean autoEnabled, Long version) {
        requireControls(version);
        if (autoEnabled == null) throw TradeException.invalid("必须提供 autoEnabled");
        OrderRow order = order(null, number, true);
        ShipmentRow shipment = shipment(order, version);
        if (shipment.stage() == Stage.SIGNED) throw stateConflict();
        if (shipment.autoEnabled() != autoEnabled) {
            LocalDateTime now = shipments.now();
            if (shipments.simulation(shipment.id(), version, autoEnabled, now,
                autoEnabled ? now.plusSeconds(stepSeconds) : null) != 1) throw versionConflict();
        }
        return view(order, shipments.byOrder(order.id()), true);
    }

    public OrderData.View confirm(String user, String number) {
        OrderRow order = order(user, number, true);
        if (order.receiptConfirmedAt() == null && !"DELIVERED".equals(order.status())) {
            if (!confirmable(order)) throw stateConflict();
            if (shipments.confirmReceipt(order.id(), "BUYER", shipments.now()) != 1) throw stateConflict();
            order = orders.byNumber(number);
        }
        return orderService.describe(order, true, false);
    }

    public void autoAdvance(ShipmentRow.Due due) {
        OrderRow order = order(null, due.orderNo(), true);
        ShipmentRow shipment = shipments.lockByOrder(order.id());
        if (shipment != null && shipment.version() == due.version()) move(order, shipment, true);
    }

    public void autoConfirm(String number) {
        OrderRow order = order(null, number, true);
        if (confirmable(order) && order.receiptDueAt() != null) {
            shipments.confirmReceipt(order.id(), "SYSTEM", shipments.now());
        }
    }

    private void move(OrderRow order, ShipmentRow shipment, boolean automatic) {
        if (shipment.stage() == Stage.SIGNED
            || (!"SHIPPED".equals(order.status()) && !"COMPLETED".equals(order.status()))) {
            if (automatic) return;
            throw stateConflict();
        }
        LocalDateTime now = shipments.now();
        Stage stage = shipment.stage().next();
        boolean signed = stage == Stage.SIGNED;
        LocalDateTime next = !signed && shipment.autoEnabled() ? now.plusSeconds(stepSeconds) : null;
        if (shipments.move(shipment.id(), shipment.version(), stage, automatic, now, next) != 1) {
            if (automatic) return;
            throw versionConflict();
        }
        recordEvent(shipment.id(), stage, automatic ? "AUTO" : "MANUAL", now);
        if (signed && shipments.signOrder(order.id(), now, now.plusSeconds(receiptSeconds)) != 1) {
            throw stateConflict();
        }
    }

    private void recordEvent(long id, Stage stage, String source, LocalDateTime now) {
        shipments.insertEvent(id, stage, stage.stepNo(), stage.description(), source, now);
    }

    private OrderRow order(String user, String number, boolean lock) {
        OrderRow order = lock ? orders.lockByNumber(number) : orders.byNumber(number);
        if (order == null || (user != null && !user.equals(order.userId()))) {
            throw new TradeException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "订单不存在");
        }
        return order;
    }

    private ShipmentRow shipment(OrderRow order, long version) {
        ShipmentRow row = shipments.lockByOrder(order.id());
        if (row == null) throw stateConflict();
        if (row.version() != version) throw versionConflict();
        return row;
    }

    private View view(OrderRow order, ShipmentRow shipment, boolean admin) {
        boolean simulated = shipment != null;
        List<Event> events = simulated ? shipments.events(shipment.id()).stream().map(event -> new Event(
            event.stepNo(), event.stage(), event.description(), event.source(), event.occurredAt().toInstant(ZoneOffset.UTC)))
            .toList() : List.of();
        return new View(order.orderNo(), OrderService.displayState(order.status()), simulated,
            simulated ? shipment.carrierCode() : null, order.logisticsNo(), simulated ? shipment.stage() : null,
            simulated ? shipment.version() : null, simulated ? shipment.autoEnabled() : null,
            simulated ? OrderService.timestamp(order, shipment.nextStepAt()) : null,
            OrderService.timestamp(order, order.deliveredAt()), OrderService.timestamp(order, order.shippedAt()),
            OrderService.timestamp(order, order.receiptDueAt()), OrderService.timestamp(order, order.receiptConfirmedAt()),
            order.receiptSource(), simulated && admin && controlsEnabled && shipment.stage() != Stage.SIGNED, events);
    }

    private void requireControls(Long version) {
        if (!controlsEnabled) throw new TradeException(HttpStatus.FORBIDDEN, "FORBIDDEN", "未启用物流模拟控制");
        if (version == null || version < 0) throw TradeException.invalid("必须提供有效的运单版本");
    }

    public static boolean shippable(OrderRow order) {
        return order.source() != null && "PAID".equals(order.paymentStatus())
            && "PAID_PENDING_SHIPMENT".equals(OrderService.displayState(order.status()))
            && order.shippedAt() == null && order.logisticsNo() == null;
    }

    public static boolean confirmable(OrderRow order) {
        return order.source() != null && "PAID".equals(order.paymentStatus())
            && "SHIPPED".equals(order.status()) && order.shipmentStage() != null && order.receiptConfirmedAt() == null;
    }

    private static TradeException stateConflict() {
        return conflict("ORDER_STATE_CONFLICT", "当前订单或运单状态不支持此操作");
    }

    private static TradeException versionConflict() {
        return conflict("SHIPMENT_VERSION_CONFLICT", "运单已更新，请重新读取");
    }

    private static TradeException blocked() {
        return conflict("FULFILLMENT_BLOCKED", "订单有退款或支付异常待处理");
    }

    private static TradeException conflict(String code, String message) {
        return new TradeException(HttpStatus.CONFLICT, code, message);
    }
}
