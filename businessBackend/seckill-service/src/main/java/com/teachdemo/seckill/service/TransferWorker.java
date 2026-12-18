package com.teachdemo.seckill.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.teachdemo.seckill.dto.TransferData.Batch;
import com.teachdemo.seckill.integration.InternalClient;
import com.teachdemo.seckill.repository.ActivityRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class TransferWorker {
    private static final Logger LOG = LoggerFactory.getLogger(TransferWorker.class);
    private final ActivityStore store;
    private final InternalClient client;
    private final ObjectMapper json;
    private final ActivityRepository db;
    private final ReservationStock stock;

    TransferWorker(ActivityStore store, InternalClient client, ObjectMapper json, ActivityRepository db,ReservationStock stock) {
        this.stock=stock;
        this.store = store;
        this.client = client;
        this.json = json;
        this.db = db;
    }

    // 每次只在领取和确认时开启本地事务。调用商品服务时不占用数据库连接。
    public void process(String no) {
        if (no == null) return;
        var task = store.claim(no);
        if (task == null) return;
        String followUp;
        try {
            var batch = json.readValue(task.snapshot(), Batch.class);
            var result = client.transfer(no,batch,task.attempts()>1);
            followUp = store.confirm(task,batch,result);
        } catch (Exception ex) {
            LOG.warn("秒杀库存任务 {} 待重查 ({})",no,ex.getClass().getSimpleName());
            db.retry(no,task.attempts(),"库存操作结果待核实");
            return;
        }
        // 划拨确认时已过期，继续处理同一事务生成的归还任务。
        if (followUp != null) process(followUp);
    }

    // ZSet 仅是调度索引。领取后崩溃由下一轮从 MySQL 原到期时间补齐。
    @Scheduled(fixedDelay=1000)
    public void replenish() {
        try {
            for (var id:stock.due(db.dueReturns())) {
                try {
                    if (store.recoverReturn(id)) store.recoverReturn(id);
                } catch (RuntimeException ex) {
                    db.postpone(id);
                    LOG.warn("秒杀回补 {} 等待按原凭证重查",id);
                }
            }
        } catch (org.redisson.client.RedisException ex) {
            LOG.warn("秒杀回补等待 Redis 恢复");
        }
    }

    @Scheduled(fixedDelayString="${seckill.retry-ms:5000}")
    public void recover() {
        db.startDue();
        var closing=new java.util.ArrayList<>(db.expired());
        closing.addAll(db.unsettled(ActivityStore.UNSETTLED));
        for (long id : closing) {
            try { store.expire(id); }
            catch (RuntimeException ex) { LOG.warn("活动 {} 到期处理失败",id,ex); }
        }
        for (String id : db.releases()) {
            try { store.returnOne(id); }
            catch (RuntimeException ex) { LOG.warn("秒杀订单 {} 归还待核实",id); }
        }
        for (String no : db.due()) {
            try { process(no); }
            catch (RuntimeException ex) { LOG.warn("库存任务 {} 恢复失败",no,ex); }
        }
    }
}
