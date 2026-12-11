package com.teachdemo.trade.cart;

import com.teachdemo.trade.cart.TradeData.*;
import com.teachdemo.trade.integration.UpstreamClient;
import com.teachdemo.trade.shared.Money;
import com.teachdemo.trade.shared.TradeException;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class CheckoutService {
    private final CartService cart;
    private final UpstreamClient upstream;
    private final CheckoutTokens tokens;

    public CheckoutService(CartService cart, UpstreamClient upstream, CheckoutTokens tokens) {
        this.cart = cart;
        this.upstream = upstream;
        this.tokens = tokens;
    }

    public Preview preview(String user, PreviewRequest input, HttpServletRequest request) {
        return tokens.issue(user, quote(user, input, request));
    }

    public Preview quote(String user, PreviewRequest input, HttpServletRequest request) {
        if (input.mode() == null) throw TradeException.invalid("结算模式必填");
        if (input.addressId() != null) CartService.checkId(input.addressId());
        List<Line> lines;
        if (input.mode() == Mode.CART) {
            if (input.productId() != null || input.quantity() != null) {
                throw TradeException.invalid("购物车结算不接收商品 ID 或数量");
            }
            lines = cart.selected(user);
        } else {
            if (input.productId() == null) throw TradeException.invalid("立即购买须提供商品 ID");
            CartService.checkId(input.productId());
            int quantity = CartService.checkQuantity(input.quantity());
            lines = List.of(CartPricing.line(null, input.productId(), quantity, true, null, cart.fact(input.productId())));
        }

        Address address = upstream.address(request, user, input.addressId());
        List<String> blockers = new ArrayList<>();
        if (lines.isEmpty()) blockers.add("EMPTY_SELECTION");
        if (lines.stream().anyMatch(line -> !line.purchasable())) blockers.add("ITEMS_UNAVAILABLE");
        if (address == null) blockers.add("ADDRESS_REQUIRED");
        String subtotal = Money.format(lines.stream().filter(Line::purchasable)
            .map(line -> new BigDecimal(line.lineSubtotal())).reduce(BigDecimal.ZERO, BigDecimal::add));
        if (new BigDecimal(subtotal).precision() > 38) throw TradeException.invalid("订单金额超出可处理范围");
        return new Preview(input.mode(), lines, address, subtotal, CartPricing.ZERO, subtotal, blockers.isEmpty(), blockers,
            null, null);
    }
}
