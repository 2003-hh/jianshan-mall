package com.teachdemo.seckill.service;

import com.teachdemo.seckill.repository.ActivityRepository;
import com.teachdemo.seckill.repository.ReminderRepository;
import com.teachdemo.seckill.repository.ReminderRepository.Notice;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReminderService {
    private final ActivityRepository activities;
    private final ReminderRepository db;
    private final ApplicationEventPublisher events;

    public ReminderService(ActivityRepository activities,ReminderRepository db,ApplicationEventPublisher events) {
        this.activities=activities;
        this.db=db;
        this.events=events;
    }

    public record Page(List<?> items,long total,int page,int size) {}
    public record Message(long id,long activityId,String type,String content,boolean read,Instant createdAt) {}
    record Subscription(long activityId,String activityName,long productId,String productName,Instant startTime,String status) {}
    public record Delivery(String user,long id) {}

    public static Message message(Notice n) {
        return new Message(n.id(),n.activityId(),n.type(),n.content(),n.read(),n.createdAt().toInstant(ZoneOffset.UTC));
    }

    private static ActivityException missing() { return new ActivityException(404,"NOT_FOUND","预约商品或通知不存在"); }

    // 预约变更与商家取消、提醒分批发送共用场次行锁。
    @Transactional
    public void change(String user,long activity,long product,boolean subscribe) {
        var row=activities.get(activity,true);
        if (row==null || !db.product(activity,product)) throw missing();
        if (!"SCHEDULED".equals(row.status().name()) || !LocalDateTime.now(ZoneOffset.UTC).isBefore(row.startTime()))
            throw ActivityException.conflict();
        if (subscribe) db.subscribe(activity,product,user);
        else db.cancel(activity,product,user);
    }

    @Transactional(readOnly=true)
    public Page page(String user,int page,int size,boolean inbox) {
        if (page<1 || size<1 || size>100) throw ActivityException.invalid("分页参数无效");
        long offset=(page-1L)*size;
        if (inbox) return new Page(db.notifications(user,size,offset).stream().map(ReminderService::message).toList(),
            db.total(user,false),page,size);
        var items=db.subscriptions(user,size,offset).stream().map(i -> new Subscription(i.activityId(),i.activityName(),
            i.productId(),i.productName(),i.startTime().toInstant(ZoneOffset.UTC),i.status())).toList();
        return new Page(items,db.subscriptionCount(user),page,size);
    }

    public long unread(String user) { return db.total(user,true); }

    @Transactional
    public void read(String user,long id) {
        if (db.notice(user,id)==null) throw missing();
        db.mark(user,id);
    }

    @Transactional
    public boolean deliver(long activity,String type) {
        var row=activities.get(activity,true);
        if (row==null) return false;
        String status=row.status().name();
        if ("CANCELLED".equals(type) ? !"CANCELLED".equals(status)
                : !("SCHEDULED".equals(status) || "ONGOING".equals(status))) return false;
        var recipients=db.recipients(activity,type);
        for (var buyer:recipients) {
            String products=buyer.name()+(buyer.quantity()>1 ? "等 "+buyer.quantity()+" 件商品" : "");
            String content=switch(type) {
                case "BEFORE_START" -> "您预约的"+products+"将在 5 分钟后开抢！";
                case "STARTED" -> "您预约的"+products+"已开抢！";
                case "CANCELLED" -> "您预约的「"+row.name()+"」场次已取消。";
                default -> throw new IllegalArgumentException();
            };
            if (db.insert(activity,type,content,buyer.user())==1)
                events.publishEvent(new Delivery(buyer.user(),db.insertedId()));
        }
        return recipients.size()==50;
    }
}
