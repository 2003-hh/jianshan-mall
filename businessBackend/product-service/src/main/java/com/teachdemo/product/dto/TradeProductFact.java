package com.teachdemo.product.dto;

import java.math.BigDecimal;

public record TradeProductFact(long productId, String code, String name, String imageUrl, BigDecimal price,
                               Integer stock, String unavailableReason) {}
