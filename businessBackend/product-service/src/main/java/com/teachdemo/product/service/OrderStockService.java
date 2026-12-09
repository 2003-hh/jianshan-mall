package com.teachdemo.product.service;

import com.teachdemo.product.dto.StockData.*;
import com.teachdemo.product.dto.TradeProductFact;
import com.teachdemo.product.repository.OrderStockRepository;
import com.teachdemo.product.repository.ProductRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderStockService {
    private final OrderStockRepository ledger;
    private final ProductRepository products;

    OrderStockService(OrderStockRepository ledger, ProductRepository products) {
        this.ledger = ledger;
        this.products = products;
    }

    @Transactional
    public Result reserve(String orderNo, List<Line> request) {
        List<Line> lines = normalize(orderNo, request);
        String digest = digest(lines);
        Operation current = claim(orderNo, digest);
        if (!"INIT".equals(current.status())) return result(current);
        var ids = lines.stream().map(Line::productId).toList();
        var locked = products.lockTradeFacts(ids).stream()
            .collect(Collectors.toMap(TradeProductFact::productId, Function.identity()));
        for (Line line : lines) {
            TradeProductFact fact = locked.get(line.productId());
            String reason = rejection(fact, line);
            if (reason != null) {
                ledger.insertLines(orderNo, digest, lines, "REJECTED");
                ledger.finish(orderNo, "REJECTED", reason);
                return new Result("REJECTED", reason);
            }
        }
        for (Line line : lines) changeStock(line, -line.quantity());
        ledger.insertLines(orderNo, digest, lines, "RESERVED");
        ledger.finish(orderNo, "RESERVED", null);
        return new Result("RESERVED", null);
    }

    @Transactional
    public Result release(String orderNo, List<Line> request) {
        List<Line> lines = normalize(orderNo, request);
        String digest = digest(lines);
        Operation current = claim(orderNo, digest);
        if ("RELEASED".equals(current.status())) return result(current);
        if ("RESERVED".equals(current.status())) {
            for (Line line : lines) changeStock(line, line.quantity());
        } else if ("INIT".equals(current.status())) {
            ledger.insertLines(orderNo, digest, lines, "RELEASED");
        }
        ledger.finish(orderNo, "RELEASED", null);
        return new Result("RELEASED", null);
    }

    public Result status(String orderNo) {
        checkOrderNo(orderNo);
        Operation current = ledger.find(orderNo);
        if (current == null) throw new ProductException(HttpStatus.NOT_FOUND, "STOCK_OPERATION_NOT_FOUND", "库存记录不存在");
        return result(current);
    }

    private Operation claim(String orderNo, String digest) {
        // Product ID zero is an order-level lock even when concurrent requests disagree on their first SKU.
        ledger.ensureAnchor(orderNo, digest);
        Operation current = ledger.lock(orderNo);
        if (!digest.equals(current.requestDigest())) {
            throw new ProductException(HttpStatus.CONFLICT, "STOCK_REQUEST_CONFLICT", "订单号已关联另一组库存明细");
        }
        return current;
    }

    private void changeStock(Line line, int delta) {
        if (ledger.changeStock(line.productId(), delta) != 1) {
            throw new IllegalStateException("Missing product in order stock ledger");
        }
    }

    private static String rejection(TradeProductFact fact, Line line) {
        if (fact == null || fact.price() == null || (fact.unavailableReason() != null
            && !"SOLD_OUT".equals(fact.unavailableReason()))) return "PRODUCT_UNAVAILABLE";
        if (fact.price().compareTo(line.unitPrice()) != 0) return "PRICE_CHANGED";
        return fact.stock() < line.quantity() ? "INSUFFICIENT_STOCK" : null;
    }

    private static Result result(Operation operation) {
        return new Result(operation.status(), operation.failureCode());
    }

    private static List<Line> normalize(String orderNo, List<Line> request) {
        checkOrderNo(orderNo);
        if (request == null || request.isEmpty() || request.stream().anyMatch(line -> line == null
            || line.productId() <= 0 || line.quantity() < 1 || line.quantity() > 99 || line.unitPrice() == null
            || line.unitPrice().signum() <= 0 || line.unitPrice().scale() > 2
            || (long) line.unitPrice().precision() - line.unitPrice().scale() > 36)) {
            throw ProductException.invalid("库存明细无效");
        }
        if (request.stream().map(Line::productId).distinct().count() != request.size()) {
            throw ProductException.invalid("库存明细商品重复");
        }
        return request.stream().sorted(Comparator.comparingLong(Line::productId)).toList();
    }

    private static void checkOrderNo(String orderNo) {
        if (!orderNo.matches("JM-[0-9a-f]{32}")) throw ProductException.invalid("订单号无效");
    }

    private static String digest(List<Line> lines) {
        String value = lines.stream()
            .map(line -> line.productId() + ":" + line.quantity() + ":" + line.unitPrice().setScale(2).toPlainString())
            .collect(Collectors.joining("|"));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
