package com.teachdemo.product.dto;

import java.math.BigDecimal;

public final class ProductRequests {
    private ProductRequests() {}

    public record Create(String code, String name, String category, String description, String highlights,
                         String imageUrl, BigDecimal price, Integer stock, Long categoryId) {}
    public record Edit(String name, String category, String description, String highlights, String imageUrl,
                       BigDecimal price, Long version, Long categoryId) {}
    public record Status(Boolean active, Long version) {}
    public record Stock(Integer stock, Long version) {}
}
