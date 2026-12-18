package com.teachdemo.seckill.service;

import com.teachdemo.seckill.repository.ReminderRepository;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.redisson.api.RedissonClient;
import org.redisson.api.RScript;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.slf4j.LoggerFactory;

@Component
class ReminderWorker {
    private static final String KEY=DisplayCache.ROOT+"reminders";
    private final RedissonClient redis;
    private final ReminderRepository db;
    private final ReminderService service;
    private long cursor;

    ReminderWorker(RedissonClient redis,ReminderRepository db,ReminderService service) {
        this.redis=redis;
        this.db=db;
        this.service=service;
    }

    // 场次级成员，丢失后按未送达买家补建。取消会移除两个开抢任务。
    @Scheduled(fixedDelay=3000)
    public void schedule() {
        var scenes=db.scenes(cursor);
        if (!scenes.isEmpty()) {
            var args=new ArrayList<String>();
            for (var row:scenes) {
                args.add(Long.toString(row.id()));
                args.add(Long.toString(row.startTime().toInstant(ZoneOffset.UTC).toEpochMilli()));
                args.add(row.status());
                args.add(row.early()?"1":"0");
            }
            redis.getScript().eval(RScript.Mode.READ_WRITE,"""
                local t=redis.call('TIME')
                local now=t[1]*1000+math.floor(t[2]/1000)
                for i=1,#ARGV,4 do
                    local id,start=ARGV[i],tonumber(ARGV[i+1])
                    local early,opening=id..':BEFORE_START',id..':STARTED'
                    if ARGV[i+2]=='CANCELLED' then
                        redis.call('ZREM',KEYS[1],early,opening)
                        redis.call('ZADD',KEYS[1],'NX',now,id..':CANCELLED')
                    else
                        if now<start and ARGV[i+3]=="1" then redis.call('ZADD',KEYS[1],'NX',start-300000,early) end
                        redis.call('ZADD',KEYS[1],'NX',start,opening)
                    end
                end
                return 1
                """,RScript.ReturnType.INTEGER,List.of(KEY),args.toArray());
        }
        cursor=scenes.size()<100 ? 0 : scenes.get(scenes.size()-1).id();
    }

    @Scheduled(fixedDelay=1000)
    public void deliver() {
        List<String> jobs=redis.getScript().eval(RScript.Mode.READ_WRITE,"""
            local now=redis.call('TIME')
            local jobs=redis.call('ZRANGEBYSCORE',KEYS[1],'-inf',now[1]*1000+math.floor(now[2]/1000),'LIMIT',0,20)
            for _,job in ipairs(jobs) do redis.call('ZREM',KEYS[1],job) end
            return jobs
            """,RScript.ReturnType.MULTI,List.of(KEY));
        for (String job:jobs) {
            try {
                String[] parts=job.split(":");
                if (service.deliver(Long.parseLong(parts[0]),parts[1]))
                    redis.<String>getScoredSortedSet(KEY).add(System.currentTimeMillis(),job);
            } catch (RuntimeException ex) {
                LoggerFactory.getLogger(getClass()).warn("场次提醒 {} 将按站内消息补发 ({})",job,ex.getClass().getSimpleName());
            }
        }
    }
}
