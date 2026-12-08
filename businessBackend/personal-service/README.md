# 商城个人信息接口

从网关 `http://127.0.0.1:8081` 调用。开发时由商城前端将同源的 `/api/mall` 代理到网关，生产环境同样从商城页面的同源入口发请求。JSON 请求带 `Content-Type: application/json`。使用 `fetch` 时保留 `credentials: 'same-origin'`，让浏览器收发会话 Cookie。

## 注册、登录与恢复会话

| 方法与路径 | 请求 | 成功 |
| --- | --- | --- |
| `GET /api/mall/auth/csrf` | 公开，无请求体 | 200，`data: { headerName, token }` |
| `POST /api/mall/auth/register` | CSRF，`{ username, password }` | 201，用户摘要。注册后调用登录接口建立会话 |
| `POST /api/mall/auth/login` | CSRF，`{ username, password }` | 200，用户摘要。网关响应带更新后的 `Set-Cookie` |
| `GET /api/mall/auth/me` | 消费者会话 | 200，用户摘要 |
| `POST /api/mall/auth/logout` | 消费者会话和 CSRF，无请求体 | 200，会话失效并清除 Cookie |

用户摘要是 `{ userId, username, nickname, roleCode }`，其中 `roleCode` 为 `CUSTOMER` 或 `ADMIN`。公开注册始终创建 `CUSTOMER`。登录和 `/auth/me` 返回数据库当前角色，前端可据此选择入口。用户名去除首尾空格后为 1 至 30 个字符，唯一性比较忽略大小写。密码原样提交，最长 64 个字符且不超过 72 个 UTF-8 字节。

1. 注册或登录前先调用 `GET /api/mall/auth/csrf`，把返回的 `token` 放进响应指定的 `headerName`（当前为 `X-CSRF-TOKEN`）再发送写请求。注册成功后可用同一个令牌登录。
2. 登录成功后，用浏览器收到的会话 Cookie 再调用一次 `GET /api/mall/auth/csrf`。登录前的令牌已失效。后续的地址写请求和退出请求使用这个新令牌。
3. 刷新页面后先调 `GET /api/mall/auth/me` 恢复页面上的用户状态。读操作只带 Cookie。需要写入时再取 CSRF 令牌。若 `/me` 返回 401，页面按未登录处理。
4. 退出成功后清除页面里的用户状态和已取的 CSRF 令牌。下次注册或登录前重新获取。

## 收货地址

以下接口均需要消费者会话。所有 POST、PUT 和 DELETE 另外需要 CSRF 请求头。

| 方法与路径 | 请求 | 成功 |
| --- | --- | --- |
| `GET /api/mall/addresses` | 无请求体 | 200，地址数组。默认地址在前，其余按更新时间、ID 降序 |
| `GET /api/mall/addresses/{id}` | 无请求体 | 200，地址 |
| `POST /api/mall/addresses` | `{ name, phone, region, street, primary? }` | 201，新增的地址。第一条自动成为默认地址 |
| `PUT /api/mall/addresses/{id}` | `{ name, phone, region, street }` | 200，编辑后的地址，保留原来的默认状态 |
| `PUT /api/mall/addresses/{id}/default` | 无请求体 | 200，更新后的默认地址。可重复调用 |
| `DELETE /api/mall/addresses/{id}` | 无请求体 | 200。删除默认地址后按更新时间、ID 降序选出接替地址 |

地址数据是 `{ id, name, phone, region, street, primary }`。文本字段会去掉首尾空格，必填字段的最大长度依次为 64、32、128、255。电话用字符串传递，`primary` 是布尔值。新增地址时传 `primary: true` 可以同时设为默认。新增、切换或删除默认地址后，可重新请求列表同步所有行的状态。

## 响应与错误

成功返回 `{ "success": true, "code": "OK", "message": "success", "data": ... }`。退出与删除成功时省略 `data`。失败返回 `{ "success": false, "code": "...", "message": "..." }`。

| HTTP 状态 | `code` | 含义 |
| --- | --- | --- |
| 400 | `INVALID_INPUT` | 参数缺失、类型错误或超出长度 |
| 401 | `UNAUTHORIZED` | 私有接口缺少有效消费者会话，或会话所属账号已停用 |
| 401 | `INVALID_CREDENTIALS` | 登录凭据错误或账号停用 |
| 403 | `INVALID_CSRF_TOKEN` | 写请求缺少 CSRF 令牌或令牌已失效 |
| 403 | `FORBIDDEN` | 当前身份无权访问资源 |
| 404 | `ADDRESS_NOT_FOUND` | 地址不存在或不属于当前用户 |
| 409 | `USERNAME_TAKEN` | 用户名已占用 |

## 本机运行与验证

`personal-service` 默认监听 8083，向 Nacos 注册。和现有 Java 服务一样，从 `businessBackend` 启动，使用 `MALL_JDBC_URL`、`MALL_DB_USER`、`MALL_DB_PASSWORD` 连接本机开发库。网关通过 Nacos 路由到该服务，`PERSONAL_ROUTE_URI` 可用于指定本地直连地址。

会话默认空闲 **30 分钟**，可通过 `MALL_SESSION_TIMEOUT` 配置，例如 `30m`。浏览器收到的 `MALL_SESSION` 是 HttpOnly、SameSite=Lax 的会话 Cookie。HTTPS 环境设置 `MALL_SESSION_COOKIE_SECURE=true`。服务重启后重新登录即可读回账户和地址。

在 `businessBackend` 执行 `mvn verify`。三个 Java 服务和 Nacos 启动后，设置与现有 Agent 服务一致的 `AGENT_SERVICE_AUTH_TOKEN`，再执行 `python acceptance/verify_personal.py` 和 `python acceptance/verify_v1.py`。两个脚本会在开发库创建各自的测试账号或演示用户。
