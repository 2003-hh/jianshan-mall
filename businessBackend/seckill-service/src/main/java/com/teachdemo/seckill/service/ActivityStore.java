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
    private final ReservationStock stock;
    static final String UNSETTLED="库存余量待核实，暂停归还";

    private final ApplicationEventPublisher events;

    public ActivityStore(ActivityRepository db, ObjectMapper json, ApplicationEventPublisher events, ReservationStock stock) {
        this.stock = stock;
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
        String reason=row.failureReason();
        if (status==ONGOING || status==ENDED && (row.status()!=ENDED || UNSETTLED.equals(reason))) {
            var keys=items.stream().map(i -> ReservationStock.key(row.id(),i.productId())).toList();
            Map<String,String> balances;
            try { balances=stock.balances(keys); }
            catch (org.redisson.client.RedisException ex) { balances=Map.of(); }
            var live=new ArrayList<Item>();
            for (var item:items) {
                String value=balances.get(ReservationStock.key(row.id(),item.productId()));
                int left=0;
                try {
                    int n=Integer.parseInt(value);
                    if (n<0 || n>item.totalStock()) throw new NumberFormatException();
                    if (status==ONGOING) left=n;
                } catch (NumberFormatException ex) {
                    if (reason==null) reason="库存余量待核实";
                }
                live.add(new Item(item.productId(),item.productName(),item.seckillPrice(),item.totalStock(),
                    left,item.pendingReturnStock(),item.returnedStock(),item.limitPerUser()));
            }
            items=live;
        }
        return new View(row.id(), row.name(), row.description(), row.startTime().toInstant(ZoneOffset.UTC),
            row.endTime().toInstant(ZoneOffset.UTC), row.paymentTimeoutMinutes(), status, reason, items);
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
        if (row.status()==ENDED ? UNSETTLED.equals(row.failureReason()) : phase(row,now())==ENDED)
            close(row,ENDED);
    }

    private String close(Activity row, Status target) {
        db.expedite(row.id());
        var items=db.items(row.id());
        List<String> frozen=null;
        // 开售前取消和划拨确认时已过期都没有放行过买家。其余场次必须先冻结 Redis。
        if (target==ENDED && row.status()!=PUBLISHING) {
            var quotas=new LinkedHashMap<String,Integer>();
            for (var item:items) quotas.put(ReservationStock.key(row.id(),item.productId()),item.totalStock());
            try {
                frozen=stock.initializeOrClose(quotas,row.startTime().toInstant(ZoneOffset.UTC),
                    row.endTime().toInstant(ZoneOffset.UTC),null);
            } catch (org.redisson.client.RedisException ex) {
                frozen=List.of();
            }
            if (frozen.size()!=items.size()) {
                db.state(row.id(),target,row.allocationNo(),UNSETTLED);
                if (row.status()!=ENDED) events.publishEvent(new Changed(row.id(),false,false));
                return null;
            }
        }
        db.state(row.id(),target,row.allocationNo(),null);
        events.publishEvent(new Changed(row.id(),false,false));
        var lines=new ArrayList<Line>();
        for(int i=0;i<items.size();i++) {
            var item=items.get(i);
            int left=frozen==null ? item.availableStock() : Integer.parseInt(frozen.get(i));
            if (db.moveToPending(row.id(),item.productId(),left)!=1) throw conflict();
            if (left>0) lines.add(new Line(item.productId(),left,item.seckillPrice()));
        }
        if (lines.isEmpty()) return null;
        return enqueue(row.id(),new Batch("RETURN",row.allocationNo(),lines));
    }

    // 与关场保持相同锁顺序。第一次事务确认配额，第二次事务才解除 Redis 的同步标记。
    public boolean recoverReturn(String id) {
        var first=db.ticket(id);
        if (first==null) return false;
        var row=load(first.activityId(),true);
        var ticket=db.ticket(id);
        if (!db.ready(id)) return false;
        String key=ReservationStock.key(row.id(),ticket.productId());
        if ("SYNC".equals(ticket.releaseState())) {
            if (!stock.acknowledge(key,ticket.userId(),id) || db.transition(id,"SYNC","POOL")!=1)
                throw conflict();
            return false;
        }
        if (!"DUE".equals(ticket.releaseState())) return false;
        var until=db.cooldown(row.id(),ticket.productId(),ticket.userId());
        if (until!=null) stock.cool(key,ticket.userId(),until.toInstant(ZoneOffset.UTC));
        var item=db.items(row.id()).stream().filter(i -> i.productId()==ticket.productId()).findFirst().orElseThrow();
        String destination=stock.restore(key,ticket.userId(),id,phase(row,now())==ONGOING,
            row.endTime().toInstant(ZoneOffset.UTC),item.totalStock());
        if ("POOL".equals(destination)) {
            if (db.restoreQuota(row.id(),ticket.productId())!=1 || db.transition(id,"DUE","SYNC")!=1)
                throw conflict();
            return true;
        }
        if (!"NORMAL".equals(destination)) {
            db.postpone(id);
            return false;
        }
        if (db.transition(id,"DUE","REQUESTED")!=1) throw conflict();
        returnOne(id);
        return false;
    }

    // 关场、允许回补的退款以及旧任务沿用原普通库存幂等归还。
    public void returnOne(String id) {
        var ticket=db.ticket(id);
        if (ticket==null || !"REQUESTED".equals(ticket.releaseState())) return;
        var row=load(ticket.activityId(),true);
        var item=db.items(row.id()).stream().filter(i -> i.productId()==ticket.productId()).findFirst().orElseThrow();
        var no=enqueue(row.id(),new Batch("RETURN",row.allocationNo(),
            List.of(new Line(item.productId(),1,item.seckillPrice()))));
        if (db.queueReturn(id,no)!=1 || db.pendingOne(row.id(),item.productId())!=1) throw conflict();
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
            db.released(task.businessNo());
            for (var line : batch.lines()) {
                if (db.returned(row.id(),line.productId(),line.quantity()) != 1) throw conflict();
            }
        }
        return null;
    }
}
