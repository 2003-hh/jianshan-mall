package com.teachdemo.trade.integration;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.teachdemo.trade.payment.PaymentRow;
import com.teachdemo.trade.order.OrderRow;
import org.springframework.context.annotation.*;
import org.springframework.stereotype.Component;
import java.io.*;
import java.time.*;
import java.util.concurrent.*;
import java.util.*;
@Component @Primary @Profile("mocklab")
public class LabChannel extends AlipaySandboxClient {
 public LabChannel(ObjectMapper m){super(m,false,"","","","","");}
 public static final Map<String,String> group=new ConcurrentHashMap<>();
 public static final Set<String> paid=ConcurrentHashMap.newKeySet(), faults=ConcurrentHashMap.newKeySet(), closed=ConcurrentHashMap.newKeySet();
 static final ExecutorService bank=Executors.newFixedThreadPool(2,r->{Thread t=new Thread(r);t.setDaemon(true);return t;});
 public boolean enabled(){return true;}
 public String checkout(OrderRow o,PaymentRow p){return "local-only";}
 public Result query(PaymentRow p)throws IOException{
  String id=p.paymentNo(), g=group.get(id);
  if("C".equals(g)&&faults.add(id)){paid.add(id);throw new java.net.SocketTimeoutException("lab");}
  if(paid.contains(id))return new Result(State.PAID,"PAY"+p.id(),LocalDateTime.now(ZoneOffset.UTC),null);
  return new Result(State.WAITING,"PAY"+p.id(),null,null);
 }
 public Result close(PaymentRow p,String trade)throws IOException{
  String id=p.paymentNo();
  if("A".equals(group.get(id))){
   // A buyer completes payment after WAITING has been read but before close can commit.
   CompletableFuture.runAsync(()->paid.add(id),bank).join();
   faults.add(id);return Result.defer("CHANNEL_CLOSE_UNCONFIRMED");
  }
  if(!"D".equals(group.get(id)))throw new IllegalStateException("unexpected close");
  closed.add(id);return new Result(State.UNPAID_CLOSED,trade,null,null);
 }
}
