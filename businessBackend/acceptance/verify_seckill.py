"""仅在独立 QA 库运行。秒杀服务的 SECKILL_STOCK_URL 须指向本脚本的故障代理。"""
import os
import re
import subprocess
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
from http.client import HTTPConnection
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from threading import Thread
from uuid import uuid4
from verify_trade import Client

DB = os.environ['SECKILL_QA_DB']
if not re.fullmatch('jianshan_qa_sk_[0-9_]+', DB):
    raise RuntimeError('只允许测试库')
BASE = 'http://127.0.0.1:18081'
ROOT = '/api/admin/seckill/activities'
drop = set()
seen = []


def sql(statement):
    return subprocess.check_output([os.getenv('MYSQL_BIN', 'mysql'), '--no-defaults', '-h127.0.0.1', '-P'+os.getenv('MYSQL_PORT','13317'),
        '-u'+os.environ['MALL_DB_USER'], '-D'+DB, '-N', '-B', '-e', statement], text=True).strip()


class Proxy(BaseHTTPRequestHandler):
    def forward(self):
        conn = HTTPConnection('127.0.0.1', 18084, timeout=6)
        body = self.rfile.read(int(self.headers.get('Content-Length', '0')))
        if self.headers.get('Transfer-Encoding', '').lower() == 'chunked':
            while True:
                length = int(self.rfile.readline().strip(),16)
                if not length:
                    self.rfile.readline()
                    break
                body += self.rfile.read(length)
                self.rfile.readline()
        headers = {'Content-Type':'application/json','X-Seckill-Token':self.headers['X-Seckill-Token']}
        conn.request(self.command, self.path, body, headers)
        reply = conn.getresponse()
        data = reply.read()
        conn.close()
        seen.append((self.command, self.path, reply.status))
        action = self.path.split('/')[-1]
        if action in drop and reply.status == 200:
            drop.remove(action)
            self.close_connection = True
            return
        self.send_response(reply.status)
        self.send_header('Content-Type', 'application/json')
        self.end_headers()
        self.wfile.write(data)

    do_GET = do_POST = forward


def wait(check):
    for _ in range(45):
        if check():
            return
        time.sleep(.5)
    raise AssertionError(seen[-6:])


def verify():
    client = Client(BASE)
    assert client.call(ROOT, expected=None)==401
    key = uuid4().hex[:10]
    cred = dict(username='qa_sk_'+key,password=uuid4().hex)
    client.register(cred)
    client.login(cred)
    assert client.call(ROOT,expected=None)==403
    assert sql("SELECT COUNT(*) FROM user_account WHERE username='%s'" % cred['username'])=='1'
    sql("UPDATE user_account SET role_id=1 WHERE username='%s'" % cred['username'])
    client.login(cred)
    auth = client.token()
    assert client.call(ROOT,'POST',{},None)==403
    print('session/CSRF OK')
    sql("INSERT INTO product(code,name,category,image_url,stock,price,active,version) VALUES "+
        ','.join("('SK%s%d','QA%d','QA','/products/qa.png',%d,50,1,0)"%(key,i,i,n)
                 for i,n in enumerate([1000,1,1000,1000])))
    a,b,c,d=map(int,sql("SELECT id FROM product WHERE code LIKE 'SK%s%%' ORDER BY id"%key).split())
    stock=lambda pid:int(sql('SELECT stock FROM product WHERE id=%d'%pid))
    def call(path='',method='GET',data=None,expected=200):
        return client.call(ROOT+path,method,data,expected,auth)
    def draft(ids,start=600,end=1200):
        now=datetime.now(timezone.utc)
        return dict(name=key,description='QA',startTime=(now+timedelta(seconds=start)).isoformat(),
            endTime=(now+timedelta(seconds=end)).isoformat(),paymentTimeoutMinutes=5,
            items=[dict(productId=i,seckillPrice='19.90',totalStock=100) for i in ids])
    def create(*args):
        return '/'+str(call('','POST',draft(*args),201)['id'])
    def action(path,cmd,status=200):
        return call(path+'/'+cmd,'POST',expected=status)
    path=create([a,b])
    call(path,'PUT',draft([b,a]))
    denied=action(path,'publish')
    assert denied['status']=='DRAFT' and denied['failureReason'] and (stock(a),stock(b))==(1000,1)
    call(path,'DELETE')
    assert call(path,expected=404)['code']=='ACTIVITY_NOT_FOUND'
    print('draft CRUD and all-or-nothing OK')
    x,y=create([a]),create([a])
    with ThreadPoolExecutor(2) as pool:
        codes=list(pool.map(lambda t: action(t,'publish',None),[x,y]))
    assert sorted(codes)==[200,409],codes
    winner=[x,y][codes.index(200)]
    assert action(winner,'publish')['status']=='SCHEDULED' and stock(a)==900
    assert call('?keyword='+key+'&status=SCHEDULED&page=1&size=1')['total']==1
    assert not call('?keyword='+key+'&page=100')['items']
    assert call(winner,'PUT',draft([a]),409)['code']=='STATE_CONFLICT'
    product='/api/admin/products/'+str(a)
    version=int(sql('SELECT version FROM product WHERE id=%d'%a))
    assert client.call(product+'/status','PUT',dict(active=False,version=version),409,auth)['code']=='PRODUCT_IN_SECKILL'
    assert client.call(product+'?version='+str(version),'DELETE',None,409,auth)['code']=='PRODUCT_IN_SECKILL'
    assert action(winner,'cancel')['items'][0]['returnedStock']==100
    action(winner,'cancel')
    assert stock(a)==1000
    print('overlap, protection, duplicate publish and return OK')
    path=create([c,d])
    drop.add('allocate')
    assert action(path,'publish',202)['status']=='PUBLISHING' and stock(c)==stock(d)==900
    assert action(path,'publish',202)['status']=='PUBLISHING'
    wait(lambda: call(path)['status']=='SCHEDULED')
    assert stock(c)==stock(d)==900
    drop.add('return')
    assert action(path,'cancel',202)['items'][0]['pendingReturnStock']==100
    wait(lambda: call(path)['items'][0]['returnedStock']==100)
    assert stock(c)==stock(d)==1000
    assert len([r for r in seen if r[0]=='GET'])>=2
    print('lost allocation and return responses recovered OK')
    path=create([a],-60,300)
    assert action(path,'publish')['status']=='ONGOING'
    sql('UPDATE seckill_activity_item SET available_stock=20 WHERE activity_id='+path[1:])
    assert action(path,'end')['items'][0]['returnedStock']==20 and stock(a)==920
    assert action(path,'end')['status']=='ENDED' and stock(a)==920
    print('only 20 of 100 returned OK')
    path=create([c],-60,4)
    action(path,'publish')
    wait(lambda: call(path)['items'][0]['returnedStock']==100)
    assert stock(c)==1000
    print('natural end OK')
    verify_replay(d,stock)


def verify_replay(pid,stock):
    # 使用独立业务号直接重放商品服务请求，不依赖管理接口去重。
    token = os.getenv("SECKILL_INTERNAL_TOKEN") or os.environ["TRADE_INTERNAL_TOKEN"]
    headers = {"X-Seckill-Token":token}
    api = Client("http://127.0.0.1:18084")
    base = "/internal/seckill/stock/"
    original = "QA-"+uuid4().hex
    line = dict(productId=pid,quantity=100,price="19.90")
    batch = dict(direction="ALLOCATE",lines=[line])
    allocate = base+original+"/allocate"
    assert api.call(allocate,"POST",batch,None)==403
    def send(path,body):
        return api.call(path,"POST",body,200,headers)
    saved = send(allocate,batch)
    assert saved["status"]=="SUCCESS" and send(allocate,batch)==saved and stock(pid)==900
    line["quantity"]=101
    assert api.call(allocate,"POST",batch,409,headers)["code"]=="TRANSFER_CONFLICT"
    batch.update(direction="RETURN",originalNo=original)
    line["quantity"]=60
    path=base+"QA-"+uuid4().hex+"/return"
    saved=send(path,batch)
    assert saved["status"]=="SUCCESS" and send(path,batch)==saved and stock(pid)==960
    assert send(base+"QA-"+uuid4().hex+"/return",batch)["status"]=="REJECTED" and stock(pid)==960
    line["quantity"]=40
    assert send(base+"QA-"+uuid4().hex+"/return",batch)["status"]=="SUCCESS" and stock(pid)==1000
    print("replay, conflicting payload and cumulative return cap OK")


if __name__ == '__main__':
    with ThreadingHTTPServer(('127.0.0.1',18087), Proxy) as proxy:
        Thread(target=proxy.serve_forever,daemon=True).start()
        try:
            verify()
        finally:
            proxy.shutdown()
