import sys, csv
from pay_setup import *
sys.path.insert(0,'tools/faultlibs')
import pymysql
def read(db,query):
 with pymysql.connect(host='127.0.0.1',port=13337,user="paylab",password=pw,database=db,autocommit=True) as con:
  with con.cursor() as c:
   c.execute(query)
   return [col[0] for col in c.description],list(c.fetchall())
def export(db,filename,query):
 cols,rows=read(db,query)
 with (base/(filename+'.csv')).open('w',newline='') as f:
  w=csv.writer(f);w.writerow(cols);w.writerows(rows)
 return rows
if __name__=='__main__':
 for db in ('PayMock','PaySand'):
  print(db,read(db,"""select left(o.idempotency_key,1),o.status,p.status,p.last_error_code,count(*),min(query_count),max(query_count) from order_header o left join payment_transaction p on p.order_id=o.id group by 1,2,3,4""")[1])
  print(read(db,"select status,count(*) from order_stock_operation group by status")[1])
  if db=='PaySand':print(read(db,"select o.idempotency_key,o.status,p.status,p.last_error_code,p.query_count,p.next_query_at from order_header o join payment_transaction p on p.order_id=o.id")[1])
