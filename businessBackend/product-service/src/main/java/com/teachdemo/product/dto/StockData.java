package com.teachdemo.product.dto;

import java.math.BigDecimal;

public final class StockData {
    private StockData() {}
    public record Line(long productId, int quantity, BigDecimal unitPrice) {}
    public record Operation(String requestDigest, String status, String failureCode) {}
    public record Result(String status, String failureCode) {}
}
