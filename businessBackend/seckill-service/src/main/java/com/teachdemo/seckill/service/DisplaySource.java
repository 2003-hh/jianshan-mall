package com.teachdemo.seckill.service;

import com.teachdemo.seckill.dto.DisplayData.*;
import com.teachdemo.seckill.integration.InternalClient;
import com.teachdemo.seckill.repository.DisplayRepository;
import java.time.ZoneOffset;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DisplaySource {
    private final DisplayRepository db;
    private final InternalClient product;

    DisplaySource(DisplayRepository db, InternalClient product) {
        this.db = db;
        this.product = product;
    }

    @Transactional(readOnly=true)
    public Index index(int page, int size) {
        return new Index(db.page((page-1L)*size,size),db.count());
    }

    public Map<Long,State> states(List<Long> ids) {
        var grouped = db.balances(ids).stream().collect(Collectors.groupingBy(Balance::id));
        Map<Long,State> result = new HashMap<>();
        grouped.forEach((id, rows) -> result.put(id,new State(rows.get(0).status(),rows)));
        return result;
    }

    public Map<Long,Info> details(List<Long> ids, InfoMetrics.Counts counts) {
        counts.origin().increment();
        var rows = db.rows(ids);
        var products = rows.stream().map(Row::productId).distinct().toList();
        Map<Long,Fact> facts = new HashMap<>();
        for (int i=0; i<products.size(); i+=200) {
            counts.productCall().increment();
            for (var fact : product.facts(products.subList(i, Math.min(i+200,products.size()))))
                facts.put(fact.productId(),fact);
        }
        Map<Long,Info> result = new HashMap<>();
        rows.stream().collect(Collectors.groupingBy(Row::id)).forEach((id,group) -> {
            var head = group.get(0);
            var items = group.stream().map(row -> {
                var fact = facts.get(row.productId());
                return new Item(row.productId(),fact == null || fact.name()==null ? row.productName() : fact.name(),
                    fact == null ? null : fact.imageUrl(),fact == null || fact.price()==null ? null : fact.price().setScale(2).toPlainString(),
                    row.price().setScale(2).toPlainString(),row.limit());
            }).toList();
            result.put(id,new Info(id,head.name(),head.description(),head.start().toInstant(ZoneOffset.UTC),
                head.end().toInstant(ZoneOffset.UTC),items));
        });
        return result;
    }
}
