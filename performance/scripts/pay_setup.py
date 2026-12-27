from pathlib import Path as P
import os,subprocess as sp,time,secrets,zipfile
base=P('results/payment');base.mkdir(exist_ok=True)
pwfile=base/'local.pass'
if not pwfile.exists():
 pwfile.write_text(secrets.token_hex(18))
pw=pwfile.read_text().strip()
env=dict(os.environ,MYSQL_ROOT_PASSWORD=pw,MYSQL_PWD=pw)
def run(*args,**kw):return sp.run(args,env=env,check=True,**kw)
name='jianshan-payment-lab-13337'
if __name__=='__main__':
 run('docker','run','--pull=never','-d','--rm','--name',name,'--label','js.lab=payment-13337','-p','127.0.0.1:13337:3306','-e','MYSQL_ROOT_PASSWORD','mysql:8.0')
 for i in range(80):
  if sp.run(['docker','exec','-e','MYSQL_PWD',name,'mysql','-h127.0.0.1','-uroot','-e','select 1'],env=env,capture_output=True).returncode==0:break
  time.sleep(1)
 schema=P('data/schema.local.sql').read_text(encoding='utf-8-sig')
 command=['docker','exec','-i','-e','MYSQL_PWD',name,'mysql','-uroot']
 run(*command,input=f"CREATE USER 'paylab'@'%' IDENTIFIED BY '{pw}';".encode())
 for db in ['PayMock','PaySand']:
  run(*command,input=(schema.replace('Ecommerce_Perf',db)+f"""
  INSERT INTO product_category(id,name) VALUES(901,'PAYLAB');
  CREATE TABLE lab_audit(id bigint auto_increment primary key,product_id bigint, was int, now_stock int, stamp datetime(6) default current_timestamp(6));
  CREATE TRIGGER lab_stock AFTER UPDATE ON product FOR EACH ROW INSERT INTO lab_audit(product_id,was,now_stock) VALUES (NEW.id,OLD.stock,NEW.stock);
  GRANT SELECT,INSERT,UPDATE,DELETE ON {db}.* TO 'paylab'@'%';
  """).encode())


