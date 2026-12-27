"""Run from performance/. Only local, dedicated performance instances."""
import sys,os,time,json,csv,collections,random,subprocess as sp
from pathlib import Path as P
sys.path.insert(0,'tools/faultlibs')
import redis,pika,pymysql,psutil
from buyers import cfg
from perfnode import restart,metrics
Q='jianshan.seckill.create.v1'
ROOT='jianshan:seckill:v1:'
INDEX=ROOT+'pending'
broker='jianshan-cache-perf-rabbit-1'
R=redis.Redis(host='127.0.0.1',port=16386,password=cfg['PERF_REDIS_PASSWORD'],decode_responses=True,socket_timeout=3)
db=pymysql.connect(host='127.0.0.1',port=13327,user='mall_perf',password=cfg['PERF_DB_PASSWORD'],database='Ecommerce_Perf',autocommit=True)
def sql(q):
 with db.cursor() as c:
  c.execute(q)
  return c.fetchall()
def mq():
 return pika.BlockingConnection(pika.ConnectionParameters('127.0.0.1',5687,'/',pika.PlainCredentials('mall_perf',cfg['PERF_MQ_PASSWORD']),socket_timeout=2,stack_timeout=4))
def queue():
 with mq() as con:
  t=con.channel().queue_declare(queue=Q,passive=True).method
  return [t.message_count,t.consumer_count]
def counters():
 return {l.split('{')[0]:int(float(l.split()[-1])) for l in metrics(29085).splitlines() if l.startswith(('rabbitmq_consumed_total{','rabbitmq_acknowledged_total{','rabbitmq_rejected_total{'))}
def identity(n):
 port={'trade':19085,'seckill':19086,'personal':19083,'gateway':19081,'product':19084}[n]
 module='api-gateway' if n=='gateway' else n+'-service'
 jar=next(P('../businessBackend',module,'target').glob(module+'-1*.jar')).resolve()
 c,=[c for c in psutil.net_connections('tcp') if c.status=='LISTEN' and c.laddr.port==port]
 p=psutil.Process(c.pid);arg=p.cmdline()
 assert str(jar) in arg and '--spring.profiles.active=performance' in arg and '--spring.config.location=file:./config/buy-'+n+'.local.yml' in arg
 y=P('config/buy-'+n+'.local.yml').read_text(encoding='utf-8-sig')
 assert n=='gateway' or '13327/Ecommerce_Perf' in y
 assert n not in ['trade','seckill'] or 'port: 5687' in y
 return p
def preflight():
 assert not __debug__==False and sql('select database()')[0][0]=='Ecommerce_Perf'
 assert R.zcard(INDEX)==0 and queue()==[0,2]
 assert sp.check_output(['docker','inspect','-f','{{index .Config.Labels "com.docker.compose.project"}}',broker],text=True).strip()=='jianshan-cache-perf'
 for n in ['gateway','personal','product','trade','seckill']:identity(n)
def event(label,**values):
 rec={'at':time.time(),'label':label,**values}
 with (out/'events.jsonl').open('a') as f:print(json.dumps(rec),file=f)
 print(label,values,flush=True)
def snap(label):
 t=sql(f"select count(*),count(distinct user_id),count(if(status='CREATED',1,null)) from seckill_order where activity_id={a}")[0]
 state=dict(stock=int(R.hget(k,'left')),pending=sum(m.startswith(k+':') for m in R.zrange(INDEX,0,-1)),tickets=t[0],created=t[2],orders=sql(f'select count(*) from order_item where product_id={a}')[0][0],dbLeft=sql(f'select available_stock from seckill_activity_item where activity_id={a}')[0][0])
 event(label,**state)
 return state
def setup():
 assert R.exists(k)==0 and not sql(f'select id from seckill_activity where id={a}')
 db.begin()
 try:
  sql(f"insert into product(id,code,name,category,category_id,price,stock,active,returnable,created_at,updated_at) values({a},'FAULT-{a}','Fault {a}','PERF',901,99,0,1,1,utc_timestamp(),utc_timestamp())")
  sql(f"insert into seckill_activity(id,name,start_time,end_time,payment_timeout_minutes,status,allocation_no,created_by,created_at,updated_at) values({a},'FAULT-{a}','2025-01-01','2035-01-01',30,'ONGOING','fault-{a}','perf',utc_timestamp(),utc_timestamp())")
  sql(f"insert into seckill_activity_item(activity_id,product_id,product_name,seckill_price,total_stock,available_stock) values({a},{a},'Fault {a}',49,100,100)")
  sql(f"insert into seckill_stock_transfer(business_no,activity_id,direction,snapshot,status,created_at,updated_at) values('fault-{a}',{a},'ALLOCATE',json_array(json_object('productId',{a},'quantity',100)),'SUCCESS',utc_timestamp(),utc_timestamp())")
  db.commit()
 except:db.rollback();raise
 R.hset(k,mapping=dict(left=100,quota=100,start=1735689600000,end=2051222400000,pair=k,open=1))
 users=P('results/session.csv').read_text().splitlines()[:1000]
 assert len(set(x.split(',')[0] for x in users))==1000
 random.Random(33).shuffle(users)
 P('results/active.csv').write_text('\n'.join(users)+'\n')
def load():
 cmd=['java','-Xmx1024m','-Xss512k','-XX:ActiveProcessorCount=6','-jar','tools/apache-jmeter-5.6.3/bin/ApacheJMeter.jar','-n','-t','scripts/purchase.jmx','-Jjmeter.save.saveservice.autoflush=true','-Jsample_variables=uid,code,state,ticket','-Jn=1000',f'-Ja={a}','-l',str(out/'raw.jtl'),'-j',str(out/'jmeter.log')]
 return sp.Popen(cmd,stdout=(out/'stdout.log').open('w'),stderr=sp.STDOUT)
def responses():
 with (out/'raw.jtl').open() as f:rows=[r for r in csv.DictReader(f) if r['label']=='purchase']
 counts=collections.Counter(r['code'] for r in rows)
 event('responses',total=len(rows),codes=dict(counts))
 return {(r['uid'],r['ticket']) for r in rows if r['code']=='OK'}
def waitfull(start):
 for _ in range(600):
  if sql(f"select count(*) from seckill_order where activity_id={a} and status='CREATED'")[0][0]==100:
   event('allCreated',seconds=round(time.time()-start,3));break
  time.sleep(.2)
 else:raise TimeoutError(snap('timeout'))
 for _ in range(300):
  if not any(m.startswith(k+':') for m in R.zrange(INDEX,0,-1)):break
  time.sleep(.2)
 event('indexCleared',seconds=round(time.time()-start,3),queue=queue())
def check(label,received):
 orders=sql(f"""select h.user_id,h.order_no,i.quantity,s.record_id,s.status from order_item i join order_header h on h.id=i.order_id left join seckill_order s on h.order_no=s.order_no and h.user_id=s.user_id and s.activity_id={a} where i.product_id={a} order by h.user_id""")
 buyers={u[6:]:v for u,v in R.hgetall(k).items() if u.startswith('buyer:')}
 (out/(label+'.json')).write_text(json.dumps(dict(orders=orders,buyers=buyers)))
 x=snap(label)
 event('verify',buyers=len(buyers),uniqueOrders=len(set(o[1] for o in orders)),unacknowledged=len(set((o[0],o[3]) for o in orders)-received),ackMissingOrders=len(received-set((o[0],o[3]) for o in orders)))
 assert x==dict(stock=0,pending=0,tickets=100,created=100,orders=100,dbLeft=0)
 assert len(buyers)==len(set(o[0] for o in orders))==len(set(o[1] for o in orders))==100
 assert all(o[2]==1 and o[4]=='CREATED' and buyers[o[0]]==f'CREATED:{o[3]}:{o[1]}' for o in orders)
 return orders
def replay(original):
 before=counters();t=time.time()
 with mq() as con:
  ch=con.channel();ch.confirm_delivery()
  for _ in range(4):
   for row in original:
    uid=row[3]
    ch.basic_publish('',Q,uid.encode(),properties=pika.BasicProperties(message_id=uid,delivery_mode=2),mandatory=True)
 event('published',confirmed=400,seconds=round(time.time()-t,3))
 for _ in range(120):
  now=counters()
  delta={name:v-before[name] for name,v in now.items()}
  if delta['rabbitmq_acknowledged_total']>=400:break
  time.sleep(.25)
 event('consumed',delta=delta,seconds=round(time.time()-t,3),queue=queue())
 assert delta['rabbitmq_acknowledged_total']==delta['rabbitmq_consumed_total']==400 and delta['rabbitmq_rejected_total']==0

def experiment(case):
 global a,k,out
 a=int(case[1:]);kind=case[0]
 assert kind in 'ABCD' and 950001<=a<=950020
 k=ROOT+f'stock:{a}:{a}';out=P('results/fault-'+case);out.mkdir()
 preflight();setup()
 down=None
 try:
  if kind=='A':
   down=broker;sp.check_call(['docker','stop',broker]);event('mqStopped')
  if kind=='B':
   p=identity('trade');p.kill();down='trade';p.wait(10);event('consumerStopped',queue=queue())
  if kind=='D':p=identity('seckill')
  start=time.time();client=load()
  if kind=='D':
   deadline=start+60
   while client.poll()==None and time.time()<deadline:
    if R.hget(k,'left')=='0':
     f=out/'raw.jtl'
     if f.exists() and f.read_bytes().count(b',OK,PENDING,')>=100:break
     if sql(f'select count(*) from seckill_order where activity_id={a}')[0][0]>=5:break
    time.sleep(.02)
   if client.poll()==None and R.hget(k,'left')=='0':
    p.kill();down='seckill';p.wait(10);snap('producerStopped')
   else:raise RuntimeError('missed cutoff')
  assert client.wait(120)==0
  received=responses()
  if kind in 'ABD':
   if kind=='B':
    for _ in range(60):
     q=queue()
     if q==[100,0]:break
     time.sleep(.5)
    event('backlog',queue=q)
   snap('outage');time.sleep(30);snap('beforeRestart')
 finally:
  if down:
   start=time.time();event('restart',component=down)
   if down==broker:
    sp.check_call(['docker','start',broker])
    for _ in range(60):
     try:
      q=queue();event('brokerReady',seconds=round(time.time()-start,3));break
     except Exception:time.sleep(.5)
   else:restart(down)
 waitfull(start)
 original=check('final',received)
 if kind=='C':
  replay(original)
  assert check('afterReplay',received)==original
 event('finished',queue=queue(),counters=counters())
if __name__=='__main__':
 for case in sys.argv[1:]:experiment(case)

