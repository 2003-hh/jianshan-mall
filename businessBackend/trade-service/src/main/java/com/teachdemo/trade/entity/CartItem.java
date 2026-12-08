package com.teachdemo.trade.entity;

public record CartItem(long id, long productId, int quantity, boolean selected, long version) {}
