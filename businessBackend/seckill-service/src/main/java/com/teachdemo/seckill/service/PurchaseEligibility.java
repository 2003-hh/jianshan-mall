package com.teachdemo.seckill.service;

import com.teachdemo.seckill.repository.ActivityRepository;
import com.teachdemo.seckill.repository.ActivityRepository.Eligibility;
import java.time.LocalDateTime;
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
    private final int capacity;
    private final double rate;

    PurchaseEligibility(ActivityRepository activities, RedissonClient redis,
                        @Value("${seckill.user-limit.capacity}") int capacity,
                        @Value("${seckill.user-limit.rate}") double rate) {
        if (capacity < 1 || !Double.isFinite(rate) || rate <= 0) throw new IllegalArgumentException("Invalid account limit");
        this.activities = activities;
        this.redis = redis;
        this.capacity = capacity;
        this.rate = rate;
    }

    public void check(String user, long activityId, long productId) {
        try {
            // 依次短路：账号额度、发布与时间、场次商品、个人限购、可售库存。
            takeQuota(user);
            var row = activities.eligibility(activityId,productId);
            checkActivity(row);
            checkProduct(row);
            String pair = activityId + ":" + productId;
            checkLimit(pair,user);
            checkStock(pair,row);
            checkTime(row);
        } catch (RedisException | DataAccessException ex) {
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

    private void checkLimit(String pair, String user) {
        // 第 4 步将与预扣原子写入同一限购键。本步只读，ELIGIBLE 不消耗限购名额。
        if (redis.getBucket(DisplayCache.ROOT+"purchase:"+pair+":"+user).isExists())
            throw denied("ALREADY_PURCHASED","已参与本场该商品抢购，请查看原结果");
    }

    private void checkStock(String pair, Eligibility row) {
        String value = redis.<String>getBucket(DisplayCache.ROOT+"stock:"+pair).get();
        if (value == null || !value.matches("[0-9]{1,10}")) throw unavailable();
        long left = Long.parseLong(value);
        if (left > row.quota() || left > row.available()) throw unavailable();
        if (left == 0) throw denied("SOLD_OUT","商品已抢光");
    }

    private static ActivityException denied(String code,String reason) {
        return new ActivityException(409,code,reason);
    }

    private static ActivityException unavailable() {
        return new ActivityException(503,"ELIGIBILITY_UNAVAILABLE","库存或资格暂时无法确认，请稍后重试");
    }
}
