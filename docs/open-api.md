# 开放平台接口（/open/v1）与回调说明

> 版本：V1.3（开放能力）。实现集中在 `com.ac.open` 包；核心审批链路未改语义，只在「实例结束」处新增回调通知钩子。

## 1. 数据表（`src/main/resources/db/{h2,mysql}/schema.sql`，幂等建表）

| 表 | 用途 | 关键约束/索引 |
|---|---|---|
| `open_app` | 第三方应用与密钥 | `uk_open_app_key(app_key)` + `idx_open_app_key(app_key)` |
| `open_callback_log` | 审批结果回调投递与重试记录 | `idx_open_callback_log_scan(app_key, status, next_retry_time)` |
| `open_instance` | 幂等映射（首次创建结果 + 实例归属应用） | `uk_open_instance_idem(app_key, idempotency_key)`、`idx_open_instance_instance(instance_id)` |

> `DataInitializer` 每次启动都会执行 `schema.sql`（全部 `CREATE TABLE IF NOT EXISTS` / `CREATE INDEX IF NOT EXISTS`），老库自动补建，无需手工迁移。

## 2. 管理接口（登录 + `@RequirePerm("system:user:list")`）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/v1/open-apps?keyword&pageNum&pageSize` | 应用列表，**永不返回 app_secret** |
| POST | `/api/v1/open-apps` | body `{appName, appKey, callbackUrl, remark}`；生成 app_secret，**仅在本次响应返回一次** |
| PUT | `/api/v1/open-apps/{id}/secret` | 重置密钥，新密钥**仅在本次响应返回一次** |
| POST | `/api/v1/open-apps/{id}/disable` | 停用（status=0），停用后 /open/** 一律 40300 |
| GET | `/api/v1/open-apps/callback-logs?appKey&status&pageNum&pageSize` | 回调日志（0 待发 / 1 成功 / 2 死信） |
| POST | `/api/v1/open-apps/callback-logs/{id}/replay` | 手工重放：复位为待发并立即异步重推 |

`app_secret` 为 32 字节安全随机数的 64 位小写十六进制；丢失只能走「重置密钥」（旧密钥立即失效）。

## 3. 签名鉴权（`OpenAuthInterceptor`，只挂 `/open/**`）

请求头：

| 头 | 必填 | 说明 |
|---|---|---|
| `X-App-Key` | 是 | 应用标识 |
| `X-Timestamp` | 是 | 10 位秒或 13 位毫秒，服务端按位数自适应；与服务器偏差 ≤ 5 分钟 |
| `X-Nonce` | 是 | 随机串；同一 appKey 下 5 分钟内不可重复（内存 ConcurrentHashMap + 惰性过期清理） |
| `X-Sign` | 是 | 小写十六进制 HMAC-SHA256 |

**待签串**（注意：请求体用**原始字节**，GET 且无 body 时为空串）：

```
X-Sign = lower(hex(HMAC-SHA256(
    app_secret,
    appKey + timestamp + nonce + 请求体原始字节(UTF-8)
)))
```

- `timestamp` 用请求头里的**原始字符串**参与签名（10 位/13 位不做归一化）；
- 查询参数（query string）不参与签名；
- 服务端用 `MessageDigest.isEqual` 做常量时间比较；调用方签名大小写不敏感。

校验顺序与错误码（统一 `Result` 结构，HTTP 200 + body.code）：

| 场景 | body.code | msg 示例 |
|---|---|---|
| 缺签名头 / appKey 不存在 / 签名不符 | 40100 | `未认证：签名校验失败（HMAC-SHA256 不匹配）` |
| 时间戳格式错或偏差 > 5 分钟 | 40100 | `未认证：时间戳偏差超过 5 分钟…` |
| 5 分钟内 nonce 重复 | 40100 | `未认证：nonce 重复：5 分钟内同一 nonce 不允许重放` |
| 应用已停用 | 40300 | `应用已停用（status=0），禁止调用开放接口` |

> **关于 `/open/v1/ping` 的说明**：需求同时出现「放行 /open/v1/ping」与「ping 签名校验通过后返回 {appKey, serverTime}」，
> 后者依赖签名结果才能知道是哪个应用，因此实现以**任务三**为准：ping 仍然校验签名（不做任何额外权限校验），
> 未通过签名返回 40100。第三方可先用自己的配置计算签名调用 ping 来校准服务器时间。

## 4. 开放接口

### 4.1 GET /open/v1/ping

签名通过后返回：

```json
{"code":0,"msg":"success","data":{"appKey":"leave-app","serverTime":"2026-12-15 14:20:01"},"traceId":"..."}
```

### 4.2 POST /open/v1/instances

请求体：

```json
{
  "flowCode": "leave_flow",
  "title": "开放接口发起",
  "formData": {"leaveType":"personal","startDate":"2026-12-16","endDate":"2026-12-17","days":2,"reason":"联调"},
  "idempotencyKey": "demo-001"
}
```

响应：

```json
{"code":0,"msg":"success","data":{"instanceId":"2132...","instanceNo":"AP20261215000001","status":1}}
```

**幂等（必须）**：
1. `(app_key, idempotency_key)` 在 `open_instance` 上唯一；先插入占位行（instance_id 为空）再发起，
   并发时唯一的占位者继续，其余读占位/等待（最多 2 秒）；
2. 已有映射且有 instance_id → 直接返回**首次结果**（单号、实例 ID、当前状态）；
3. 发起失败物理删除占位（逻辑删除会永久占用唯一键），允许用同一 key 重试；占位超过 60 秒无结果视为中断，自动清理；
4. 缺 `idempotencyKey` → 40001（开放接口强制幂等）。

**发起人（V1 简化）**：不按第三方传用户，固定绑定一个系统用户：
- 默认取 `app.open.initiator-user-id`（`application.yml` 默认 `1001` = admin）；
- 可按应用覆盖：在 `sys_config` 写 `open.app.<appKey>.user-id = <用户ID>`；
- 绑定用户不存在/停用 → 40102。

### 4.3 GET /open/v1/instances/{instanceNo}

仅允许查询**本应用**发起的实例（通过 `open_instance` 归属校验，跨应用查询 40400）：

```json
{"code":0,"msg":"success","data":{
  "instanceNo":"AP20261215000001","title":"开放接口发起","flowName":"请假审批","status":1,
  "currentNodeName":"直属主管审批","initiatorName":"系统管理员",
  "startTime":"2026-12-15 14:19:59","endTime":null,
  "currentAssignees":[{"userId":"1001","userName":"系统管理员"}]
}}
```

## 5. 审批结果回调

### 5.1 触发与报文

实例结束（`flow_instance.status` 变为 `2` 通过 / `3` 拒绝 / `5` 终止）时，若该实例由某开放应用创建
（`open_instance` 有映射）、且应用配置了 `callback_url` 且 `status=1`：

1. 在**同一业务事务**内写入 `open_callback_log`（status=0，payload 即报文）；
2. 事务 `afterCommit` 后提交到专用线程池异步推送（`open-callback-`，core 2 / max 4 / queue 500）；
3. 所有异常在 notifier / dispatcher 内吞掉并记日志，**不影响审批主流程**。

回调报文（`payload` 原文）：

```json
{
  "eventType": "INSTANCE_FINISHED",
  "instanceNo": "AP20261215000001",
  "flowCode": "leave_flow",
  "status": 2,
  "title": "开放接口发起",
  "initiatorName": "系统管理员",
  "endTime": "2026-12-15 14:20:00",
  "timestamp": 1765789200000
}
```

请求头（与 /open/v1 请求同一套签名）：

| 头 | 说明 |
|---|---|
| `X-App-Key` | 应用标识 |
| `X-Timestamp` | 毫秒时间戳 |
| `X-Nonce` | 每次推送随机 16 位十六进制 |
| `X-Sign` | `HMAC-SHA256(app_secret, appKey + timestamp + nonce + 报文原文)` 小写十六进制 |
| `X-Event-Id` | `open_callback_log.id`，第三方据此做幂等（同一事件重放时 ID 不变） |
| `X-Event-Type` | `INSTANCE_FINISHED` |

### 5.2 成功判定与重试

- 成功：HTTP 200 **且** 响应体 JSON 中 `code = 0`；
- 失败：首次失败后 1 分钟、5 分钟、30 分钟各重试一次（`@Scheduled` 每 30 秒扫 `next_retry_time <= now AND status=0 AND retry_count<3`）；
- 三次重试仍失败 → `status=2` 死信，管理接口 `callback-logs/{id}/replay` 可手工重放（复位 status=0/retry_count=0 并立即推送）；
- `response_code` / `response_body`（截断 2000 字符）留档；
- 测试可用 `app.open.callback.sched.enabled=false` 关闭扫描，生产默认开启（`app.open.callback.scan-interval-ms=30000`）。

## 6. 签名客户端脚本

`scripts/open-client.py` 只用 Python3 标准库（`hmac/hashlib/urllib`），无需安装依赖：

```bash
# ping（--verbose 打印待签串前缀与 X-Sign，便于对账）
python3 scripts/open-client.py ping --app-key leave-app --app-secret <secret> --verbose

# 发起（同一 idempotency-key 重复执行返回同一实例）
python3 scripts/open-client.py create --app-key leave-app --app-secret <secret> \
  --flow-code leave_flow --idempotency-key demo-001 --title "开放接口发起" \
  --form-data '{"leaveType":"personal","startDate":"2026-12-16","endDate":"2026-12-17","days":2,"reason":"联调"}'

# 查询
python3 scripts/open-client.py query --app-key leave-app --app-secret <secret> --instance-no AP20261215000001

# X-Timestamp 用 10 位秒
python3 scripts/open-client.py ping --app-key leave-app --app-secret <secret> --seconds
```

## 7. 联调脚本

| 脚本 | 用途 |
|---|---|
| `scripts/open-client.py` | `/open/v1` 签名客户端（ping / create / query，标准库实现，`--verbose` 打印待签串前缀与 X-Sign） |
| `scripts/open-callback-receiver.py` | 联调用回调接收器（`--app-secret` 时自动校验回调 X-Sign 并打印 `verify=OK/FAIL`） |

> 本机 Windows 上 `python3.exe` 是应用商店占位别名（直接执行返回 9009），实际解释器请用 `py -3`；脚本本身兼容任意 Python 3。

## 8. 代码清单

| 文件 | 职责 |
|---|---|
| `com/ac/open/security/OpenAuthInterceptor.java` | /open/** 签名鉴权、读原始请求体缓存、40100/40300 |
| `com/ac/open/security/OpenSignatureService.java` | HMAC-SHA256 签名与常量时间校验（请求与回调共用） |
| `com/ac/open/security/OpenNonceStore.java` | nonce 5 分钟防重放 + 惰性清理 |
| `com/ac/open/security/OpenAppContext.java` | 当前请求所属应用（ThreadLocal，afterCompletion 清理） |
| `com/ac/open/controller/OpenAppController.java` | 管理接口（登录 + system:user:list） |
| `com/ac/open/controller/OpenController.java` | /open/v1 ping / instances / query |
| `com/ac/open/service/impl/OpenAppServiceImpl.java` | 应用与密钥、回调日志查询/重放 |
| `com/ac/open/service/impl/OpenInstanceServiceImpl.java` | 发起（幂等占位）、详情查询、发起人绑定 |
| `com/ac/open/callback/OpenCallbackNotifierImpl.java` | 实例结束判定 + 日志落库 + afterCommit 调度 |
| `com/ac/open/callback/OpenCallbackDispatcher.java` | 异步推送、签名、成功判定、1/5/30 分钟退避、死信 |
| `com/ac/open/callback/OpenCallbackScanner.java` | @Scheduled 每 30 秒扫描待重试 |
| `com/ac/open/callback/OpenCallbackExecutorConfig.java` | 回调专用线程池 |
| `src/test/java/com/ac/open/OpenApiTest.java` | 11 个契约测试（签名/时间戳/nonce/停用/发起/幂等/查询/回调/重放） |
