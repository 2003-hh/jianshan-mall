from pay_read import *
import collections,statistics
def audit(db):
 rows=export(db,db+'-orders',"""select o.idempotency_key,o.order_no,o.status,o.payment_status,p.payment_no,p.status pay_state,p.amount,p.query_count,p.last_error_code,
  s.status stock_ledger,i.product_id,v.stock,p.created_at,p.updated_at,p.paid_at,p.closed_at,o.cancelled_at
  from order_header o join order_item i on i.order_id=o.id join product v on v.id=i.product_id
  join payment_transaction p on p.order_id=o.id join order_stock_operation s on s.order_no=o.order_no and s.product_id=0 order by o.id""")
 stocks=export(db,db+'-stock','select product_id,was,now_stock,stamp from lab_audit order by id')
 changes=export(db,db+'-payments','select payment_no,status,err,cnt,stamp from pay_audit order by id')
 tx=collections.defaultdict(list);flow=collections.defaultdict(list)
 for id,a,b,dt in stocks:tx[id].append((a,b))
 for p,status,err,n,dt in changes:flow[p].append((status,err,n,dt))
 print(db,collections.Counter((r[0][0],r[2],r[3],r[5],r[8],r[9],r[11]) for r in rows))
 if db=='PaySand':
  for row in rows:print(row[0],row[2],row[7],row[8],tx[row[10]])
  return
 calls=list(csv.reader((base/'calls.csv').open()))
 assert len(rows)==len(set(r[1] for r in rows))==len(set(r[4] for r in rows))==len(calls)==400
 assert {tuple(c[2:4]) for c in calls}=={(r[1],r[4]) for r in rows}
 for c in calls:assert c[4:]==(['5','1'] if c[0]=='B' else ['1','1'])
 for g in 'ABCD':
  selected=[r for r in rows if r[0][0]==g]
  assert len(selected)==100
  elapsed=[]
  for r in selected:
   expected={'A':('PAID_PENDING_SHIPMENT','PAID','SUCCEEDED','RESERVED',0),'C':('PAID_PENDING_SHIPMENT','PAID','SUCCEEDED','RESERVED',0),'B':('PENDING_PAYMENT','UNPAID','PENDING','RESERVED',0),'D':('CANCELLED','UNPAID','CLOSED','RELEASED',1)}[g]
   assert (r[2],r[3],r[5],r[9],r[11])==expected and str(r[6])=='0.01'
   assert tx[r[10]]==([(1,0),(0,1)] if g=='D' else [(1,0)])
   if g in 'AC':
    code='CHANNEL_CLOSE_UNCONFIRMED' if g=='A' else 'CHANNEL_QUERY_UNAVAILABLE'
    t=next(dt for status,err,n,dt in flow[r[4]] if status=='PENDING' and err==code)
    assert r[7]>=2 and r[14] and r[16] is None
    elapsed.append((r[13]-t).total_seconds())
   if g=='D':assert r[15] and r[16] and r[14] is None
  print(g,len(selected),statistics.median(elapsed) if elapsed else '-',max(elapsed,default=0))
audit('PayMock');audit('PaySand')
