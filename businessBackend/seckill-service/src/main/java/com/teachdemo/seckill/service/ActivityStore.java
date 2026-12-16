package com.teachdemo.seckill.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.teachdemo.seckill.dto.ActivityData.*;
import com.teachdemo.seckill.dto.TransferData.*;
import com.teachdemo.seckill.entity.Rows.*;
import com.teachdemo.seckill.repository.ActivityRepository;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.context.ApplicationEventPublisher;
import com.teachdemo.seckill.dto.DisplayData.Changed;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import static com.teachdemo.seckill.dto.ActivityData.Status.*;
import static com.teachdemo.seckill.service.ActivityException.*;

@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
public class ActivityStore {
    private final ActivityRepository db;
    private final ObjectMapper json;

    private final ApplicationEventPublisher events;

    public ActivityStore(ActivityRepository db, ObjectMapper json, ApplicationEventPublisher events) {
        this.events = events;
        this.db = db;
        this.json = json;
    }

    private static LocalDateTime now() { return LocalDateTime.now(ZoneOffset.UTC); }

    private Activity load(long id, boolean lock) {
        var row = db.get(id, lock);
        if (row == null) throw new ActivityException(404, "ACTIVITY_NOT_FOUND", "活动不存在");
        return row;
    }

    // 调度可能晚于边界，展示和操作都按服务端的同一时刻计算。
    private static Status phase(Activity row, LocalDateTime clock) {
        if (row.status() != SCHEDULED && row.status() != ONGOING) return row.status();
        if (!clock.isBefore(row.endTime())) return ENDED;
        return clock.isBefore(row.startTime()) ? SCHEDULED : ONGOING;
    }

    private View view(Activity row, LocalDateTime clock) {
        var items = db.items(row.id());
        var status = phase(row, clock);
        if (status == ENDED && row.status() != ENDED) {
            items = items.stream().map(i -> new Item(i.productId(), i.productName(), i.seckillPrice(),
                i.totalStock(), 0, i.pendingReturnStock() + i.availableStock(), i.returnedStock(), 1)).toList();
        }
        return new View(row.id(), row.name(), row.description(), row.startTime().toInstant(ZoneOffset.UTC),
            row.endTime().toInstant(ZoneOffset.UTC), row.paymentTimeoutMinutes(), status, row.failureReason(), items);
    }

    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public View detail(long id) { return view(load(id, false), now()); }

    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Page list(String keyword, Status status, int page, int size) {
        if (page < 1 || size < 1 || size > 100) throw invalid("分页参数无效");
        var clock = now();
        String key = keyword == null || keyword.isBlank() ? null : keyword.trim();
        var rows = db.list(key, status, clock, size, (page-1L)*size);
        return new Page(rows.stream().map(row -> view(row, clock)).toList(), db.count(key,status,clock), page,size);
    }

    public View save(Long id, Draft draft, String user) {
        if (id != null && load(id, true).status() != DRAFT) throw conflict();
        if (draft.name() == null || draft.name().isBlank() || draft.name().trim().length() > 100
            || (draft.description() != null && draft.description().length() > 1000)
            || draft.paymentTimeoutMinutes() < 1 || draft.startTime() == null || draft.endTime() == null
            || draft.items() == null || draft.items().isEmpty() || draft.items().size() > 200)
            throw invalid("请检查活动名称、描述、时间、付款期限和商品数量");
        var start = LocalDateTime.ofInstant(draft.startTime().toInstant(), ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        var end = LocalDateTime.ofInstant(draft.endTime().toInstant(), ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        if (!start.isBefore(end) || start.getYear()<1000 || end.getYear()>9999) throw invalid("起止时间无效");
        var row = new Activity(id == null ? 0 : id, draft.name().trim(), Objects.toString(draft.description(), ""),
            start, end, draft.paymentTimeoutMinutes(), DRAFT, null, null);
        var sorted = new TreeMap<Long,Input>();
        for (var i : draft.items()) {
            if (i == null || i.productId() < 1 || i.totalStock() < 1 || i.seckillPrice() == null
                || i.seckillPrice().signum() <= 0 || i.seckillPrice().scale() > 2 || i.seckillPrice().scale() < -36
                || sorted.put(i.productId(), i) != null) throw invalid("商品重复或秒杀价、配额无效");
        }
        var items = sorted.values().stream().map(i -> {
            var product = validateProduct(i.productId(), i.seckillPrice());
            return new Item(i.productId(), product.name(), i.seckillPrice(), i.totalStock(),0,0,0,1);
        }).toList();
        if (id == null) {
            db.insert(row, user);
            id = db.insertedId();
        } else {
            db.edit(row);
            db.deleteItems(id);
        }
        db.insertItems(id, items);
        return view(load(id,false),now());
    }

    private Product validateProduct(long id, java.math.BigDecimal price) {
        var product = db.product(id);
        if (product == null || !Boolean.TRUE.equals(product.active()) || product.price() == null)
            throw new ActivityException(409,"PRODUCT_UNAVAILABLE","商品不存在或已下架：" + id);
        if (price.compareTo(product.price()) >= 0) throw invalid("秒杀价须低于普通售价：" + product.name());
        return product;
    }

    public void delete(long id) {
        if (load(id,true).status() != DRAFT) throw conflict();
        db.delete(id);
    }

    public String publish(long id) {
        var row = load(id,true);
        if (row.status() == PUBLISHING) return row.allocationNo();
        if (row.status() == ONGOING || row.status() == SCHEDULED) return null;
        if (row.status() != DRAFT) throw conflict();
        var items = db.items(id);
        if (items.isEmpty()) throw invalid("活动至少包含一种商品");
        // 明细按商品主键升序，取得对应商品行锁后再读最新已提交的活动。
        for (var i : items) validateProduct(i.productId(),i.seckillPrice());
        if (!row.endTime().isAfter(now())) throw invalid("活动已过结束时间");
        if (db.overlaps(row)) throw new ActivityException(409,"ACTIVITY_CONFLICT","商品参与的其他场次时间重叠");
        var lines = items.stream().map(i -> new Line(i.productId(),i.totalStock(),i.seckillPrice())).toList();
        String no = enqueue(id, new Batch("ALLOCATE",null,lines));
        db.state(id,PUBLISHING,no,null);
        return no;
    }

    private String enqueue(long id, Batch batch) {
        String no = "SK-" + UUID.randomUUID();
        try {
            db.enqueue(no,batch.originalNo(),id,batch.direction(),json.writeValueAsString(batch));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
        return no;
    }

    public String stop(long id, Status target) {
        var row = load(id,true);
        if (row.status() == target) return null;
        var actual = phase(row,now());
        if (target == CANCELLED ? actual != SCHEDULED : actual != ONGOING && actual != ENDED) throw conflict();
        return close(row,target);
    }

    public void expire(long id) {
        var row = load(id,true);
        if (row.status() != ENDED && phase(row,now()) == ENDED) close(row,ENDED);
    }

    private String close(Activity row, Status target) {
        db.state(row.id(),target,row.allocationNo(),null);
        events.publishEvent(new Changed(row.id(),false,false));
        // 只拿可售余量生成归还清单，不能把已占用或已售出部分按总配额加回。
        var lines = db.items(row.id()).stream().filter(i -> i.availableStock()>0)
            .map(i -> new Line(i.productId(),i.availableStock(),i.seckillPrice())).toList();
        if (lines.isEmpty()) return null;
        db.moveToPending(row.id());
        return enqueue(row.id(),new Batch("RETURN",row.allocationNo(),lines));
    }

    public Task claim(String no) { return db.claim(no)==1 ? db.task(no) : null; }

    public String confirm(Task task, Batch batch, Result result) {
        var row = load(task.activityId(),true);
        // 租约过期后，旧响应不能覆盖新一轮核查。
        if (db.finish(task.businessNo(),task.attempts(),result.status(),result.failureReason()) != 1) return null;
        boolean allocate = "ALLOCATE".equals(task.direction());
        if (!Objects.equals(row.allocationNo(),allocate ? task.businessNo() : batch.originalNo())) throw conflict();
        if ("REJECTED".equals(result.status())) {
            db.state(row.id(),allocate ? DRAFT : row.status(),allocate ? null : row.allocationNo(),result.failureReason());
            return null;
        }
        if (allocate) {
            if (row.status() != PUBLISHING) throw conflict();
            db.activate(row.id());
            var clock = now();
            if (!clock.isBefore(row.endTime())) return close(row,ENDED);
            db.state(row.id(),clock.isBefore(row.startTime()) ? SCHEDULED : ONGOING,row.allocationNo(),null);
            events.publishEvent(new Changed(row.id(),true,!clock.isBefore(row.startTime())));
        } else {
            for (var line : batch.lines()) {
                if (db.returned(row.id(),line.productId(),line.quantity()) != 1) throw conflict();
            }
        }
        return null;
    }
}
