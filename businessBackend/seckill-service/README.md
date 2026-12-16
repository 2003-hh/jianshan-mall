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
- 不返回精确库存，无购买入口。400 INVALID_INPUT 表示参数错误，503 DISPLAY_UNAVAILABLE 表示展示数据暂时不可用，请稍后刷新。

### 本地启用游客展示

启动 Docker Desktop，在 businessBackend 下执行 `docker compose -p jianshan-seckill -f seckill-service/redis-compose.yml up -d`。专用 Redis 监听 127.0.0.1:6386，使用独立数据卷，默认无需密码。已有专用实例可设置 SECKILL_REDIS_URL 和 SECKILL_REDIS_PASSWORD。重新加载 Maven，重启 product-service、seckill-service、api-gateway，保留原有 personal-service。无需改表。

默认开售前 5 分钟分批预热，SECKILL_WARM_MINUTES 可调整。开售后丢失的库存不按配额重建。首次体验请在 Redis 就绪后发布新活动，访问网关 /api/mall/seckill/activities。停用本项目 Redis 可执行 `docker compose -p jianshan-seckill -f seckill-service/redis-compose.yml stop`。
