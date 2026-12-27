package com.teachdemo.trade.order;
import com.teachdemo.trade.TradeApplication;
import com.teachdemo.trade.cart.TradeData;
import com.teachdemo.trade.payment.*;
import com.teachdemo.trade.integration.*;
import org.springframework.boot.SpringApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.*;
import java.util.concurrent.*;
import java.nio.file.*;
import java.math.BigDecimal;

public class PaymentLab {
 static JdbcTemplate j;static OrderStore store;static OrderRepository repo;static PaymentService pay;static UpstreamClient api;
 static String user="MALL-test-payment";
 static String make(long id,String g) {
  String n="JM-"+UUID.randomUUID().toString().replace("-","");
  j.update("insert into product(id,code,name,image_url,category,category_id,price,stock,active,returnable,created_at,updated_at) values(?,?,?,'/products/lab.jpg','PAYLAB',901,0.01,1,1,1,utc_timestamp(),utc_timestamp())",id,"LAB"+id,"LAB"+id);
  var line=new TradeData.Line(null,id,1,true,null,"LAB"+id,null,1,"0.01","0.01",true,null,"LAB"+id);
  var address=new TradeData.Address(1L,"Lab","13800000000","LAB","LAB",true);
  var quote=new TradeData.Preview(TradeData.Mode.BUY_NOW,List.of(line),address,"0.01","0.00","0.01",true,List.of(),null,null);
  var order=store.create(new OrderData.NewOrder(n,user,g+id,"1".repeat(64),quote,604800));
  var r=api.stock(n,List.of(new OrderData.StockLine(id,1,new BigDecimal("0.01"))),false);
  if(!r.status().equals("RESERVED"))throw new IllegalStateException(r.status());
  store.reserved(order,repo.items(order.id()),30);
  return n;
 }
 static void write(String f,String l)throws Exception{Files.writeString(Path.of("results/payment/"+f),l+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);}
 static void sandbox()throws Exception{
  for(int i=1;i<=2;i++){
   String n=make(100+i,"S");
   var first=pay.start(user,n);
   if(first.checkoutUrl()==null || !first.checkoutUrl().startsWith("https://openapi-sandbox.dl.alipaydev.com/"))throw new IllegalStateException("unexpected checkout");
   var second=pay.start(user,n);
   if(!first.paymentNo().equals(second.paymentNo()))throw new IllegalStateException("payment changed");
   write("sand.csv",i+","+n+","+first.paymentNo()+","+second.status());
   Files.writeString(Path.of("results/payment/s"+i+".url"),first.checkoutUrl());
  }
  System.out.println("SANDBOX_READY");
  for(int i=0;i<1850;i++){
   if(Files.exists(Path.of("results/payment/end.sand")))break;
   Thread.sleep(1000);
  }
 }
 static void mock()throws Exception{
  ExecutorService pool=Executors.newFixedThreadPool(5);
  for(String g:List.of("A","B","C","D")){
   long t=System.currentTimeMillis();
   for(int i=1;i<=100;i++){
    long id=(g.charAt(0)-64)*1000+i;
    String n=make(id,g);
    Set<String> ids=new HashSet<>();
    int count=g.equals("B")?5:1;
    var gate=new CyclicBarrier(count);
    List<Future<String>> requests=new ArrayList<>();
    for(int k=0;k<count;k++)requests.add(pool.submit(()->{gate.await();return pay.start(user,n).paymentNo();}));
    for(var f:requests)ids.add(f.get(30,TimeUnit.SECONDS));
    if(ids.size()!=1||ids.contains(null))throw new IllegalStateException("id mismatch");
    String pid=ids.iterator().next();
    LabChannel.group.put(pid,g);
    write("calls.csv",g+","+id+","+n+","+pid+","+count+","+ids.size());
   }
   if(!g.equals("B")){
    if(!g.equals("C"))j.update("update order_header set expires_at=utc_timestamp(6)-interval 1 second where idempotency_key like ?",g+"%");
    j.update("update payment_transaction p join order_header o on o.id=p.order_id set p.next_query_at=utc_timestamp(6) where o.idempotency_key like ?",g+"%");
    long start=System.currentTimeMillis();
    String goal=g.equals("D")?"CANCELLED":"PAID_PENDING_SHIPMENT";
    int done=0;
    for(int step=0;step<1300;step++){
     done=j.queryForObject("select count(*) from order_header where idempotency_key like ? and status=?",Integer.class,g+"%",goal);
     if(done==100)break;
     Thread.sleep(100);
    }
    if(g.equals("D")){
     var os=orgCtx.getBean(OrderService.class);
     os.recover();os.recover();pay.recover();
    }
    write("progress.csv",g+","+done+","+(System.currentTimeMillis()-start)+","+LabChannel.paid.size()+","+LabChannel.faults.size()+","+LabChannel.closed.size());
   }
   System.out.println("LAB_COMPLETE "+g+" "+(System.currentTimeMillis()-t));
  }
  pool.shutdown();
 }
 static org.springframework.context.ConfigurableApplicationContext orgCtx;
 public static void main(String[] args)throws Exception{
  boolean real="sandbox".equals(System.getenv("PAY_MODE"));
  try(var ctx=SpringApplication.run(TradeApplication.class,args)){
   orgCtx=ctx;j=ctx.getBean(JdbcTemplate.class);
   if(!j.queryForObject("select database()",String.class).equals(real?"PaySand":"PayMock"))throw new IllegalStateException("wrong database");
   store=ctx.getBean(OrderStore.class);repo=ctx.getBean(OrderRepository.class);pay=ctx.getBean(PaymentService.class);api=ctx.getBean(UpstreamClient.class);
   if(real)sandbox();else mock();
  }catch(Throwable e){e.printStackTrace();System.exit(1);}
 }
}

