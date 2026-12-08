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
- `canSubmit` 表示这次预览的商品与地址条件通过。第 4 章接入前保持正式提交入口关闭。预览不会生成订单、支付、扣库存或清空购物车。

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
