# 见山商城智能客服 Agent 接入接口契约与开发任务说明

**版本 v0.1 · 待审核 · 尚未实施**

本文供三个开发窗口共同使用。第一期目标是买家在现有客服窗口中咨询商品、订单、物流和售后，AI 能回答时直接回复，用户要求人工或 AI 无法可靠处理时，由原人工客服队列接手。用户始终看到同一条会话历史。

## 1. 审核重点与分工

| 负责人 | 独占修改范围 | 交付内容 | 不负责 |
|---|---|---|---|
| 当前智能客服 Agent（本文作者） | `agentBackend/`、`businessBackend/mall-service/`，必要时维护 `agentDebugFrontend/` | 签发用户委托、Python 正式接口、模型与工具编排、卡片上下文、转人工决策、Trace 关联 | 不写商城聊天表，不分配坐席，不改商城页面 |
| 见山商城后端 Agent | `businessBackend/trade-service/`、`businessBackend/database/` | 会话状态机、消息落库、委托与推理客户端、异步调度、排队接管、WebSocket 通知、迁移 SQL | 不修改 mall-service，不实现模型决策，不信任前端传入的用户身份 |
| 见山商城前端 Agent | `storefront/`、`admin/` | 用户聊天窗口、卡片、转人工入口、等待状态、后台接待历史与转接原因 | 不直连 Python，不获取服务凭证，不修改 Agent 调试台 |

**建议审核时优先确认三项选择。** 新一轮默认 AI 接待，买家可直接找人工。第一期使用事务提交后异步调用，返回完整消息。人工接待与业务审批分离，转人工不会批准退款。

已有网关路由覆盖商城客服路径。第一期不新增公开的 Agent 路由，不改网关、商品、用户、秒杀服务。三方各自维护所属模块的配置说明。下文所有新增字段、路径和默认值均为拟议契约，审核后再实施。

## 2. 现状与接入点

| 现有能力 | 接入时如何处理 |
|---|---|
| 买家打开会话时创建或复用记录，初始为 ENDED。SupportService.send 对首条消息直接排队 | 在首条消息处做 AI 与人工分流。打开页面本身不触发推理 |
| HTTP 写消息，WebSocket 通知变化，客户端通过 seq 增量拉取 | AI 回复走相同消息表与同步机制，不另建聊天通道 |
| 现有会话支持排队、分配、留言、认领、转接、断线恢复和超时 | 只在转人工后进入这些流程。已有 WAITING、SERVING、LEFT_MESSAGE 不切换到 AI |
| 调试台通过 /api/agent/delegate 换取短期委托，Python 调用 mall-service 查询商城 | 保留调试链路。为交易服务新增服务端委托入口，不伪造浏览器 Origin |
| Python /chat 返回工具、推理与状态等调试信息 | 新增内部精简接口，复用同一编排核心。商城只保存面向用户的回复和必要关联字段 |

### 一条消息的完整路径

1. 买家通过商城原接口发送问题，可带订单或售后卡片。trade-service 校验登录、CSRF、会话归属、卡片权限及消息幂等。
2. 短事务内保存买家消息、确定接待状态及待处理序号。提交后通知前端并立即返回买家消息。
3. 仅 AI_SERVING 触发异步任务。trade-service 使用本次请求中已验证的登录会话向 mall-service 换取短期委托，再调用 Python。
4. Python 使用委托读取当前账号上下文。查询商品、订单、物流、售后时走 mall-service，由它调用 product-service 或 trade-service。知识库负责解释规则，实时状态以工具结果为准。
5. trade-service 在新事务中检查轮次、状态与触发序号，写入 AI 回复或执行转人工。提交后继续用原 WebSocket 和增量消息接口通知两端。

**关键约束**：SupportService.send 已持有队列锁和会话锁。委托签发、模型推理、工具调用都必须在事务外执行。Python 查询订单时会回到 trade-service，持锁等待可能阻塞其他客服会话。

## 3. 商城公开接口（后端提供，前端消费）

买家前缀 `/api/mall/support`，坐席前缀 `/api/admin/support`。沿用商城登录会话、写请求 CSRF、管理员权限及 `{success,code,message,data}` 响应结构。商城字段使用 camelCase。时间为 ISO 8601 UTC，编号和序号沿用现有整数类型。下表只列改动相关接口。

| 方法及相对路径 | 变化 |
|---|---|
| POST /conversations | 复用原打开会话接口。返回扩展后的 Conversation |
| GET /conversations/{id} | 买家与有权坐席获取最新状态、轮次和 AI 等待标记 |
| POST /conversations/{id}/messages | 请求和正常响应结构不变。返回已保存的发送方消息，不等待 AI |
| GET /conversations/{id}/messages | 沿用 afterSeq、beforeSeq、size 分页。新增 AI 发送者 |
| GET /conversations/{id}/queue-status | 支持 AI_SERVING，无排位、无人工超时倒计时。等待标记以 Conversation 为准 |
| **POST /conversations/{id}/handoff** | 新增，买家主动转人工。返回最新 Conversation |
| POST /conversations/{id}/cancel | 仅取消 WAITING，沿用原逻辑。不能用于中断已接待的人工作业 |
| PUT /conversations/{id}/read | 沿用 lastReadSeq，买家可读 AI 消息 |

### 3.1 会话和消息

Conversation 在原字段上增加以下内容。所有返回会话的入口使用同一口径。

| 字段 | 类型 | 语义 |
|---|---|---|
| aiEnabled | boolean | 新轮次能否走 AI。关闭后前端恢复原有人工文案 |
| aiReplyPending | boolean | 仅 AI_SERVING 且仍有待处理买家消息时为 true |
| handoffReason | string，可省略 | 当前轮转人工原因码，下一轮清空 |
| handoffAt | string，可省略 | 本轮转人工时间 |

消息发送示例：

```json
{
  "clientMessageId": "buyer-1001-15",
  "body": "这个订单到哪了？",
  "orderNo": "JM-03064e59efb6479e8bd7bceafcccd7f1"
}
```

沿用 body 最长 2000 字符、clientMessageId 最长 64 字符的现有约束。允许只发卡片。售后卡片使用 afterSaleRequestId。两张卡片同时出现时必须属于同一订单。重复提交相同消息返回原记录，不重复调模型；同号不同内容沿用 409 MESSAGE_ID_CONFLICT。

AI 消息示例（仅展示 data 内的消息对象）：

```json
{
  "seq": 16,
  "senderRole": "AI",
  "senderName": "见山智能客服",
  "body": "这笔订单已完成，申通快递已签收。",
  "createdAt": "2026-12-29T12:00:10Z",
  "replyToSeq": 15
}
```

BUYER、SEAT、SYSTEM 含义不变。AI 身份由后端写入，浏览器无权指定。replyToSeq 为新增可选字段。只展示中文状态和快递公司名称，不暴露内部凭证、推理过程、原始工具响应或审批令牌。

### 3.2 主动转人工

请求体为 `{"roundNo":3}`，使用当前会话轮次，避免旧页面操作影响新轮次。第一期在 AI_SERVING 显示按钮；尚未发言时可直接发送“转人工”，由 Java 首条消息分流到人工。

- 同轮 AI_SERVING → WAITING，沿用现有匹配逻辑，有空位时可直接返回 SERVING。只排队一次，保留原 roundNo。
- 同轮已 WAITING 或 SERVING 时返回当前会话，不新增通知或重复占用坐席。轮次过期、已结束或留言状态返回 409 SUPPORT_ROUND_CHANGED，前端刷新会话。
- 已回答后再点按钮，应写入可见的买家转人工请求并设置待回复标记，满足原排队查询要求的 last_human_role=BUYER。已发送“转人工”文本时复用该消息，不重复插入。
- 沿用 401 未登录、403 无权限、404 不可见资源的语义。接口返回后以最新状态为准，不在客户端自行判断已分配成功。

### 3.3 消息同步

复用 `/api/mall/support/ws` 与 `/api/admin/support/ws`。消息落库后发送 MESSAGE_CREATED，等待标记或接待归属变化发送 CONVERSATION_CHANGED，人工队列变化发送 QUEUE_CHANGED。事件只提示重新读取。前端按会话 ID 和 seq 去重，按 version 忽略旧摘要；刷新或重连后补拉消息、会话和排队状态。第一期不传流式 token。

## 4. 内部接口（当前 Agent 提供，商城后端调用）

两个接口均通过后端内网直连，禁止向浏览器开放。建议使用独立的服务凭证，分别配置在调用双方。以下示例不含真实密钥。trade-service 不持有 Python 调用私有业务工具的 AGENT_BRIDGE_TOKEN。

### 4.1 获取用户委托

`POST /internal/agent/delegations` · trade-service → mall-service，默认本机 8082。

| 项目 | 约定 |
|---|---|
| X-Support-Delegation-Token | 双方配置 SUPPORT_DELEGATION_TOKEN，用于认证交易服务 |
| Cookie | 仅转发当前请求已验证的 MALL_SESSION，禁止复制全量请求头 |
| 请求体 | 空。不接收前端提交的用户 ID |
| 成功 | HTTP 200，商城统一响应，其中 data 为下列对象 |
| 失败 | 401 登录失效，403 服务认证失败，503 上游不可用。不降级使用演示用户 |

```json
{"grant":"<opaque-grant>","userId":"<verified-user-id>","expiresIn":180}
```

mall-service 复用个人服务的身份校验及现有委托存储。trade-service 比对返回 userId 和会话买家，不一致则停止调用。事务提交后只在内存中短暂使用登录凭证，不将请求对象传到异步线程，不持久化 Cookie、grant 或服务密钥。Python 仅接收 grant。现有委托保存在单实例内存，第一期按单实例部署；多实例前需处理委托共享或实例路由。

### 4.2 生成客服回复

`POST /internal/support/chat` · trade-service → agentBackend，默认本机 8000。请求头为 `Content-Type: application/json`、`X-Support-Agent-Token`（双方配置 SUPPORT_AGENT_TOKEN）和 `X-Agent-Grant`（上一步的 grant）。Python 校验服务凭证及委托，绑定真实用户。内部接口使用 snake_case，成功直接返回 JSON，不套商城 data。

```json
{
  "conversation_id": 1001,
  "round_no": 3,
  "message_seq": 15,
  "user_message": "这个订单到哪了？",
  "order_no": "JM-03064e59efb6479e8bd7bceafcccd7f1",
  "after_sale_request_id": null,
  "history_messages": [
    {"seq": 13, "role": "user", "content": "帮我查一下物流"},
    {"seq": 14, "role": "assistant", "content": "请问是哪笔订单？"}
  ]
}
```

| 字段 | 必填与约束 |
|---|---|
| conversation_id、round_no、message_seq | 必填整数，分别为会话、当前接待轮次、触发推理的买家消息序号。三者构成请求关联键 |
| user_message | 必填字符串，原始正文。仅发卡片时允许空串，不得将空串解释成退款申请 |
| order_no、after_sale_request_id | 可空字符串，仅来自后端已验证的卡片。售后单可由交易服务补齐关联订单号 |
| history_messages | 必填数组，可为空。建议取本轮当前消息之前最近 10 条买家与 AI 消息，按 seq 升序，不含本条、系统通知或内部备注 |
| 历史项 | seq、role、content 必填，BUYER 映射 user，AI 映射 assistant。可带同名 order_no、after_sale_request_id，以支持先发卡片再追问 |

**上下文规则**：MySQL 会话记录为权威历史，Redis 按已验证用户、conversation_id、round_no 隔离。建议会话键为 `mall-support-{conversation_id}-{round_no}` 并叠加现有用户命名空间。避免把相同历史再次拼入提示词。优先使用当前明确选择的卡片；正文与卡片冲突或存在多笔可能订单时，请用户确认。只有卡片时询问需要查询的事项。所有实时事实由授权接口获取。售后单需要按编号精确匹配，不得用同订单的其他申请代替。

正常响应：

```json
{
  "reply": "这笔订单已完成，申通快递已签收。",
  "intent": "order_query",
  "action": "REPLY",
  "handoff_reason": null,
  "trace_id": "support-1001-3-15",
  "workflow_id": null
}
```

转人工响应：

```json
{
  "reply": "这个问题需要人工客服核实，正在为您转接。",
  "intent": "refund_request",
  "action": "TRANSFER_TO_HUMAN",
  "handoff_reason": "HIGH_RISK_OPERATION",
  "trace_id": "support-1001-3-15",
  "workflow_id": "wf-1001-3"
}
```

| 字段 | 约束 |
|---|---|
| reply | 必填非空纯文本，最长 2000 字符；转人工时由 Java 保存一次，避免重复发同义系统通知 |
| action | 必填，仅 REPLY 或 TRANSFER_TO_HUMAN。补充订单号、选择卡片等澄清均用 REPLY |
| intent | 必填字符串，沿用 Agent 意图名，无法分类可用 unknown。Java 不依赖此字段控制状态 |
| handoff_reason | REPLY 时为空，转人工时必填，取下表原因码 |
| trace_id | 必填，能定位 Python 本次调用记录，仅用于内部排查 |
| workflow_id | 可空，工作流暂停时关联。不得通过该编号直接恢复或批准工作流 |

Python 从工作流、工具及证据结果确定 action，不直接执行模型生成的动作。分页、引用与工具明细留在调试系统。HTTP 401 表示用户委托失效，403 表示服务未授权，422 表示输入不符合契约，503 表示暂时不可用。无效响应不作为客服正文展示。

### 4.3 转人工原因码

| 原因码 | 确定方 | 管理端文案 |
|---|---|---|
| USER_REQUEST | Java 按钮、明确指令，或 Python 识别明确诉求 | 用户主动要求人工 |
| LOW_CONFIDENCE | Python | 缺少可靠政策依据 |
| POLICY_EXCEPTION | Python | 特殊政策需要人工核实 |
| HIGH_RISK_OPERATION | Python | 高风险操作待人工处理 |
| BUSINESS_UNAVAILABLE | Python 或 Java | 业务信息暂时无法核实 |
| AGENT_TIMEOUT | Java | 智能客服响应超时 |
| AGENT_UNAVAILABLE | Java | 智能客服暂不可用 |

用户只问“怎么转人工”时不自动排队。缺少订单号先澄清，查无售后记录据实回答。模型路由失败但规则能可靠回答时可继续 REPLY。身份失效时不返回私有数据，提示重新登录；当前会话保留已提交消息，结束本次等待。服务配置异常、超时或不可解析响应由 Java 生成一次简短提示并走人工队列，不把内部错误抛给买家。

## 5. 后端状态与并发规则

| 当前状态及触发条件 | 目标状态 | 处理 |
|---|---|---|
| ENDED，首次普通消息，AI 开启 | AI_SERVING | 新增一个 roundNo，记录轮次起点，不占坐席、不进入人工队列 |
| ENDED，明确找人工或 AI 关闭 | WAITING 或 SERVING | 原有新一轮入队与匹配 |
| AI_SERVING，继续提问 | AI_SERVING | 保存消息，标记待回复，同会话串行处理 |
| AI_SERVING，正常回复 | AI_SERVING | 保存 AI 消息并清除等待标记，允许继续追问 |
| AI_SERVING，转人工或服务失败 | WAITING 或 SERVING | 同轮只入队一次，清除 AI 等待标记，记录原因和时间 |
| AI_SERVING，空闲结束 | ENDED | 建议最后一次交互后 30 分钟且无待回复时结束，不发送额外消息 |
| WAITING、SERVING、LEFT_MESSAGE | 现有规则 | 禁止自动调用 AI。取消排队、认领、转接、留言恢复及结束逻辑保持原样 |

**事务和顺序**

1. 在原消息事务中先处理 clientMessageId 去重，再决定分流。AI 新轮次记录 AI_STARTED 事件或等价轮次起点，不能只依赖人工 QUEUED 事件截取历史。AI 转人工时不重复增加轮次。
2. 建议通过 Spring AFTER_COMMIT 事件和独立有界线程池调用 Python。默认连接超时 3 秒，单次推理等待上限 60 秒，可配置。线程池拒绝任务按 AGENT_UNAVAILABLE 处理。第一期不自动重试推理。
3. 同一会话只保留一个执行中的推理。连续追问时记录最新待处理 seq，结束上一任务后以最新消息及之前的历史重新构建请求。旧回复不入库、不进入下一轮提示。不要仅依靠会话 version 判定，因为已读也可能改变版本。
4. 回复落库前重新加锁检查 roundNo、AI_SERVING、待处理 seq。任一不符则丢弃过期结果，转人工动作也适用。幂等键用会话、轮次和触发 seq，避免仅依赖可空 sender_user_id 的唯一索引。用户转人工优先于尚未提交的 AI 回复。
5. AI 发言推进 lastSeq、version 和买家未读，不覆盖 last_human_role、last_human_at，不占用人工待回复名额。进入人工队列时从转接时间开始计时。沿用真人接待原有 5 分钟等待买家、15 分钟未答留言等规则。
6. 进程重启时内存任务会丢失。建议复用现有超时扫描处理超过 90 秒仍待回复的 AI 会话，原子转人工，避免页面永久等待。无需持久化用户凭证或新增 MQ。

### 5.1 数据库建议（商城后端 Agent 定稿）

| 表 | 建议改动 |
|---|---|
| support_conversation | 状态支持 AI_SERVING；增加 ai_pending_seq、ai_pending_at、handoff_reason、handoff_at，均允许为空。aiReplyPending 从待处理序号派生 |
| support_message | sender_role 支持 AI；增加 reply_to_seq、agent_trace_id、agent_intent、workflow_id。AI 回复按 conversation_id 与 reply_to_seq 唯一，非 AI 消息该序号为空 |
| 既有会话事件记录 | 标记 AI 轮次开始与转人工，包含轮次起点序号，支持恢复历史和定位接待边界 |

消息 seq 在会话内递增，转人工后保留历次消息及卡片。旧数据不重写、不批量切换状态。同步维护新库 schema.sql 与已有库增量脚本。无需新增独立 AI 消息表。

## 6. 三方开发清单与交接顺序

### A. 当前智能客服 Agent

- [ ] 在 mall-service 的 AgentBridgeController 相关模块复用签发逻辑，新增独立服务认证的委托入口。不得放宽调试入口的 Origin 限制。支持授权查询指定售后单。
- [ ] 在 agentBackend/app/api 定义正式请求与响应，校验服务凭证，复用 integrations/ecommerce_client.py 的真实账号上下文。保留 /chat、/chat/resume 和调试台原有使用方式。
- [ ] 在工具和编排层适配订单卡片、售后卡片、连续追问与中文标签。补充钩子，将本次关联键映射到 Trace，返回明确 action。商城会话不使用演示镜像。
- [ ] 将人工审批暂停映射为 HIGH_RISK_OPERATION，并保留 workflow_id。不得将人工接待视为审批通过。交付两个内部接口、配置说明及响应样例给商城后端。

### B. 见山商城后端 Agent

- [ ] 在 trade-service 的 SupportController、SupportData、SupportService、SupportRepository 及 Mapper 中完成公开契约、消息角色、状态迁移及数据脚本。复用现有权限与消息推送。
- [ ] 新增两个内部 HTTP 客户端，负责换取委托和请求推理；从服务端构造历史和卡片上下文。两个客户端分别配置地址、密钥及超时。
- [ ] 实现提交后调度、同会话串行处理、过期回复丢弃、卡住任务的超时处理与幂等落库。处理按钮、明确指令、AI 决策和服务异常四类人工入口。
- [ ] 检查会话可见性、座席容量、排队顺序、未读、留言认领、断线恢复及后台统计。AI 会话不加入人工列表，人工接管后原坐席权限规则继续生效。
- [ ] 提供 SUPPORT_AI_ENABLED 开关，建议默认关闭。关闭后新轮次走原人工逻辑，现有 AI 会话下次发言或待处理任务返回时转人工，禁止旧 AI 再落回复。向前端交付会话、消息、转人工响应样例。

### C. 见山商城前端 Agent

- [ ] 在 storefront/src/BuyerChat.vue、pages/Support.vue 及现有请求封装中，按 aiEnabled 和 status 显示智能客服、人工排队、人工接待或留言状态。区分初次打开与已有会话结束。
- [ ] AI_SERVING 显示「见山智能客服」和「转人工客服」。aiReplyPending 为真时展示「正在回复」，允许继续补充或转人工。提示不作为消息写入。等待时不显示人工排位或人工超时倒计时。
- [ ] 保留订单与售后卡片，允许单发卡片。按普通文本安全展示 AI 回复，不直接渲染模型 HTML。转人工按钮提交当前 roundNo，以返回的权威状态更新页面。
- [ ] 在 storefront/src/supportSync.js 与 admin/src/supportSync.js 复用增量同步及重连补拉。在 admin/src/SupportDesk.vue、SupportSession.vue 区分用户、AI、人工及系统消息，显示中文转接原因，保留历史卡片。
- [ ] 管理端第一期不增加模型调试面板和审批操作。人工接管后隐藏 AI 等待提示，按钮冲突时刷新会话。

### 交接顺序

1. 用户审核本文。三方优先冻结第 3、4 节的路径、字段类型、枚举及失败语义，后续变更同步给调用方。
2. A 提供内部接口，B 并行实现会话与异步分流，C 按公开样例开发页面。跨模块需求交给对应负责人处理。
3. B 交付数据库变更和关闭状态的功能开关。A、B 配好内部调用地址与两组密钥，C 完成新旧状态兼容后再安排开启。
4. 按用户授权进行联调。出现问题可关闭开关恢复人工接待，不删除聊天记录。

## 7. 审核后的验收场景（本稿未执行）

| 场景 | 期望可观察结果 | 主责 |
|---|---|---|
| 首条商品咨询 | 买家消息先返回；AI 回复随后出现，不占用人工坐席 | B、C |
| 已取消订单、已签收订单 | 中文状态与商城一致，申通快递、顺丰速运等名称正确，单号不变 | A |
| 只发订单卡片再追问 | 能识别对应订单，多笔不明确时要求选择，不自动申请退款 | A、B、C |
| 查询售后单 | 有记录时匹配对应申请，无记录时明确说明，接口失败不声称无记录 | A、B |
| 主动转人工 | 排队一次，坐席看到完整消息和卡片，买家无需重述问题 | B、C |
| AI 生成中用户转人工 | 迟到的回复不插入人工对话，不重复排队 | B |
| 连续发问及消息重发 | 重发不产生新任务，新问题得到与上下文一致的回复 | A、B |
| 登录过期或订单不属于本人 | 不返回订单详情，不使用演示订单兜底 | A、B |
| 模型不可用且无可靠兜底 | 提示并转人工，等待标记清除，人工无人在线时沿用排队和留言机制 | A、B、C |
| 刷新页面、人工结束后重新咨询 | 历史可见，消息不重复；新轮次不继承旧工作流 | A、B、C |
| 需要人工审批 | 转接原因及工作流关联可追踪，不创建退款申请、不执行资金操作 | A、B |

## 8. 第一期边界

不引入流式输出、新消息中间件、第二套聊天库或独立 AI 坐席。暂不实现自动退款、商城审批按钮、秒杀操作、AI 自动生成转接摘要和人工坐席辅助回复。调试台继续用于查看 Trace、工具与检索过程，不作为商城用户入口。

### 源码入口

- [客服接口及超时说明](../businessBackend/trade-service/README.md) · [会话服务](../businessBackend/trade-service/src/main/java/com/teachdemo/trade/support/SupportService.java) · [现有数据结构](../businessBackend/trade-service/src/main/java/com/teachdemo/trade/support/SupportData.java)
- [业务聚合与身份委托](../businessBackend/mall-service/src/main/java/com/teachdemo/ecommerce/controller/AgentBridgeController.java) · [Python 路由](../agentBackend/app/api/routes.py) · [工具调用](../agentBackend/app/integrations/ecommerce_client.py)
- [买家会话](../storefront/src/BuyerChat.vue) · [人工客服工作台](../admin/src/SupportDesk.vue) · [人工会话](../admin/src/SupportSession.vue)
