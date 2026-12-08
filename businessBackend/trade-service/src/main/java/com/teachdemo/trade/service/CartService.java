package com.teachdemo.trade.service;

import com.teachdemo.trade.client.UpstreamClient;
import com.teachdemo.trade.dto.TradeData.*;
import com.teachdemo.trade.entity.CartItem;
import com.teachdemo.trade.repository.CartRepository;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CartService {
    private final CartRepository cart;
    private final UpstreamClient upstream;

    public CartService(CartRepository cart, UpstreamClient upstream) {
        this.cart = cart;
        this.upstream = upstream;
    }

    public Page list(String user, int page, int size) {
        if (page < 1 || size < 1 || size > 100) throw TradeException.invalid("页码或每页数量无效");
        List<Line> full = resolve(cart.list(user));
        long offset = (page - 1L) * size;
        List<Line> items = offset >= full.size() ? List.of()
            : full.subList((int) offset, (int) Math.min(offset + size, full.size()));
        return new Page(items, full.size(), page, size, summarize(full));
    }

    public Line get(String user, long productId) {
        checkId(productId);
        CartItem item = cart.byProduct(user, productId);
        if (item == null) throw TradeException.missingItem();
        return CartPricing.line(item, fact(productId));
    }

    @Transactional
    public Line put(String user, long productId, Quantity input) {
        checkId(productId);
        int count = checkQuantity(input.quantity());
        if ((input.id() == null) != (input.version() == null)) {
            throw TradeException.invalid("更新现有商品时须同时提供行 ID 和版本");
        }
        CartItem current = cart.byProduct(user, productId);
        if (input.id() == null && current != null) throw TradeException.conflict();
        if (input.id() != null) {
            checkId(input.id());
            checkVersion(input.version());
            if (current == null || input.id() != current.id()) throw TradeException.missingItem();
            if (input.version() != current.version()) throw TradeException.conflict();
        }

        ProductFact fact = fact(productId);
        CartPricing.requireAvailable(fact, count);
        if (current == null) {
            try {
                cart.insert(user, productId, count);
            } catch (DuplicateKeyException ex) {
                throw TradeException.conflict();
            }
        } else if (cart.quantity(user, current.id(), current.version(), count) != 1) {
            throw TradeException.conflict();
        }
        return CartPricing.line(cart.byProduct(user, productId), fact);
    }

    @Transactional
    public void select(String user, Selection input) {
        if (input.scope() == null || input.selected() == null) throw TradeException.invalid("勾选范围和目标状态必填");
        if (input.scope() == Scope.ITEM) {
            if (input.id() == null) throw TradeException.invalid("单行勾选须提供行 ID 和版本");
            CartItem item = current(user, input.id(), input.version());
            if (input.selected()) CartPricing.requireAvailable(fact(item.productId()), item.quantity());
            setSelection(user, item, input.selected());
            return;
        }

        if (input.id() != null || input.version() != null) throw TradeException.invalid("整车勾选无需行 ID 或版本");
        List<CartItem> items = cart.lockAll(user);
        if (input.selected()) {
            var facts = upstream.products(items.stream().map(CartItem::productId).toList());
            for (CartItem item : items) {
                if (!item.selected() && CartPricing.reason(facts.get(item.productId()), item.quantity()) == null) {
                    setSelection(user, item, true);
                }
            }
        } else {
            for (CartItem item : items) setSelection(user, item, false);
        }
    }

    @Transactional
    public void delete(String user, long id, long version) {
        CartItem item = current(user, id, version);
        if (cart.delete(user, id, item.version()) != 1) throw TradeException.conflict();
    }

    List<Line> selected(String user) {
        return resolve(cart.selected(user));
    }

    ProductFact fact(long productId) {
        return upstream.products(List.of(productId)).get(productId);
    }

    private List<Line> resolve(List<CartItem> items) {
        var facts = upstream.products(items.stream().map(CartItem::productId).toList());
        return items.stream().map(item -> CartPricing.line(item, facts.get(item.productId()))).toList();
    }

    private static Summary summarize(List<Line> lines) {
        long quantity = 0;
        long selected = 0;
        long purchasableSelected = 0;
        BigDecimal amount = BigDecimal.ZERO;
        for (Line line : lines) {
            quantity += line.quantity();
            if (!line.selected()) continue;
            selected += line.quantity();
            if (!line.purchasable()) continue;
            purchasableSelected += line.quantity();
            amount = amount.add(new BigDecimal(line.lineSubtotal()));
        }
        return new Summary(quantity, selected, purchasableSelected, CartPricing.money(amount));
    }

    private CartItem current(String user, long id, Long version) {
        checkId(id);
        checkVersion(version);
        CartItem item = cart.byId(user, id);
        if (item == null) throw TradeException.missingItem();
        if (item.version() != version) throw TradeException.conflict();
        return item;
    }

    private void setSelection(String user, CartItem item, boolean selected) {
        if (item.selected() != selected && cart.selection(user, item.id(), item.version(), selected) != 1) {
            throw TradeException.conflict();
        }
    }

    static int checkQuantity(Integer quantity) {
        if (quantity == null || quantity < 1 || quantity > 99) throw TradeException.invalid("数量须为 1 到 99");
        return quantity;
    }

    static void checkId(long id) {
        if (id <= 0) throw TradeException.invalid("ID 须为正整数");
    }

    private static void checkVersion(Long version) {
        if (version == null || version < 0) throw TradeException.invalid("版本须为非负整数");
    }
}
