package com.teachdemo.product.entity;

import com.teachdemo.product.dto.ProductRequests.Create;

public final class NewProduct {
    private Long id;
    private final Create data;

    public NewProduct(Create data) { this.data = data; }
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Create getData() { return data; }
}
