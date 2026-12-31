package com.teachdemo.seckill.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.teachdemo.seckill.dto.DisplayData.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;
import java.util.function.Supplier;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class DisplayCache {
    static final String ROOT = "jianshan:seckill:v1:";
    private static final String TOPIC = ROOT + "invalidate";
    private final RedissonClient redis;
    private final ObjectMapper json;
    private final Cache<String,Info> local;
    private final Semaphore permits;
    private volatile long offlineUntil;
    private volatile boolean subscribed;

    DisplayCache(RedissonClient redis, ObjectMapper json,
                 @Value("${seckill.display.local-capacity}") int capacity,
                 @Value("${seckill.display.local-seconds}") int seconds,
                 @Value("${seckill.display.fallback-concurrency}") int concurrency) {
        this.redis = redis;
        this.json = json;
        local = Caffeine.newBuilder().maximumSize(capacity).expireAfterWrite(Duration.ofSeconds(seconds)).build();
        permits = new Semaphore(concurrency);
    }

    // Redis 不可用时短暂熔断。回源路径不读取任何缓存库存。
    <T> T read(Supplier<T> normal, Supplier<T> fallback) {
        if (System.currentTimeMillis() >= offlineUntil) {
            try {
                return normal.get();
            } catch (RedisException ex) {
                offline();
            }
        }
        if (!permits.tryAcquire()) throw busy();
        try { return fallback.get(); }
        finally { permits.release(); }
    }

    private void offline() {
        if (System.currentTimeMillis() >= offlineUntil)
            LoggerFactory.getLogger(DisplayCache.class).warn("秒杀 Redis 暂不可用，限制展示回源，库存按未知处理");
        offlineUntil = System.currentTimeMillis() + 3000;
    }

    void subscribe() {
        if (!subscribed) {
            redis.getTopic(TOPIC).addListener(String.class,(channel,id) -> evict(id));
            subscribed = true;
        }
    }

    private void evict(String id) {
        local.asMap().keySet().removeIf(key -> key.startsWith(ROOT+"info:"+id+":"));
    }

    // 更换命名空间后，旧加载请求即使晚完成，也只能写入已失效的版本。
    void invalidate(List<Long> ids, boolean pages) {
        if (ids.isEmpty()) return;
        String revision = UUID.randomUUID().toString();
        var batch = redis.createBatch();
        if (pages) batch.getBucket(ROOT+"pages").setAsync(revision);
        for (long id : ids) {
            evict(Long.toString(id));
            batch.getBucket(ROOT+"revision:"+id).setAsync(revision);
            batch.getTopic(TOPIC).publishAsync(Long.toString(id));
        }
        batch.execute();
    }

    Map<String,String> get(Collection<String> keys) {
        return keys.isEmpty() ? Map.of() : redis.getBuckets().get(keys.toArray(String[]::new));
    }

    Index index(int page, int size, Supplier<Index> load) {
        String version = redis.<String>getBucket(ROOT+"pages").get();
        String key = ROOT+"page:"+version+":"+page+":"+size;
        String value = redis.<String>getBucket(key).get();
        if (value != null) return decode(value,Index.class);
        return locked(key, () -> {
            String second = redis.<String>getBucket(key).get();
            if (second != null) return decode(second,Index.class);
            var result = load.get();
            redis.getBucket(key).set(encode(result),ttl(result.ids().isEmpty() ? 3 : 20));
            return result;
        });
    }

    Map<Long,String> revisions(List<Long> ids) {
        var versions = get(ids.stream().map(id -> ROOT+"revision:"+id).toList());
        var result = new HashMap<Long,String>();
        ids.forEach(id -> result.put(id,versions.getOrDefault(ROOT+"revision:"+id,"0")));
        return result;
    }

    <T> Map<Long,T> load(Map<Long,String> versions, Class<T> type, Function<List<Long>,Map<Long,T>> source) {
        return load(versions,type,source,null,false);
    }

    Map<Long,Info> info(Map<Long,String> versions, DisplaySource source, InfoMetrics.Counts counts, boolean useLocal) {
        return load(versions,Info.class,ids -> source.details(ids,counts),counts,useLocal);
    }

    private <T> Map<Long,T> load(Map<Long,String> versions, Class<T> type,
                                  Function<List<Long>,Map<Long,T>> source, InfoMetrics.Counts counts, boolean useLocal) {
        boolean info = type == Info.class;
        String prefix = ROOT+(info ? "info:" : "state:");
        Map<Long,T> result = new HashMap<>();
        Map<Long,String> missing = new TreeMap<>();
        versions.forEach((id,version) -> {
            String key = prefix+id+":"+version;
            Info hit = useLocal ? local.getIfPresent(key) : null;
            if (hit == null) missing.put(id,key);
            else result.put(id,type.cast(hit));
        });
        if (useLocal) {
            counts.localLookup().increment(versions.size());
            counts.localHit().increment(result.size());
        }
        readShared(missing,result,type,counts);
        if (!missing.isEmpty()) {
            locked(missing.values().iterator().next(), () -> {
                readShared(missing,result,type,counts);
                if (missing.isEmpty()) return null;
                Map<Long,T> fetched = source.apply(List.copyOf(missing.keySet()));
                var batch = redis.createBatch();
                missing.forEach((id,key) -> {
                    T entry = fetched.get(id);
                    batch.getBucket(key).setAsync(entry == null ? "-" : encode(entry),
                        ttl(entry == null ? 3 : info ? 120 : 10));
                    if (entry != null) result.put(id,entry);
                });
                batch.execute();
                return null;
            });
        }
        if (useLocal) result.forEach((id,entry) -> local.asMap().putIfAbsent(prefix+id+":"+versions.get(id),(Info)entry));
        return result;
    }

    private <T> void readShared(Map<Long,String> missing, Map<Long,T> result, Class<T> type, InfoMetrics.Counts counts) {
        // 首次读取和持锁后的复查都按请求的键数统计，空值占位也表示 Redis 命中。
        if (counts != null) counts.redisRead().increment(missing.size());
        var values = get(missing.values());
        if (counts != null) counts.redisHit().increment(values.size());
        missing.entrySet().removeIf(pair -> {
            String value = values.get(pair.getValue());
            if (value == null) return false;
            if (!"-".equals(value)) result.put(pair.getKey(),decode(value,type));
            return true;
        });
    }

    private <T> T locked(String key, Supplier<T> load) {
        var lock = redis.getLock(key+":lock");
        try {
            if (!lock.tryLock(2,TimeUnit.SECONDS)) throw busy();
            try { return load.get(); }
            finally { lock.unlock(); }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw busy();
        }
    }

    static ActivityException busy() {
        return new ActivityException(503,"DISPLAY_UNAVAILABLE","活动资料暂不可用，请稍后刷新");
    }

    private Duration ttl(int base) {
        return Duration.ofSeconds(base+ThreadLocalRandom.current().nextInt(1+base/4));
    }

    private String encode(Object data) {
        try { return json.writeValueAsString(data); }
        catch (JsonProcessingException ex) { throw busy(); }
    }

    private <T> T decode(String data,Class<T> type) {
        try { return json.readValue(data,type); }
        catch (JsonProcessingException ex) { throw busy(); }
    }
}
