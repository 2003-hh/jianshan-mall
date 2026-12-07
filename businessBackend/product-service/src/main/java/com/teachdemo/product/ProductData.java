package com.teachdemo.product;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.util.List;

final class ProductData {
    private ProductData() {}

    record Row(long id, String code, String name, String category, String description, String highlights,
               String imageUrl, @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal price,
               Integer stock, Boolean active, long version) {
        CatalogItem publicView() {
            return new CatalogItem(id, code, name, category, description, highlights, imageUrl, price, stock, stock > 0);
        }
    }

    record CatalogItem(long id, String code, String name, String category, String description, String highlights,
                       String imageUrl, BigDecimal price, int stock, boolean purchasable) {}

    record Page(List<CatalogItem> items, long total, int page, int size) {}
    record Query(String keyword, String category, BigDecimal minPrice, BigDecimal maxPrice, String sort,
                 int size, long offset) {}
    record Create(String code, String name, String category, String description, String highlights,
                  String imageUrl, BigDecimal price, Integer stock) {}
    record Edit(String name, String category, String description, String highlights, String imageUrl,
                BigDecimal price, Long version) {}
    record Status(Boolean active, Long version) {}
    record Stock(Integer stock, Long version) {}

    static final class NewRow {
        private Long id;
        private final Create data;

        NewRow(Create data) { this.data = data; }
        public Long getId() { return id; }
        public void setId(Long id) { this.id = id; }
        public Create getData() { return data; }
    }

    record ApiResponse<T>(boolean success, String code, String message, T data) {
        static <T> ApiResponse<T> ok(T data) { return new ApiResponse<>(true, "OK", "success", data); }
        static ApiResponse<Void> error(String code, String message) {
            return new ApiResponse<>(false, code, message, null);
        }
    }
}
