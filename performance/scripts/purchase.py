from buyers import sql,sp,env,pathlib
import csv,sys,time,collections,math,random,json,urllib.request
P=pathlib.Path
def redis(*args):
 return sp.check_output('docker compose exec -T -e REDISCLI_AUTH redis redis-cli --raw'.split()+list(args),env=env).decode().strip()
def run(a,retry):
 out=P('results/buy-'+str(a));out.mkdir()
 k=f'jianshan:seckill:v1:stock:{a}:{a}'
 assert redis('exists',k)=='0'
 sql(f"""start transaction;
insert into product(id,code,name,category,category_id,price,stock,active,returnable,created_at,updated_at)
values({a},'BUY-{a}','Buy {a}','PERF',901,99,0,1,1,utc_timestamp(),utc_timestamp());
insert into seckill_activity(id,name,start_time,end_time,payment_timeout_minutes,status,allocation_no,created_by,created_at,updated_at)
values({a},'BUY-{a}','2025-01-01','2035-01-01',30,'ONGOING','buy-{a}','perf',utc_timestamp(),utc_timestamp());
insert into seckill_activity_item(activity_id,product_id,product_name,seckill_price,total_stock,available_stock) values({a},{a},'Buy {a}',49,100,100);
insert into seckill_stock_transfer(business_no,activity_id,direction,snapshot,status,created_at,updated_at)
values('buy-{a}',{a},'ALLOCATE',json_array(json_object('productId',{a},'quantity',100)),'SUCCESS',utc_timestamp(),utc_timestamp());commit;""")
 redis('HSET',k,'left','100','quota','100','start','1735689600000','end','2051222400000','pair',k,'open','1')
 users=P('results/session.csv').read_text().splitlines()
 assert len(users)==1000
 if retry:users+=users[:200]
 random.Random(a).shuffle(users)
 P('results/active.csv').write_text('\n'.join(users)+'\n')
 cmd=['java','-Xmx1024m','-Xss512k','-XX:ActiveProcessorCount=6','-jar','tools/apache-jmeter-5.6.3/bin/ApacheJMeter.jar','-n','-t','scripts/purchase.jmx','-Jsample_variables=uid,code,state,ticket',f'-Jn={len(users)}',f'-Ja={a}','-l',str(out/'raw.jtl'),'-j',str(out/'jmeter.log')]
 with (out/'stdout.log').open('w') as f:
  proc=sp.Popen(cmd,stdout=f,stderr=f)
  with (out/'resources.txt').open('w') as m:
   while proc.poll() is None:
    for port in (29081,29083,29085,29086):
     try:
      metrics=urllib.request.urlopen(f'http://127.0.0.1:{port}/actuator/prometheus',timeout=1).read().decode()
      for line in metrics.splitlines():
       if line.startswith(('process_cpu_usage{','jvm_memory_used_bytes{')):print(time.time(),port,line,file=m)
     except OSError:pass
    time.sleep(1)
 rows=[r for r in csv.DictReader((out/'raw.jtl').open(encoding='utf-8-sig')) if r['label']=='purchase']
 print(a,len(rows),collections.Counter((r['responseCode'],r['code'],r['state']) for r in rows),flush=True)
 assert len(rows)==len(users)
 for _ in range(15):
  count=sql(f"select count(*) from seckill_order where activity_id={a} and status='CREATED'")
  if count=='100':break
  time.sleep(1)
 orders=sql(f"""select h.user_id,h.order_no,i.quantity,s.record_id,s.status from order_item i join order_header h on h.id=i.order_id left join seckill_order s on h.order_no=s.order_no and h.user_id=s.user_id where i.product_id={a}""")
 (out/'orders.tsv').write_text(orders)
 left=sql(f"select available_stock from seckill_activity_item where activity_id={a}")
 stock=redis('HGET',k,'left')
 (out/'left.txt').write_text(left+' '+stock)
 print('orders',count,len(orders.splitlines()),left,stock,flush=True)
 assert count=='100' and stock==left=='0'
if __name__=='__main__':
 for arg in sys.argv[1:]:run(int(arg),int(arg)%2==0)
