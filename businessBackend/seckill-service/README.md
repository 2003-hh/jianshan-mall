# 秒杀管理 · 第 1 步

网关前缀 `/api/admin/seckill/activities`。使用管理员 MALL_SESSION，写请求带登录后获取的 X-CSRF-TOKEN。沿用 `{success,code,message,data}`，空字段可省略。无买家抢购入口。

|方法和相对路径|说明|
|---|---|
|GET 根路径|page=1、size=10（1–100）、keyword（名称包含）、status 可选。data 为 {items,total,page,size}，按 id 降序，越界返回空数组。每项均含商品明细。|
|POST 根路径|创建草稿，201，返回详情。复制时只提交配置字段。|
|GET /{id}|详情，含最新进度。|
|PUT /{id}|完整替换草稿配置，返回详情。|
|DELETE /{id}|仅草稿，200，无 data。|
|POST /{id}/publish|空请求体，发布或读取已有发布结果。|
|POST /{id}/cancel|空请求体，取消待开始活动。|
|POST /{id}/end|空请求体，提前结束进行中活动。|

创建和编辑示例，时间须带偏移，响应为 UTC。名称必填最多 100 字，描述可选最多 1000 字。付款期限为正整数分钟。商品 1–200 种，每种限 1 件，价格可传数字或十进制字符串，最多两位小数，须小于普通售价。商品须已上架，数量为正整数。活动允许立即开始，发布时结束时间必须在未来。

```json
{"name":"限时特卖","description":"演示","startTime":"2027-01-02T10:00:00+08:00","endTime":"2027-01-02T11:00:00+08:00","paymentTimeoutMinutes":10,"items":[{"productId":1,"seckillPrice":"99.00","totalStock":100}]}
```

详情 data 示例

```json
{"id":12,"name":"限时特卖","description":"演示","startTime":"2027-01-02T02:00:00Z","endTime":"2027-01-02T03:00:00Z","paymentTimeoutMinutes":10,"status":"SCHEDULED","failureReason":null,"items":[{"productId":1,"productName":"耳机","seckillPrice":"99.00","totalStock":100,"availableStock":100,"pendingReturnStock":0,"returnedStock":0,"limitPerUser":1}]}
```

状态为 DRAFT、PUBLISHING、SCHEDULED、ONGOING、ENDED、CANCELLED。开始含、结束不含。动作返回详情，处理中返回 202。发布中或有 pendingReturnStock 时可短时刷新详情。取消和结束立即停止活动，归还可稍后完成。明确划拨失败时回到 DRAFT 并返回 failureReason，前端根据状态展示，不能仅凭 HTTP 成功提示发布成功。草稿和发布中 availableStock 均为 0。

400 INVALID_INPUT，401 UNAUTHORIZED，403 FORBIDDEN / INVALID_CSRF_TOKEN，404 ACTIVITY_NOT_FOUND，409 ACTIVITY_CONFLICT（时间重叠）、STATE_CONFLICT（状态不允许）、PRODUCT_UNAVAILABLE（商品不可用），503 SESSION_CHECK_UNAVAILABLE。商品管理下架或删除冲突返回 409 PRODUCT_IN_SECKILL。

## 本机启动

1. 已有 MySQL 8 商城库执行 [add-seckill-activities.sql](../database/add-seckill-activities.sql)，可重复执行。空库使用 [schema.sql](../database/schema.sql)。商品和秒杀服务共用同一商城库，在短事务内按商品主键加锁；库存变动只经商品服务执行。
2. IDEA 重新加载 Maven 父工程。使用 businessBackend 工作目录和原数据库、Nacos、TRADE_INTERNAL_TOKEN 配置。启动 personal-service（8083），更新并启动 product-service（8084），启动 SeckillApplication（8086），更新并启动 api-gateway（8081）。SECKILL_SERVER_PORT、SECKILL_SESSION_URL、SECKILL_STOCK_URL 可覆盖默认端口和内部地址。网关默认 lb://seckill-service，可通过 SECKILL_ROUTE_URI 覆盖。
3. 管理端创建草稿、发布、取消或结束，分别检查普通库存、活动库存与待归还数量。发布中和待归还任务默认每 5 秒分批扫描，已领取任务中断后 20 秒可重新领取。

## 商品服务内部 HTTP

仅内部直连，使用 X-Seckill-Token，对应两端相同的 SECKILL_INTERNAL_TOKEN，未设置时沿用 TRADE_INTERNAL_TOKEN。GET `/internal/seckill/stock/{businessNo}` 查结果，POST 同路径追加 `/allocate` 或 `/return`。请求示例

```json
{"direction":"ALLOCATE","originalNo":null,"lines":[{"productId":1,"quantity":100,"price":"19.90"}]}
```

归还使用新业务号、方向 RETURN 和原划拨号 originalNo。返回 businessNo、digest、status、failureReason，状态为 SUCCESS、REJECTED 或 NOT_FOUND。相同业务号清单不同返回 409 TRANSFER_CONFLICT。商品操作表 product_id=0 为整批幂等记录，不计入商品数量。查询返回 NOT_FOUND 才按原号重试；超时或结果不匹配时保留任务。明确拒绝归还时保留待归还余量和异常原因供核查。

## 隔离验收

[verify_seckill.py](../acceptance/verify_seckill.py) 仅用于独立 QA 库。使用新建的 jianshan_qa_sk_数字 库，导入空库表结构时跳过 schema.sql 中的 CREATE DATABASE 和 USE，严禁指向开发库。隔离网关 18081 直连个人 18083、商品 18084、秒杀 18086，关闭 Nacos 注册。商品及个人服务、秒杀服务和脚本须使用相同 QA 库。秒杀服务的 SECKILL_STOCK_URL 指向 http://127.0.0.1:18087/internal/seckill/stock，由脚本代理商品接口并模拟丢响应。脚本使用 SECKILL_QA_DB、MYSQL_BIN、MYSQL_PORT（默认 13317）、MALL_DB_USER、MYSQL_PWD 和内部令牌，创建专用账号与商品。不得在常用库运行。

## 第 2 步 · 游客展示

网关 GET `/api/mall/seckill/activities?page=1&size=10` 与 GET `/api/mall/seckill/activities/{id}`，无需登录或 CSRF。响应包装同管理端。列表 data 为 `{serverTime,items,total,page,size}`，page 从 1 开始，size 为 1–100。按开始时间倒序、id 倒序，越界返回空数组。列表每项与以下详情 data 相同，serverTime 只在最外层返回一次。

```json
{"serverTime":"2027-01-02T02:10:00Z","id":12,"name":"限时特卖","description":"演示","status":"ONGOING","startTime":"2027-01-02T02:00:00Z","endTime":"2027-01-02T03:00:00Z","items":[{"productId":1,"productName":"耳机","imageUrl":"/products/qa.png","originalPrice":"599.00","seckillPrice":"99.00","purchaseLimit":1,"progressPercent":0,"soldOut":false}]}
```

- 只展示已确认划拨的 SCHEDULED、ONGOING、ENDED。CANCELLED 从列表移除，原详情返回 200、status=CANCELLED、items=[]。草稿、发布中、不存在统一 404 ACTIVITY_NOT_FOUND。
- 时间为 UTC，按 serverTime 校准本地倒计时，到点或切回页面刷新。活动状态优先于单品进度。价格为元，两位小数字符串。进度为已消耗配额的整数百分比，非销量。未知时 progressPercent 显式为 null，soldOut=false，显示“库存更新中”。仅进行中且确认余量为零时显示已抢光。结束后库存归还不计作抢购。
- 不返回精确库存，抢购见第 4 步。400 INVALID_INPUT 表示参数错误，503 DISPLAY_UNAVAILABLE 表示展示数据暂时不可用，请稍后刷新。

### 本地启用游客展示

启动 Docker Desktop，在 businessBackend 下执行 `docker compose -p jianshan-seckill -f seckill-service/redis-compose.yml up -d`。专用 Redis 监听 127.0.0.1:6386，使用独立数据卷，默认无需密码。已有专用实例可设置 SECKILL_REDIS_URL 和 SECKILL_REDIS_PASSWORD。重新加载 Maven，重启 product-service、seckill-service、api-gateway，保留原有 personal-service。无需改表。

默认开售前 5 分钟分批预热，SECKILL_WARM_MINUTES 可调整。开售后丢失的库存不按配额重建。首次体验请在 Redis 就绪后发布新活动，访问网关 /api/mall/seckill/activities。停用本项目 Redis 可执行 `docker compose -p jianshan-seckill -f seckill-service/redis-compose.yml stop`。

## 第 3、4 步 · 入口防刷与原子抢购

买家点击一次发送一次 `POST /api/mall/seckill/activities/{activityId}/products/{productId}/purchase`。空请求体，带商城 MALL_SESSION 和登录后获取的 X-CSRF-TOKEN。用户身份只取自 personal-service 的会话，不接收用户 ID 或动态秒杀令牌。提交时禁用按钮，勿自动重试。

POST 首次和重复预扣均返回 HTTP 200，重复提交沿用原 recordId。每账号每场每种商品限一件。

```json
{"success":true,"code":"OK","message":"已抢到，等待生成订单","data":{"status":"PENDING","recordId":"67544af1-7bb5-4d91-ae86-9d68f46950f0","progressPercent":100,"soldOut":true}}
```

同路径 GET 带买家 Cookie，无需 CSRF，按本人会话查询。已抢到时 data 同上，无记录示例：

```json
{"success":true,"code":"OK","message":"success","data":{"status":"NONE","recordId":null,"progressPercent":null,"soldOut":false}}
```

登录后刷新或 POST 超时时按需 GET，不自动重发。本人 PENDING 优先于售罄和结束，禁用按钮。进度未知时沿用游客展示。第 5 步起自动建单，不再次扣普通库存。

|HTTP|code|页面处理|
|---|---|---|
|400|INVALID_INPUT|路径参数格式无效|
|401|UNAUTHORIZED|引导登录|
|403|INVALID_CSRF_TOKEN、FORBIDDEN|重新获取 CSRF 或切换到买家账号|
|429|IP_RATE_LIMITED、USER_RATE_LIMITED|提示稍后手动重试|
|409|ACTIVITY_UNAVAILABLE、ACTIVITY_CANCELLED、ACTIVITY_NOT_STARTED、ACTIVITY_ENDED|显示活动状态并刷新场次|
|409|PRODUCT_NOT_IN_ACTIVITY、PRODUCT_UNAVAILABLE、SOLD_OUT|显示商品不可参与或已抢光|
|503|IP_UNAVAILABLE、SESSION_CHECK_UNAVAILABLE、ELIGIBILITY_UNAVAILABLE|暂时无法确认，稍后再试|

### 额度与限购

- 网关仅限制上述 POST，按 TCP 直连 IP 在单个网关实例内计数，忽略外部转发头。默认 SECKILL_IP_CAPACITY=60、SECKILL_IP_RATE=30。反向代理后方看到的是代理地址，同一代理共享 IP 额度。
- 秒杀服务沿用第 2 步 Redis。每个已验证的买家账号只有一个 `jianshan:seckill:v1:user-bucket:{userId}`，跨设备、商品、场次和服务实例共享。默认 SECKILL_USER_CAPACITY=2、SECKILL_USER_RATE=2。容量为正整数，速率为每秒补充额度，允许正小数。额度在业务校验前消耗。
- 时间范围为开始时刻至结束前。核对真实划拨结果、商品在售状态和本场库存，库存缺失时不放行。普通库存已全部划入活动时仍可校验。

### 第 4 步启用和兼容

保持原 Redis 数据卷、personal-service、商品服务和网关运行，重启 seckill-service 即可。网关原路由同时覆盖 GET、POST。无需执行 SQL。请勿让旧版关场任务和新版并行运行。

- 原 stock:{activityId}:{productId} 字符串在预热、首次预扣或关场时继承有效余量并原地切换 Hash。开售后缺失或异常不能按原配额重建。开售前取消、划拨完成时已过期沿用原归还流程。
- 关场冻结后仅归还未占用部分。余量不明时管理端提示暂停归还，恢复原 Redis 数据后后台约 30 秒起重试。不要手工重置库存。
- Hash 的 buyer:{userId} 保存 PENDING、编号和毫秒时间，不随展示过期。pending 有序集合按抢购时间索引，默认每 15 秒分批扫描补漏，已有索引不改分数。待建单记录保留至后续处理，禁止按超时或索引缺失释放。Redis 数据丢失后的跨系统核对不在本步范围。

## 第 5 步 · RabbitMQ 自动建单（以本节为准）

POST /api/mall/seckill/activities/{activityId}/products/{productId}/purchase 空请求体，买家会话和 CSRF。采用本人默认地址快照。409 DEFAULT_ADDRESS_REQUIRED 引导设置后重新点击。已有凭证不要求重新设置地址。

同路径 GET 查询本人结果。保留 progressPercent、soldOut。PENDING 等待建单，CREATED 携带 orderNo，FAILED 已确认失败，NONE 无记录。超时先 GET，勿重复 POST。仅 CREATED 跳转订单详情。

    {"success":true,"code":"OK","message":"success","data":{"status":"CREATED","recordId":"示例凭证","orderNo":"JM-示例订单","progressPercent":50,"soldOut":false}}

订单详情增加 seckill 布尔值。秒杀订单首次发起支付前可 PUT /api/mall/orders/{orderNo}/address，带会话和 CSRF，JSON 为 {"addressId":123}。200 后重新查详情。404 表示订单或地址不存在或非本人，409 ORDER_STATE_CONFLICT 表示不可修改。付款走原订单流程。

### 第 5 步本地启动

1. 已有库只执行 businessBackend/database/add-seckill-order.sql，空库用 schema.sql。两个服务连接同一个 Ecommerce 库，保留原 Redis 卷。
2. 在终端和 IDEA 两个服务的环境变量中设置同一个 MALL_RABBIT_PASSWORD，默认用户 mall。在 businessBackend 执行 `docker compose -p jianshan-rabbit -f seckill-service/rabbit-compose.yml up -d`。AMQP 127.0.0.1:5686，管理端 http://127.0.0.1:15686。已有实例可配置 MALL_RABBIT_HOST、MALL_RABBIT_PORT、MALL_RABBIT_USER 和密码。
3. 重载 Maven，先启动或重启 trade-service，再启动或重启 seckill-service。其他服务沿用现有配置，勿混跑旧版关场任务。使用有默认地址的买家参与新场次。
4. 队列 jianshan.seckill.create.v1 只传凭证号。预扣时同一 Hash 写入地址和商品快照。后台将快照存入 seckill_order，按原号投递。领取后约 10 秒复查，确认投递后同一轮 2 分钟内不重复发送。消费者默认并发 2、预取 4，按记录加锁，扣活动配额、创建订单与写关联同事务提交后 ACK。支付期限从建单起按活动分钟数计算。
5. 消费异常三次进入 REVIEW，买家仍显示等待，保留占用。人工按 record_id 和对应 JM-去掉连字符的凭证号核查。确认无订单且故障解除后，仅将该 REVIEW 记录恢复 PENDING、attempts 清零，由原索引补投。禁止直接释放不确定库存。第 4 步无快照的历史凭证保持待核查，不自动建单。
6. 关场只退 Redis 余量，MySQL 留足未消费凭证。第 5 步已登记的普通归还继续按原划拨号执行，新任务见第 6 步。release_state 依次 REQUESTED、QUEUED、DONE。

## 第 6 步 · 异常恢复与库存回补

已有第 5 步库执行 `database/add-seckill-recovery.sql`（可重跑），更早版本先执行 add-seckill-order.sql。空库沿用 schema.sql。保留 Redis 数据卷、RabbitMQ 和活动数据，停止旧版交易和秒杀实例，升级后启动 seckill-service、trade-service。无需修改网关。

- GET /api/mall/seckill/activities/{activityId}/products/{productId}/purchase 沿用买家会话。POST 同路径冷却时返回 409 PURCHASE_COOLDOWN，请重新 GET。倒计时用 cooldownUntil 减 serverTime，结束后重新读取资格和场次，不自动提交。已释放且冷却到期返回 NONE。原订单仍在我的订单中。
- 例：`{"success":true,"code":"OK","message":"success","data":{"status":"COOLDOWN","cooldownUntil":"2026-12-17T12:31:00Z","serverTime":"2026-12-17T12:01:00Z","progressPercent":100,"soldOut":true}}`
- 未付取消或超时从安全关单起同场同商品冷却 30 分钟。库存延迟 2 分钟，最晚提前 1 分钟回补，不足 1 分钟立即进入到期队列。系统明确失败立即处理，无冷却。已支付售后仅按原规则退普通库存。REVIEW、支付未知和历史无快照凭证保持占用。
- MySQL 保留历史和原截止时间，按 active_slot 限制有效占用。每秒从待办补齐 Redis returns 有序集合，单轮领取最多 32 条。DUE 经 Lua 按凭证回补，sync 阻止新扣减和关场结算，数据库配额提交后 SYNC 转 POOL。提前结束加速待办，已关场走 REQUESTED、QUEUED、DONE。缺少可信余量时暂停，恢复原数据后按凭证重查，勿手工补满。

## 第 7 步 · 预约与提醒

以下路径均相对 /api/mall/seckill，使用买家 MALL_SESSION。HTTP 沿用 success、code、message、data 包装。PUT 和 DELETE 带 X-CSRF-TOKEN，空请求体。分页默认 page=1、size=10，最大 100，返回 data={items,total,page,size}。

- PUT /activities/{activityId}/products/{productId}/subscription 预约，DELETE 同路径取消。重复操作幂等，200 返回 data={subscribed:true/false}。仅待开始可操作，不占库存，不自动购买。
- GET /subscriptions?page=1&size=10 按开始时间升序列出本人仍预约的待开始商品。每项含 activityId、activityName、productId、productName、startTime、status（SCHEDULED）。
- GET /notifications?page=1&size=10 按最新优先，每项含 id、activityId、type（BEFORE_START、STARTED、CANCELLED）、content、read、createdAt。时间为 UTC ISO 字符串。点击进入对应场次。
- GET /notifications/unread-count 返回 data={count}。PUT /notifications/{id}/read 标为已读，返回 data={read:true}。
- WebSocket /api/mall/seckill/notifications/ws 同源 Cookie 握手，直接推送一条通知项 JSON，无外层包装。按 id 去重，连接或重连后刷新未读数与列表。退出登录时关闭连接。
- 400 INVALID_INPUT 参数错误，401 未登录，403 无权限或 CSRF 错误，404 NOT_FOUND 商品或本人通知不存在，409 STATE_CONFLICT 已过预约窗口。

### 第 7 步启用

已有库执行 businessBackend/database/add-seckill-subscription.sql，空库使用 schema.sql。保留原 Redis，重载 Maven 后重启 seckill-service、api-gateway。网关默认通过 Nacos 路由 WebSocket，可用 SECKILL_WS_URI 指定 ws://127.0.0.1:8086。SECKILL_ALLOWED_ORIGINS 默认允许 localhost 和 127.0.0.1 的 5174、5175 端口，其他前端地址按实际 Origin 用英文逗号分隔。前端开发代理需开启 WebSocket 转发。

同一买家同场每类最多一条通知。提前 5 分钟时已到提醒点的新预约仅参与开抢通知。商家取消时只通知仍有有效预约的买家。独立 Redis reminders 索引按场次调度，站内消息持久化后才推送。服务恢复后根据未送达买家补发，开售后跳过提前提醒，结束后不补开抢提醒。
