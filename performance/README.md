# 见山商城实验资料

[四组实验报告与测量记录](experiments/README.md)

## 缓存对照实验环境

仅用于读取实验活动详情。接入前请确认 IDEA 打开的是 businessBackend 工程。无需停止或改动原有开发配置。实验组件与开发环境共用电脑，正式压测会竞争 CPU、内存、磁盘和网络。

## 在 IDEA 手动启动

为以下三个启动类各复制一个独立的 Run Configuration，名称加 perf。清除副本中原有的开发环境端口、数据源、Nacos、内部令牌、Redis、RabbitMQ 等覆盖参数。使用普通 Java 17 或项目兼容 JDK。分别在 Program arguments 粘贴下方对应的一整行。若 IDEA 的项目根目录为电商完整版，请从路径中去掉 /.. 。

1. product-service

```text
--spring.profiles.active=performance --spring.config.location=file:$PROJECT_DIR$/../performance/config/product.local.yml
```

2. seckill-service

```text
--spring.profiles.active=performance --spring.config.location=file:$PROJECT_DIR$/../performance/config/seckill.local.yml --seckill.experiment.cache-mode=MULTI_LEVEL
```

3. api-gateway

```text
--spring.profiles.active=performance --spring.config.location=file:$PROJECT_DIR$/../performance/config/gateway.local.yml
```

Windows 也可以将 file:$PROJECT_DIR$/../performance/config/ 换为 file:D:/hh/AllProject/项目（work）/电商完整版/performance/config/ 。使用 spring.config.location 替换默认配置源，不要使用 additional-location 或只开 profile。三个配置均禁用 Nacos 配置与注册发现，使用固定回环地址。不要将启动参数写入日常商城的运行配置。没有连接用户与交易服务，禁止在此环境执行交易。

| 服务 | HTTP | 管理端口 |
| --- | --- | --- |
| product | 19084 | 29084 |
| seckill | 19086 | 29086 |
| gateway | 19081 | 29081 |

实验网关只配置 GET /api/mall/seckill/activities/900001。切换时仅改实验秒杀副本最后一个参数并重启该副本。NONE 直接回源，REDIS_ONLY 跳过 Caffeine，MULTI_LEVEL 使用两级缓存。实验开关已在本地模板开启，关闭 Info 自动预热。留意启动日志 Info cache mode 和 warmup=false。三个组沿用同一份状态和库存，切组不会清除 Redis，后续稳态实验需安排同等预跑，冷缓存实验另行安排。

## 数据与工具

- 三个专用容器的 Compose 项目为 jianshan-cache-perf。MySQL 13327 / Ecommerce_Perf，Redis 16386，RabbitMQ 5687。没有复制开发用户、订单或凭证。实验数据含 1 个已确认划拨的模拟活动、20 件商品，每件剩余 100。仅适合展示实验。
- 当前机器已完成初始化。若在新机器搭建，在 performance 目录依次执行 PowerShell 脚本 ./scripts/Prepare.ps1、docker compose up -d、待新库就绪后首次执行 ./scripts/SeedStock.ps1。后者会重置实验活动余量，不要用作日常启动命令。Prepare 仅在生成副本时修正原始 schema.sql 的 seckill_order 列声明，并替换数据库名。不要提交 .env 和 *.local.yml。
- 已初始化的容器可在本目录执行 docker compose stop 暂停，docker compose start 恢复。不要删除数据卷。开发商城不依赖这些容器。
- 本机已解压 Apache JMeter 5.6.3 到 tools/apache-jmeter-5.6.3，工具目录不入库。计划文件 jmeter/cache/detail.jmx 固定访问 127.0.0.1:19081，禁止重定向。参数 threads、ramp、duration、rpm 分别代表线程数、启动爬坡秒数、持续秒数、整组目标每分钟请求数。目标每秒请求数乘 60 后填入 rpm。脚本遇到失败停止，适用于先检查有效返回。正式评估错误率前需单独安排采样策略。未经确认请勿点击运行。
- [实验面板](http://127.0.0.1:3000/d/js-cache-perf) 使用独立采集任务 jianshan-cache-perf。未启动三份实验服务时目标 DOWN 属正常情况。前台指标按策略分组，不与后台预热合并。缓存回源调用次数不等于实际 SQL 条数。
- [实验记录](experiments/README.md)。本阶段没有启动 Java 副本，也没有执行 JMeter 或业务联调。
