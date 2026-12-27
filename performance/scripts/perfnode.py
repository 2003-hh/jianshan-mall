import psutil,subprocess as sp,time,urllib.request as u,pathlib,sys,os
P=pathlib.Path
D=P('results/round2');D.mkdir(exist_ok=True)
def restart(n,mode='buy',extra=()):
 module='api-gateway' if n=='gateway' else n+'-service'
 jar=next(P('../businessBackend',module,'target').glob(module+'-1*.jar')).resolve()
 port={'gateway':19081,'seckill':19086,'personal':19083,'trade':19085}[n]
 config='buy-'+n if mode=='buy' else n
 y=P('config',config+'.local.yml').read_text(encoding='utf-8-sig')
 assert str(port) in y and (n=='gateway' or '13327/Ecommerce_Perf' in y)
 if n=='seckill':assert '16386' in y and '5687' in y
 for c in psutil.net_connections('tcp'):
  if c.status!='LISTEN' or c.laddr.port!=port:continue
  p=psutil.Process(c.pid);args=p.cmdline()
  assert str(jar) in args and '--spring.profiles.active=performance' in args and any('--spring.config.location=file:./config/'+a+n+'.local.yml' in args for a in ('buy-','')),p.pid
  p.terminate();p.wait(10)
 cmd=['java','-Xmx384m','-XX:ActiveProcessorCount=4','-XX:TieredStopAtLevel=1','-jar',str(jar),'--spring.profiles.active=performance','--spring.config.location=file:./config/'+config+'.local.yml']
 if n=='seckill' and mode!='buy':cmd.append('--seckill.experiment.cache-mode='+mode)
 log=D/(n+mode+str(int(time.time()))+'.log')
 proc=sp.Popen(cmd+list(extra),stdout=log.open('w'),stderr=sp.STDOUT,creationflags=sp.CREATE_NO_WINDOW)
 for i in range(55):
  time.sleep(1)
  if proc.poll()!=None:raise Exception(str(log))
  try:
   m=metrics(port+10000)
   if n!='seckill' or mode=='buy' or 'strategy="'+mode+'"' in m:print(n,mode,proc.pid,flush=True);return
  except OSError:pass
 raise Exception('not ready')
def metrics(port):return u.urlopen(f'http://127.0.0.1:{port}/actuator/prometheus',timeout=3).read().decode()
if __name__=='__main__':restart(*sys.argv[1:])
