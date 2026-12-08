package com.teachdemo.trade.service;

import org.springframework.http.HttpStatus;

public class TradeException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    public TradeException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() { return status; }
    public String code() { return code; }

    public static TradeException invalid(String message) {
        return new TradeException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", message);
    }

    public static TradeException missingItem() {
        return new TradeException(HttpStatus.NOT_FOUND, "CART_ITEM_NOT_FOUND", "购物车商品不存在");
    }

    public static TradeException conflict() {
        return new TradeException(HttpStatus.CONFLICT, "VERSION_CONFLICT", "购物车已更新，请重新读取");
    }
}
