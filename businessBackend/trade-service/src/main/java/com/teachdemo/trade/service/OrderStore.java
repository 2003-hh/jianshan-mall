package com.teachdemo.trade.service;

import com.teachdemo.trade.dto.OrderData.NewOrder;
import com.teachdemo.trade.entity.OrderItem;
import com.teachdemo.trade.entity.OrderRow;
import com.teachdemo.trade.repository.CartRepository;
import com.teachdemo.trade.repository.OrderRepository;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class OrderStore {
    private final OrderRepository orders;
    private final CartRepository cart;

    OrderStore(OrderRepository orders, CartRepository cart) {
        this.orders = orders;
        this.cart = cart;
    }

    @Transactional
    public OrderRow create(NewOrder data) {
        orders.insert(data);
        OrderRow order = orders.byNumber(data.orderNo());
        orders.insertItems(order.id(), data.quote().items());
        return order;
    }

    @Transactional
    public void reserved(OrderRow order, List<OrderItem> items, int minutes) {
        if (orders.reserved(order.orderNo(), minutes) == 0) return;
        items.stream().filter(item -> item.cartItemId() != null).sorted(Comparator.comparing(OrderItem::cartItemId))
            .forEach(item -> cart.delete(order.userId(), item.cartItemId(), item.cartItemVersion()));
    }
}
