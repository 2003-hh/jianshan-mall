package com.teachdemo.trade.aftersale;

import com.teachdemo.trade.aftersale.AfterSaleData.Option;
import com.teachdemo.trade.aftersale.AfterSaleData.Reason;
import com.teachdemo.trade.order.OrderRow;
import com.teachdemo.trade.shipment.ShipmentService;
import java.time.LocalDateTime;
import java.util.List;

public final class AfterSalePolicy {
    static final String REFUND_ONLY = "REFUND_ONLY";
    static final String INTERCEPT_REFUND = "INTERCEPT_REFUND";
    static final String RETURN_REFUND = "RETURN_REFUND";
    private static final Reason UNWANTED = reason("UNWANTED", "不想要");
    private static final Reason WRONG_PURCHASE = reason("WRONG_PURCHASE", "买错");
    private static final Reason PRICE_CHANGE = reason("PRICE_CHANGE", "买贵或价格变化");
    private static final Reason DUPLICATE = reason("DUPLICATE_ORDER", "重复下单");
    private static final Reason SLOW_DISPATCH = reason("SLOW_DISPATCH", "发货慢");
    private static final Reason NOT_RECEIVED = reason("NOT_RECEIVED", "未收到");
    private static final Reason STALLED = reason("LOGISTICS_STALLED", "物流停滞");
    private static final Reason REFUSED = reason("REFUSED_DELIVERY", "已拒收");
    private static final Reason DAMAGED = reason("DAMAGED", "破损");
    private static final Reason QUALITY = reason("QUALITY_ISSUE", "质量问题");
    private static final Reason WRONG_ITEM = reason("WRONG_ITEM", "发错商品");
    private static final Reason NOT_AS_DESCRIBED = reason("NOT_AS_DESCRIBED", "货不对板");
    private static final Reason MISSING = reason("MISSING_ITEMS", "少件");
    private static final Reason OTHER = new Reason("OTHER", "其他", true);
    private static final Option BEFORE_SHIPMENT = new Option(REFUND_ONLY,
        List.of(UNWANTED, WRONG_PURCHASE, PRICE_CHANGE, DUPLICATE, SLOW_DISPATCH, OTHER));
    private static final Option IN_TRANSIT = new Option(INTERCEPT_REFUND,
        List.of(NOT_RECEIVED, STALLED, REFUSED, UNWANTED, WRONG_PURCHASE, PRICE_CHANGE, DUPLICATE, OTHER));
    private static final Option RECEIVED = new Option(RETURN_REFUND,
        List.of(UNWANTED, WRONG_PURCHASE, PRICE_CHANGE, DUPLICATE, DAMAGED, QUALITY, WRONG_ITEM, NOT_AS_DESCRIBED, MISSING, OTHER));

    private AfterSalePolicy() {}

    // 页面展示和提交申请共用这套规则：先判断资格与期限，再按发货、签收状态给出售后类型。
    public static List<Option> options(OrderRow order, LocalDateTime now) {
        if (order.source() == null || !"PAID".equals(order.paymentStatus()) || !order.refundablePayment()
            || order.fulfillmentBlocked() || expired(order, now)) return List.of();
        if (ShipmentService.shippable(order)) return List.of(BEFORE_SHIPMENT);
        if (order.shipmentStage() == null || (order.deliveredAt() != null && order.afterSaleDeadlineAt() == null)) {
            return List.of();
        }
        return switch (order.status()) {
            case "SHIPPED" -> order.deliveredAt() == null ? List.of(IN_TRANSIT, RECEIVED) : List.of(RECEIVED, IN_TRANSIT);
            case "COMPLETED" -> List.of(RECEIVED);
            default -> List.of();
        };
    }

    static boolean expired(OrderRow order, LocalDateTime now) {
        return order.afterSaleDeadlineAt() != null && !now.isBefore(order.afterSaleDeadlineAt());
    }

    private static Reason reason(String code, String label) { return new Reason(code, label, false); }
}
