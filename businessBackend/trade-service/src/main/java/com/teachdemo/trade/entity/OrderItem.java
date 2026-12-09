package com.teachdemo.trade.entity;

import java.math.BigDecimal;

public record OrderItem(Long productId, String productCode, String name, String imageUrl, Integer quantity,
                        BigDecimal unitPrice, BigDecimal lineSubtotal, Long cartItemId, Long cartItemVersion) {}
