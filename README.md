# PackMeter · API 用量计费与多资源包预扣服务

面向开放平台 API 按次计费的两阶段计费系统：请求进入先按预估量**预授权冻结**，请求结束拿到真实消耗后**结算多退少补**；支持免费试用、活动资源包（快过期优先）、永久余额、按量后付费（信用上限）四类资源包跨包拆单。

## 能力总览

| 需求 | 实现方式 |
|---|---|
| 两阶段计费 | `POST /api/billing/freeze` 冻结 → `POST /api/billing/settle` 结算 |
| 跨包拆单 | 按 `FREE_TRIAL → PROMO(过期近者优先) → PERMANENT → POSTPAID` 顺序逐包扣减，每个拆单一行流水 |
| 多退少补 | 少用按原冻结路径逐包退回（`SETTLE_REFUND`）；超用先吃掉全部冻结，再按优先级实时补扣（`EXTRA_DEDUCT`） |
| 绝不扣穿 | 事务 `SERIALIZABLE` + 包行 `FOR UPDATE` 定序加锁 + 条件更新 `WHERE available_balance >= ?` + 数据库 `CHECK` 约束，四重保障 |
| 幂等 | 冻结/结算/释放全部以 `requestId` 为幂等键，流水表 `UNIQUE(request_id, action, package_id)` 做数据库级兜底 |
| 超时自动解冻 | 后台调度（默认 5 秒一轮）扫描过期 `FROZEN` 单，`FOR UPDATE SKIP LOCKED` 退回；迟到结算一律 409 拒绝 |
| 拆单流水 | `billing_ledger` 记录每次冻结/消耗/退还/补扣/释放及操作后余额快照 |
| 按天对账 | `GET /api/reconciliation/accounts/{id}?date=yyyy-MM-dd`，期初额度、当日各动作消耗、退还、期末余额，并给出逐包平账标志 |
| 可观测页面 | `index.html` 测试操作台、`dashboard.html` 可观测看板（图表 + 流水事件流 + 对账表） |

## 技术栈

- Java 17、Spring Boot 3.3.5、Spring JDBC、PostgreSQL 16
- JUnit 5 + Awaitility + MockMvc，测试连接**真实 PostgreSQL**
- 测试默认通过 [Zonky Embedded Postgres](https://github.com/zonkyio/embedded-postgres) 启动真实 PG 进程（无需 Docker）；设置环境变量 `POSTGRES_JDBC_URL` 即可切换到 docker-compose 的库跑同一套用例

## 目录结构

```
PackMeter/
├── docker-compose.yml              # PostgreSQL 16，自动挂载建表与种子脚本
├── pom.xml
├── src/main/resources/
│   ├── application.yml
│   ├── db/schema.sql               # 建表（幂等，可重复执行）
│   ├── db/seed.sql                 # 演示账户 1001 的 5 个资源包
│   └── static/
│       ├── index.html              # 计费测试操作台
│       └── dashboard.html          # 可观测看板
└── src/test/java/com/packmeter/    # 连真实 PG 的 JUnit 5 测试
```

## 快速开始

### 方式一：Docker Compose 启动数据库（需要本机有 Docker）

```bash
docker compose up -d
# 等待 healthcheck 通过后
mvn spring-boot:run
```

### 方式二：无 Docker，一条命令同时拉起数据库和应用（推荐本机体验）

测试和开发服务器都通过 Zonky Embedded Postgres 启动**真实 PostgreSQL 进程**（首次会从 Maven Central 下载约 100MB 的 PG Windows 二进制并缓存，数据落在系统临时目录，JVM 退出即销毁）：

```bash
# 跑全部测试
mvn test

# 启动应用 + 内嵌数据库，然后浏览器打开 http://localhost:8080/index.html
mvn test-compile exec:java -Dexec.mainClass=com.packmeter.DevServer -Dexec.classpathScope=test
```

> PowerShell 下 `-D` 参数需要加引号：
> `mvn test-compile exec:java "-Dexec.mainClass=com.packmeter.DevServer" "-Dexec.classpathScope=test"`

本地若已有任意 PostgreSQL，也可以用环境变量指向它后正常启动：

```bash
export POSTGRES_JDBC_URL=jdbc:postgresql://localhost:5432/packmeter
export POSTGRES_USER=packmeter
export POSTGRES_PASSWORD=packmeter
mvn spring-boot:run
```

### 让测试连 docker-compose 的真实库（可选）

```bash
docker compose up -d
export POSTGRES_JDBC_URL=jdbc:postgresql://localhost:5432/packmeter
export POSTGRES_USER=packmeter
export POSTGRES_PASSWORD=packmeter
mvn test
```

> 注意：该模式下测试会清空并重建业务表（`TRUNCATE ... RESTART IDENTITY`），不要指向生产库。

## 页面入口

应用启动后访问：

- 测试操作台：<http://localhost:8080/index.html>
- 可观测看板：<http://localhost:8080/dashboard.html>（5 秒自动刷新，含余额构成图、当日活动图、对账表、实时流水）

## HTTP API 速览

```bash
# ① 预授权冻结 150 次，10 秒超时（不传 expireAtEpochSecond 则用默认 300 秒）
curl -X POST localhost:8080/api/billing/freeze -H 'Content-Type: application/json' -d '{
  "requestId":"req-demo-1","accountId":1001,"estimatedQty":150,
  "expireAtEpochSecond":'$(($(date +%s)+10))'
}'

# ② 结算：真实只用了 120 次 → 自动退回 30 次到原资源包
curl -X POST localhost:8080/api/billing/settle -H 'Content-Type: application/json' -d '{
  "requestId":"req-demo-1","finalQty":120
}'

# ③ 手动释放仍在冻结的请求
curl -X POST localhost:8080/api/billing/release -H 'Content-Type: application/json' -d '{
  "requestId":"req-demo-1"
}'

# ④ 按天对账
curl 'localhost:8080/api/reconciliation/accounts/1001?date=2026-12-03'

# 重置演示数据（演示用）
curl -X POST localhost:8080/api/demo/reset
```

## 测试用例与对应场景

| 测试类 | 覆盖场景 |
|---|---|
| `BillingFlowTest` | 跨包冻结拆单、活动包近过期优先、少用原路退回、等量结算、超用补扣、后付费信用上限、超额拒绝且无脏写 |
| `ConcurrencyTest` | 40 线程并发抢扣 100 额度：恰好 20 笔成功、20 笔拒绝，余额绝不为负；20 笔并发结算最终账实相符 |
| `IdempotencyTest` | 冻结/结算/释放重复请求只生效一次，8 线程并发重复冻结也只产生一条流水 |
| `TimeoutReleaseTest` | 过期冻结被自动解冻退回、迟到结算被 409 拦截、调度器自动扫描、未过期单不受影响 |
| `ReconciliationTest` | 完整冻结/结算/退还周期逐包平账、超时释放计入当日账、空账期平账 |
| `WebApiTest` | MockMvc 全链路 HTTP/JSON、409/400 状态码、HTTP 层幂等 |

## 关键设计说明

1. **为什么不会扣成负数**：写事务内先锁计费请求行（驱动状态机/幂等），再以固定优先级顺序 `SELECT ... FOR UPDATE` 锁定该账户的资源包；所有余额变动都是带 `available_balance >= qty` 条件的原子 UPDATE，配合表级 `CHECK (available_balance >= 0 ...)`，即使发生串行化冲突也只会整体回滚，不会出现部分扣减。
2. **退款路径**：结算少用时，按冻结时的拆单顺序逐包处理，每个包未消耗的冻结量退回**原包**，而不是退到统一余额池，保证"快过期包先扣、剩余原样退回"的语义可追溯。
3. **流式输出未知调用次数**：先按预估值冻结，结束后以真实值结算；超出冻结的部分走与冻结相同的优先级实时补扣，后付费包在信用上限内兜底。
4. **超时与迟到结算**：解冻只把冻结量还原为可用，不产生消耗；请求状态置为 `RELEASED` 后，结算请求在状态机处直接拒绝，避免"解冻后又被扣一遍"。
