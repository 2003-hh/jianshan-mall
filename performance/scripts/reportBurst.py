from pathlib import Path
import csv,collections,statistics as st,math
groups={'原实现':[3,7,8],'连续领取':[11,12,13]}
times={};lines=[];summary=[]
for d in sorted(Path('results').glob('buy-940*')):
 if not (d/'orders.tsv').exists():continue
 a=int(d.name[-3:])
 raw=list(csv.DictReader((d/'raw.jtl').open()))
 rows=[r for r in raw if r['label']=='purchase']
 orders=[l.split('\t') for l in (d/'orders.tsv').read_text().splitlines()]
 users={r['uid'] for r in rows}
 sold=sum(r['code']=='SOLD_OUT' for r in rows)
 accepted=[(r['uid'],r['ticket']) for r in rows if r['code']=='OK']
 assert set(accepted)=={(o[0],o[3]) for o in orders} and all(o[2]=='1' and o[4]=='CREATED' for o in orders)
 assert len(set(o[0] for o in orders))==len(set(o[1] for o in orders))==len(orders)
 assert (d/'left.txt').read_text()=='0 0'
 t0=min(int(r['timeStamp']) for r in rows)/1000
 end=lambda r:(int(r['timeStamp'])+int(r['elapsed']))/1000
 dur=max(map(end,rows))-t0
 span=max(int(r['timeStamp']) for r in rows)/1000-t0
 t=sorted(float(o[6]) for o in orders)
 times[a]=(t[-1]-t[0],t[-1]-t0)
 valid=[r for r in rows if r['code'] in ('SOLD_OUT','OK')]
 elapsed=sorted(int(r['elapsed']) for r in valid)
 unique={}
 for r in valid:
  if r['code']=='OK':unique[r['ticket']]=min(end(r),unique.get(r['ticket'],float('inf')))
 line=[d.name[-6:],len(users),len(rows),round(span,2),len(orders),len(accepted)-len(unique),sold,len(rows)-len(valid),round(len(valid)/dur,1),*[elapsed[math.ceil(len(valid)*y)-1] for y in [.95,.99]],round(len(unique)/(max(unique.values())-t0),1),round(times[a][0],2),round(times[a][1],2)]
 print(line)
 lines.append('| '+' | '.join(map(str,line))+' |')
for group,ids in groups.items():
 span,total=[st.median(x) for x in zip(*(times[i] for i in ids))]
 summary.append(f'|{group}|{span:.2f}|{999/span:.1f}|{total:.2f}|')
print(summary)
report="""# 秒杀异步建单优化复测

## 1000 人抢 1000 件

同机经隔离网关，预先完成登录、CSRF 和连接准备。每轮使用新的活动与 1000 件独立库存，避免把售罄快速返回误当作建单能力。前后各三轮共 6000 次抢购，逐笔按用户、抢购凭证、订单号和数量核对。每轮 1000 个不同买家、1000 个订单、两端剩余库存均为零。

|版本|首单到末单中位数（秒）|区间建单速率（单/秒）|首个请求到末单中位数（秒）|
|---|---:|---:|---:|
"""+'\n'.join(summary)+"""

采用 940003、940007、940008 对比 940011–940013。首单至末单按 MySQL seckill_order.updated_at 对应 CREATED 的时间差计算，区间包含 999 个相邻间隔，首尾跨度缩短约 61.8%。首个请求到末单同时使用 JMeter 和隔离库的时间戳，受启动开销及前序任务清理干扰。只用前者说明批量建单阶段的改善，不宣称接口提速 61.8%。

## 诊断及改动

- 940001 中秒杀服务 Hikari 连接占满 10 个，等待线程采样达到 188。940004–940006 仅把实验连接池改到 24，重复提交组的 P99 从 2458 ms 变到 2547 ms，未见一致改善。后续恢复为 10，不调整开发库配置。
- 940003 在首末单间出现 32 个超过 0.8 秒的空档，累计约 32 秒。原 OrderPublisher 每轮只从 Redis 待建单集合领取 32 条，整批处理结束后再等一秒。领取由 ReservationStock.claim 负责。
- 新版满批时直接接着领取，每次调度最多 8 批，每批仍只租用 32 条。未满、失败或中断即停止继续领取。空闲时保留原调度周期，保留 10 秒可见性超时、逐条发布确认、持久化与消费幂等。增加的是有积压时的投递密度，需要关注后续队列积压和故障恢复。
- 940001–940003、940007–940008 为原版，940009 起为新版。先测原版再测新版，单机共享资源会影响结果。未进行故障注入。实验中放宽的是隔离网关单 IP 额度，账号限流及资格校验均保留。

## 原始结果核对

|活动|用户|请求|发起跨度秒|订单|复用|售罄|异常|有效响应/s|P95 ms|P99 ms|预扣受理/s|首末单秒|请求至末单秒|
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
"""+'\n'.join(lines)+"""

有效响应含售罄，延迟只统计有效业务响应。预扣受理速率以唯一凭证数除以首个请求至最后一张新凭证首次返回的时间，是客户端近似值，并非 Lua 内部耗时。每轮检查抢购凭证与订单一一匹配，未发现超卖或重复单。结果在 performance/results/buy-活动号 下，含 raw.jtl、orders.tsv、resources.txt 和 left.txt。脚本在 performance/scripts/burst.py 与 reportBurst.py。
"""
Path('../docs/秒杀异步建单优化复测.md').write_text(report,encoding='utf8')
