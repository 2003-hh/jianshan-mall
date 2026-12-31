# 首版课程 Agent 联调环境

首版包含原课程 Agent 调试台和新 Java 业务后端。调试台用保留的第 41 课 Python Agent 执行对话。课程业务数据写入本机 MySQL 的 `Ecommerce` 库。

消费者注册、登录和收货地址由独立的 `personal-service` 提供。前端对接及服务启动见[个人信息接口](personal-service/README.md)。

商品浏览与管理由独立的 `product-service` 提供。接口、已有数据库升级及管理员联调条件见[商品浏览与管理](product-service/README.md)。

购物车与结算预览由独立的 `trade-service` 提供，见[接口契约、数据库升级与启动说明](trade-service/README.md)。

| 本机入口 | 用途 |
| --- | --- |
| [Agent 调试台](http://127.0.0.1:5173/) | 电商完整版下的 agentDebugFrontend。 |
| [Python Agent API](http://127.0.0.1:8000/docs) | 电商完整版下的 agentBackend 第 41 课运行时。 |
| [Java API](http://127.0.0.1:8081/v3/api-docs) | Nacos 网关入口。mall-service 默认在 8082 接收网关请求。 |

[六项首版接口](acceptance/routes.txt)中，四项为 Agent 商品、订单和售后事实查询，两项为调试台演示用户创建、订单上下文。使用 `course-debug` 启动首版。订单及售后查询通过 Agent 服务令牌和订单归属校验。

## 接口和 DTO

| 接口 | DTO 包 | 请求体 | 响应数据 |
| --- | --- | --- | --- |
| `GET /api/products` | `dto.product` | 无 | `List<ProductResponse>` |
| `GET /api/products/{id}` | `dto.product` | 无 | `ProductResponse` |
| `GET /api/orders/{orderNo}` | `dto.order` | 无 | `OrderResponse` |
| `GET /api/after-sale/requests` | `dto.aftersale` | 无 | `List<AfterSaleRequestResponse>` |
| `GET /api/course-debug/users/{userId}/order-context` | `dto.ordercontext` | 无 | `RuntimeOrderContextResponse` |
| `POST /api/users/demo` | `dto.demouser` | `DemoUserCreateRequest` | `DemoUserResponse` |

接口统一使用 `dto.common.ApiResponse` 包装响应。促销、订单明细、用户资料等嵌套 DTO 与对应的响应类放在同一个包里。

## 启动

1. 首次搭建时，在本机 MySQL 8 中依次执行 [建表 SQL](database/schema.sql) 和 [课程演示数据 SQL](database/seed-demo.sql)，然后配置 `MALL_JDBC_URL`、`MALL_DB_USER`、`MALL_DB_PASSWORD`。后续在同一个 `Ecommerce` 库里按需手动执行 SQL，Java 启动时只连接数据库。
2. 在本目录运行 `docker compose -f ../infra/nacos/compose.yaml up -d` 和 `mvn clean verify`。带 `SPRING_PROFILES_ACTIVE=course-debug` 及 `AGENT_SERVICE_AUTH_TOKEN` 启动 mall-service JAR，再启动 api-gateway JAR。均监听本机回环地址。
3. 在保留的第 41 课 Python 后端目录运行 `python -m uvicorn main:app --host 127.0.0.1 --port 8000`。用 `AGENT_COURSE_ENV` 指向已有模型配置，`ECOMMERCE_BASE_URL` 指向 8081，`AGENT_ECOMMERCE_SERVICE_TOKEN` 与 Java 的服务凭证取值一致。
4. 在 `agentDebugFrontend` 执行 `npm ci` 和 `npm run dev -- --host 127.0.0.1`。调试台的 Python 和 Java 地址可通过 `VITE_AGENT_BASE_URL`、`VITE_ECOMMERCE_BASE_URL` 指定，示例见同目录 `.env.example`。

## 验证

`python acceptance/check_routes.py` 校验源码；`pwsh -File acceptance/verify-v1.ps1` 校验运行中的网关。运行测试前设置服务凭证，并确认 `Ecommerce` 是可写入演示用户的开发库。详细结果见[验收记录](acceptance/验收记录.md)。

## 青橙优选校园目录

仅在载入原始演示数据和分类表后，对开发库一次性执行 [校园目录增量](database/qingcheng-catalog.sql)。先备份商品、分类、促销三表。异常时应中止并断开连接，不要使用 --force。不要在压测或其他库执行。
