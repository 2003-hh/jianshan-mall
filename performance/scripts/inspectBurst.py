from pathlib import Path
import csv,collections,sys
for name in sys.argv[1:]:
 d=Path('results/buy-'+name)
 if not (d/'raw.jtl').exists():continue
 R=[r for r in csv.DictReader((d/'raw.jtl').open()) if r['label']=='purchase' and r.get('elapsed')]
 if not R:continue
 start=min(float(r['timeStamp']) for r in R)/1000
 elapsed=sorted(int(r['elapsed']) for r in R)
 end=max(int(r['timeStamp'])+int(r['elapsed']) for r in R)/1000
 print(name,len(R),round(len(R)/(end-start),2),elapsed[int(len(R)*.99)-1],collections.Counter(r.get('code') for r in R))
 v=collections.defaultdict(list)
 for line in (d/'resources.txt').read_text().splitlines():
  if len(line.split())<4:continue
  t,p,m,x=line.split()[:4]
  if float(t)<start-1.3:continue
  if p in ['29083','29086'] and m.startswith(('hikaricp_connections_pending','hikaricp_connections_acquire_seconds_sum','hikaricp_connections_active','process_cpu_usage')):v[p+' '+m.split('{')[0]].append(float(x))
 print({k:round((max(z)-min(z) if k.endswith('sum') else max(z)),2) for k,z in v.items()})
 if (d/'orders.tsv').exists():
  o=[r.split('\t') for r in (d/'orders.tsv').read_text().splitlines()]
  t=sorted(float(r[6]) for r in o)
  print(len(o),round(t[-1]-start,2),round(t[-1]-t[0],2),sorted([(round(y-x,2),i+1) for i,(x,y) in enumerate(zip(t,t[1:]))],reverse=True)[:5])
