from pay_setup import *
import sys,urllib.request,socket,re
mode=sys.argv[1];mock=mode=='mock'
assert mode in ('mock','sandbox')
lib=base/'BOOT-INF'
if not lib.exists():
 with zipfile.ZipFile(next(P('../businessBackend/trade-service/target').glob('*.jar'))) as z:
  for n in z.namelist():
   if n.startswith('BOOT-INF/'):z.extract(n,base)
cp=str(lib/'classes')+';'+str(lib/'lib/*')
if mock or not (lib/'classes/com/teachdemo/trade/order/PaymentLab.class').exists():run('javac','-encoding','UTF-8','-cp',cp,'-d',str(lib/'classes'),'scripts/PaymentLab.java','scripts/LabChannel.java')
db='PayMock' if mock else 'PaySand'
token=secrets.token_hex(24)
args=['java','-Xmx384m','-XX:ActiveProcessorCount=4','-XX:TieredStopAtLevel=1']
def argsFor(n):
 old=19084 if n=='product' else 19085
 port=old+(100 if mock else 200)
 src=P('config/buy-'+n+'.local.yml').read_text(encoding='utf-8-sig')
 src=src.replace('13327/Ecommerce_Perf','13337/'+db).replace('mall_perf','paylab').replace('19083','1').replace('19086','1').replace('5687','1')
 for x in ('9084','9085'):src=src.replace(x,str(int(x)+(100 if mock else 200)))
 src=re.sub(r'(?m)^([ ]+password:).*',r'\1 "'+pw+'"',src)
 src=re.sub(r'(?m)^([A-Z_]+TOKEN:).*',r'\1 "'+token+'"',src)
 assert '13337/'+db in src and '13327' not in src
 y=base/(mode+n+'.local.yml')
 y.write_text(src)
 return ['--spring.config.location=file:./'+y.as_posix(),'--spring.profiles.active='+('mocklab' if mock else 'sandlab'),'--spring.rabbitmq.listener.simple.auto-startup=false','--spring.rabbitmq.dynamic=false','--management.health.rabbit.enabled=false','--trade.alipay.query-delay-ms='+('400' if mock else '5000'),'--trade.order-recovery-delay-ms='+('600' if mock else '2500')]
def launch(n,ex):
 return sp.Popen(args+ex+argsFor(n),env=env,stdout=(base/(mode+n+'.log')).open('w'),stderr=sp.STDOUT,creationflags=sp.CREATE_NO_WINDOW)
assert sp.check_output(['docker','inspect','-f','{{index .Config.Labels "js.lab"}}',name],text=True).strip()=='payment-13337'
for port in ([19184,19185,29184,29185] if mock else [19284,19285,29284,29285]):
 with socket.socket() as s: s.bind(('127.0.0.1',port))
run('docker','exec','-i','-e','MYSQL_PWD',name,'mysql','-uroot',db,input=b"""CREATE TABLE IF NOT EXISTS pay_audit(id bigint auto_increment primary key,payment_no varchar(128),status varchar(60),err varchar(100),cnt int,stamp datetime(6) default current_timestamp(6));
DROP TRIGGER IF EXISTS lab_pay;
CREATE TRIGGER lab_pay AFTER UPDATE ON payment_transaction FOR EACH ROW INSERT INTO pay_audit(payment_no,status,err,cnt) VALUES (NEW.payment_no,NEW.status,NEW.last_error_code,NEW.query_count);""".replace(b'DROP TRIGGER IF EXISTS lab_pay;',b''))
prod=launch('product',['-jar',str(next(P('../businessBackend/product-service/target').glob('*.jar')))])
try:
 for i in range(45):
  time.sleep(1)
  if prod.poll()!=None:raise RuntimeError('product failed')
  try:
   if b'UP' in urllib.request.urlopen('http://127.0.0.1:'+('29184' if mock else '29284')+'/actuator/health',timeout=2).read():break
  except OSError:pass
 else:raise RuntimeError('product timeout')
 env['PAY_MODE']=mode
 if not mock:
  import yaml
  config=yaml.safe_load(P('../businessBackend/config/application.yml').read_text(encoding='utf-8-sig'))
  for k in ['APP_ID','SELLER_ID','PRIVATE_KEY_PATH','PUBLIC_KEY']:
   env['TRADE_ALIPAY_'+k]=str(config['TRADE_ALIPAY_'+k])
  env['TRADE_ALIPAY_ENABLED']='true'
  env['TRADE_ALIPAY_RETURN_URL']='http://127.0.0.1:19189/done'
 trade=launch('trade',['-cp',cp,'com.teachdemo.trade.order.PaymentLab'])
 print(mode,prod.pid,trade.pid,flush=True)
 sys.exit(trade.wait())
finally:
 if prod.poll()==None:prod.terminate();prod.wait()

