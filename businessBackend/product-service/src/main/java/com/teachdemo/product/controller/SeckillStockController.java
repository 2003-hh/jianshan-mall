package com.teachdemo.product.controller;

import com.teachdemo.product.dto.TransferData.*;
import com.teachdemo.product.service.SeckillStockService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/internal/seckill/stock/{no}")
class SeckillStockController {
    private final SeckillStockService stock;
    private final String token;

    SeckillStockController(SeckillStockService stock, @Value("${SECKILL_INTERNAL_TOKEN:${TRADE_INTERNAL_TOKEN:}}") String token) {
        this.stock = stock;
        this.token = token;
    }

    @ModelAttribute
    void authenticate(@RequestHeader(value="X-Seckill-Token", defaultValue="") String presented) {
        if (token.isBlank() || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),
            presented.getBytes(StandardCharsets.UTF_8))) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }

    @GetMapping
    Result result(@PathVariable String no) { return stock.find(no); }

    @PostMapping("/allocate")
    Result allocate(@PathVariable String no, @RequestBody Batch batch) { return stock.apply(no, "ALLOCATE", batch); }

    @PostMapping("/return")
    Result restore(@PathVariable String no, @RequestBody Batch batch) { return stock.apply(no, "RETURN", batch); }
}
