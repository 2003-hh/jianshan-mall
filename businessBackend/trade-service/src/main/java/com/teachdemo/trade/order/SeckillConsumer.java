package com.teachdemo.trade.order;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.Channel;
import com.teachdemo.trade.cart.TradeData.*;
import com.teachdemo.trade.order.OrderData.NewOrder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.Queue;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.slf4j.LoggerFactory;

@Component
class SeckillConsumer {
    record Snapshot(Address address,String code,String name,String imageUrl,String price,int minutes) {}
    private final OrderRepository orders;
    private final OrderStore store;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final int window;

    SeckillConsumer(OrderRepository orders,OrderStore store,ObjectMapper json,TransactionTemplate tx,
                    @Value("${trade.refund.window-seconds:604800}") int window) {
        this.orders=orders;
        this.store=store;
        this.json=json;
        this.tx=tx;
        this.window=window;
    }

    @RabbitListener(queuesToDeclare=@Queue(value="jianshan.seckill.create.v1",durable="true"),
                    concurrency="${trade.seckill.concurrency:2}",ackMode="MANUAL")
    public void receive(Message message,Channel channel) throws IOException {
        String id=new String(message.getBody(),StandardCharsets.US_ASCII);
        long tag=message.getMessageProperties().getDeliveryTag();
        try {
            tx.executeWithoutResult(status -> create(id));
        } catch (RuntimeException ex) {
            // 回滚后单独记录次数。达到上限保留占用，等待按原号核查。
            LoggerFactory.getLogger(getClass()).warn("秒杀建单待核查 ({})",ex.getClass().getSimpleName());
            try { orders.retryTicket(id); }
            finally { channel.basicReject(tag,false); }
            return;
        }
        channel.basicAck(tag,false);
    }

    private void create(String id) {
        var ticket=orders.lockTicket(id);
        if (ticket==null || !"PENDING".equals(ticket.status())) return;
        Snapshot data;
        try { data=json.readValue(ticket.snapshot(),Snapshot.class); }
        catch (IOException ex) { throw new IllegalStateException(ex); }
        if (orders.consumeQuota(ticket)!=1) throw new IllegalStateException("quota requires review");
        if (data.address()==null || data.minutes()<1) {
            orders.failed(id);
            return;
        }
        var line=new Line(null,ticket.product(),1,true,null,data.name(),data.imageUrl(),null,
            data.price(),data.price(),true,null,data.code());
        var quote=new Preview(Mode.BUY_NOW,List.of(line),data.address(),data.price(),"0.00",data.price(),
            true,List.of(),null,null);
        String number="JM-"+id.replace("-","");
        store.create(new NewOrder(number,ticket.user(),null,null,quote,window));
        if (orders.reserved(number,data.minutes())!=1) throw new IllegalStateException("reservation failed");
        orders.created(id,number);
    }
}
