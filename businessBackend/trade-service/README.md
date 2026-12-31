# 购物车与结算预览

通过商城同源代理调用网关 `http://127.0.0.1:8081`。浏览器自动携带 `MALL_SESSION`；`PUT`、`PATCH`、`DELETE` 和预览 `POST` 都携带登录后从 `GET /api/mall/auth/csrf` 取得的请求头和令牌。用户身份取自会话，地址由个人服务验证，商品状态、库存、价格由商品服务查询。

| 方法与路径 | 请求与成功响应 |
| --- | --- |
| `GET /api/mall/cart/items?page=1&size=10` | 200，`data={items,total,page,size,summary}`。按行 ID 降序，默认每页 10 行，最多 100 行。越界返回空数组及实际总行数。 |
| `GET /api/mall/cart/items/{productId}` | 200，读取本人该商品的一行。缺失为 404。 |
| `PUT /api/mall/cart/items/{productId}` | 首次 `{quantity}`；已有行 `{id,version,quantity}`。数量是目标总数，1–99，成功 200 返回最新完整行。新建默认勾选。 |
| `PATCH /api/mall/cart/selection` | 单行 `{scope:"ITEM",id,version,selected}`；整车 `{scope:"ALL",selected}`。成功 204 空响应。 |
| `DELETE /api/mall/cart/items/{id}?version=…` | 使用购物车行 ID，成功 204 空响应。失效行也可移除。 |
| `POST /api/mall/checkout/preview` | `{mode:"CART",addressId?}` 或 `{mode:"BUY_NOW",productId,quantity,addressId?}`。200 返回 `{mode,items,address?,subtotal,freight,payable,canSubmit,blockers}`。 |

JSON 成功响应采用 `{success:true,code:"OK",message:"success",data:…}`。204 没有 JSON。失败响应为 `{success:false,code,message}`。

## 购物车写入与列表

例如商品 42 在购物车有 2 件，行 15 的版本为 0。再加 1 件，提交 `PUT /api/mall/cart/items/42`：

```json
{"id":15,"version":0,"quantity":3}
```

成功后下一次列表查询的 `data` 示例：

```json
{
  "items":[{"id":15,"productId":42,"quantity":3,"selected":true,"version":1,"name":"示例商品","imageUrl":"/products/example.png","stock":8,"unitPrice":"19.90","lineSubtotal":"59.70","purchasable":true}],
  "total":1,"page":1,"size":10,
  "summary":{"totalQuantity":3,"selectedQuantity":3,"purchasableSelectedQuantity":3,"selectedSubtotal":"59.70"}
}
```

同一 PUT 重发会返回 `409 VERSION_CONFLICT`，数量仍为 3。收到 409 后重读，已达到本次目标时即可更新页面，其余情况请用户确认。购物车列表的 `total` 是行数，顶部角标使用整车 `summary.totalQuantity`。已勾选件数包含失效行，金额和 `purchasableSelectedQuantity` 只统计可结算的行。

整车选中只勾选当时可结算的行，原先已经勾选的失效行仍会在预览中提示。整车取消勾选清除所有勾选。失效行会带 `unavailableReason`，并省略 `lineSubtotal`；删除或不存在的商品可能只剩下商品 ID 及购物车数据。仍有库存时可将数量调低至可用量。两种 204 操作后都重新请求列表同步版本和整车摘要。

## 结算预览

从购物车进入时发送 `{"mode":"CART","addressId":7}`，服务端读取整车已选行，分页和页面上的临时选择都不参与核算。若商品 42 的上述 3 件已选、地址归本人，`data` 示例如下：

```json
{
  "mode":"CART",
  "items":[{"id":15,"productId":42,"quantity":3,"selected":true,"version":1,"name":"示例商品","stock":8,"unitPrice":"19.90","lineSubtotal":"59.70","purchasable":true}],
  "address":{"id":7,"name":"收件人","phone":"123","region":"测试地区","street":"测试地址","primary":true},
  "subtotal":"59.70","freight":"0.00","payable":"59.70","canSubmit":true,"blockers":[]
}
```

立即购买发送 `{"mode":"BUY_NOW","productId":42,"quantity":3}`。下面示例对应没有默认地址的账户。地址、行 ID 和行版本在无值时省略。

```json
{
  "mode":"BUY_NOW",
  "items":[{"productId":42,"quantity":3,"selected":true,"name":"示例商品","stock":8,"unitPrice":"19.90","lineSubtotal":"59.70","purchasable":true}],
  "subtotal":"59.70","freight":"0.00","payable":"59.70","canSubmit":false,"blockers":["ADDRESS_REQUIRED"]
}
```

- 省略 `addressId` 时使用本人默认地址。明确传入但不存在或属于他人时统一 404 `ADDRESS_NOT_FOUND`。
- `blockers` 可包含 `EMPTY_SELECTION`、`ITEMS_UNAVAILABLE`、`ADDRESS_REQUIRED`。已选的失效商品在 `items` 中逐条展示，并阻止通过预览条件，即使其余商品仍有金额。
- 所有金额均为人民币元，固定两位小数。更换地址、新增地址返回、刷新或商品改价时重新请求，直接展示服务端金额。前端只传购买意图和地址 ID。
- `canSubmit` 表示这次预览的商品与地址条件通过，允许按下方订单接口提交。预览本身只读取与核算，正式下单后再进行库存处理。付款入口保持关闭。

## 错误码

| HTTP | 业务码及处理 |
| --- | --- |
| 400 | `INVALID_INPUT`，包括参数格式、模式、页码、数量及缺失版本。 |
| 401 | `UNAUTHORIZED`，会话失效或未登录。 |
| 403 | `INVALID_CSRF_TOKEN` 需重新取令牌；`FORBIDDEN` 表示身份不允许。 |
| 404 | `CART_ITEM_NOT_FOUND` 或 `ADDRESS_NOT_FOUND`，他人的资源按不存在处理。 |
| 409 | `VERSION_CONFLICT`，刷新后核对目标数量；商品状态相关冲突见下一行。 |
| 409 或行状态 | `SOLD_OUT`、`INSUFFICIENT_STOCK`、`PRODUCT_OFF_SHELF`、`PRODUCT_DELETED`、`PRODUCT_NOT_FOUND`、`PRODUCT_UNAVAILABLE`。PUT 或勾选单行可能返回 409；正常列表和预览在行中返回原因。 |
| 503 / 504 | `DEPENDENCY_UNAVAILABLE` / `DEPENDENCY_TIMEOUT`，提示稍后重试，保留原购物车状态。 |

## 启动与前端接入顺序

已存在的库运行 [add-cart-item.sql](../database/add-cart-item.sql)，可反复执行，购物车表无金额列。与当前本机配置一致从 `businessBackend` 启动，或在 IDEA 给各服务设置相同的 `TRADE_INTERNAL_TOKEN`，仅配置在私有运行环境。依次重启新版 `personal-service`、`product-service`，启动 `trade-service`（默认 8085），再重启网关。交易服务通过 Nacos 向网关注册，内部直连地址可通过 `TRADE_PERSONAL_SESSION_URL` 和 `TRADE_PRODUCT_FACTS_URL` 覆盖。内部路径不在网关路由中。

1. 登录恢复后拉取购物车。商品页加购先查单行，再根据是否存在提交目标总数量，游客登录后的购买意图只消费一次。
2. 购物车页用列表分页显示，用整车摘要显示角标与金额。修改勾选、数量或删除后重读列表；失效行提供调整或移除。
3. 确认订单页根据入口发送 CART 或 BUY_NOW。回地址页时保留购买意图，回到预览页提交所选地址 ID。预览得到失效和缺地址提示时展示具体原因。

隔离环境验收可运行 [verify_trade.py](../acceptance/verify_trade.py)，设定 `TRADE_QA_ADMIN_USER`、`TRADE_QA_ADMIN_PASSWORD`，用 `--base` 指向测试网关。脚本会在隔离库创建测试账号和商品，并可用 `--timeout-base` 指向配置了慢商品服务的测试交易实例。

## 订单接口

可提交的预览增加 `checkoutToken` 和 `checkoutTokenExpiresAt`，有效期 10 分钟。前端提交时沿用同一购买意图和地址参数，增加令牌，并为这次确认生成一个 `Idempotency-Key`，最多 64 个字母、数字、点、下划线、冒号或连字符。遇到网络错误用同一个键和请求体重试；重新预览并确认时生成新键。

| 方法和路径 | 契约 |
| --- | --- |
| `POST /api/mall/orders` | CART 发送 `{"mode":"CART","addressId":7,"checkoutToken":"…"}`；立即购买发送 `{"mode":"BUY_NOW","productId":42,"quantity":3,"addressId":7,"checkoutToken":"…"}`。首次完成返回 201，重试已有结果返回 200，库存处理结果待确认时返回 202。均在 `data` 返回订单，包含 `orderNo,status,payable,expiresAt`。 |
| `GET /api/mall/orders` | 本人订单，支持 `status,page,size`，默认每页 10 条。返回 `items,total,page,size`。 |
| `GET /api/mall/orders/{orderNo}` | 本人订单详情，含商品、金额、地址快照、付款状态和取消能力。 |
| `POST /api/mall/orders/{orderNo}/cancel` | 取消本人未付订单。已取消返回 200，核款或释放中返回 202，已付款返回 409 ORDER_STATE_CONFLICT。 |
| `GET /api/admin/orders` | 商家分页，支持 `orderNo,status,page,size`；订单号支持包含匹配，列表只提供脱敏收件信息。 |
| `GET /api/admin/orders/{orderNo}` | 商家详情含完整成交与收件快照。 |

页面收到订单号后进入该订单详情，`CREATING` 和 `CLOSING` 可短时轮询详情。库存确认后为 `PENDING_PAYMENT`，默认有 30 分钟期限。若商品服务确认拒绝，以 `CREATE_FAILED` 和 `failureCode` 展示原因。可见原因有 `PRICE_CHANGED`、`INSUFFICIENT_STOCK`、`PRODUCT_UNAVAILABLE`、`STOCK_RELEASED`。沙箱已启用且新订单还在付款期限内时，订单详情返回 `canPay=true`。未进入渠道支付的订单取消或到期时，库存释放完成后显示 `CANCELLED`。

列表按 ID 降序，`status` 可选 `CREATING`、`CREATE_FAILED`、`PENDING_PAYMENT`、`CLOSING`、`CANCELLED`、`PAID_PENDING_SHIPMENT`、`SHIPPED`、`DELIVERED`。列表返回订单摘要，详情额外返回 `items` 和完整 `address`。仅管理列表提供脱敏 `address.name` 和 `address.phone`。详情的 `items[]` 包含 `productId,productCode,name,imageUrl,quantity,unitPrice,lineSubtotal`；地址用 `id,name,phone,region,street` 表示。金额为两位小数的字符串，时间为 ISO 8601，历史演示单可能缺部分地址、品项字段、到期时间或运费。

409 `CHECKOUT_CHANGED` 表示报价、地址、勾选集合已变化或令牌失效，需重新预览。 `IDEMPOTENCY_CONFLICT` 表示旧幂等键对应不同的请求。`ORDER_STATE_CONFLICT` 表示当前状态不支持该操作。非本人或不存在统一 404 `ORDER_NOT_FOUND`。登录会话与 CSRF 规则同购物车。

已有库启动新版服务前运行 [add-order-core.sql](../database/add-order-core.sql)。在交易服务的私有运行配置中设置独立的 `TRADE_CHECKOUT_SIGNING_KEY`，至少 32 字节，同一环境的交易实例使用同一密钥。下单库存内部接口沿用 `TRADE_INTERNAL_TOKEN` 与商品服务的直连地址。重启新版 `personal-service`、`product-service`、`trade-service` 和 `api-gateway` 后联调。付款期限由 `TRADE_ORDER_PAYMENT_MINUTES` 配置；恢复任务默认每 5 秒扫描，库存结果未知时使用原订单号重试。

可在隔离库复跑 [verify_orders.py](../acceptance/verify_orders.py)。将网关、个人、商品、交易服务分别跑在 18081、18083、18084、18085，按上面的内部会话地址规则配置交易服务，并将商品事实地址设为 `http://127.0.0.1:18086/internal/trade/products`。以空测试目录设置 `ORDER_QA_FAULT_DIR` 并运行 [库存故障代理](../acceptance/order_stock_fault_proxy.py)。验收脚本传 `--base http://127.0.0.1:18081 --fault-dir <同一目录>`，环境还需隔离库 `ORDER_QA_DB`、MySQL 测试凭据和专用管理员凭据。看到目录中的 `restart.request` 后重启隔离交易服务，待健康后创建 `restart.done`。脚本会更改隔离库的商品、账号、订单和到期时间，库名必须以 `Ecommerce_order_core_qa_` 开头。

## 支付宝电脑网站支付沙箱

已有库先应用 [add-order-payment.sql](../database/add-order-payment.sql)。从 `businessBackend` 启动交易服务时可通过被 Git 忽略的 `config/application.yml` 或 IDEA 的环境变量配置 `TRADE_ALIPAY_ENABLED`、`TRADE_ALIPAY_APP_ID`、`TRADE_ALIPAY_SELLER_ID`、`TRADE_ALIPAY_PRIVATE_KEY_PATH` 和 `TRADE_ALIPAY_PUBLIC_KEY`。私钥路径指向仓库外的 PKCS#8 PEM 文件。公钥配置填支付宝公钥。付款完成后，电脑收银台的同步返回地址默认为商城“我的订单”列表 `http://127.0.0.1:5174/orders`。可用 `TRADE_ALIPAY_RETURN_URL` 配置完整返回地址。

| 方法和路径 | 请求与主要响应 |
| --- | --- |
| `POST /api/mall/orders/{orderNo}/payments` | 无请求体，沿用会话 Cookie 和登录后取得的 CSRF 请求头。首次创建流水的请求可返回收银台链接。已有流水时，当次验签查单明确返回 `WAIT_BUYER_PAY` 或同号 `ACQ.TRADE_NOT_EXIST`，本地无收退款冲突且订单仍可付款，才为原支付号签发链接。已付款返回最新订单。 |
| `POST /api/mall/orders/{orderNo}/payments/query` | 无请求体，沿用相同 Cookie 和 CSRF 请求头。按服务端限频主动查单，始终省略 `checkoutUrl`。 |

两个接口的 `data` 包含 `status`、`paymentAction` 和 `order`，有值时附带 `paymentNo`、`checkoutUrl`、`expiresAt` 或 `confirmationCode`。`status` 保持 `NOT_STARTED`、`PENDING`、`SUCCEEDED`。

| `paymentAction` | Vue 3 订单详情操作 |
| --- | --- |
| `START` | 尚未发起且允许支付，显示「去付款」。 |
| `CONTINUE` | 当次验签确认待付款或原支付号尚无交易，订单未取消且仍在付款期限内，显示「继续付款」。按钮调用发起接口，由后端重新核对。 |
| `CHECK` | 已发起且等待确认。显示「查询付款结果」；查单被限频、其他请求正在查单或渠道结果不确定时也使用此状态。 |
| `NONE` | 已付款、支付停用或订单状态不可操作，隐藏付款按钮。 |

进入订单详情后先调查单接口，按 `paymentAction` 显示操作。`order.canPay` 表示订单具备付款条件，页面的按钮以 `paymentAction` 为准。发起接口只要返回 `checkoutUrl`，就用 `window.location.assign(checkoutUrl)` 跳转，首次发起可能同时返回 `paymentAction: "CHECK"`。没有链接则用响应更新页面。付款完成后电脑回到 `/orders`，进入详情时按同一订单号重新查单。只有 `order.paymentStatus === 'PAID'` 才显示已付款。

返回商城、主动刷新时按需查单，不持续轮询支付宝。后台每 3 秒扫描本地待办，普通待付每 15 秒安排一次渠道查询，最迟安排在付款截止时间。主动取消立即触发核查。按 paymentAction 决定按钮，不用错误码推断可付款。查询后立即点击继续付款可重新查单，不能绕过其他正在执行的查单或异常退避。收到 `PAYMENT_WINDOW_EXPIRED` 时说明已超过付款期限，渠道结果仍可查询。遇到超时或查单暂不可用，保留手动刷新入口。同一订单始终复用原支付号。

未登录返回 401，CSRF 校验失败返回 403，非本人或订单不存在返回 404 `ORDER_NOT_FOUND`。首次发起遇到过期或状态不可支付时返回 409 `ORDER_STATE_CONFLICT`。沙箱未配置或签发失败为 503 `PAYMENT_UNAVAILABLE`；签发失败后，页面可调用查单接口读取已保留的支付号和确认状态。

当前本机沙箱没有可达的公网通知地址，服务通过主动查单验签，再在同一事务内登记支付单和待发货订单。已发起支付后，买家取消或付款到期均走原支付号查关单。

### 安全关单和商家核查

- 买家取消沿用上表 POST，无请求体。返回订单视图。待付且 closeReason=USER_CANCELLED 显示“取消处理中”，已到期待付显示“正在确认付款结果”。两者 canPay=false，不再签发链接。刷新订单详情，以实际状态为准。付款抢先则进入待发货，CLOSING 表示等待库存释放，CANCELLED 才是已取消。
- 管理员 GET `/api/admin/orders/{orderNo}/payment-review` 查看本单核查信息。仅 needsReview=true 可 POST `/api/admin/orders/{orderNo}/payment-review/recheck`，空请求体，携带原会话与 CSRF。只按原支付号重新核验，不能指定结果。两者返回相同 data，示例如下。无流水时 paymentNo 为空，无异常时 lastErrorCode 为空。非待核查返回 409 NOT_IN_REVIEW，渠道未启用时重查返回 503 PAYMENT_UNAVAILABLE。

```json
{"orderNo":"JM-TEST","paymentNo":"JMP-TEST","status":"PENDING_PAYMENT","paymentStatus":"UNPAID","lastErrorCode":"CHANNEL_QUERY_UNAVAILABLE","needsReview":true}
```

- 复用现有表，无 DDL。待付时首次取消写 close_reason 和 updated_at，重复取消不延期。核查从取消时间与到期时间中较早者开始，按 5、15、120 秒退避，trade.alipay.close-review-minutes 默认 30 分钟，最小 1 分钟。待核查支付单保留 PENDING，next_query_at 置空。主动取消或到期后，验签查单明确返回 ACQ.TRADE_NOT_EXIST 且商户支付号一致，或待付交易按原号关单成功，经本地核对无冲突后进入 CLOSING，由订单任务幂等释放。查无交易时保留 CHANNEL_TRADE_NOT_FOUND，渠道交易号为空。未取消且未到期时查无交易继续查款。关单结果丢失不直接释放，单独 TRADE_CLOSED 无法区分全额退款，转核查。

## 发货、物流与收货

经网关调用。买家使用本人会话，商家接口需要管理员权限，POST 和 PATCH 带登录后取得的 CSRF 请求头。使用模拟物流，承运商代码为 `SF`（顺丰速运）或 `STO`（申通快递）。

| 方法和路径 | 请求体 | `data` |
| --- | --- | --- |
| `POST /api/admin/orders/{orderNo}/shipment` | `{"carrierCode":"SF"}` | 运单视图。同一承运商重试返回原单。 |
| `GET /api/admin/orders/{orderNo}/shipment` | 无 | 运单视图 |
| `POST /api/admin/orders/{orderNo}/shipment/advance` | `{"version":0}` | 推进一步后的运单视图 |
| `PATCH /api/admin/orders/{orderNo}/shipment/simulation` | `{"autoEnabled":false,"version":1}` | 更新后的运单视图 |
| `GET /api/mall/orders/{orderNo}/shipment` | 无 | 本人运单视图 |
| `POST /api/mall/orders/{orderNo}/confirm-receipt` | 无 | 更新后的订单详情，重复确认返回首次确认结果。 |

运单视图包含 `orderNo,orderStatus,simulated,carrierCode,trackingNo,stage,version,autoEnabled,nextStepAt,signedAt,shippedAt,receiptDueAt,receiptConfirmedAt,receiptSource,simulationControlsEnabled,events`。未知字段省略，事件按路线顺序排列，形如 `{"stepNo":1,"stage":"WAITING_PICKUP","description":"等待揽收","source":"SHIPMENT","occurredAt":"2026-12-09T07:00:00Z"}`。事件来源为 `SHIPMENT`、`MANUAL` 或 `AUTO`。节点依次为 `WAITING_PICKUP`（等待揽收）、`PICKED_UP`（已揽收）、`IN_TRANSIT`（运输中）、`OUT_FOR_DELIVERY`（派送中）、`SIGNED`（已签收）。

未发货的买家查询示例（`data`）：

```json
{"orderNo":"JM-EXAMPLE","orderStatus":"PAID_PENDING_SHIPMENT","simulated":false,"simulationControlsEnabled":false,"events":[]}
```

订单列表与详情新增 `shipmentStage,trackingNo,shippedAt,signedAt,receiptDueAt,receiptConfirmedAt,receiptSource,canShip,canConfirmReceipt`。商家响应提供发货权限，买家响应提供确认收货权限。空运单按订单状态显示「等待商家发货」，有历史运单号或发货时间时展示已有字段和「暂无详细轨迹」。历史演示单提供只读展示。新订单完成状态为 `COMPLETED`，该筛选也包含历史 `DELIVERED`。签收后，尚未确认收货的订单仍处于 `SHIPPED`，确认来源为 `BUYER` 或 `SYSTEM`。签收满 10 天自动确认，买家发货后可提前确认，所有时间是 ISO 8601。前端到期后刷新订单详情即可。

401 表示无会话，403 表示权限、CSRF 或模拟开关限制，404 表示订单不存在或不属于当前买家。无效输入为 400 `INVALID_INPUT`。409 `SHIPMENT_VERSION_CONFLICT` 后重读运单，`ORDER_STATE_CONFLICT` 表示当前订单或运单状态不支持此操作，`SHIPMENT_CARRIER_CONFLICT` 表示已有其他承运商运单，`FULFILLMENT_BLOCKED` 表示有退款或支付异常待处理。

已有库执行 [add-order-fulfillment.sql](../database/add-order-fulfillment.sql)，重启 `trade-service`。默认每站 60 秒，签收到自动确认 864000 秒，可通过 `TRADE_SHIPMENT_STEP_SECONDS`、`TRADE_RECEIPT_CONFIRM_SECONDS` 配置。演示可把后者设为 120。模拟手动控制通过 `TRADE_SHIPMENT_CONTROLS_ENABLED=true` 显式开启。

## 人工客服和售后退款

所有写操作带登录后的 CSRF 请求头。返回统一使用 `data`，未知的可选字段省略，集合为空时返回 `[]`。前端使用服务端编号、消息序号和版本。后台操作需要现有管理员会话。

### 客服 HTTP

买家前缀 `/api/mall/support`，后台前缀 `/api/admin/support`。下表的相对路径从这些前缀开始。

| 请求 | 谁可以调用 | 主要数据 |
| --- | --- | --- |
| `POST /conversations` | 买家 | 无请求体，打开或复用自己的会话。第一次打开是 `ENDED`，第一条消息才排队。 |
| `GET /conversations/{id}` | 买家或当前坐席 | 会话摘要 `id,status,ownerId,ownerName,roundNo,queuedAt,lastSeq,lastReadSeq,unreadCount,needsReply,version,updatedAt`。后台另有 `buyerName`。 |
| `GET /conversations/{id}/messages?afterSeq=0&size=30` | 买家或当前坐席 | 返回 `items,hasMore`，消息按 `seq` 升序。向前翻页用 `beforeSeq`，首次不传游标读取最近一页。 |
| `POST /conversations/{id}/messages` | 买家或当前坐席 | `{clientMessageId,body,orderNo?,afterSaleRequestId?}`。返回 `seq,senderRole,clientMessageId,body,createdAt`，有授权时附带 `orderCard` 和/或 `afterSaleCard`。重复消息号和内容返回原消息。 |
| `PUT /conversations/{id}/read` | 买家或当前坐席 | `{lastReadSeq}`，返回会话摘要，已读只影响本人。 |
| `GET /conversations/{id}/queue-status` | 买家 | 仅本人 `status,position,peopleAhead,ownerName`，全店汇总 `waitingCount,onlineSeatCount,servingSeatCount,occupiedSlots`，另含 UTC 时间 `serverTime` 和可空 `autoEndAt`。不在等待中时省略排位字段。 |
| `POST /conversations/{id}/cancel` | 买家 | 取消等待，返回会话摘要。已分配时返回 409。 |
| `GET /seats`、`PUT /seats/me/availability` | 后台 | 坐席视图 `adminUserId,displayName,availability,capacity,occupied,version`。更新传 `{availability,capacity?}`，`availability` 可提交 `ONLINE`、`AWAY`；断线显示 `OFFLINE`。 |
| `GET /queue` | 后台 | `items,waitingCount,onlineSeatCount,servingSeatCount,occupiedSlots`；每项 `conversationId,buyerName,queuedAt,position`，按 FIFO。 |
| `GET /conversations?scope=mine&page=1&size=10` | 后台 | `items,total,page,size`，待回复优先。 |
| `POST /conversations/{id}/end` | 当前坐席 | 结束本轮并返回会话，释放席位。 |
| `POST /conversations/{id}/transfers` | 当前坐席 | `{targetSeatId,note,version}`；返回邀请。 |
| `GET /transfers`、`POST /transfers/{id}/{accept\|reject\|withdraw}` | 邀请相关坐席 | 列出当前收到或发出的待处理邀请。响应含 `id,conversationId,fromSeatId,targetSeatId,note,status,expiresAt`。仅目标接受或拒绝，仅发起方撤回。 |

会话状态为 `WAITING,SERVING,ENDED`，消息角色为 `BUYER,SEAT,SYSTEM`，坐席消息附带 `senderName`。`orderCard` 返回订单号、订单状态和应付额，`afterSaleCard` 返回申请号、订单号和状态。待接受时原坐席继续回复，接受后原坐席的旧页面写消息返回 409。目标接收时满员或离线，系统结束邀请并通知相关工作台刷新，原坐席可另选。其他买家的会话或卡片返回 404，消息号内容不一致、会话版本或邀请状态冲突返回 409。买家取消后再次发消息会重新排在队尾。

### 客服 WebSocket

浏览器在同源网关使用 `/api/mall/support/ws`（买家）或 `/api/admin/support/ws`（坐席），自动携带 `MALL_SESSION`。需要允许的 Origin；服务端不接收订阅或消息写入。通知结构为 `{type,conversationId?,seq?,version?,transferId?}`，可能重复。事件包括 `MESSAGE_CREATED`、`CONVERSATION_CHANGED`、`QUEUE_CHANGED`、`TRANSFER_CHANGED`。消息按当前归属定向，队列事件仅提示重读本人快照。连接恢复后读取当前会话、未处理邀请、本人排位和 `afterSeq` 后的消息。坐席至少保留一个工作台连接才在线，短暂断线支持重连宽限。演示配置默认每人一席，邀请和断线宽限各 120 秒。

### 退款 HTTP

待发货整单仅退款 `REFUND_ONLY`；待收货未收到可选 `INTERCEPT_REFUND`（核实拦截或拒收退回），已经收到可选 `RETURN_REFUND`（买家寄回）；已完成可在售后期内选择退货退款。首次物流签收时固化原定自动确认时间和售后截止（原定自动确认时间 + 默认 7 天）。主动提前确认不影响截止日；物流还未签收时没有截止日。适用条件及截止时间以服务端为准。

订单详情的 `afterSaleDeadlineAt` 是 ISO 8601 时间，未知时省略。待收货订单通过 `receiptAutoPaused` 表示是否因有效售后暂停自动确认。买家通过 `GET /api/mall/orders/{orderNo}/after-sales/options` 获取 `{deadlineAt?,options:[{type,reasons:[{code,label,requiresNote}]}]}`，无可申请类型则 `options:[]`。原因按类型和订单阶段给出。提交 `{type,reasonCode,note?}`；`OTHER` 须填说明。售后详情新增 `type,reasonCode,buyerNote,supplementNote,requestedDeadlineAt,returnAddress,returnCarrier,returnTrackingNo,restock,actions,reviewActions`。页面依据动作列表显示按钮。

| 请求 | 请求体与结果 |
| --- | --- |
| `POST /api/admin/after-sales/{requestId}/review` | `{decision,note?,returnAddress?:{name,phone,address}}`。审核动作由 `reviewActions` 返回。退货同意时必须提交收件地址，快照仅该申请可见；等待退件或核实时审核同意不会发起付款渠道退款。驳回、请补充必须填说明。 |
| `POST /api/mall/after-sales/{requestId}/supplement` | `{note}`，待补充转回待审核。 |
| `POST /api/mall/after-sales/{requestId}/return-shipment` | `{carrier,trackingNo}`，买家寄回登记后进入待验收。 |
| `POST /api/admin/after-sales/{requestId}/confirm-return` | `{restock,note?}`。商家核实退件已收或拦截/拒收已退回后调用。仅明确可售才加回库存，使用原订单号幂等处理；不可售记录 `SKIPPED`。 |

扩展状态为 `NEEDS_INFO,WAITING_RETURN,RETURN_IN_TRANSIT,WAITING_INTERCEPT`。动作值 `SUPPLEMENT,SUBMIT_RETURN,CONFIRM_RETURN,RECHECK`。审核动作值 `APPROVE,REQUEST_INFO,REJECT`。按动作读取 `reviewReasonOptions`，可同时提交 `reasonCode` 和说明；驳回仍必须填写具体说明。等待拦截核实、等待退件和已寄回保留同一售后单；待核实或已寄回可驳回。期限只在首次申请时校验，已受理的申请过期后仍可继续。新申请超期返回 409 `AFTER_SALE_EXPIRED`，动作与阶段冲突返回 409 `REFUND_STATE_CONFLICT`。

| 请求 | 主要数据 |
| --- | --- |
| `POST /api/mall/orders/{orderNo}/after-sales` | `{type,reasonCode,note?}`，请求头 `Idempotency-Key`。返回当前有效申请。 |
| `GET /api/mall/after-sales`、`GET /api/mall/after-sales/{requestId}` | 本人分页或详情。 |
| `GET /api/admin/after-sales`、`GET /api/admin/after-sales/{requestId}` | 后台分页或详情，可按 `status` 筛选。 |
| `POST /api/admin/after-sales/{requestId}/review` | 同上，重复提交同一决定返回当前结果。 |
| `POST /api/admin/after-sales/{requestId}/recheck` | 待核对时安排按原退款号查款。 |

退款详情含 `requestId,orderNo,requestType,status,amount,reason,handlingNote,createdAt,reviewedAt,refundedAt,refundNo,stockReleaseStatus,canReview,canRecheck`。状态为 `PENDING_REVIEW,REJECTED,REFUNDING,REFUNDED,NEEDS_REVIEW`，历史演示记录保留既有状态并只读展示。金额为两位小数字符串。订单新增 `canRequestRefund`，退款完成使用订单状态 `REFUNDED`，沿用原付款记录。批准后异步处理，可轮询详情，库存释放单独显示 `PENDING` 或 `RELEASED`。申请、发货或审核状态发生变化时返回 409 `REFUND_STATE_CONFLICT`、`FULFILLMENT_BLOCKED` 或 `REFUND_ALREADY_REVIEWED`。

本章在已有库执行 [add-support-and-refunds.sql](../database/add-support-and-refunds.sql)，然后重启单实例 `trade-service` 和 `api-gateway`。默认 Origin 允许本地商城 5174 和后台 5175，可用 `TRADE_SUPPORT_ALLOWED_ORIGINS` 配置实际前端来源。退款审核默认可入库，资金任务需要在现有支付宝沙箱配置上显式设置 `TRADE_REFUND_ENABLED=true`。退款处理按原支付宝交易和退款号主动查款，不依赖公网回调。

已安装客服和退款模块的库还需执行 [add-expanded-after-sales.sql](../database/add-expanded-after-sales.sql)。每笔新订单保存 `TRADE_AFTER_SALE_WINDOW_SECONDS` 的值（默认 604800），修改配置只影响此后创建的订单。可确认原定收货期限的历史签收单会回填售后截止；已签收且缺原定期限的历史单保持人工核对。有效售后期间暂停系统自动确认收货，驳回后按原期限恢复。

## 秒杀订单

先执行 database/add-seckill-order.sql，再按 [秒杀服务说明](../seckill-service/README.md) 配置 RabbitMQ。订单 source=SECKILL，seckill=true。沿用原订单详情、支付、取消。首次发起支付前可带 MALL_SESSION、CSRF 调用 PUT /api/mall/orders/{orderNo}/address，JSON {"addressId":123}，200 后重查详情。地址须为本人所有，404 表示不存在或无权访问，409 ORDER_STATE_CONFLICT 表示不可修改。

第 6 步升级先执行 database/add-seckill-recovery.sql，沿用安全关单条件，在订单取消事务中登记同场同商品 30 分钟冷却和独立回补时间。无需修改订单主表。详见[回补说明](../seckill-service/README.md)。

## 客服超时与留言

停旧版 trade-service，已有库执行 database/add-support-timeouts.sql，空库使用 schema.sql。迁移按当前轮 QUEUED 后的真人消息回填，末尾查询列出轮次不明的记录，需人工核查。启动 trade-service 后由原恢复任务分批处理存量会话。聊天历史保留。

- GET /api/mall/support/conversations/{id}/queue-status 沿用原字段，新增 serverTime 和 autoEndAt（ISO UTC）。仅 SERVING 且等待买家时返回截止时间，其余为 null。按两者之差倒计时，真人客服每次发言重计 5 分钟，买家追问清除。收到消息、归属变化、重连或倒计时到零时重读状态。系统通知不续时。
- 买家最后发言后 15 分钟未获真人回复则转 LEFT_MESSAGE，提示“已为你保留留言，客服回复后可在这里查看”。买家追问恢复同轮排队。已认领的仍归当前客服，认领起独立计时 15 分钟，逾期未回复退回留言。
- GET /api/admin/support/conversations?scope=left&page=1&size=10 返回原分页结构。POST /api/admin/support/conversations/{id}/claim 带管理员会话、CSRF，空请求体，返回会话。409 SUPPORT_OWNER_CHANGED 或 SEAT_CAPACITY_CONFLICT 时刷新列表与席位。仅在线、有空位的坐席可认领。
- 断线保护默认 120 秒。到期时等待买家则结束，未答复的已认领留言退回，近期未答问题按原等待顺序重排。自动处理不写聊天通知，按 QUEUE_CHANGED 和 CONVERSATION_CHANGED 刷新。

## 客服坐席名额自动校正

已有库在前一版客服超时迁移基础上执行 database/add-support-seat-check.sql，重启 trade-service。新库使用 schema.sql。接口、WebSocket 事件及配置不变。

上线、重连、接待结束、转接、超时和分配按涉及坐席的 SERVING 会话数校正。保留启动恢复。仅有买家排队且找不到可用名额时，原恢复任务按在线坐席编号轮换，每分钟全实例合计最多 8 人一批。每人单独短事务复核，队列忙时跳过，后续轮换再处理。发现空位后立即尝试匹配，余下名额沿用正常派单流程。

## 智能客服接入

已有库先完成原人工客服超时与坐席校正迁移，再执行 database/add-support-ai.sql。空库使用 database/schema.sql。旧消息不重写。首期单实例部署，使用现有 MALL_SESSION、CSRF、客服 WebSocket 和增量消息接口。

| trade-service 环境变量 | 默认值或用途 |
|---|---|
| SUPPORT_AI_ENABLED | false。配置好两个上游后设置 true 并重启交易服务 |
| SUPPORT_DELEGATION_URL | http://127.0.0.1:8082/internal/agent/delegations |
| SUPPORT_AGENT_URL | http://127.0.0.1:8000/internal/support/chat |
| SUPPORT_DELEGATION_TOKEN | 与 mall-service 同名密钥，仅通过环境配置 |
| SUPPORT_AGENT_TOKEN | 与 agentBackend 同名密钥，独立于委托密钥 |
| SUPPORT_DELEGATION_CONNECT_SECONDS / SUPPORT_AGENT_CONNECT_SECONDS | 各 3 秒 |
| SUPPORT_DELEGATION_TIMEOUT_SECONDS / SUPPORT_AGENT_TIMEOUT_SECONDS | 5 / 60 秒，合计应给 90 秒恢复期限留出排队时间 |

只在新一轮买家发言后启动 AI，打开会话不推理。明确发送“转人工”直接排队。已在人工队列、接待或留言中的会话沿用原流程。关闭开关后已有 AI 会话在下次买家发言或处理未完成任务时转人工。无待回复的 AI 会话闲置 30 分钟结束。重启丢失的待回复任务最迟在达到 90 秒后的恢复扫描转人工，不重发推理。过期委托提示重新登录。转接不执行任何退款或工作流审批。

### 前端对接

POST /api/mall/support/conversations/{id}/messages 仍返回买家消息。等候时允许继续发送。收到 MESSAGE_CREATED 补拉消息，收到 CONVERSATION_CHANGED 重读会话。断线重连补拉两者，按 seq 去重。以下示例只列 data 关键字段。

GET /api/mall/support/conversations/1001

    {"id":1001,"roundNo":3,"status":"AI_SERVING","aiEnabled":true,"aiReplyPending":true,"lastSeq":15,"version":9,"needsReply":false}

GET /api/mall/support/conversations/1001/messages?afterSeq=15

    {"items":[{"seq":16,"senderRole":"AI","senderName":"见山智能客服","body":"请问您想查询哪笔订单？","replyToSeq":15,"createdAt":"2026-12-29T12:00:10Z"}],"hasMore":false}

POST /api/mall/support/conversations/1001/handoff，传 {"roundNo":3}，返回最新会话。重复点击同轮 WAITING 或 SERVING 不重复排队，409 SUPPORT_ROUND_CHANGED 时刷新。尚未发言时通过原消息接口发送“转人工”。

    {"id":1001,"roundNo":3,"status":"WAITING","aiEnabled":true,"aiReplyPending":false,"handoffReason":"USER_REQUEST","handoffAt":"2026-12-29T12:00:20Z","lastSeq":17,"version":11,"needsReply":true}

有可用坐席时可直接返回 SERVING。人工端继续用原消息列表，AI 正文按纯文本展示。handoffReason 可为 USER_REQUEST、LOW_CONFIDENCE、POLICY_EXCEPTION、HIGH_RISK_OPERATION、BUSINESS_UNAVAILABLE、AGENT_TIMEOUT、AGENT_UNAVAILABLE。内部 trace、工作流编号和委托不返回浏览器。
