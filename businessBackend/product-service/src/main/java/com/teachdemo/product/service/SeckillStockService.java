package com.teachdemo.product.service;

import com.teachdemo.product.dto.TransferData.*;
import com.teachdemo.product.repository.ProductRepository;
import com.teachdemo.product.repository.SeckillStockRepository;
import java.util.Comparator;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SeckillStockService {
    private final ProductRepository products;
    private final SeckillStockRepository ledger;

    public SeckillStockService(ProductRepository products, SeckillStockRepository ledger) {
        this.products = products;
        this.ledger = ledger;
    }

    public Result find(String no) {
        var result = ledger.find(no);
        return result == null ? new Result(no, null, "NOT_FOUND", null) : result;
    }

    @Transactional
    public Result apply(String no, String direction, Batch input) {
        if (!validNo(no) || !direction.equals(input.direction()) || input.lines() == null
            || input.lines().isEmpty() || input.lines().size() > 200
            || ("RETURN".equals(direction) ? !validNo(input.originalNo()) || no.equals(input.originalNo())
                : input.originalNo() != null)) throw ProductException.invalid("划拨参数无效");
        for (var line : input.lines()) {
            if (line == null || line.productId() <= 0 || line.quantity() <= 0 || line.price() == null
                || line.price().signum() <= 0 || line.price().scale() > 2 || line.price().scale() < -36)
                throw ProductException.invalid("划拨明细无效");
        }
        var lines = input.lines().stream().sorted(Comparator.comparingLong(Line::productId)).toList();
        if (lines.stream().map(Line::productId).distinct().count() != lines.size())
            throw ProductException.invalid("商品重复");
        var batch = new Batch(direction, input.originalNo(), lines);
        String digest = batch.digest();
        ledger.anchor(no, batch, digest);
        var saved = ledger.lock(no);
        if (!digest.equals(saved.digest()))
            throw new ProductException(HttpStatus.CONFLICT, "TRANSFER_CONFLICT", "同一业务号的清单不一致");
        if (!"INIT".equals(saved.status())) return saved;

        // 先按主键顺序锁定并校验整个批次。明确拒绝也记账，使重放不能因补货而改变结果。
        String failure = check(batch);
        if (failure == null) {
            boolean allocate = "ALLOCATE".equals(direction);
            for (var line : lines) {
                if (!allocate && ledger.credit(batch.originalNo(), line.productId(), line.quantity()) != 1)
                    throw new IllegalStateException("Return balance changed");
                if (ledger.adjust(line.productId(), allocate ? -line.quantity() : line.quantity()) != 1)
                    throw new IllegalStateException("Stock adjustment failed");
            }
        }
        var result = new Result(no, digest, failure == null ? "SUCCESS" : "REJECTED", failure);
        ledger.recordLines(no, batch, result);
        ledger.finish(result);
        return result;
    }

    private String check(Batch batch) {
        for (var line : batch.lines()) {
            var rows = products.lockTradeFacts(List.of(line.productId()));
            if (rows.isEmpty() || rows.get(0).stock() == null) return "商品不存在或库存无效：" + line.productId();
            var row = rows.get(0);
            if ("ALLOCATE".equals(batch.direction())) {
                if (row.stock() < line.quantity()) return "库存不足：" + row.name();
                if (row.unavailableReason() != null) return "商品不可售：" + row.name();
                if (row.price() == null || row.price().compareTo(line.price()) <= 0)
                    return "秒杀价必须低于普通售价：" + row.name();
            } else {
                Integer balance = ledger.remaining(batch.originalNo(), line.productId());
                if (balance == null || balance < line.quantity()) return "归还超出原划拨量：" + line.productId();
                if (row.stock() > Integer.MAX_VALUE - line.quantity()) throw new IllegalStateException("Stock overflow");
            }
        }
        return null;
    }

    private static boolean validNo(String no) {
        return no != null && no.matches("[A-Za-z0-9_-]{1,64}");
    }
}
