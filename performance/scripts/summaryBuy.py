import csv,math,statistics,collections,sys
from pathlib import Path
out=[]
for d in sorted(Path('results').glob('buy-93*')):
 if not (d/'left.txt').exists():continue
 R=[r for r in csv.DictReader((d/'raw.jtl').open()) if r['label']=='purchase']
 O=[s.split('\t') for s in (d/'orders.tsv').read_text().splitlines()]
 start=[int(r['timeStamp']) for r in R]
 end=[t+int(r['elapsed']) for t,r in zip(start,R)]
 resp=[r for r in R if (r['code']=='OK' and r['state'] in ('PENDING','CREATED')) or r['code']=='SOLD_OUT']
 tickets=[(r['uid'],r['ticket']) for r in resp if r['code']=='OK']
 good={(o[0],o[3]) for o in O if o[4]=='CREATED' and o[2]=='1'}
 elapsed=sorted(int(x['elapsed']) for x in resp)
 n=len(resp)
 dur=(max(end)-min(start))/1000
 users=collections.Counter(r['uid'] for r in R)
 row=[d.name,len(R),len(users),sum(x>1 for x in users.values()),max(start)-min(start),round(n/dur,1),round(statistics.mean(elapsed),1),elapsed[math.ceil(n*.99)-1],len(tickets),len(tickets)-len(set(tickets)),n-len(tickets),len(R)-n,len(O),len(O)-len(set(o[0] for o in O)),len(set(tickets)^good),(d/'left.txt').read_text()]
 print(*row)
 print(collections.Counter(x['responseCode'][:9] for x in R if x['code'] not in ['OK','SOLD_OUT']))
 out.append(row)
with open('results/buy-summary.csv','w',newline='') as f:
 w=csv.writer(f);w.writerow('round requests users retryUsers spanMs businessRps avgMs p99Ms accepted reused soldOut errors orders duplicate mismatched remaining'.split());w.writerows(out)

