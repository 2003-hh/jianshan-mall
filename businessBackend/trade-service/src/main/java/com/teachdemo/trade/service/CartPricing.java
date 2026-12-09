package com.teachdemo.trade.service;

import com.teachdemo.trade.dto.TradeData.Line;
import com.teachdemo.trade.dto.TradeData.ProductFact;
import com.teachdemo.trade.entity.CartItem;
import java.math.BigDecimal;
import org.springframework.http.HttpStatus;

final class CartPricing {
    static final String ZERO = "0.00";

    private CartPricing() {}

    static Line line(CartItem item, ProductFact fact) {
        return line(item.id(), item.productId(), item.quantity(), item.selected(), item.version(), fact);
    }

    static Line line(Long id, long productId, int quantity, boolean selected, Long version, ProductFact fact) {
        String reason = reason(fact, quantity);
        BigDecimal price = fact.price();
        boolean purchasable = reason == null;
        return new Line(id, productId, quantity, selected, version, fact.name(), fact.imageUrl(),
            fact.stock(), price == null ? null : money(price),
            purchasable ? money(price.multiply(BigDecimal.valueOf(quantity))) : null, purchasable, reason, fact.code());
    }

    static void requireAvailable(ProductFact fact, int quantity) {
        String reason = reason(fact, quantity);
        if (reason == null) return;
        String message = switch (reason) {
            case "SOLD_OUT" -> "商品已售罄";
            case "INSUFFICIENT_STOCK" -> "当前可用库存仅有 " + fact.stock() + " 件";
            case "PRODUCT_OFF_SHELF" -> "商品已下架";
            default -> "商品已失效";
        };
        throw new TradeException(HttpStatus.CONFLICT, reason, message);
    }

    static String reason(ProductFact fact, int quantity) {
        if (fact.unavailableReason() != null) return fact.unavailableReason();
        if (fact.price() == null || fact.stock() == null) return "PRODUCT_UNAVAILABLE";
        if (fact.stock() == 0) return "SOLD_OUT";
        return fact.stock() < quantity ? "INSUFFICIENT_STOCK" : null;
    }

    static String money(BigDecimal amount) {
        return amount.setScale(2).toPlainString();
    }
}
