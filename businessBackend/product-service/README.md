# 商品浏览与管理接口

本地服务默认使用 `8084`，通过 Nacos 注册为 `product-service`。Vue 从同源入口调用网关 `8081`。商城代理 `/api/mall`，商家端接入时另代理 `/api/admin/products`，两端如使用示例图片，原样代理 `/products/**` 到网关或在各自静态资源中提供同路径文件。

| 方法与路径 | 请求与响应 `data` |
| --- | --- |
| `GET /api/mall/products` | 可选 `keyword` 匹配名称或分类，`category` 精确匹配，`minPrice`、`maxPrice` 含边界。排序 `sort=idAsc`（默认）、`priceAsc`、`priceDesc`。同价按 ID 升序。页码 `page=1` 起，每页 `size=8`，范围 1–100。返回 `{items,total,page,size}`。 |
| `GET /api/mall/product-categories` | 返回可公开展示的商品分类名称数组。 |
| `GET /api/mall/products/{id}` | 商品使用数据库数值型 ID。返回 `id,code,name,category,description,highlights,imageUrl,price,stock,purchasable`。基础售价是 JSON 数字，单位为人民币元。 |
| `GET /api/admin/products` | 商品分页，可选 `keyword`（名称或编码包含）、`category`（精确匹配）、`active=true/false`。默认 `page=1&size=10`，按 ID 降序，详见下文。 |
| `GET /api/admin/products/{id}` | 商家商品，返回 `id,code,name,category,description,highlights,imageUrl,price,stock,active,version`。管理端售价用十进制定点字符串返回，表单可以直接提交字符串。 |
| `POST /api/admin/products` | `{code,name,category,description?,highlights?,imageUrl,price,stock}`，返回 201 和创建后的商品，默认为下架、版本 0。 |
| `PUT /api/admin/products/{id}` | `{name,category,description?,highlights?,imageUrl,price,version}`，返回新版本商品。编码创建后固定，库存和上下架状态由独立接口维护。 |
| `PUT /api/admin/products/{id}/status` | `{active,version}`，返回新版本商品。 |
| `PUT /api/admin/products/{id}/stock` | `{stock,version}`，传盘点后的总量，返回新版本商品。 |
| `DELETE /api/admin/products/{id}?version=…` | 仅下架商品可逻辑删除，成功为 204 空响应。 |
| `GET /api/admin/product-categories` | 可选 `page=1&size=10&keyword=…`，按 ID 降序，返回 `{items,total,page,size}`。每项为 `{id,name,version,productCount}`。 |
| `POST /api/admin/product-categories` | `{name}`，返回 201 和分类详情，初始版本为 0。 |
| `PUT /api/admin/product-categories/{id}` | `{name,version}`，返回 200 和更新后的分类。 |
| `DELETE /api/admin/product-categories/{id}?version=…` | 删除未被引用的分类，返回 204 空响应。 |

新商品表单提交数值型 `categoryId`，商品响应带 `categoryId` 和分类名称 `category`。旧表单只传 `category` 时，按名称关联已存在的分类。两项同时提供时以 ID 为准。管理商品列表可传 `categoryId` 精确筛选。全库分类名称仍由列表的 `data.categories` 提供，商品编辑器可用分类分页接口获取 ID，包括空分类。公开 `/api/mall/product-categories` 继续返回有可见商品的分类名称数组。

分类名称去首尾空白后必填，最长 255。改名会在同一事务内更新引用商品的分类名称并增加商品版本，商品编辑页收到版本冲突后需要重读。引用数包含已逻辑删除商品。逻辑删除后，管理目录、商城和 Agent 商品查询均不可见，历史订单仍使用订单快照，编码继续占用。

分类不存在为 404 `CATEGORY_NOT_FOUND`；分类重名为 409 `CATEGORY_NAME_TAKEN`；有引用为 409 `CATEGORY_IN_USE`。尝试删除仍上架商品是 409 `PRODUCT_STILL_ACTIVE`。版本过期为 409 `VERSION_CONFLICT`；商品不存在或已删除为 404 `PRODUCT_NOT_FOUND`。两种删除都提交管理员登录后取得的 CSRF 请求头，收到 204 后直接刷新列表，响应无 JSON。

响应使用 `{success,code,message,data}`。无效参数是 400 `INVALID_INPUT`，下架或无法在公开目录展示的商品详情是 404 `PRODUCT_NOT_FOUND`，商品编码重复是 409 `CODE_TAKEN`，版本过期是 409 `VERSION_CONFLICT`。商家保存成功后应使用响应中的新版本；冲突时重新获取详情，让操作人核对并重新提交本次变更。

### 商家列表分页

三个筛选条件可以组合，先筛选再按 ID 降序分页。`page` 为从 1 开始的整数，`size` 为 1–100 的整数。`keyword` 和 `category` 去掉首尾空白后最长 255，空白等同于未指定。`active` 只接受 `true` 或 `false`；旧记录中未设置上架状态的商品视为下架。

例如 `GET /api/admin/products?keyword=SKU&active=false&page=3&size=10`。假设匹配 2 条，则返回 200，`data` 为：

```json
{
  "items": [],
  "total": 2,
  "page": 3,
  "size": 10,
  "stats": { "total": 42, "active": 24, "inactive": 18, "soldOut": 3 },
  "categories": ["办公用品", "消费电子"]
}
```

`items` 中每条与管理详情响应同结构，`total` 是筛选后的记录数。没有匹配时 `items=[]`、`total=0`；页码有效但超出结果范围时保留请求页码，返回空数组和实际总数。统计和分类独立于筛选和页码。`stats.soldOut` 只统计上架且库存等于 0 的商品；`categories` 是全库非空分类，含仅在下架商品使用的分类。前端列表取 `data.items`、分页取 `data.total`、汇总和分类取 `data.stats` / `data.categories`，筛选变化时回到第 1 页。

零库存商品仍可展示，`purchasable=false`。首页精选使用数据库商品 ID 编排，收到 404 时移除精选项。页面展示库存只对应查询时刻。商品管理不包含交易扣减、库存释放或促销后台。

商家页复用商城登录。通过同源代理请求 `/api/mall/auth/csrf`，用返回的请求头和令牌调用 `/api/mall/auth/login`。登录成功后从响应的 `data.roleCode` 判断是否进入商家页，刷新时用 `/api/mall/auth/me` 恢复状态。写商品前重新请求一次 `/api/mall/auth/csrf`，再把新令牌放入其指定的请求头。浏览器自动携带 HttpOnly 的 `MALL_SESSION`。商家端代理需同时覆盖 `/api/mall/auth` 和 `/api/admin/products`。

每次管理请求都会由个人服务重新核对会话和数据库角色。匿名为 401 `UNAUTHORIZED`，消费者或角色已撤销为 403 `FORBIDDEN`，管理员缺失或携带错误令牌为 403 `INVALID_CSRF_TOKEN`。校验服务不可用时返回 503 `SESSION_CHECK_UNAVAILABLE`，写入不会执行。内部校验默认直连回环地址，可用 `PRODUCT_ADMIN_SESSION_URL` 配置为可信个人服务地址。内部路径不经网关发布。

## 数据与验证

- 已有库先应用一次 [add-product-version.sql](../database/add-product-version.sql)，由开发人员操作。上线前可查询上架记录的售价、库存和主图是否完整。全新库执行 [schema.sql](../database/schema.sql) 与 [seed-demo.sql](../database/seed-demo.sql)；种子列名显式指定，`version` 默认 0。
- 已有库若尚无角色表与账号角色列，一次性执行 [add-user-account-role.sql](../database/add-user-account-role.sql)。开发库已存在 0/CUSTOMER、1/ADMIN 与角色外键，可直接使用。公开注册只创建消费者。开发管理员由开发人员在数据库中为专用账号配置。
- 启动新版商品服务和旧 Agent 商品查询所在的 `mall-service` 前，对已有库执行[分类与逻辑删除升级 SQL](../database/add-product-category-and-delete.sql)。脚本可重复执行，保留原商品及促销记录。IDEA 联调分类和删除时需使用加载了新路由的网关和新版 `product-service`；验证 Agent 过滤时也要加载新版 `mall-service`。
- 新接口与旧 Agent 商品读取使用同一张 `product` 表。旧 `/api/products` 继续由 `mall-service` 处理，包含原有搜索与促销字段；原有图片路径也继续由 `mall-service` 提供。
- `mvn -B -o verify` 验证 Maven 构建及原有 Mapper 测试。设置指向隔离 MySQL 库的 `MALL_JDBC_URL`、`MALL_DB_USER`、`MALL_DB_PASSWORD` 与 `PRODUCT_MYSQL_TEST=true` 后，商品集成测试会使用随机商品编码验证上架、停售、查询、旧版本冲突和库存并发，并清理自己创建的商品。
