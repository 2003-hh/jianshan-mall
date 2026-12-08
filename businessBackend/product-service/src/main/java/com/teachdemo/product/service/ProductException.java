package com.teachdemo.product.service;

import org.springframework.http.HttpStatus;

public class ProductException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    ProductException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() { return status; }
    public String code() { return code; }

    static ProductException invalid(String message) {
        return new ProductException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", message);
    }

    static ProductException missing() {
        return new ProductException(HttpStatus.NOT_FOUND, "PRODUCT_NOT_FOUND", "商品不存在或不可查看");
    }

    static ProductException stale() {
        return new ProductException(HttpStatus.CONFLICT, "VERSION_CONFLICT", "商品已更新，请重新读取后再修改");
    }
}
