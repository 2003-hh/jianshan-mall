package com.teachdemo.trade.cart;

public record CartItem(long id, long productId, int quantity, boolean selected, long version) {}
