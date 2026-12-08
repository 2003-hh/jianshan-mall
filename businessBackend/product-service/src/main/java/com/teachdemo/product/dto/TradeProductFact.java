package com.teachdemo.product.dto;

import java.math.BigDecimal;

public record TradeProductFact(long productId, String name, String imageUrl, BigDecimal price,
                               Integer stock, String unavailableReason) {}
