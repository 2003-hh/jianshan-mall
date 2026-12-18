package com.teachdemo.seckill.service;

import com.teachdemo.seckill.repository.ActivityRepository;
import com.teachdemo.seckill.repository.ActivityRepository.Eligibility;
import com.teachdemo.seckill.integration.InternalClient.Address;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

@Service
public class PurchaseEligibility {
    // 以 Redis 时钟统一各实例的补充时间，保留未满一个额度的小数部分。
    private static final String USER_BUCKET = """
        local clock = redis.call('TIME')
        local now = clock[1] * 1000 + math.floor(clock[2] / 1000)
        local capacity, rate = tonumber(ARGV[1]), tonumber(ARGV[2])
        local previous = redis.call('HMGET', KEYS[1], 'tokens', 'last')
        local tokens = tonumber(previous[1]) or capacity
        local last = tonumber(previous[2]) or now
        now = math.max(now, last)
        tokens = math.min(capacity, tokens + (now - last) * rate / 1000)
        local accepted = 0
        if tokens >= 1 then tokens = tokens - 1; accepted = 1 end
        redis.call('HSET', KEYS[1], 'tokens', tostring(tokens), 'last', now)
        redis.call('PEXPIRE', KEYS[1], math.max(1000, math.ceil(1000 * capacity / rate)))
        return accepted
        """;

    private final ActivityRepository activities;
    private final RedissonClient redis;
    private final ReservationStock stock;
    private final ObjectMapper json;
    record Snapshot(Address address,String code,String name,String imageUrl,String price,int minutes) {}
    private final int capacity;
    private final double rate;

    PurchaseEligibility(ActivityRepository activities, RedissonClient redis, ReservationStock stock,ObjectMapper json,
                        @Value("${seckill.user-limit.capacity}") int capacity,
                        @Value("${seckill.user-limit.rate}") double rate) {
        if (capacity < 1 || !Double.isFinite(rate) || rate <= 0) throw new IllegalArgumentException("Invalid account limit");
        this.activities = activities;
        this.redis = redis;
        this.stock = stock;
        this.json=json;
        this.capacity = capacity;
        this.rate = rate;
    }

    public record Result(String status,String recordId,String orderNo,Integer progressPercent,boolean soldOut,
                         Instant cooldownUntil,Instant serverTime) {
        Result(String status,String recordId,String orderNo,Integer progress,boolean soldOut) {
            this(status,recordId,orderNo,progress,soldOut,null,Instant.now());
        }
    }

    private Result result(List<String> values) {
        String value=values.get(0);
        switch (value) {
            case "COOLDOWN" -> throw denied("PURCHASE_COOLDOWN","本场该商品正在冷却，请稍后再试");
            case "EMPTY" -> throw denied("SOLD_OUT","商品已抢光");
            case "ENDED" -> throw denied("ACTIVITY_ENDED","活动已结束");
            case "EARLY" -> throw denied("ACTIVITY_NOT_STARTED","活动尚未开始");
            case "UNKNOWN" -> throw unavailable();
        }
        Integer progress=null;
        if (values.size()==3 && values.get(1).matches("[0-9]{1,10}") && values.get(2).matches("[0-9]{1,10}")) {
            long left=Long.parseLong(values.get(1)), total=Long.parseLong(values.get(2));
            if (total>0 && left<=total) progress=(int)(100*(total-left)/total);
        }
        if ("NONE".equals(value)) return new Result("NONE",null,null,progress,Integer.valueOf(100).equals(progress));
        String[] parts=value.split(":");
        if (parts.length!=3 || !List.of("PENDING","CREATED","FAILED").contains(parts[0])) throw unavailable();
        return new Result(parts[0],parts[1],"CREATED".equals(parts[0]) ? parts[2] : null,progress,Integer.valueOf(100).equals(progress));
    }

    public Result query(String user,long activityId,long productId) {
        try {
            String key=ReservationStock.key(activityId,productId);
            var current=result(stock.lookup(key,user));
            var until=activities.cooldown(activityId,productId,user);
            if (until!=null) {
                Instant deadline=until.toInstant(ZoneOffset.UTC);
                stock.cool(key,user,deadline);
                return new Result("COOLDOWN",null,null,current.progressPercent(),current.soldOut(),deadline,Instant.now());
            }
            if ("NONE".equals(current.status())) return current;
            // 交易事务可能已提交，但索引任务尚未回写 Redis。
            var ticket=activities.ticket(current.recordId());
            if (ticket!=null && "DONE".equals(ticket.releaseState()) && ticket.releaseReason()!=null
                    && !"REFUND".equals(ticket.releaseReason()) && user.equals(ticket.userId())
                    && ticket.activityId()==activityId && ticket.productId()==productId)
                return new Result("NONE",null,null,current.progressPercent(),current.soldOut());
            if (ticket!=null && ticket.activityId()==activityId && ticket.productId()==productId
                    && user.equals(ticket.userId()) && List.of("CREATED","FAILED").contains(ticket.status()))
                return new Result(ticket.status(),current.recordId(),ticket.orderNo(),current.progressPercent(),current.soldOut());
            return current;
        } catch (RedisException | DataAccessException ex) { throw unavailable(); }
    }

    // 活动共享锁允许不同买家并行，关场排他锁必须等已进入的请求完成。
    @org.springframework.transaction.annotation.Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public Result purchase(String user,long activityId,long productId,Address address) {
        try {
            takeQuota(user);
            var row=activities.eligibility(activityId,productId);
            var prior=query(user,activityId,productId);
            if ("COOLDOWN".equals(prior.status()))
                throw denied("PURCHASE_COOLDOWN","本场该商品正在冷却，请稍后再试");
            if (!"NONE".equals(prior.status())) return prior;
            checkActivity(row);
            checkProduct(row);
            if (address==null || !address.primary()) throw denied("DEFAULT_ADDRESS_REQUIRED","请先设置默认收货地址");
            String snapshot=json.writeValueAsString(new Snapshot(address,row.code(),row.name(),row.imageUrl(),
                row.price().toPlainString(),row.minutes()));
            return result(stock.reserve(ReservationStock.key(activityId,productId),user,row.quota(),
                row.startTime().toInstant(ZoneOffset.UTC),row.endTime().toInstant(ZoneOffset.UTC),row.purchaseLimit(),snapshot));
        } catch (RedisException | DataAccessException | com.fasterxml.jackson.core.JsonProcessingException ex) {
            throw unavailable();
        }
    }

    private void takeQuota(String user) {
        Long allowed = redis.getScript().eval(RScript.Mode.READ_WRITE, USER_BUCKET, RScript.ReturnType.INTEGER,
            List.of(DisplayCache.ROOT+"user-bucket:"+user), Integer.toString(capacity), Double.toString(rate));
        if (allowed == null) throw unavailable();
        if (allowed == 0) throw new ActivityException(429,"USER_RATE_LIMITED","操作过于频繁，请稍后重试");
    }

    private void checkActivity(Eligibility row) {
        if (row == null) throw denied("ACTIVITY_UNAVAILABLE","活动不存在或未发布");
        switch (row.status()) {
            case "CANCELLED" -> throw denied("ACTIVITY_CANCELLED","活动已取消");
            case "ENDED" -> throw denied("ACTIVITY_ENDED","活动已结束");
            case "SCHEDULED", "ONGOING" -> {
                if (row.allocated() != 1) throw unavailable();
            }
            default -> throw denied("ACTIVITY_UNAVAILABLE","活动不存在或未发布");
        }
        checkTime(row);
    }

    private void checkTime(Eligibility row) {
        var now = LocalDateTime.now(ZoneOffset.UTC);
        if (now.isBefore(row.startTime())) throw denied("ACTIVITY_NOT_STARTED","活动尚未开始");
        if (!now.isBefore(row.endTime())) throw denied("ACTIVITY_ENDED","活动已结束");
    }

    private void checkProduct(Eligibility row) {
        if (row.productId() == null) throw denied("PRODUCT_NOT_IN_ACTIVITY","该商品未参加本场活动");
        if (row.sellable() != 1) throw denied("PRODUCT_UNAVAILABLE","该商品当前不可抢购");
        if (!Integer.valueOf(1).equals(row.purchaseLimit())) throw unavailable();
    }

    private static ActivityException denied(String code,String reason) {
        return new ActivityException(409,code,reason);
    }

    private static ActivityException unavailable() {
        return new ActivityException(503,"ELIGIBILITY_UNAVAILABLE","库存或资格暂时无法确认，请稍后重试");
    }
}
