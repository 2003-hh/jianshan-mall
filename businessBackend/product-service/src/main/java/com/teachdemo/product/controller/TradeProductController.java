package com.teachdemo.product.controller;

import com.teachdemo.product.dto.TradeProductFact;
import com.teachdemo.product.repository.ProductRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
class TradeProductController {
    private final ProductRepository products;
    private final String token;

    TradeProductController(ProductRepository products, @Value("${TRADE_INTERNAL_TOKEN:}") String token) {
        this.products = products;
        this.token = token;
    }

    @PostMapping("/internal/trade/products")
    List<TradeProductFact> facts(@RequestBody List<Long> ids,
                                @RequestHeader(value = "X-Trade-Internal-Token", defaultValue = "") String presented) {
        if (token.isBlank() || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),
            presented.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
        if (ids.isEmpty() || ids.size() > 200 || ids.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var found = products.tradeFacts(ids).stream().collect(Collectors.toMap(TradeProductFact::productId, Function.identity()));
        return ids.stream().distinct().map(id -> {
            var fact = found.get(id);
            if (fact == null) return new TradeProductFact(id, null, null, null, null, null, "PRODUCT_NOT_FOUND");
            if ("PRODUCT_DELETED".equals(fact.unavailableReason())) {
                return new TradeProductFact(id, null, null, null, null, null, "PRODUCT_DELETED");
            }
            return fact;
        }).toList();
    }
}
