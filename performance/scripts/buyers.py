import json,http.client,concurrent.futures as cf,os,subprocess as sp,secrets,pathlib
from http.cookies import SimpleCookie
env=dict(os.environ)
cfg=dict(l.strip().split('=',1) for l in open('.env',encoding='utf-8-sig') if '=' in l)
env.update(MYSQL_PWD=cfg['PERF_DB_PASSWORD'],REDISCLI_AUTH=cfg['PERF_REDIS_PASSWORD'])
def sql(q):
 return sp.check_output('docker compose exec -T -e MYSQL_PWD mysql mysql -N -B -u mall_perf Ecommerce_Perf'.split(),input=q.encode(),env=env).decode().strip()
def auth(i,reg=False):
 c=http.client.HTTPConnection('127.0.0.1',19083 if reg else 19081,timeout=30)
 cookie=''
 def call(path,body=None,headers={}):
  nonlocal cookie
  c.request('POST' if body else 'GET','/api/mall/auth/'+path,json.dumps(body) if body else None,{'Content-Type':'application/json','Cookie':cookie,**headers})
  r=c.getresponse();data=r.read()
  for k,v in r.getheaders():
   if k.lower()=='set-cookie' and 'MALL_SESSION=' in v:cookie=v.split(';')[0]
  if r.status not in [200,201]:raise ValueError(path,r.status,data[:120])
  return json.loads(data)['data']
 tok=call('csrf')
 name='buyperf%04d'%i
 u=call('register' if reg else 'login',dict(username=name,password=pw),{tok['headerName']:tok['token']})
 assert u['username']==name
 tok=call('csrf');c.close()
 return (u['userId'],cookie,tok['token'])
if __name__=='__main__':
 f=pathlib.Path('results/buy.pass')
 if not f.exists():f.write_text('Ab9-'+secrets.token_hex(9))
 pw=f.read_text()
 if sql("select count(*) from user_account where username='buyperf0001'")=='0':auth(1,True)
 if sql("select count(*) from user_account where username='buyperf0002'")=='0':
  sql("""start transaction;
insert into user_account(user_id,username,password_hash)
with recursive n(i) as (select 2 union all select i+1 from n where i<1000)
select concat('MALL-',uuid()),concat('buyperf',lpad(i,4,'0')),a.password_hash from n join user_account a on a.username='buyperf0001';
insert into user_profile(user_id,nickname) select user_id,username from user_account where username regexp '^buyperf[0-9]{4}$' and username<>'buyperf0001';
insert into user_address(user_id,recipient_name,recipient_phone,region,detail_address,is_default) select user_id,username,'13800000000','test','test',1 from user_account where username regexp '^buyperf[0-9]{4}$';
commit;""")
 with cf.ThreadPoolExecutor(10) as pool:users=list(pool.map(auth,range(1,1001)))
 assert len(set(x[0] for x in users))==len(set(x[1] for x in users))==1000
 pathlib.Path('results/session.csv').write_text(''.join(','.join(x)+'\n' for x in users))
 print('1000 independent sessions')
