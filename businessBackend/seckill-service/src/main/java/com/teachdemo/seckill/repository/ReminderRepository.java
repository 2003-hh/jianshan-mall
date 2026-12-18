package com.teachdemo.seckill.repository;

import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface ReminderRepository {
    record Subscription(long activityId,String activityName,long productId,String productName,
                        LocalDateTime startTime,String status) {}
    record Notice(long id,long activityId,String type,String content,boolean read,LocalDateTime createdAt) {}
    record Scene(long id,LocalDateTime startTime,String status,boolean early) {}
    record Recipient(String user,String name,int quantity) {}

    boolean product(long activity,long product);
    void subscribe(long activity,long product,String user);
    void cancel(long activity,long product,String user);
    List<Subscription> subscriptions(String user,int size,long offset);
    long subscriptionCount(String user);
    List<Notice> notifications(String user,int size,long offset);
    Notice notice(String user,long id);
    long total(String user,boolean unread);
    void mark(String user,long id);
    List<Scene> scenes(long cursor);
    List<Recipient> recipients(long activity,String type);
    int insert(long activity,String type,String content,String user);
    long insertedId();
}
