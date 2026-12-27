from perfnode import *
from buyers import sql
import json,math
K=next(P('tools/k6').rglob('k6.exe'))
def save(path):
 for port in (29086,29081,29084):
  txt=metrics(port)
  (D/(path+str(port))).write_text('\n'.join(l for l in txt.splitlines() if l.startswith(('process_cpu','hikaricp','jianshan','http_server_requests_seconds_count','jvm_gc_pause','jvm_memory_used'))))
def trial(mode,name,r,s):
 code=f'{mode}-{name}-{r}'
 file=D/(code+'.json')
 assert not file.exists()
 if s>=180:
  save(code+'.before')
  initial=int(sql("show global status like 'Com_select'").split()[1])
 start=time.time()
 cmd=[str(K),'run','-q','--no-usage-report','-e','RATE='+str(r),'-e','SEC='+str(s),'-e','FILE='+file.as_posix(),'scripts/detail.js']
 with (D/(code+'.log')).open('w') as f:
  p=sp.Popen(cmd,stdout=f,stderr=f)
  client=psutil.Process(p.pid)
  while p.poll() is None:
   try:
    print(time.time(),client.cpu_percent(),client.memory_info().rss,psutil.virtual_memory().available,file=f,flush=True)
    if psutil.virtual_memory().available<1300*1024**2:p.kill();raise MemoryError
    if s>=180 and time.time()-start>2:
     for port in (29086,29084,29081):
      print(port,*[l for l in metrics(port).splitlines() if l.startswith(('process_cpu_usage','hikaricp_connections_pending','hikaricp_connections_active'))],file=f)
   except (OSError,psutil.NoSuchProcess):pass
   time.sleep(3 if s>=180 else 1)
 sel=0
 if s>=180:
  sel=int(sql("show global status like 'Com_select'").split()[1])-initial
  save(code+'.after')
 data=json.loads(file.read_text())
 v=lambda a,b='count':data.get(a,{}).get('values',{}).get(b,0)
 ok,bad=v('good'),v('bad')
 p99=v('totalms','p(99)')
 good=ok>=.95*r*s and bad<=.001*(ok+bad) and p99<=200 and ok+bad<=1.05*r*s and p.returncode==0
 line=[code,s,ok,bad,round(ok/s,2),v('totalms','avg'),p99,v('dropped_iterations'),sel,good]
 print(*line,flush=True)
 with (D/'stats.csv').open('a') as f:print(*line,sep=',',file=f)
 return good
def sweep(mode):
 trial(mode,'warm',100,30)
 lo=0
 for r in (100,300,500,1000,2000,3000,5000,8000,10000):
  if trial(mode,'probe',r,12):lo=r;continue
  hi=r
  for i in range(2):
   mid=(lo+hi)//2
   if trial(mode,'mid',mid,12):lo=mid
   else:hi=mid
  break
 return lo
modes=['NONE','REDIS_ONLY','MULTI_LEVEL']
if __name__=='__main__':
 for m in sys.argv[1:]:
  if m!='NONE':restart('seckill',m)
  assert 'strategy="'+m+'"' in metrics(29086)
  print(m,sweep(m),flush=True)
