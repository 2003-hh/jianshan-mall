package com.teachdemo.seckill.repository;

import com.teachdemo.seckill.entity.Rows.*;
import com.teachdemo.seckill.dto.ActivityData.*;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ActivityRepository {
    record Eligibility(String status, LocalDateTime startTime, LocalDateTime endTime, int allocated,
                       Long productId, int sellable, Integer quota, Integer available, Integer purchaseLimit,
                       String code,String name,String imageUrl,java.math.BigDecimal price,int minutes) {}
    Eligibility eligibility(long activityId, long productId);

    record Ticket(long activityId,long productId,String userId,String status,String orderNo,String releaseState,int attempts,String releaseReason) {}
    void stage(String id,long activity,long product,String user,String snapshot);
    Ticket ticket(String id);
    record Due(String id,LocalDateTime dueAt) {}
    List<Due> dueReturns();
    LocalDateTime cooldown(long activity,long product,String user);
    int restoreQuota(long activity,long product);
    int transition(String id,String before,String after);
    void expedite(long activity);
    void postpone(String id);
    boolean ready(String id);
    List<String> releases();
    int queueReturn(String id,String no);
    int pendingOne(long activity,long product);
    void released(String no);
    void insert(Activity row, String user);
    long insertedId();
    void edit(@Param("row") Activity row);
    void deleteItems(long id);
    void delete(long id);
    void insertItems(long id, List<Item> items);
    Activity get(long id, boolean lock);
    List<Activity> list(String keyword, Status status, LocalDateTime now, int size, long offset);
    long count(String keyword, Status status, LocalDateTime now);
    List<Item> items(long id);
    Product product(long id);
    boolean overlaps(@Param("row") Activity row);
    void state(long id, Status status, String allocation, String reason);
    void activate(long id);
    int moveToPending(long id,long productId,int quantity);
    List<Long> unsettled(String reason);
    int returned(long id, long productId, int quantity);
    void enqueue(String no, String original, long id, String direction, String snapshot);
    Task task(String no);
    int claim(String no);
    int finish(String no, int attempts, String status, String reason);
    void retry(String no, int attempts, String reason);
    List<String> due();
    List<Long> expired();
    void startDue();
}
