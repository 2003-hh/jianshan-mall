"""Read existing JTL, SQL counters and historical Prometheus metrics. No load generation."""
import csv, json, math, re, statistics, sys, urllib.parse, urllib.request
from pathlib import Path

folder = Path(sys.argv[1])
def snapshot(name):
    sql = dict(line.split() for line in (folder / (name+'.sql.tsv')).read_text().splitlines())
    metrics = (folder / (name+'.metrics')).read_text()
    return {**{k:int(v) for k,v in sql.items()},
            **{k:int(float(v)) for k,v in re.findall(r'event="(\w+)".*?} ([\d.eE+-]+)',metrics)}}

def delta(name):
    a,b = snapshot(name+'-before'),snapshot(name+'-after')
    if any(b[k]<v for k,v in a.items()):
        raise ValueError('Counter reset: '+name)
    return {k:b[k]-v for k,v in a.items()}

def resources(start,end):
    # Only the experiment targets. Keep raw samples for later review.
    path = folder / ('resources-'+str(start)+'.json')
    if not path.exists():
        q = '{job="jianshan-cache-perf",__name__=~"process_cpu_usage|jvm_memory_used_bytes|jvm_threads_live_threads|hikaricp_connections_active|hikaricp_connections_pending|jvm_gc_pause_seconds_sum"}'
        url = 'http://127.0.0.1:9090/api/v1/query_range?'+urllib.parse.urlencode(dict(query=q,start=start,end=end,step=5))
        data = json.load(urllib.request.urlopen(url,timeout=10))['data']['result']
        if data: path.write_text(json.dumps(data))
    else: data=json.loads(path.read_text())
    cpu={}
    for row in data:
        if row['metric']['__name__']=='process_cpu_usage':
            val=[float(v) for t,v in row['values'] if math.isfinite(float(v))]
            if val: cpu[row['metric']['service']]=round(statistics.mean(val)*100,3)
    return cpu

results=[]
for f in sorted(folder.glob('r*-after.sql.tsv')):
    name=f.name.split('-after')[0]
    with (folder/(name+'.jtl')).open(encoding='utf-8-sig') as fp:
        sample=list(csv.DictReader(fp))
    ok=[r for r in sample if r['success']=='true' and r['responseCode']=='200']
    times=sorted(int(r['elapsed']) for r in ok)
    start=min(int(r['timeStamp']) for r in sample)
    end=max(int(r['timeStamp'])+int(r['elapsed']) for r in sample)
    n=len(ok)
    diff=delta(name)
    cpu=resources(math.ceil(start/1000)+5,end//1000)
    row=dict(run=name,ok=n,errors=len(sample)-n,qps=round(n*1000/(end-start),2),
             avg=round(statistics.mean(times),3),p95=times[math.ceil(n*.95)-1],p99=times[math.ceil(n*.99)-1],
             **diff,select_per_1k=round(diff['Com_select']*1000/n,2),
             redis_per_1k=round(diff['redis_read']*1000/n,2),
             origin_per_1k=round(diff['origin']*1000/n,2),
             cpu_gateway=cpu.get('api-gateway'),cpu_product=cpu.get('product-service'),cpu_seckill=cpu.get('seckill-service'))
    results.append(row)
if results:
    with (folder/'summary.csv').open('w',newline='',encoding='utf-8-sig') as fp:
        writer=csv.DictWriter(fp,fieldnames=list(results[0]))
        writer.writeheader()
        writer.writerows(results)
    print('idle',delta('idle'))
    for mode in ('NONE','REDIS_ONLY','MULTI_LEVEL'):
        items=[r for r in results if r['run'].endswith('-'+mode)]
        if not items:continue
        print(mode,len(items),sum(r['ok'] for r in items),sum(r['errors'] for r in items),
              {k:statistics.median(r[k] for r in items) for k in ('qps','avg','p95','p99','Com_select','select_per_1k','redis_per_1k','origin_per_1k','product_call','cpu_seckill') if all(r[k]!=None for r in items)})
