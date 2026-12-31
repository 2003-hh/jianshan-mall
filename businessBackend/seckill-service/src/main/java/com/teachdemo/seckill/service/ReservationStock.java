package com.teachdemo.seckill.service;

import java.time.Instant;
import java.util.*;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Service;
import org.springframework.scheduling.annotation.Scheduled;
import org.redisson.client.RedisException;
import org.slf4j.LoggerFactory;

@Service
class ReservationStock {
    private static final String PREFIX = DisplayCache.ROOT+"stock:";
    private static final String INDEX = DisplayCache.ROOT+"pending";
    private final RedissonClient redis;

    ReservationStock(RedissonClient redis) { this.redis = redis; }

    static String key(long activity,long product) { return PREFIX+activity+":"+product; }

    private List<String> execute(String lua,List<String> keys,String... args) {
        return redis.getScript().eval(RScript.Mode.READ_WRITE,lua,RScript.ReturnType.MULTI,
            new ArrayList<Object>(keys),(Object[])args);
    }

    // 原地升级旧字符串，先构造临时 Hash，再替换原键。预热绝不重置已有 Hash。
    private static final String COMMON = """
        local t=redis.call('TIME')
        local now=t[1]*1000+math.floor(t[2]/1000)
        local function valid(n,q)
            return n and n:match('^%d+$') and tonumber(n)<=q
        end
        local function prepare(k,q,start,finish,create)
            local kind=redis.call('TYPE',k).ok
            if kind=='hash' then
                local h=redis.call('HMGET',k,'left','quota','start','end','pair','open')
                if h[2]==q and h[3]==start and h[4]==finish and h[5]==k
                   and (h[6]=='1' or h[6]=='0') and valid(h[1],tonumber(q)) then return h[1] end
                return nil
            end
            local n
            if kind=='string' then n=redis.call('GET',k)
            elseif kind=='none' and create then n=q end
            if not valid(n,tonumber(q)) then return nil end
            local tmp=k..':init'
            redis.call('DEL',tmp)
            redis.call('HSET',tmp,'left',n,'quota',q,'start',start,'end',finish,'pair',k,'open','1')
            redis.call('RENAME',tmp,k)
            return n
        end
        """;

    private static final String BATCH = COMMON + """
        local close=ARGV[1]=='close'
        local create=not close and now<tonumber(ARGV[1])
        local result={}
        for i,k in ipairs(KEYS) do
            local n=prepare(k,ARGV[i+3],ARGV[2],ARGV[3],create)
            if close and (not n or redis.call('HEXISTS',k,'sync')==1) then return {} end
            result[i]=n or ''
        end
        if close then
            for _,k in ipairs(KEYS) do redis.call('HSET',k,'open','0') end
        end
        return result
        """;

    List<String> initializeOrClose(Map<String,Integer> quotas,Instant start,Instant end,Instant cutoff) {
        var args=new ArrayList<String>();
        args.add(cutoff==null ? "close" : Long.toString(cutoff.toEpochMilli()));
        args.add(Long.toString(start.toEpochMilli()));
        args.add(Long.toString(end.toEpochMilli()));
        quotas.values().forEach(q -> args.add(q.toString()));
        return execute(BATCH,new ArrayList<>(quotas.keySet()),args.toArray(String[]::new));
    }

    Map<String,String> balances(List<String> keys) {
        if (keys.isEmpty()) return Map.of();
        var values=execute("""
            local out={}
            for i,k in ipairs(KEYS) do
                local kind=redis.call('TYPE',k).ok
                if kind=='string' then out[i]=redis.call('GET',k)
                elseif kind=='hash' then out[i]=redis.call('HGET',k,'left') or ''
                else out[i]='' end
            end
            return out
            """,keys);
        var result=new HashMap<String,String>();
        for(int i=0;i<keys.size();i++) if(!values.get(i).isEmpty()) result.put(keys.get(i),values.get(i));
        return result;
    }

    private static final String PURCHASE = COMMON + """
        local k,user=KEYS[1],ARGV[1]
        local kind=redis.call('TYPE',k).ok
        if user=='' or (kind~='none' and kind~='string' and kind~='hash') then return {'UNKNOWN'} end
        if #ARGV>1 and redis.call('EXISTS',k..':cool:'..user)==1 then return {'COOLDOWN'} end
        local field='buyer:'..user
        if kind=='hash' then
            local h=redis.call('HMGET',k,field,'left','quota')
            if h[1] then return {h[1],h[2] or '',h[3] or ''} end
            if #ARGV==1 then return {'NONE',h[2] or '',h[3] or ''} end
        end
        if #ARGV==1 then return {'NONE'} end
        local q,start,finish,id=ARGV[2],ARGV[3],ARGV[4],ARGV[5]
        if not tonumber(q) or tonumber(q)<1 or not tonumber(start) or not tonumber(finish)
            or id=='' or ARGV[6]~='1' or k~=ARGV[7] then return {'UNKNOWN'} end
        local left=prepare(k,q,start,finish,false)
        if not left or redis.call('HEXISTS',k,'sync')==1 then return {'UNKNOWN'} end
        if redis.call('HGET',k,'open')~='1' or now>=tonumber(finish) then return {'ENDED'} end
        if now<tonumber(start) then return {'EARLY'} end
        if tonumber(left)==0 then return {'EMPTY'} end
        local record='PENDING:'..id..':'..now
        local nextLeft=tonumber(left)-1
        redis.call('HSET',k,'left',nextLeft,field,record,'snapshot:'..id,ARGV[8])
        redis.pcall('ZADD',KEYS[2],'NX',now,k..':'..user..':'..id)
        return {record,tostring(nextLeft),q}
        """;

    List<String> lookup(String key,String user) {
        return execute(PURCHASE,List.of(key),user);
    }

    List<String> reserve(String key,String user,int quota,Instant start,Instant end,int limit,String snapshot) {
        return execute(PURCHASE,List.of(key,INDEX),user,Integer.toString(quota),
            Long.toString(start.toEpochMilli()),Long.toString(end.toEpochMilli()),
            UUID.randomUUID().toString(),Integer.toString(limit),key,snapshot);
    }

    private static final String RETURNS=DisplayCache.ROOT+"returns";

    void cool(String key,String user,Instant until) {
        execute(COMMON+"""
            if tonumber(ARGV[1])>now then redis.call('SET',KEYS[1],'1','PXAT',ARGV[1]) end
            return {}
            """,List.of(key+":cool:"+user),Long.toString(until.toEpochMilli()));
    }

    List<String> due(List<com.teachdemo.seckill.repository.ActivityRepository.Due> tasks) {
        var args=new ArrayList<String>();
        for (var job:tasks) {
            args.add(job.id());
            args.add(Long.toString(job.dueAt().toInstant(java.time.ZoneOffset.UTC).toEpochMilli()));
        }
        return execute(COMMON+"""
            for i=1,#ARGV,2 do redis.call('ZADD',KEYS[1],'LT',ARGV[i+1],ARGV[i]) end
            local ids=redis.call('ZRANGEBYSCORE',KEYS[1],'-inf',now,'LIMIT',0,32)
            for _,id in ipairs(ids) do redis.call('ZREM',KEYS[1],id) end
            return ids
            """,List.of(RETURNS),args.toArray(String[]::new));
    }

    // 先查原凭证的最终去向。sync 存在期间禁止新扣减和关场结算，直到 MySQL 配额提交。
    String restore(String key,String user,String id,boolean active,Instant end,int quota) {
        return execute(COMMON+"""
            local k,id=KEYS[1],ARGV[2]
            if redis.call('TYPE',k).ok~='hash' then return {'UNKNOWN'} end
            local mark='returned:'..id
            local prior=redis.call('HGET',k,mark)
            if prior then
                if prior=='POOL' and redis.call('HGET',k,'sync')~=id then return {'UNKNOWN'} end
                return {prior}
            end
            local h=redis.call('HMGET',k,'buyer:'..ARGV[1],'sync','open','end','left','quota','pair')
            if not h[1] or h[2] or h[4]~=ARGV[4] or h[6]~=ARGV[5] or h[7]~=k
                or not valid(h[5],tonumber(h[6])) or tonumber(h[5])>=tonumber(h[6]) then return {'UNKNOWN'} end
            local state,owner=h[1]:match('^([^:]+):([^:]+):')
            if owner~=id or (state~='PENDING' and state~='CREATED' and state~='FAILED') then return {'UNKNOWN'} end
            if h[3]~='0' and h[3]~='1' then return {'UNKNOWN'} end
            if ARGV[3]=='0' or now>=tonumber(h[4]) or h[3]=='0' then
                redis.call('HSET',k,mark,'NORMAL')
                return {'NORMAL'}
            end
            redis.call('HSET',k,'left',tonumber(h[5])+1,mark,'POOL','sync',id)
            return {'POOL'}
            """,List.of(key),user,id,active?"1":"0",Long.toString(end.toEpochMilli()),Integer.toString(quota)).get(0);
    }

    boolean acknowledge(String key,String user,String id) {
        return !execute("""
            local k,id=KEYS[1],ARGV[2]
            if redis.call('HGET',k,'returned:'..id)~='POOL' then return {} end
            if redis.call('HGET',k,'sync')==id then
                local field='buyer:'..ARGV[1]
                local current=redis.call('HGET',k,field)
                if not current or current:match('^[^:]+:([^:]+):')~=id then return {} end
                redis.call('HDEL',k,'sync',field,'snapshot:'..id)
            end
            return {'OK'}
            """,List.of(key),user,id).isEmpty();
    }

    // 领取时只后移可见时间。进程退出或确认丢失后，同一凭证重新可见。
    static final int CLAIM_SIZE = 32;

    List<String> claim() {
        return execute(COMMON+"""
            local jobs=redis.call('ZRANGEBYSCORE',KEYS[1],'-inf',now,'LIMIT',0,ARGV[1])
            for _,job in ipairs(jobs) do redis.call('ZADD',KEYS[1],now+10000,job) end
            return jobs
            """,List.of(INDEX),Integer.toString(CLAIM_SIZE));
    }

    List<String> snapshot(String key,String user,String id) {
        return execute("""
            local a=redis.call('HMGET',KEYS[1],'buyer:'..ARGV[1],'snapshot:'..ARGV[2])
            if not a[1] or not a[1]:find('PENDING:'..ARGV[2]..':',1,true) then return {} end
            return {a[2] or ''}
            """,List.of(key),user,id);
    }

    boolean confirmed(String key,String id) {
        return redis.getBucket(key+":confirmed:"+id).isExists();
    }

    void markConfirmed(String key,String id) {
        redis.getBucket(key+":confirmed:"+id).set("1",java.time.Duration.ofMinutes(2));
    }

    void finish(String member,String key,String user,String id,String outcome) {
        execute("""
            local field='buyer:'..ARGV[2]
            local current=redis.call('HGET',KEYS[1],field)
            if ARGV[4]~='' and current and current:find('PENDING:'..ARGV[3]..':',1,true)==1 then
                redis.call('HSET',KEYS[1],field,ARGV[4])
                redis.call('HDEL',KEYS[1],'snapshot:'..ARGV[3])
            end
            redis.call('ZREM',KEYS[2],ARGV[1])
            return {}
            """,List.of(key,INDEX),member,user,id,outcome);
    }

    // 不依赖 ZSet 发现待建单凭证，结束后的场次也参与巡检。NX 保留已有任务的调度时间。
    private final Deque<String> pendingKeys=new ArrayDeque<>();
    private String scan="0", fields="0";

    @Scheduled(fixedDelayString="${seckill.index-repair-ms:15000}")
    public void repair() {
        try {
            if (pendingKeys.isEmpty()) {
                var page=execute("""
                    local r=redis.call('SCAN',ARGV[1],'MATCH',ARGV[2],'COUNT',100)
                    local out={r[1]}
                    for _,k in ipairs(r[2]) do
                        if redis.call('TYPE',k).ok=='hash' and redis.call('HLEN',k)>6 then
                            table.insert(out,k)
                        end
                    end
                    return out
                    """,List.of(),scan,PREFIX+"*");
                scan=page.get(0);
                pendingKeys.addAll(page.subList(1,page.size()));
            }
            for(int i=0;i<8 && !pendingKeys.isEmpty();i++) {
                var page=execute("""
                    local k=KEYS[1]
                    if redis.call('TYPE',k).ok~='hash' then return {'0'} end
                    local r=redis.call('HSCAN',k,ARGV[1],'MATCH','buyer:*','COUNT',100)
                    for i=1,#r[2],2 do
                        local id,when=r[2][i+1]:match('^PENDING:([^:]+):(%d+)$')
                        if id and redis.call('HEXISTS',k,'snapshot:'..id)==1 then
                            redis.call('ZADD',KEYS[2],'NX',when,k..':'..r[2][i]:sub(7)..':'..id)
                        end
                    end
                    return {r[1]}
                    """,List.of(pendingKeys.getFirst(),INDEX),fields);
                fields=page.get(0);
                if ("0".equals(fields)) pendingKeys.removeFirst();
            }
        } catch (RedisException ex) {
            LoggerFactory.getLogger(getClass()).warn("秒杀待建单索引稍后重试 ({})",ex.getClass().getSimpleName());
        }
    }
}
