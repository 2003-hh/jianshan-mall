import buyers as b,sys
n=int(sys.argv[1])
assert n in (3000,5000,10000)
b.pw=b.pathlib.Path('results/buy.pass').read_text()
old=int(b.sql("select count(*) from user_account where username regexp '^buyperf[0-9]{4,5}$'"))
assert 1000<=old<=n
for j in range(old+1,n+1,1000):
 hi=min(j+999,n)
 b.sql(f"""start transaction;
 insert into user_account(user_id,username,password_hash)
 with recursive nums(i) as (select {j} union all select i+1 from nums where i<{hi})
 select concat('MALL-',uuid()),concat('buyperf',if(i>=10000,i,lpad(i,4,'0'))),a.password_hash from nums join user_account a on a.username='buyperf0001';
 insert into user_profile(user_id,nickname) select user_id,username from user_account where username regexp '^buyperf[0-9]{{4,5}}$' and cast(substr(username,8) as unsigned) between {j} and {hi};
 insert into user_address(user_id,recipient_name,recipient_phone,region,detail_address,is_default) select user_id,username,'13800000000','test','test',1 from user_account where username regexp '^buyperf[0-9]{{4,5}}$' and cast(substr(username,8) as unsigned) between {j} and {hi};
 commit;""")
f=b.pathlib.Path('results/session.csv')
users=f.read_text().splitlines()
with b.cf.ThreadPoolExecutor(8) as pool:
 users.extend(','.join(x) for x in pool.map(b.auth,range(len(users)+1,n+1)))
assert len({l.split(',')[0] for l in users})==len({l.split(',')[1] for l in users})==n
f.write_text('\n'.join(users)+'\n')
print(len(users),'sessions ready')
