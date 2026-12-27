from summaryBuy import *
warm=[r for r in out if 930011<=int(r[0][-6:])<=930016]
assert len(warm)==6
cpu=collections.defaultdict(list);heap=collections.defaultdict(list)
for row in warm:
 d=Path('results')/row[0]
 raw=list(csv.DictReader((d/'raw.jtl').open()))
 prep=[r for r in raw if r['label']=='prepare']
 print(d,len(prep),sum(r['responseCode']!='200' for r in prep))
 purchase=[r for r in raw if r['label']=='purchase']
 start=min(int(r['timeStamp']) for r in purchase)/1000
 end=max(int(r['timeStamp'])+int(r['elapsed']) for r in purchase)/1000
 for line in (d/'resources.txt').read_text().splitlines():
  ts,port,metric=line.split(' ',2)
  if not start<=float(ts)<=end+1:continue
  if 'process_cpu_usage' in metric:cpu[port].append(float(metric.split()[-1])*100)
  elif 'area="heap"' in metric:
   if 'G1 Eden Space' in metric:heap[port].append(0)
   if heap[port]:heap[port][-1]+=float(metric.split()[-1])/1048576
def med(g,i):return statistics.median(r[i] for r in g)
report="""# 见山商城 · 秒杀抢购实验

## 场景与结果

本机单实例，通过实验网关访问抢购 POST 接口。每轮 1000 个独立账号、100 件库存、一人一件。A 组每人一次，B 组随机打散 1200 个请求，其中 200 个账号各提交两次。每轮使用全新的活动和商品，避免前一轮库存及限购记录干扰。测试从预置的活动库存开始，截止到异步建单，不包括支付。

| 活动 | 组 | 发起跨度 ms | 有效响应/秒 | 平均 ms | P99 ms | 受理响应 | 重用凭证 | 售罄 | 技术错误 | 订单 | 重复订单 | 凭证差异 | MySQL / Redis 余量 |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|
"""
for r in warm:
 report+='| '+' | '.join(map(str,[r[0][-6:],'B' if r[3] else 'A']+r[4:-1]+[r[-1].replace(' ',' / ')]))+' |\n'
for label,g in [('A',warm[::2]),('B',warm[1::2])]:
 report+=f"\n{label} 组三轮中位数为每秒 {med(g,5)} 个业务响应，平均 {med(g,6)} ms，P99 为 {med(g,7)} ms。\n"
report+=f"""
共计 {sum(r[1] for r in warm)} 次抢购请求，{sum(r[11] for r in warm)} 次技术错误，{sum(r[9] for r in warm)} 次重复返回同一账号的同一凭证。累计生成 {sum(r[12] for r in warm)} 个订单，同一活动内同一用户多出的订单共 {sum(r[13] for r in warm)} 个。

## 统计方法

- 通过隔离库生成测试账号与默认地址。Python 经网关完成登录、获取独立 Cookie 和 CSRF 令牌。JMeter 5.6.3 先请求 CSRF 接口建立连接，同步等待后在约 1 秒内发起抢购。准备请求不计入结果。只在实验网关放宽单 IP 限流，保留账号限流、身份和收货地址校验。
- 受理包含 PENDING 和 CREATED，按用户与凭证号去重。409 SOLD_OUT 属于正常业务反馈。有效响应数除以首个抢购开始至最后响应结束的秒数，得到该轮业务响应速率。平均值和 P99 只统计收到明确业务响应的请求，包含售罄，不含异步建单时间。不能据此推断极限 QPS。
- 对每个活动，按商品从 order_item 独立查订单，关联 order_header 和 seckill_order，核对用户、数量 1、凭证号及 CREATED 状态。凭证差异为响应与落库的用户和凭证组合的对称差大小。另查 MySQL available_stock 和 Redis left。
- 在抢购窗口至末条响应后约一秒内采样各 JVM 的 Prometheus 指标。下表为采样最大值，进程 CPU 口径来自 process_cpu_usage，短时采样可能漏峰。

| 进程 | CPU | 已用堆 MiB |
|---|---:|---:|
"""
for port,name in zip(['29081','29083','29085','29086'],['网关','用户','交易','秒杀']):
 if cpu[port] and heap[port]:report+=f'| {name} | {max(cpu[port]):.1f}% | {max(heap[port]):.1f} |\n'
report+="""
## 连接建立对结果的影响

同步新建连接的 930003 轮中，1000 次请求在 25 ms 内发起，770 次连接被拒，36 次网关返回 500。随后 930005 至 930010 六轮按约一秒发起，仍有 3923 次连接失败。保留这些记录，不能据预连接组声称新建连接也能全部通过。尚未单独定位操作系统、网关或客户端中的具体限制。930001 在 JMeter 加载配置时中止，无抢购样本。

实验文件在 performance/results/buy-活动号 下，包括 raw.jtl、orders.tsv、left.txt 和 resources.txt。汇总见 performance/results/buy-summary.csv。实验脚本位于 performance/scripts。服务使用本机 Docker 隔离库 Ecommerce_Perf、Redis 16386 和 RabbitMQ 5687。未改动商城业务代码。
"""
Path('../docs/秒杀高并发抢购实验报告.md').write_text(report,encoding='utf8')
