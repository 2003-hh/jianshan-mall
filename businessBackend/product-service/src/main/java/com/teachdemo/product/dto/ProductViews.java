package com.teachdemo.product.dto;

import com.teachdemo.product.entity.Product;
import java.math.BigDecimal;
import java.util.List;

public final class ProductViews {
    private ProductViews() {}

    public record CatalogItem(long id, String code, String name, String category, String description, String highlights,
                              String imageUrl, BigDecimal price, int stock, boolean purchasable, Long categoryId) {
        public static CatalogItem from(Product product) {
            return new CatalogItem(product.id(), product.code(), product.name(), product.category(),
                product.description(), product.highlights(), product.imageUrl(), product.price(), product.stock(),
                product.stock() > 0, product.categoryId());
        }
    }

    public record Page(List<CatalogItem> items, long total, int page, int size) {}

    public record AdminPage(List<Product> items, long total, int page, int size, Stats stats, List<String> categories) {}

    public record Stats(long total, long active, long inactive, long soldOut) {}
}
