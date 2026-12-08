package com.teachdemo.product.dto;

import java.util.List;

public final class CategoryData {
    private CategoryData() {}

    public record Write(String name, Long version) {}
    public record Item(long id, String name, long version, long productCount) {}
    public record Page(List<Item> items, long total, int page, int size) {}
    public record Selection(long id, String name) {}
}
