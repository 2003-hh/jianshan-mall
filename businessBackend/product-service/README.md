# 商品浏览与管理接口

本地服务默认使用 `8084`，通过 Nacos 注册为 `product-service`。Vue 从同源入口调用网关 `8081`。商城代理 `/api/mall`，商家端接入时另代理 `/api/admin/products`，两端如使用示例图片，原样代理 `/products/**` 到网关或在各自静态资源中提供同路径文件。

| 方法与路径 | 请求与响应 `data` |
| --- | --- |
| `GET /api/mall/products` | 可选 `keyword` 匹配名称或分类，`category` 精确匹配，`minPrice`、`maxPrice` 含边界。排序 `sort=idAsc`（默认）、`priceAsc`、`priceDesc`。同价按 ID 升序。页码 `page=1` 起，每页 `size=8`，范围 1–100。返回 `{items,total,page,size}`。 |
| `GET /api/mall/product-categories` | 返回可公开展示的商品分类名称数组。 |
| `GET /api/mall/products/{id}` | 商品使用数据库数值型 ID。返回 `id,code,name,category,description,highlights,imageUrl,price,stock,purchasable`。基础售价是 JSON 数字，单位为人民币元。 |
| `GET /api/admin/products` | 商家商品数组，可选 `active=true/false`。 |
| `GET /api/admin/products/{id}` | 商家商品，返回 `id,code,name,category,description,highlights,imageUrl,price,stock,active,version`。管理端售价用十进制定点字符串返回，表单可以直接提交字符串。 |
| `POST /api/admin/products` | `{code,name,category,description?,highlights?,imageUrl,price,stock}`，返回 201 和创建后的商品，默认为下架、版本 0。 |
| `PUT /api/admin/products/{id}` | `{name,category,description?,highlights?,imageUrl,price,version}`，返回新版本商品。编码创建后固定，库存和上下架状态由独立接口维护。 |
| `PUT /api/admin/products/{id}/status` | `{active,version}`，返回新版本商品。 |
| `PUT /api/admin/products/{id}/stock` | `{stock,version}`，传盘点后的总量，返回新版本商品。 |

响应使用 `{success,code,message,data}`。无效参数是 400 `INVALID_INPUT`，下架或无法在公开目录展示的商品详情是 404 `PRODUCT_NOT_FOUND`，商品编码重复是 409 `CODE_TAKEN`，版本过期是 409 `VERSION_CONFLICT`。商家保存成功后应使用响应中的新版本；冲突时重新获取详情，让操作人核对并重新提交本次变更。

零库存商品仍可展示，`purchasable=false`。首页精选使用数据库商品 ID 编排，收到 404 时移除精选项。页面展示库存只对应查询时刻。商品管理不包含交易扣减、库存释放或促销后台。

管理路径需要服务端认证并具备 `ROLE_ADMIN`。已有消费者会话访问返回 403，匿名返回 401。当前尚无管理员身份签发或跨服务接入，管理功能在运行环境保持关闭。后续接入管理员 Cookie 会话时一并提供管理员 CSRF 令牌获取，写操作已有 CSRF 校验。测试使用 MockMvc 在测试会话中注入管理员，运行 JAR 中没有这个入口。

## 数据与验证

- 已有库先应用一次 [add-product-version.sql](../database/add-product-version.sql)，由开发人员操作。上线前可查询上架记录的售价、库存和主图是否完整。全新库执行 [schema.sql](../database/schema.sql) 与 [seed-demo.sql](../database/seed-demo.sql)；种子列名显式指定，`version` 默认 0。
- 新接口与旧 Agent 商品读取使用同一张 `product` 表。旧 `/api/products` 继续由 `mall-service` 处理，包含原有搜索与促销字段；原有图片路径也继续由 `mall-service` 提供。
- `mvn -B -o verify` 验证 Maven 构建及原有 Mapper 测试。设置指向隔离 MySQL 库的 `MALL_JDBC_URL`、`MALL_DB_USER`、`MALL_DB_PASSWORD` 与 `PRODUCT_MYSQL_TEST=true` 后，商品集成测试会使用随机商品编码验证上架、停售、查询、旧版本冲突和库存并发，并清理自己创建的商品。
