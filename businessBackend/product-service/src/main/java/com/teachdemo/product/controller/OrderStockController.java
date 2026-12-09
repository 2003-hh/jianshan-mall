package com.teachdemo.product.controller;

import com.teachdemo.product.dto.StockData.*;
import com.teachdemo.product.service.OrderStockService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/internal/trade/stock/{orderNo}")
class OrderStockController {
    private final OrderStockService stock;
    private final String token;

    OrderStockController(OrderStockService stock, @Value("${TRADE_INTERNAL_TOKEN:}") String token) {
        this.stock = stock;
        this.token = token;
    }

    @PostMapping("/reserve")
    Result reserve(@PathVariable String orderNo, @RequestBody List<Line> lines,
                   @RequestHeader(value = "X-Trade-Internal-Token", defaultValue = "") String presented) {
        requireToken(presented);
        return stock.reserve(orderNo, lines);
    }

    @PostMapping("/release")
    Result release(@PathVariable String orderNo, @RequestBody List<Line> lines,
                   @RequestHeader(value = "X-Trade-Internal-Token", defaultValue = "") String presented) {
        requireToken(presented);
        return stock.release(orderNo, lines);
    }

    @GetMapping
    Result status(@PathVariable String orderNo,
                  @RequestHeader(value = "X-Trade-Internal-Token", defaultValue = "") String presented) {
        requireToken(presented);
        return stock.status(orderNo);
    }

    private void requireToken(String presented) {
        if (token.isBlank() || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),
            presented.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
    }
}
