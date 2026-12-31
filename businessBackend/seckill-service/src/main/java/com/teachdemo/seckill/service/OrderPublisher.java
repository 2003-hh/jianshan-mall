package com.teachdemo.seckill.service;

import com.teachdemo.seckill.repository.ActivityRepository;
import java.util.concurrent.TimeUnit;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Service;
import org.springframework.scheduling.annotation.Scheduled;
import org.slf4j.LoggerFactory;
import java.nio.charset.StandardCharsets;

@Service
class OrderPublisher {
    private static final String QUEUE="jianshan.seckill.create.v1";
    private final ReservationStock stock;
    private final ActivityRepository db;
    private final RabbitTemplate rabbit;

    OrderPublisher(ReservationStock stock,ActivityRepository db,RabbitTemplate rabbit) {
        this.stock=stock;
        this.db=db;
        this.rabbit=rabbit;
    }

    @Bean Queue seckillQueue() { return new Queue(QUEUE,true); }

    @Scheduled(fixedDelay=1000,scheduler="publishScheduler")
    public void publish() {
        try {
            // 有积压时连续领取，避免每批固定空等一秒。每次只租用一批，最多连续处理八批。
            for (int batch = 0; batch < 8 && !Thread.currentThread().isInterrupted(); batch++) {
                var members = stock.claim();
                for (var member : members) {
                    try { dispatch(member); }
                    catch (InterruptedException ex) { Thread.currentThread().interrupt(); return; }
                    catch (Exception ex) {
                        LoggerFactory.getLogger(getClass()).warn("秒杀投递待重试 ({})",ex.getClass().getSimpleName());
                        return;
                    }
                }
                if (members.size() < ReservationStock.CLAIM_SIZE) return;
            }
        } catch (RuntimeException ex) {
            LoggerFactory.getLogger(getClass()).warn("秒杀索引暂不可用");
        }
    }

    @Bean static org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler publishScheduler() {
        var scheduler=new org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler();
        scheduler.setPoolSize(3);
        return scheduler;
    }

    private void dispatch(String member) throws Exception {
        String prefix=DisplayCache.ROOT+"stock:";
        String[] parts=member.substring(prefix.length()).split(":",3);
        long activity=Long.parseLong(parts[0]), product=Long.parseLong(parts[1]);
        int split=parts[2].lastIndexOf(':');
        String user=parts[2].substring(0,split), id=parts[2].substring(split+1);
        String key=ReservationStock.key(activity,product);
        var data=stock.snapshot(key,user,id);
        if (data.isEmpty() || data.get(0).isEmpty()) {
            // 第四步没有地址快照，保留原凭证，不能拿今天的默认地址补单。
            stock.finish(member,key,user,id,"");
            return;
        }
        var ticket=db.ticket(id);
        if (ticket==null) {
            db.stage(id,activity,product,user,data.get(0));
            ticket=db.ticket(id);
        }
        if (ticket==null || ticket.activityId()!=activity || ticket.productId()!=product || !user.equals(ticket.userId()))
            throw new IllegalStateException();
        if ("CREATED".equals(ticket.status()) || "FAILED".equals(ticket.status())) {
            stock.finish(member,key,user,id,ticket.status()+":"+id+":"+ticket.orderNo());
            return;
        }
        if (!"PENDING".equals(ticket.status()) || stock.confirmed(key,id+":"+ticket.attempts())) return;
        // 消息仅携带凭证号，地址与价格由交易服务读取持久化快照。
        var confirm=new CorrelationData();
        rabbit.send("",QUEUE,MessageBuilder.withBody(id.getBytes(StandardCharsets.US_ASCII))
            .setMessageId(id).setDeliveryMode(MessageDeliveryMode.PERSISTENT).build(),confirm);
        if (!confirm.getFuture().get(3,TimeUnit.SECONDS).isAck() || confirm.getReturned()!=null)
            throw new IllegalStateException("unconfirmed");
        stock.markConfirmed(key,id+":"+ticket.attempts());
    }
}
