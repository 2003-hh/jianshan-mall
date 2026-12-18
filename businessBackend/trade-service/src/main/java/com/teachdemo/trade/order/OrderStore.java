package com.teachdemo.trade.order;

import com.teachdemo.trade.cart.CartRepository;
import com.teachdemo.trade.order.OrderData.NewOrder;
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
    public boolean expire(String number) {
        if (orders.beginClose(number,"PAYMENT_EXPIRED",true)!=1) return false;
        if ("SECKILL".equals(orders.byNumber(number).source())) orders.closeSeckill(number);
        return true;
    }

    @Transactional
    public void recoverClose(String number) {
        var order=orders.lockByNumber(number);
        if (order!=null && "CLOSING".equals(order.status()) && "SECKILL".equals(order.source()))
            orders.closeSeckill(number);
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
