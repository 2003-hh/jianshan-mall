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
| `POST /api/mall/orders/{orderNo}/cancel` | 取消从未发起支付的本章新单。成功或已取消返回 200，释放仍待确认返回 202。 |
| `GET /api/admin/orders` | 商家分页，支持 `orderNo,status,page,size`；订单号支持包含匹配，列表只提供脱敏收件信息。 |
| `GET /api/admin/orders/{orderNo}` | 商家详情含完整成交与收件快照。 |

页面收到订单号后进入该订单详情，`CREATING` 和 `CLOSING` 可短时轮询详情。库存确认后为 `PENDING_PAYMENT`，默认有 30 分钟期限。若商品服务确认拒绝，以 `CREATE_FAILED` 和 `failureCode` 展示原因。可见原因有 `PRICE_CHANGED`、`INSUFFICIENT_STOCK`、`PRODUCT_UNAVAILABLE`、`STOCK_RELEASED`。沙箱已启用且新订单还在付款期限内时，订单详情返回 `canPay=true`。未进入渠道支付的订单取消或到期时，库存释放完成后显示 `CANCELLED`。

列表按 ID 降序，`status` 可选 `CREATING`、`CREATE_FAILED`、`PENDING_PAYMENT`、`CLOSING`、`CANCELLED`、`PAID_PENDING_SHIPMENT`、`SHIPPED`、`DELIVERED`。列表返回订单摘要，详情额外返回 `items` 和完整 `address`。仅管理列表提供脱敏 `address.name` 和 `address.phone`。详情的 `items[]` 包含 `productId,productCode,name,imageUrl,quantity,unitPrice,lineSubtotal`；地址用 `id,name,phone,region,street` 表示。金额为两位小数的字符串，时间为 ISO 8601，历史演示单可能缺部分地址、品项字段、到期时间或运费。

409 `CHECKOUT_CHANGED` 表示报价、地址、勾选集合已变化或令牌失效，需重新预览。 `IDEMPOTENCY_CONFLICT` 表示旧幂等键对应不同的请求。`ORDER_STATE_CONFLICT` 表示当前状态不支持该操作。`PAYMENT_REQUIRES_RECONCILIATION` 表示已有支付发起标记，订单及库存等待渠道核对。非本人或不存在统一 404 `ORDER_NOT_FOUND`。登录会话与 CSRF 规则同购物车。

已有库启动新版服务前运行 [add-order-core.sql](../database/add-order-core.sql)。在交易服务的私有运行配置中设置独立的 `TRADE_CHECKOUT_SIGNING_KEY`，至少 32 字节，同一环境的交易实例使用同一密钥。下单库存内部接口沿用 `TRADE_INTERNAL_TOKEN` 与商品服务的直连地址。重启新版 `personal-service`、`product-service`、`trade-service` 和 `api-gateway` 后联调。付款期限由 `TRADE_ORDER_PAYMENT_MINUTES` 配置；恢复任务默认每 5 秒扫描，库存结果未知时使用原订单号重试。

可在隔离库复跑 [verify_orders.py](../acceptance/verify_orders.py)。将网关、个人、商品、交易服务分别跑在 18081、18083、18084、18085，按上面的内部会话地址规则配置交易服务，并将商品事实地址设为 `http://127.0.0.1:18086/internal/trade/products`。以空测试目录设置 `ORDER_QA_FAULT_DIR` 并运行 [库存故障代理](../acceptance/order_stock_fault_proxy.py)。验收脚本传 `--base http://127.0.0.1:18081 --fault-dir <同一目录>`，环境还需隔离库 `ORDER_QA_DB`、MySQL 测试凭据和专用管理员凭据。看到目录中的 `restart.request` 后重启隔离交易服务，待健康后创建 `restart.done`。脚本会更改隔离库的商品、账号、订单和到期时间，库名必须以 `Ecommerce_order_core_qa_` 开头。

## 支付宝电脑网站支付沙箱

已有库先应用 [add-order-payment.sql](../database/add-order-payment.sql)。从 `businessBackend` 启动交易服务时可通过被 Git 忽略的 `config/application.yml` 或 IDEA 的环境变量配置 `TRADE_ALIPAY_ENABLED`、`TRADE_ALIPAY_APP_ID`、`TRADE_ALIPAY_SELLER_ID`、`TRADE_ALIPAY_PRIVATE_KEY_PATH` 和 `TRADE_ALIPAY_PUBLIC_KEY`。私钥路径指向仓库外的 PKCS#8 PEM 文件。公钥配置填支付宝公钥。付款完成后，电脑收银台的同步返回地址默认为商城“我的订单”列表 `http://127.0.0.1:5174/orders`。可用 `TRADE_ALIPAY_RETURN_URL` 配置完整返回地址。

| 方法和路径 | 请求与主要响应 |
| --- | --- |
| `POST /api/mall/orders/{orderNo}/payments` | 无请求体，沿用会话 Cookie 和登录后取得的 CSRF 请求头。首次创建流水的请求可返回收银台链接。已有流水时，当次验签查单明确返回 `WAIT_BUYER_PAY` 且订单仍可付款，才为原支付号签发链接。已付款返回最新订单。 |
| `POST /api/mall/orders/{orderNo}/payments/query` | 无请求体，沿用相同 Cookie 和 CSRF 请求头。按服务端限频主动查单，始终省略 `checkoutUrl`。 |

两个接口的 `data` 包含 `status`、`paymentAction` 和 `order`，有值时附带 `paymentNo`、`checkoutUrl`、`expiresAt` 或 `confirmationCode`。`status` 保持 `NOT_STARTED`、`PENDING`、`SUCCEEDED`。

| `paymentAction` | Vue 3 订单详情操作 |
| --- | --- |
| `START` | 尚未发起且允许支付，显示「去付款」。 |
| `CONTINUE` | 当次查单确认待买家付款且订单仍在付款期限内，显示「继续付款」。按钮调用发起接口，由后端重新核对。 |
| `CHECK` | 已发起且等待确认。显示「查询付款结果」；查单被限频、其他请求正在查单或渠道结果不确定时也使用此状态。 |
| `NONE` | 已付款、支付停用或订单状态不可操作，隐藏付款按钮。 |

进入订单详情后先调查单接口，按 `paymentAction` 显示操作。`order.canPay` 表示订单具备付款条件，页面的按钮以 `paymentAction` 为准。发起接口只要返回 `checkoutUrl`，就用 `window.location.assign(checkoutUrl)` 跳转，首次发起可能同时返回 `paymentAction: "CHECK"`。没有链接则用响应更新页面。付款完成后电脑回到 `/orders`，进入详情时按同一订单号重新查单。只有 `order.paymentStatus === 'PAID'` 才显示已付款。

处于 `CHECK` 时可每 5 秒查一次，离开页面时停止。收到 `CHANNEL_TRADE_NOT_FOUND`，提示用户如果已有收银台页面，可回原页面；如果收银台从未打开或付款窗口已过，提示保留订单号并联系处理。收到 `PAYMENT_WINDOW_EXPIRED` 时说明已超过付款期限，渠道结果仍可查询。遇到超时或查单暂不可用，保留手动刷新入口。同一订单始终复用原支付号。

未登录返回 401，CSRF 校验失败返回 403，非本人或订单不存在返回 404 `ORDER_NOT_FOUND`。首次发起遇到过期或状态不可支付时返回 409 `ORDER_STATE_CONFLICT`。沙箱未配置或签发失败为 503 `PAYMENT_UNAVAILABLE`；签发失败后，页面可调用查单接口读取已保留的支付号和确认状态。

当前本机沙箱没有可达的公网通知地址，服务通过主动查单验签，再在同一事务内登记支付单和待发货订单。已发起支付的订单继续受取消保护；渠道关单和确认关闭后释放库存仍待接入。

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
