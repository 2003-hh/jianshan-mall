package com.teachdemo.seckill.service;

import com.teachdemo.seckill.dto.DisplayData.*;
import com.teachdemo.seckill.repository.DisplayRepository;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.core.env.Environment;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.redisson.api.RedissonClient;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;

@Service
public class DisplayService {
    private static final Logger LOG = LoggerFactory.getLogger(DisplayService.class);
    private enum CacheMode { NONE, REDIS_ONLY, MULTI_LEVEL }
    private final CacheMode cacheMode;
    private final boolean warmInfo;
    private final InfoMetrics metrics;
    private final DisplayCache cache;
    private final DisplaySource source;
    private final DisplayRepository db;
    private final RedissonClient redis;
    private final ReservationStock stock;
    private final Duration ahead;
    private final Set<Long> invalidations = ConcurrentHashMap.newKeySet();
    private long cursor;

    DisplayService(InfoMetrics metrics, DisplayCache cache, DisplaySource source, DisplayRepository db, RedissonClient redis, ReservationStock stock,
                   @Value("${seckill.display.warm-minutes}") int minutes, Environment env) {
        // 只在启动时读取，非实验环境忽略所有策略覆盖。
        boolean experiment = Arrays.asList(env.getActiveProfiles()).contains("performance")
            && "true".equalsIgnoreCase(env.getProperty("seckill.experiment.enabled"));
        cacheMode = experiment ? CacheMode.valueOf(env.getProperty("seckill.experiment.cache-mode","MULTI_LEVEL"))
            : CacheMode.MULTI_LEVEL;
        warmInfo = !experiment || env.getProperty("seckill.experiment.info-warmup-enabled",Boolean.class,true);
        if (experiment) LOG.info("Info cache mode={}, warmup={}",cacheMode,warmInfo);
        this.metrics = metrics;
        this.cache = cache;
        this.source = source;
        this.db = db;
        this.redis = redis;
        this.stock = stock;
        ahead = Duration.ofMinutes(Math.max(1,minutes));
    }

    public Page list(int page, int size) {
        if (page < 1 || size < 1 || size > 100) throw ActivityException.invalid("分页参数无效");
        return cache.read(() -> page(page,size,true), () -> page(page,size,false));
    }

    private Page page(int page, int size, boolean shared) {
        Index index = shared ? cache.index(page,size,() -> source.index(page,size)) : source.index(page,size);
        var data = render(index.ids(),shared,false);
        return new Page(data.serverTime(),data.items(),index.total(),page,size);
    }

    public Detail detail(long id) {
        if (id < 1) throw missing();
        var data = cache.read(() -> render(List.of(id),true,true), () -> render(List.of(id),false,true));
        if (data.items().isEmpty()) throw missing();
        return new Detail(data.serverTime(),data.items().get(0));
    }

    private ActivityException missing() {
        return new ActivityException(404,"ACTIVITY_NOT_FOUND","活动不存在");
    }

    private record Data(Instant serverTime,List<Scene> items) {}

    private Data render(List<Long> ids, boolean shared, boolean detail) {
        if (ids.isEmpty()) return new Data(Instant.now(),List.of());
        var versions = shared ? cache.revisions(ids) : Map.<Long,String>of();
        var states = shared ? cache.load(versions,State.class,source::states) : source.states(ids);
        if (states.isEmpty()) return new Data(Instant.now(),List.of());
        CacheMode mode = detail ? cacheMode : CacheMode.MULTI_LEVEL;
        var info = shared && mode != CacheMode.NONE
            ? cache.info(versions,source,metrics.request,mode == CacheMode.MULTI_LEVEL)
            : source.details(ids,metrics.request);
        var keys = new ArrayList<String>();
        for (var state : states.values()) {
            if (active(state) || "ENDED".equals(state.status())) for (var b : state.balances()) keys.add(stockKey(b));
        }
        var balances = shared ? stock.balances(keys) : Map.<String,String>of();
        var now = Instant.now();
        List<Scene> scenes = new ArrayList<>();
        for (long id : ids) {
            State state = states.get(id);
            Info header = info.get(id);
            if (state == null || header == null) continue;
            String status = state.status();
            if ("CANCELLED".equals(status) && !detail) continue;
            if (active(state)) status = !now.isBefore(header.end()) ? "ENDED" :
                now.isBefore(header.start()) ? "SCHEDULED" : "ONGOING";
            var cards = new ArrayList<Card>();
            boolean inspected = false;
            if (!"CANCELLED".equals(status)) {
                var rows = state.balances().stream().collect(Collectors.toMap(Balance::productId,b -> b));
                for (Item item : header.items()) {
                    Balance b = rows.get(item.id());
                    Integer remaining = shared ? remaining(b,status,balances.get(stockKey(b))) : null;
                    if (!inspected && shared && remaining == null && "ONGOING".equals(status)) {
                        inspect(b);
                        inspected = true;
                    }
                    Integer progress = remaining == null ? null : (int)(100L*(b.quota()-remaining)/b.quota());
                    boolean soldOut = "ONGOING".equals(status) && Integer.valueOf(0).equals(remaining);
                    cards.add(new Card(item.id(),item.name(),item.image(),item.price(),item.deal(),item.limit(),progress,soldOut));
                }
            }
            scenes.add(new Scene(id,header.name(),header.description(),status,header.start(),header.end(),cards));
        }
        return new Data(now,scenes);
    }

    private static boolean active(State state) {
        return "ONGOING".equals(state.status()) || "SCHEDULED".equals(state.status());
    }

    private static String stockKey(Balance b) {
        return ReservationStock.key(b.id(),b.productId());
    }

    static Integer remaining(Balance b, String status, String cached) {
        // 归还只是未使用配额换了存放位置。不能按可售量归零推断全部抢完。
        if ("ENDED".equals(status) && cached==null && b.available()==0) return b.pending()+b.returned();
        if (cached == null) return "SCHEDULED".equals(status) ? b.available() : null;
        try {
            int value = Integer.parseInt(cached);
            return value >= 0 && value <= b.quota() ? value : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private void inspect(Balance b) {
        // 多实例仅由一个请求登记异常。开售后只核查数据库，不回填 Redis。
        if (redis.getBucket(DisplayCache.ROOT+"audit:"+b.id()).setIfAbsent("1",Duration.ofMinutes(1))) {
            var confirmed = source.states(List.of(b.id())).get(b.id());
            if (confirmed != null && active(confirmed))
                LOG.warn("秒杀活动 {} 商品 {} 缺少有效库存，已核查划拨状态，暂停显示余量",b.id(),b.productId());
        }
    }

    @TransactionalEventListener
    public void changed(Changed event) {
        try {
            cache.invalidate(List.of(event.id()),true);
            if (event.published()) warm(List.of(event.id()),event.immediate());
        } catch (RuntimeException ex) {
            invalidations.add(event.id());
            LOG.warn("活动 {} 展示更新将在后台重试 ({})",event.id(),ex.getClass().getSimpleName());
        }
    }

    public void productChanged(long productId) {
        var ids = db.related(productId);
        try {
            cache.invalidate(ids,false);
        } catch (RuntimeException ex) {
            invalidations.addAll(ids);
            throw DisplayCache.busy();
        }
    }

    @Scheduled(fixedDelayString="${seckill.display.warm-delay-ms}")
    public void preheat() {
        cache.read(() -> {
            cache.subscribe();
            var pending = invalidations.stream().limit(30).toList();
            if (!pending.isEmpty()) {
                cache.invalidate(pending,true);
                invalidations.removeAll(pending);
            }
            var ids = db.upcoming(cursor,(int)ahead.toMinutes());
            cursor = ids.size()<30 ? 0 : ids.get(ids.size()-1);
            if (!ids.isEmpty()) {
                try { warm(ids,false); }
                catch (ActivityException ex) { LOG.warn("秒杀预热稍后重试：{}",ex.code); }
            }
            return true;
        }, () -> false);
    }

    private void warm(List<Long> ids, boolean firstPublication) {
        var versions = cache.revisions(ids);
        var states = cache.load(versions,State.class,source::states);
        // 库存初始化仍需场次时间。禁用详情预热时不加载 Info，也不调用商品服务。
        record Times(Instant start, Instant end) {}
        var times = new HashMap<Long,Times>();
        if (warmInfo && cacheMode != CacheMode.NONE) {
            cache.info(versions,source,metrics.warmup,cacheMode == CacheMode.MULTI_LEVEL)
                .forEach((id,info) -> times.put(id,new Times(info.start(),info.end())));
        } else {
            for (var window : db.windows(ids)) {
                times.put(window.id(),new Times(window.start().toInstant(ZoneOffset.UTC),
                    window.end().toInstant(ZoneOffset.UTC)));
            }
        }

        for (long id : ids) {
            var state = states.get(id);
            var header = times.get(id);
            if (state == null || header == null || !active(state)) continue;
            Instant now = Instant.now();
            if (!now.isBefore(header.end()) || header.start().isAfter(now.plus(ahead))) continue;
            if (!firstPublication && !now.isBefore(header.start())) continue;
            // Redis 执行时再判一次截止点，防止慢查询或网络排队让预热跨过开售时刻。
            // 只有划拨刚确认且立即开售的场次拥有一次初始化机会，后台扫描永远不能补建已开售库存。
            var quotas=new LinkedHashMap<String,Integer>();
            for (var b : state.balances()) {
                if (b.available()==b.quota()) quotas.put(stockKey(b),b.quota());
            }
            if (!quotas.isEmpty()) stock.initializeOrClose(quotas,header.start(),header.end(),
                firstPublication ? header.end() : header.start());
        }
    }
}
