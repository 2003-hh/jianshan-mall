
## 见山商城智能客服的内部委托

在 mall-service 与 trade-service 服务端设置相同的 SUPPORT_DELEGATION_TOKEN。交易服务调用 POST /internal/agent/delegations 时携带 X-Support-Delegation-Token 和已登录买家的 MALL_SESSION。接口返回 data.grant、data.userId 和 data.expiresIn（180 秒）。该接口不经公开网关，不依赖调试台 Origin。未配置服务密钥时拒绝签发。

Python 按售后卡片调用 GET /api/agent/private/after-sales/{requestId}，沿用独立的 AGENT_BRIDGE_TOKEN 和 X-Agent-Grant，交易服务按买家身份校验归属。不要把委托密钥当作业务查询密钥使用。
