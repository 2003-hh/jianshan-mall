from pathlib import Path
import csv,json,re,statistics as st
d=Path("results/round2")
groups={}
lines=[]
for c,s,ok,bad,r,avg,p99,drop,sel,passed in csv.reader((d/'stats.csv').open()):
 if s!='180':continue
 m,_,level=c.split('-')
 metric=json.loads((d/(c+'.json')).read_text())
 actual=metric['good']['values']['rate']
 seconds=int(ok)/actual
 def events(when):
  text=(d/(c+'.'+when+'29086')).read_text()
  return {k:float(v) for k,v in re.findall(r'jianshan_seckill_info_events_total.*?event="(.*?)",source="request".*?\} (.*)',text)}
 a,b=events('before'),events('after')
 per=lambda k:round((b[k]-a[k])*1000/int(ok),2)
 if passed=='True' and seconds>=179.9:
  groups.setdefault((m,level),[]).append((actual,float(p99),float(sel)*1000/int(ok),per('redis_read'),per('origin')))
 lines.append(f'|{c}|{seconds:.1f}|{ok}|{bad}|{actual:.1f}|{float(p99):.0f}|{float(sel)*1000/int(ok):.2f}|{per("redis_read")}|{per("origin")}|{"通过" if passed=="True" else "未通过"}|')
print({k:[len(v),*map(st.median,zip(*v))] for k,v in groups.items()})
report="""# 秒杀活动详情阶梯压测

单机隔离实验。经网关查询同一场 20 件商品的活动，保留状态、版本和实时库存检查。A 不缓存详情，B 用 Redis，C 用 Caffeine + Redis。k6 恒定到达率，空操作校准 5000 次/秒持续 6 秒，记录 30000 次。换组重启实验秒杀进程，预跑 30 秒，探测档每档 12 秒，正式档每轮 180 秒。校验 HTTP 状态、活动、20 件商品的价格和库存展示。P99 按客户端调用前后时间统计，包含等连接，不含 JSON 断言。

## 三轮均通过的最高实测档

|策略|目标请求/秒|实际成功请求/秒中位数|P99 中位数 ms|每千成功请求 SELECT|每千成功请求 Redis 详情读取|
|---|---:|---:|---:|---:|---:|
"""
for (m,l),v in groups.items():
 if len(v)>=3:report+=f'|{m}|{l}|'+'|'.join(f'{st.median(x):.2f}' for x in list(zip(*v))[:4])+'|\n'
report+="""
验收要求 P99 ≤ 200 ms，错误率 ≤ 0.1%，成功吞吐达到目标 95%，起发量在目标 ±5% 内。保护性停止条件为累计错误数到达 20 后由 k6 定期检查，触发时提前中止，即使比例较低也不计通过。采用每档下调约 20% 的方式补测，首轮按 ABC、BCA、CAB 轮换，后续按策略补齐。表中仅表示测试通过档，尚未确定理论上限。压测机和服务同机，受连接、调度与竞争影响。

## 逐轮记录

|轮次与目标|秒|成功|异常|成功/秒|P99 ms|千请求 SELECT|千请求 Redis 详情读取|千请求回源|结论|
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
"""+'\n'.join(lines)+"""

MySQL 使用隔离库实例 Com_select 差值，包含其他实验服务后台查询。Redis 列仅计算详情条目，不能代表全部 Redis 操作。各档负载不同，不能用本表直接算同负载资源降幅。等负载延迟与查询成本见[固定负载报告](秒杀活动详情固定负载实验报告.md)。原始数据保存在 performance/results/round2，包含 k6 汇总、服务计数器快照、CPU 和连接池采样。stats.csv 的第五列按预定时长折算，提前中止轮次以本报告按实际耗时统计为准。
"""
Path('../docs/秒杀活动详情阶梯压测报告.md').write_text(report,encoding='utf8')
