# 青橙优选智能客服 Agent

## 本地运行

在电商完整版根目录执行以下命令。需要商城 Java 网关与独立 Redis 已启动。默认复用Agent Redis 的 16389 端口，已运行时无需另起实例。商城 Redis 端口不变。

```powershell
python -m pip install -r agentBackend/requirements.txt
Set-Location agentBackend/app
python -m uvicorn main:app --host 127.0.0.1 --port 8000
```

在另一个终端进入 agentDebugFrontend，使用 npm run dev 启动调试台，默认 http://127.0.0.1:5173 。前端 VITE_AGENT_BASE_URL 对应 Python 服务，VITE_ECOMMERCE_BASE_URL 与 Python 的 ECOMMERCE_BASE_URL 指向同一 Java 网关，默认 http://127.0.0.1:8081 。调试服务通过网关访问 mall-service 的 /api/agent 接口。

## 连接青橙优选

1. 在同一浏览器登录商城，使用与调试台相同的主机名。例如商城和调试台都用 127.0.0.1，端口可以不同。登录凭证是 HttpOnly 的 MALL_SESSION。
2. 从电商完整版、businessBackend 或 mall-service 目录启动 mall-service。默认直连 personal-service 8083、product-service 8084 和 trade-service 8085。地址可通过 AGENT_PERSONAL_URL、AGENT_PRODUCT_URL、AGENT_TRADE_URL 指定。
3. 重启 Python 服务与调试台开发服务器，点击「连接商城账号」。连接时显示最近十笔订单，也支持直接输入完整 JM- 订单号。切换商城账号后需重新连接。演示模式不读取真实订单。
4. 调试台 Vite 将 /api/agent/delegate 同源代理到本机网关 8081。默认接受 127.0.0.1 或 localhost 的 5173 端口。改变部署地址时同步调整代理与 AGENT_CONSOLE_ORIGIN。

### 委托边界

- mall-service 向个人服务核实登录态，签发有效期 180 秒的随机委托。调试台每次请求重新获取，不持久化。商城 Cookie 由 Java 端保管，Python 不接收。委托在单个 mall-service 实例内有效。
- Python 使用独立服务密钥和委托调用私有接口。用户 ID、昵称与订单候选由服务端确定，忽略浏览器填写的真实用户身份。交易服务继续使用原有会话校验。
- 本地共享密钥保存在被忽略的 agentBackend/.jianshan/bridge.properties。不要提交或发送此文件。新环境或分开部署时在两个服务端配置相同的 AGENT_BRIDGE_TOKEN，禁止放入 VITE 环境变量。历史服务令牌不用于新私有接口。
- 商品读取公开目录。物流读取交易服务的轨迹，售后资格读取 options，售后进度按当前用户分页并筛选订单。人工审批恢复时重新核实资格，审批仍为模拟，不提交申请或触发退款。

保留 agentBackend/agent.env 的模型与向量服务配置。JIANSHAN_AGENT_REDIS_URL 默认 redis://127.0.0.1:16389/0，CHROMA 本地数据默认存放于 agentBackend/.jianshan/chroma，可通过 JIANSHAN_AGENT_CHROMA_DIR 指定绝对路径。若没有现成的Agent Redis，可单独启动：

```powershell
docker run -d --name mall-jianshan-agent-redis -p 127.0.0.1:16389:6379 -v mall-jianshan-agent-redis:/data redis:7.4-alpine redis-server --appendonly yes
```

## 业务范围

开发库在原始种子后执行 `businessBackend/database/qingcheng-catalog.sql`。当前 20 款在售商品和 7 款历史商品共用订单及售后服务。价格、库存、活动资格及截止时间由业务接口确定。历史促销快照移至 `datasets/legacy-promotions`，不参与当前知识召回。

- 商品咨询可问「声境 Air Pro 现在多少钱？」或「键域 Dock 7 外接显示器没信号怎么办？」。
- 秒杀可问「预约成功就一定能买到吗？」。客服解释预约、限购、冷却和结果查询规则，不代替用户抢购。
- 售后可问「提前确认收货会缩短售后期吗？」。默认期限按原定自动确认收货时间再加 7 天计算。申请流程读取订单的 afterSaleDeadlineAt，缺失时转人工核实。人工审批不代表资金已退回。

## 检索与调试

`app/knowledge` 存放商品售后、活动、秒杀、订单规则与工作流指引。Chroma 向量和关键词混合召回后，按商品型号和秒杀场景等元数据做轻量规则重排。调试台展示候选、分数变化和引用依据。规则分不是概率。

[评测数据说明](datasets/README.md)列出各题库用途和时间口径。

## 正式商城客服入口

以下接口只供 trade-service 内网调用。启用前配置两组独立的服务密钥，均不放入浏览器或提交到仓库。密钥缺失时相应入口拒绝访问。

| 服务端环境变量 | 使用方 | 请求头 |
|---|---|---|
| SUPPORT_DELEGATION_TOKEN | trade-service、mall-service | X-Support-Delegation-Token |
| SUPPORT_AGENT_TOKEN | trade-service、agentBackend | X-Support-Agent-Token |

1. trade-service 向 mall-service 的 `POST /internal/agent/delegations` 发送服务认证头及当前买家的 MALL_SESSION。核对响应 data.userId 与买家一致，取 data.grant，有效期为 180 秒。委托保存在单实例内存。
2. trade-service 向 agentBackend 的 `POST /internal/support/chat` 发送服务认证头及 X-Agent-Grant。请求字段见[接入契约](../docs/青橙优选智能客服%20Agent%20接入接口契约与开发任务说明.md)第 4 节。Python 使用既有私有业务接口凭证访问 mall-service，无需商城 Cookie。
3. 正常结果直接返回 reply、intent、action、handoff_reason、trace_id 和 workflow_id。交易服务根据 REPLY 或 TRANSFER_TO_HUMAN 落库、通知或排队。登录过期返回 401，服务未授权返回 403，输入错误返回 422，上游不可用返回 503。
4. 按 trace_id 在 Python 端定位本轮调用。商城历史以交易服务传入的已落库消息为准。工作流暂停不代表审批通过，正式接口没有恢复、创建退款或执行退款能力。

调试台继续使用原 /chat 和 /api/agent/delegate。正式链路无需打开调试台。商城后端负责启用开关和迁移，本文不包含任何密钥值。
