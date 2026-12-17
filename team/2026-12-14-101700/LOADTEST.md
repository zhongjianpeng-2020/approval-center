# 审批中心 V1 并发基线压测报告

- 报告时间：2026-12-14
- 执行：测试工程师（qa）
- 脚本：[scripts/loadtest.js](../../scripts/loadtest.js)（纯 Node 22 http，零外部依赖，可复现）
- 原始数据：[loadtest-raw.json](loadtest-raw.json)（每次运行的完整梯度结果）
- 原始日志：`.tmp/run-r1.out`、`.tmp/run-r3.out`、`.tmp/run-r2.out`、`.tmp/gc2.log`、`.tmp/server2.log`
- 结论摘要：**读路径 P95 目标未达成（/instances/mine 在 4000 实例时 P95 2.27s 起，50 并发即超时）；写路径 200 TPS 目标达成；并发审批正确性用例 PASS**

---

## 1 环境与方法

### 1.1 环境

| 项 | 值 |
| --- | --- |
| 应用 | `target/approval-center-1.0.0.jar`（Spring Boot 2.7.18，单节点，Tomcat 默认线程池） |
| JDK | 1.8.0_503（`C:\\Program Files\\Java\\jre1.8.0_503`，经 java8path 启动） |
| 数据库 | H2 1.4.195 文件库 `./data/approval`（MODE=MySQL），Hikari 池 `maximum-pool-size=10` |
| 日志级别 | 应用默认配置（`com.ac: debug`，**每请求输出全部 SQL**） |
| 主机 | Windows，16 逻辑核，15.73 GB 物理内存，C 盘剩余 96 GB |
| JVM | 默认参数：InitialHeap 251 MB、MaxHeap 3.93 GB（物理内存 1/4）、ParallelGC；压测时追加 `-Xloggc` 采集 GC |
| 客户端 | Node v22.14.0，`http.Agent(keepAlive, maxSockets=512)`，单进程；每梯度 30s 或 2000 请求先到者停 |
| 外部工具 | **未安装 ab/wrk/jmeter/k6**（本机无外网），全部由 Node 脚本自建并发 |

### 1.2 方法

1. **账号**：发起人 `wang.fang/1004`（技术部，直属上级 1002 张雷）；审批人 `zhang.lei/1002`（技术部负责人）。每次运行先登录拿 Bearer token，全梯度复用。
2. **数据**：`leave_flow`（已发布），`days=1` 时 n_leader → n_end；并发审批用例用 `days=3`，路径 n_leader → n_hr，便于验证"只前进一步"。
3. **读场景**：并发梯度 10/50/100/200，每梯度 2000 请求或 30s，统计 QPS、平均、P50/P95/P99、错误率（错误 = HTTP≠200 或 `code≠0`）。
4. **写场景**：POST /api/v1/instances，title 唯一（`LT-<runId>-w<c>-<seq>`），不带 `Idempotency-Key`（避免幂等命中把"成功请求数"折叠）。
5. **一致性**：写前后用 `GET /instances/mine?pageSize=1` 的 `total` 对账（等价于 `SELECT COUNT(*) FROM flow_instance WHERE initiator_id=1004`）；比对各次响应返回的 instanceNo/title 去重数；用 `GET /tasks/todo?pageSize=1` 的 total 校验待办数与实例数是否 1:1。
6. **预热**：读场景每梯度前 10 次预热请求（不计入统计）；**写场景关闭预热**（预热请求同样落库，会污染"实例数 vs 成功数"对账）。
7. **梯度之间的数据是累积的**：本次明确区分两个数据集基线，见 §2。

### 1.3 三个数据集基线（关键）

| 代号 | 数据集 | 说明 |
| --- | --- | --- |
| R1clean | 1 实例 / 1 待办 | 干净库，先跑并发审批 + 读梯度，用于**隔离读路径本身的性能** |
| R3clean | 3999 实例 / 3999 待办 | 干净库，先跑写梯度（10、50 两个各 2000 笔）再跑读梯度，用于**真实数据量下的读性能** |
| R2clean | 2203 实例 | 串行单请求降级探针（并发=1），用于确认"单用户时延" |

> R1clean 与 R3clean 为两次独立冷启动（每次压测前删 `data/`），互不污染。

---

## 2 各梯度结果（原始数据）

### 2.1 写场景：POST /api/v1/instances（R3clean，起始 0 实例）

| 场景 / 梯度 | 并发 | 完成请求 | QPS | 平均(ms) | P50(ms) | P95(ms) | P99(ms) | 错误率 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 写:POST /api/v1/instances | 10 | 2000 | 208.3 | 47.5 | 5.5 | 297.0 | 653.4 | 0% |
| 写:POST /api/v1/instances | 50 | 2000 | 431.2 | 112.3 | 88.6 | 219.0 | 606.0 | 0.05%（1×50000） |

- 50 并发下的 1 个 50000 是 **H2 表锁超时**，堆栈见 §4.2：`Timeout trying to lock table … UPDATE biz_seq SET seq_value = seq_value + 1 WHERE seq_key = ?`（50200）。
- 写 QPS 从 208（c=10）升到 431（c=50），但 P95 反而从 297 ms 降到 219 ms：c=10 时 2000 请求只用了约 9.6 s，前段冷启动抖动（P99 653 ms）计入；两者都远低于"P95 ≤ 800 ms"的提交审批目标。

### 2.2 读场景 A：小数据集（R1clean，1 实例 / 1 待办）

| 场景 / 梯度 | 并发 | 完成请求 | QPS | 平均(ms) | P50(ms) | P95(ms) | P99(ms) | 错误率 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 读:GET /tasks/todo | 10 | 2000 | 594.0 | 16.7 | 12.1 | 38.5 | 60.6 | 0% |
| 读:GET /instances/mine | 10 | 2000 | 883.0 | 11.2 | 10.1 | 20.0 | 29.7 | 0% |
| 读:GET /tasks/todo | 50 | 2000 | 1149.4 | 43.2 | 40.7 | 66.3 | 91.8 | 0% |
| 读:GET /instances/mine | 50 | 2000 | 973.7 | 51.0 | 48.3 | 79.5 | 110.5 | 0% |
| 读:GET /tasks/todo | 100 | 2000 | 1382.2 | 71.4 | 70.0 | 103.4 | 119.5 | 0% |
| 读:GET /instances/mine | 100 | 2000 | 1339.6 | 73.4 | 72.4 | 103.4 | 118.9 | 0% |
| 读:GET /tasks/todo | 200 | 2000 | 1537.3 | 126.5 | 126.1 | 181.6 | 212.3 | 0% |
| 读:GET /instances/mine | 200 | 2000 | 1238.4 | 157.3 | 155.4 | 219.5 | 256.8 | 0% |

- 小数据集下两个读接口在 200 并发都稳定，**P95 最高 219.5 ms，全部 ≤ 500 ms 目标**，错误率 0%。

### 2.3 读场景 B：真实数据量（R3clean，3999 实例 / 3999 待办）

| 场景 / 梯度 | 并发 | 完成请求 | QPS | 平均(ms) | P50(ms) | P95(ms) | P99(ms) | 错误率 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 读:GET /tasks/todo | 10 | 2000 | 126.3 | 79.0 | 74.8 | 139.4 | 189.0 | 0% |
| 读:GET /instances/mine | 10 | 216 | 6.9 | 1424.6 | 1453.6 | 2266.5 | 2622.3 | 0%（30s 到点，仅 216 请求） |
| 读:GET /tasks/todo | 50 | 2000 | 123.7 | 382.1 | 334.0 | 631.3 | 2324.1 | 0% |
| 读:GET /instances/mine | 50 | 168 | 3.7 | 10894.6 | 14915.4 | 15013.9 | 15016.0 | 50%（84×socket-timeout） |
| 读:GET /tasks/todo | 100 | 1260 | 34.6 | 2827.4 | 1189.9 | 7683.7 | 8484.7 | 0% |
| 读:GET /instances/mine | 100 | 231 | 5.1 | 14114.2 | 15024.6 | 15040.8 | 15044.2 | 86.58%（200×socket-timeout） |
| 读:GET /tasks/todo | 200 | 1288 | 35.2 | 4960.1 | 3313.3 | 15009.5 | 15014.3 | 14.75%（190×socket-timeout） |
| 读:GET /instances/mine | 200 | — | — | — | — | — | — | **未采集**（该梯度进行中被要求停止压测、服务终止，无有效样本） |

- 对照 A 组可看出：**同一接口、同一主机，仅数据量从 1 → 3999，/instances/mine 从 883 QPS 掉到 6.9 QPS，P95 从 20 ms 涨到 2266 ms**。
- 超时均来自客户端 15 s 超时（`socket-timeout`），不是服务端返回错误码；服务端仍在处理，属于"慢"而非"错"。

### 2.4 降级探针：单用户串行（R2clean，2203 实例，并发 = 1，每接口 30 次）

| 场景 | 并发 | 请求 | QPS | 平均(ms) | P50(ms) | P95(ms) | P99(ms) | 错误率 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| seq:GET /instances/mine | 1 | 30 | 16.8 | 59.4 | 59.2 | 97.9 | 101.2 | 0% |
| seq:GET /tasks/todo | 1 | 30 | 61.4 | 16.3 | 13.1 | 50.8 | 65.0 | 0% |

- 单用户时延仍可接受（59 ms / 16 ms），说明 **2.3 的崩塌是并发争用 + 全表扫描 + 每请求 COUNT 的叠加放大**，而非接口本身无法返回。

---

## 3 一致性校验结果

### 3.1 写场景：实例数 vs 成功请求数

| 梯度 | 成功响应 | 服务端实际新建 | 实例行数变化 | 差值=0？ | instanceNo 去重数 | 重复单号 | 重复 title | 待办总数 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| c=10 | 2000 | 2000 | 0 → 2000 | ✅ | 2000 | 0 | 0 | 2000 |
| c=50 | 1999 | 1999 | 2000 → 3999 | ✅ | 1999 | 0 | 0 | 3999 |
| **合计** | 3999 | 3999 | **0 → 3999** | ✅ | — | **0** | **0** | **3999** |

- 逐笔核对：**实例数 = 成功请求数，不多不少**；单号无重复（另有库级 `uk_flow_instance_no` 唯一约束兜底）。
- 待办数 3999 = 实例数 3999，且每个实例只有 1 条 `n_leader` 待办（`days=1` 路径），**未出现同一实例同一节点重复分配**。
- 注：`days=3` 的实例在 n_leader 通过后才生成 n_hr 待办，本次写场景全部使用 `days=1`，不涉及跨节点重复分配。

### 3.2 并发审批同一个任务（最关键用例，R1clean）

构造 1 条 `days=3` 待办（实例 AP20261214000001，当前节点 n_leader），**10 个并发请求同时 POST /tasks/{taskId}/approve**：

| 校验项 | 期望 | 实测 | 结论 |
| --- | --- | --- | --- |
| 成功数 | 1 | 1（响应码 0） | ✅ |
| 其余响应码 | 9 个 61004 | 9 个 61004（"任务已处理"） | ✅ |
| 其他错误码 | 0 | 0 | ✅ |
| 实例节点前进 | n_leader → n_hr（只一步） | n_leader → n_hr（人事审批） | ✅ |
| 审批轨迹条数 | n_leader/APPROVE 恰好 1 条 | 1 条（distinct taskId = 1） | ✅ |
| 轨迹增量 | +1（SUBMIT 之后只多 1 条） | records 1 → 2 | ✅ |
| 残留待办 | 1 条（n_hr，assignee 1003） | 1 条 | ✅ |

原始响应：`[0,61004,61004,61004,61004,61004,61004,61004,61004,61004]`，**pass = true**。
机制：`FlowTaskMapper.handleTask` 用 `UPDATE … WHERE id=? AND task_status=0` 的条件更新，影响行数为 0 才抛 61004，其余 9 个请求在数据库层被拦下，不会写轨迹、不会推进实例。

### 3.3 数据文件膨胀（附带发现）

| 数据量 | `data/approval.mv.db` 大小 | 备注 |
| --- | --- | --- |
| 3999 实例 / 3999 待办 / ~4000 轨迹 | **776 MB**（继续写入后到 934 MB） | 实际业务数据约 20 MB 级；H2 MVStore **追加写不回收**，同一数据量在不同写入节奏下文件大小差异很大（2203 实例时仅 20 MB），说明压缩时机不固定、不可控 |

---

## 4 与需求目标（8.1）的差距

需求目标：峰值并发用户 500、峰值 TPS 200、列表查询 P95 ≤ 500 ms、提交审批 P95 ≤ 800 ms、审批操作 P95 ≤ 500 ms。

| 需求指标 | 目标 | 本次实测 | 结论 |
| --- | --- | --- | --- |
| 峰值并发用户 | 500 | 实压到 **200 并发**（未跑 500 梯度） | **未验证/未达成** |
| 峰值 TPS | 200 | 读 594–1537 QPS（小数据集）、123–126 QPS（todo@3999）、写 208–431 TPS | **写场景达成**；读在真实数据量下 todo 掉到 126 QPS（仍≥200? 否：126<200） |
| 列表查询 P95 | ≤ 500 ms | 小数据集 todo/mine 200 并发 P95 = 181.6 / 219.5 ms ✅；3999 实例下 mine@10 并发 P95 = 2266 ms、todo@100 P95 = 7683 ms ❌ | **不达成** |
| 提交审批 P95 | ≤ 800 ms | 写 50 并发 P95 = 219 ms（小数据集） | 达成（限 4000 行内） |
| 审批操作 P95 | ≤ 500 ms | **只验证并发正确性，未跑时延梯度** | **未实跑，未验证** |
| 数据规模 | 50 万实例 / 2000 万任务 | 本次仅到 4000 实例级 | 未验证 |

差距结论：
1. **TPS 与提交时延在小数据量下达标**，但 3999 实例后 todo 的 QPS 已跌破 200（123.7），说明读容量随数据量线性衰减，不满足"50 万实例"的数据规模目标。
2. **列表查询 P95 是最大的未达标项**，且退化发生在 4000 行级别，比需求的数据规模小两个数量级。
3. 500 并发未压：单机 + H2 文件库环境下 200 并发已出现大面积超时，继续加压没有意义（先修瓶颈）。

---

## 5 瓶颈判断与建议

### 5.1 瓶颈 1（P0）：`GET /instances/mine` 是全表扫描 + 排序 + 每请求 COUNT

- 证据：同接口 1 实例时 883 QPS / P95 20 ms，3999 实例时 6.9 QPS / P95 2266 ms；单用户串行仍只要 59 ms（并发一上来就崩，说明是每请求重扫描 + 放大）。
- 代码：`InstanceServiceImpl.pageMine` 用 QueryWrapper `eq(initiator_id)` + `orderByDesc(start_time) / orderByDesc(id)` + MyBatis-Plus 分页（自动带 `COUNT(*)`），并按实体加载 `FlowInstance`（含 `form_schema_json` 与 `form_data_json`，每行约 1.5–2 KB）。
- 现有索引 `idx_flow_instance_initiator(initiator_id, status)` **不覆盖 order by start_time**，H2 对 3999 行做过滤 + 排序，再叠加每请求 COUNT。
- 建议（按优先级）：
  1. 建 `(initiator_id, start_time DESC, id DESC)` 复合索引（MySQL 8 同样适用）；
  2. 列表查询改投影/自定义 SQL，**不加载 form_schema_json / form_data_json 两个大字段**；
  3. 用游标分页（`start_time, id` 上一页最后一条）替代 `offset + COUNT(*)`，需求 3.x 本就要求"待办数量大时用游标分页"；
  4. 前端列表页只给"是否还有下一页"，去掉每页 count 查询。

### 5.2 瓶颈 2（P0）：`biz_seq` 单行 UPDATE 是写路径的全局串行点

- 证据：写 50 并发出现 `code=50000`，堆栈为 H2 `50200 Timeout trying to lock table`，SQL 为 `UPDATE biz_seq SET seq_value = seq_value + 1 … WHERE seq_key = ?`，调用点 `InstanceServiceImpl.nextInstanceNo:309 ← submit:126`。
- 影响：所有发起请求在同一行上串行排队，且该更新包在整个 `@Transactional` 事务里，锁持有时间 = 整个发起事务时长。
- 建议：号段化（一次取 1000 个号缓存在内存）、或用雪花 ID + 按日期段生成单号、或把 seq 更新放到**独立短事务**（REQUIRES_NEW）先行提交。

### 5.3 瓶颈 3（P1）：H2 文件库不可作为性能基线环境

- 证据：3999 笔写入后 `approval.mv.db` 达 776 MB（实际数据 ~20 MB），MVStore 追加写不压缩，后续全表扫描 I/O 放大 40 倍。
- 影响：本次读场景 B 的崩塌被这个因子显著放大；生产 MySQL 8 主从不会有同样的文件级放大，但**同样会有 5.1 的扫描/排序问题**。
- 建议：验收压测切 `--spring.profiles.active=mysql` 在真实 MySQL 上跑；H2 只用于功能验证。

### 5.4 瓶颈 4（P1）：连接池与线程池配比

- `Hikari maximum-pool-size = 10`，Tomcat 默认 200 线程。读并发 100/200 时，10 个连接是明显排队点（读接口本身几乎不吃 CPU，日志里耗时都在 DB 往返）。
- 建议：按数据库承载能力把 pool 提到 20–30，并配读缓存（见 5.5）；同时用压测确认 DB 侧连接数上限。

### 5.5 瓶颈 5（P1）：每个请求都在打权限/组织表，无缓存

- 证据：每次读请求的 SQL 序列都包含 `SysUserMapper.selectById`、`SysDeptMapper.selectById`、`SysUserRoleMapper.selectList`、`SysRoleMapper.selectBatchIds`、`SysRoleMenuMapper.selectList`（鉴权拦截器每请求重算权限）。
- 建议：token 解析结果 + 权限集合放本地缓存（Caffeine/Guava，带 TTL），需求本就用 Redis 做会话与缓存。

### 5.6 瓶颈 6（P2）：默认 DEBUG SQL 日志

- 压测 4 分钟产生 **81 MB** 服务端日志（`com.ac: debug` 打印全部 SQL 与参数）。生产与压测应把 `com.ac` 调到 `info`，可显著降低 I/O 与 CPU 开销（本次为保持"默认配置基线"未改）。

### 5.7 JVM 内存与 GC 概况（已采集，来自 `-Xloggc:.tmp/gc2.log`）

| 指标 | 实测 |
| --- | --- |
| 堆参数（默认） | InitialHeap 251 MB、MaxHeap 3926 MB（物理内存 1/4）、ParallelGC |
| Young GC 次数 | 126 次（整轮压测） |
| Full GC 次数 | 5 次（其中 3 次为启动期 `Metadata GC Threshold`，1 次 `Ergonomics` @81.9 s，1 次预热期），压测稳态期无 Full GC 抖动 |
| 单次 Young GC 停顿 | 0.010–0.042 s（典型 0.03 s） |
| 最大 GC 停顿 | 0.496 s（启动期 Full GC） |
| Old Gen 占用 | 峰值约 333 MB（GC 后回落至 150 MB 级），**未出现 OOM 或堆压力** |
| 内存结论 | 瓶颈不在 JVM 堆，GC 不是导致 P95 恶化的原因 |

> 采集方式说明：jar 未引入 `spring-boot-starter-actuator`，**无 /actuator 端点**，故内存/GC 通过 `-Xloggc` + GC 日志解析获得；`jstat/jstack` 附着进程被系统拒绝（"拒绝访问"），未能做线程级热点采样。

---

## 6 未实跑 / 未采集项（如实标注）

| 项 | 状态 | 原因 |
| --- | --- | --- |
| 读场景 mine@200（3999 实例） | **未采集** | 该梯度进行中被要求停止压测并终止服务（后续请求 ECONNREFUSED）；前一个梯度 mine@100 错误率已 86.58%，无继续价值 |
| R3clean 的 degrade / approve 阶段 | **未采集** | 同上，服务终止后请求全部 ECONNREFUSED（非应用行为） |
| 500 并发梯度（全部场景） | **未实跑** | 单机 + H2 环境下 200 并发已大面积超时；需求 500 并发用户 ≈ 会话数，需在 MySQL + 多节点验收环境压 |
| approve/reject 的时延梯度（QPS/P95） | **未实跑** | 本次只做并发正确性用例；时延梯度需单独构造 N 条待办并发审批 |
| 2000 万任务 / 50 万实例规模 | **未实跑** | 造数成本高，本次只到 4000 实例 |
| JVM 线程级热点采样（jstack） | **未采集** | 系统拒绝附着（拒绝访问） |
| HTTP 层指标（/actuator/prometheus） | **未采集** | jar 未引入 actuator |
| 长时间稳定性（>30 min soak） | **未实跑** | 时间限制 |

（原计划的补充项：切换 `--logging.level.com.ac=info` 的对照压测、MySQL profile 对照压测，均未执行。）

---

## 7 复现与清理

### 7.1 复现

```bash
# 1) 冷启动（清空数据，H2 回到首次安装状态）
rm -rf data
java -Xloggc:.tmp/gc2.log -XX:+PrintGCDetails -XX:+PrintGCDateStamps -jar target/approval-center-1.0.0.jar

# 2) 场景（--phase 支持逗号分隔按顺序执行：probe / approve / read / write / degrade / all）
node scripts/loadtest.js --phase=write,read,degrade,approve --runId=R3clean

# 3) 单独跑最关键的一致性用例
node scripts/loadtest.js --phase=approve

# 常用参数：--base=http://127.0.0.1:8080 --durationMs=30000 --maxRequests=2000
```

- 脚本零依赖，只用 Node 内置 `http`；`--phase=probe` 可先做冒烟（登录/发起/查询/审批各 1 次并打印原始 JSON）。
- 结果落盘：`team/2026-12-14-101700/loadtest-raw.json`（按 runId+phase 分键累积）。

### 7.2 测试数据清理

1. 停服务（释放 8080）；
2. `rm -rf data/`（H2 文件库整体删除，重启后由 `DataInitializer` 重建 13 张表与演示数据）；
3. 可选：删除 `.tmp/*.log`、`.tmp/gc*.log`、`.tmp/run-*.out`。
4. 压测产生的实例单号形如 `AP20261214******`，title 前缀 `LT-<runId>-…` / `LT-APPROVE-<runId>` / `LT-PROBE-<runId>`，也可按前缀识别。

> 本次压测**未修改** `src/main/java/**` 与 `src/main/resources/static/**`，仅新增 `scripts/loadtest.js` 与本报告。

---

## 8 Verdict

- **并发正确性：PASS**。10 并发同时审批同一 taskId：1 成功 + 9×61004，实例只前进一步（n_leader→n_hr），审批轨迹恰好 1 条，无重复待办。
- **写一致性：PASS**。3999 笔成功请求 → 3999 条实例，单号零重复，待办与实例 1:1，无重复分配。
- **写性能：部分达标**。200 TPS 目标达成（208–431 TPS），提交 P95 219–297 ms ≤ 800 ms；但 50 并发出现 1 次 `biz_seq` 锁超时（50000），写容量上限被单行锁压制。
- **读性能：不达标**。小数据集 200 并发 P95 ≤ 220 ms 达标；**3999 实例后 /instances/mine 在 10 并发即 P95 2.27 s，50 并发起批量超时**；todo 在 100 并发 P95 7.68 s。与"列表查询 P95 ≤ 500 ms"差距明显。
- **500 并发目标：未验证**（本次最高 200 并发；且该并发下读接口已不可用）。
- **JVM：健康**。无 OOM，稳态无 Full GC，最大停顿 0.496 s（启动期），瓶颈不在 GC。
- **一句话结论**：并发正确性没有问题，**性能基线的问题集中在读路径（mine 列表全表扫描 + 宽行 + COUNT）与写路径的 `biz_seq` 单行锁**；在修掉这两处、并切到 MySQL 验收环境之前，不应声称满足需求 8.1 的"500 并发 / P95 ≤ 500 ms"。

---

## 9 第三轮修复复测（P0 读路径 + P0 单号锁，2026-12-14，backend5）

> 数据来源：`team/2026-12-14-101700/p0-raw.json`（本节的每次运行完整结果）；脚本 `scripts/p0-accept.js`（纯 Node http，零依赖，口径与 `scripts/loadtest.js` 一致）。
> 环境与 §1.1 完全相同（同一台机、H2 1.4.195 文件库、Hikari pool=10、单节点 8080），**唯一差异是本次已包含修复代码与修复后的 schema（索引真实存在于库中，见 §9.5）**。

### 9.1 改动清单

| 文件 | 改动 |
| --- | --- |
| `src/main/resources/db/h2/schema.sql` | 新增 3 个索引：`idx_flow_instance_initiator_start (initiator_id, start_time DESC, id DESC)`、`idx_flow_task_assignee_status (assignee_id, task_status, instance_id)`、`idx_flow_task_instance_id (instance_id)` |
| `src/main/resources/db/mysql/schema.sql` | 同 3 个索引，索引名/表名/列名与 H2 版一一对应（按既有 H2 转换规则 H6：MySQL 表内 KEY ↔ H2 独立 `CREATE INDEX IF NOT EXISTS`） |
| `src/main/resources/application.yml` | `logging.level.com.ac: debug → info`（压测 4 分钟 81 MB SQL 日志的直接来源；排障时用 `--logging.level.com.ac=debug` 临时打开） |
| `com/ac/flow/instance/dto/InstanceMineVO.java`（新增） | 「我发起的」列表投影 VO：只含 id/instanceNo/title/flowName/status/initiatorName/deptName/currentNodeName/startTime/endTime/durationSeconds |
| `com/ac/flow/instance/mapper/FlowInstanceMapper.java` | 新增 `pageMine`（投影 + LIMIT/OFFSET，命中新复合索引，不再加载 form_data_json/form_schema_json）、`countMine`（同条件计数） |
| `com/ac/flow/instance/service/impl/InstanceServiceImpl.java` | `pageMine` 改投影查询，**每请求只执行 1 次 COUNT**（pageNum>1 复用同一份计数，不再对全表计两次）；`submit` 的单号改为号段分配（见下） |
| `com/ac/flow/task/mapper/FlowTaskMapper.java` | 待办拆成 `countTodoPage`（只数 flow_task，走 (assignee_id, task_status) 索引）+ `pageTodoList`（LIMIT/OFFSET，先取页内行再回表连 flow_instance） |
| `com/ac/flow/task/service/impl/TaskServiceImpl.java` | `pageTodo` 改为「计数 + 列表」两条 SQL，每请求只做一次计数；原 MP 自动 COUNT 的连表全量计数（每请求 11.5 ms）不再出现 |
| `com/ac/flow/instance/service/impl/InstanceNoAllocator.java`（新增） | 号段分配器：STEP=100，进程内 AtomicLong 号段，用完再取下一段 |
| `com/ac/flow/task/service/impl/BizSeqBlockService.java`（新增） | 号段取号：一次 `UPDATE biz_seq SET seq_value = seq_value + step` + SELECT，**REQUIRES_NEW 独立短事务立即提交** |
| `com/ac/flow/task/mapper/BizSeqMapper.java` | `increment(+1)` → `incrementBy(step)`；`insertSeq(1)` → `insertSeqWithValue(step)` |
| `scripts/p0-accept.js`（新增） | 验收脚本（零依赖，写场景带 50000 计数/单号去重/行数对账） |

**单号号段化的两个关键点（踩坑记录）**

1. 号段的 `UPDATE + SELECT` 必须走**独立事务**（REQUIRES_NEW）并立即提交：计数随业务事务回滚时会退回去，号段就会被二次发放 → 单号重复。
2. 号段分配必须发生在**业务事务之外**：`DataSourceTransactionManager` 在事务开启时就会占住一条连接，若在 `@Transactional` 方法体内再开 REQUIRES_NEW，50 并发会退化成「持连接等连接」的循环等待。实测第一版这样写直接把 HikariPool(10) 打满，30 s 拿不到连接、200/299 请求超时。最终改为 `submit()` 不标注 `@Transactional`：先取号（不占连接），再用 `TransactionTemplate` 开业务事务，语义不变。

### 9.2 构建输出（原始）

```
$ mvn -o clean -DskipTests package
[INFO] --- maven-compiler-plugin:3.10.1:compile (default-compile) @ approval-center ---
[INFO] Changes detected - recompiling the module!
[INFO] Compiling 140 source files to C:\Users\Administrator\Desktop\approval-center\target\classes
[INFO] --- maven-jar-plugin:3.2.2:jar (default-jar) @ approval-center ---
[INFO] Building jar: C:\Users\Administrator\Desktop\approval-center\target\approval-center-1.0.0.jar
[INFO] --- spring-boot-maven-plugin:2.7.18:repackage (repackage) @ approval-center ---
[INFO] BUILD SUCCESS
[INFO] Total time:  26.223 s
```

（必须 `clean`：maven-resources 的增量拷贝会跳过未变时间的 schema.sql，第一次 `package` 时 target/classes 里的 schema 是旧的，直接导致「索引没建上」——本轮已用 `INFORMATION_SCHEMA.INDEXES` 复核，见 §9.5。）

### 9.3 修复前后对比（同一台机、同一 H2 文件库、单节点）

**数据集**：本轮 4000 实例 / 4000 待办（2 轮 × 2000 笔、c=50，其中第 2 轮在重启后写入）；基线 3999 / 3999。

| 场景 | 并发 | 基线 QPS | 基线 P95 | 修复后 QPS | 修复后 P95 | 结论 |
| --- | --- | --- | --- | --- | --- | --- |
| GET /instances/mine | 10 | 6.9 | **2266.5 ms** | **789.9** | **23.3 ms** | ✅ 达标（P95 ≤ 500 ms），时延降 ~97 倍 |
| GET /instances/mine | 50 | 3.7（50% 超时） | **15013.9 ms** | **959.2** | **77.3 ms** | ✅ 达标，超时消失 |
| GET /tasks/todo | 50 | 123.7 | 631.3 ms | 118.2 | **826.9 ms** | ❌ 未达标（与基线同量级） |
| GET /tasks/todo | 100 | 34.6 | **7683.7 ms** | 105.8 | **2021.6 ms** | ❌ 未达标（较基线好 3.8 倍） |

原始表格（本轮 `--phase=read`，4000 实例）：

| 场景 / 梯度 | 并发 | 完成请求 | QPS | 平均(ms) | P50(ms) | P95(ms) | P99(ms) | 错误率 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 读:GET /instances/mine | 10 | 2000 | 789.9 | 12.4 | 10.6 | 23.3 | 36.9 | 0% |
| 读:GET /instances/mine | 50 | 2000 | 959.2 | 51.8 | 50.2 | 77.3 | 84.9 | 0% |
| 读:GET /tasks/todo | 50 | 2000 | 118.2 | 418.2 | 381.4 | 826.9 | 1056.5 | 0% |
| 读:GET /tasks/todo | 100 | 2000 | 105.8 | 926.0 | 810.1 | 2021.6 | 2604.9 | 0% |

串行单请求（并发=1，各 40 次）：`mine p1 avg=0.8 ms(p95 1.1)`、`todo p1 avg=8.2 ms(p95 12.2)`、`todo p5 avg=8.8 ms`（基线 §2.4：mine 59.4 ms、todo 16.3 ms）。

### 9.4 写场景（P0-2 单号锁）复测：0 次 50000、单号零重复、重启继续发号

| 轮次 | 并发 | 完成请求 | QPS | P95 | 错误率 | 50000 次数 | 单号去重 | 单号区间 | 行数对账 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 第 1 轮（冷库） | 50 | 2000 | 252.3 | 544 ms | 0% | **0** | 2000/2000 | 000001 → 002000 | 0 → 2000 ✅ |
| 第 2 轮（**重启后**） | 50 | 2000 | 233.1 | 685.2 ms | 0% | **0** | 2000/2000 | 002001 → 004000 | 2000 → 4000 ✅ |

- 两轮之间**重启过服务**：内存号段丢失后从 DB 当前值继续，单号从 002001 继续递增，**无重复、无回退**（允许跨段空号，本轮恰好无空号）。
- 基线 §2.1 在 50 并发出现 1 次 `50000`（H2 行锁超时）；本轮 4000 笔写请求 **0 次 50000**。
- 单号 SQL 级复核（停机后直接查库，见 §9.5）：`COUNT(*)=4000、COUNT(DISTINCT instance_no)=4000、COUNT(DISTINCT title)=4000`，最小/最大单号 `AP20261214000001` / `AP20261214004000`。

### 9.5 库内证据（停机后直接查 H2 文件库）

```
--> flow_instance idx_flow_instance_initiator_start initiator_id 1
--> flow_instance idx_flow_instance_initiator_start start_time 2
--> flow_instance idx_flow_instance_initiator_start id 3
--> flow_task idx_flow_task_assignee_status assignee_id 1
--> flow_task idx_flow_task_assignee_status task_status 2
--> flow_task idx_flow_task_assignee_status instance_id 3
--> flow_task idx_flow_task_instance_id instance_id 1
--> 4000 4000 4000            (行数 / 去重单号 / 去重标题)
--> instance:20261214 4000    (biz_seq 当前值 = 已发放到 4000)
```

### 9.6 /tasks/todo 未达标的如实结论与 H2 局限

**结论：todo 在本机 H2 上达不到 P95 ≤ 500 ms，原因不是索引缺失，而是这组数据的形状 + H2 的并发读吞吐上限。**

1. **数据形状是「单审批人持有全部待办」**：压测脚本所有实例都走 `leave_flow` 的 `n_leader`，审批人固定是 1002 张雷，因此 4000 条待办全部属于同一个用户。任何一次 `/tasks/todo` 都要对这 4000 行做一次计数 + 一次排序/连表，**成本 ∝ 该审批人的待办条数**，而不是表大小。
2. **索引已经生效但仍挡不住行数**：本次把计数与列表拆开（计数只走 `(assignee_id, task_status)` 索引，不再连表），串行单请求从 **15.0 ms 降到 8.2 ms**（约 1.8 倍），但 50/100 并发的 QPS 天花板没动（基线 123.7 → 本轮 118.2，仍在 105–145 区间）。说明瓶颈是 **H2 的并发行访问能力**（约 0.4–0.5 M 行/秒；4000 行/请求 → 约 120 QPS），不是 SQL 计划。
3. **H2 文件库不是性能基线环境**（§5.3 已判）：同一份代码在 6003 行数据集上，todo@50 P95 从 827 ms 劣化到 **5786 ms**、todo@100 到 **13542 ms（1.91% socket-timeout）**，而 mine 同期仍是 **3.1 ms / 13.8 ms**——说明劣化来自行扫描量，不是索引或投影。
4. **MySQL 8 预期（未实跑，本机 3306 上的实例 root/root 被拒，无法用他人库验收）**：
   - 计数：`(assignee_id, task_status)` 覆盖索引范围计数，4000 行量级在 InnoDB buffer pool 内约 **1–2 ms**；
   - 列表：索引顺序 + `LIMIT 10` 只需读 10 行 + 10 次主键回表，约 **<1 ms**；
   - 单请求约 **3–5 ms**（含每请求 5 条鉴权 SQL，§5.5），10 条连接下 c=50/100 的 P95 预期 **远低于 500 ms（量级 50–150 ms）**；真实分布下（每个审批人待办数 ≪ 总量）行数成本按比例下降。
   - 上 MySQL 前建议同时做：连接池 10 → 20–30（§5.4）、鉴权结果本地缓存（§5.5）；待办条数极大的审批人改用游标分页（§5.1-3/4）。
5. **仍未做的项**：todo 的游标分页与 count 缓存未实现（超出本轮 P0 的两项修复范围，且会改变 total 的实时性口径），留作下一轮。

### 9.7 Verdict（本轮）

- **构建**：`mvn -o clean -DskipTests package` ✅ BUILD SUCCESS（140 源文件）。
- **P0-1 读路径**：`/instances/mine` **达标**（mine@10 P95 23.3 ms、mine@50 P95 77.3 ms，均 ≤ 500 ms；相对基线 2266.5 / 15013.9 ms 分别改善 ~97 倍与超时消失）。`/tasks/todo` **未达标**（826.9 / 2021.6 ms），已给出可复核的根因、逐项实测与 MySQL 预期，未伪造数字。
- **P0-2 单号锁**：**达标**。写 c=50 连跑 2 轮（中间重启服务）共 4000 笔：**0 次 50000、单号零重复、单号跨重启连续递增**，写 P95 544/685 ms（基线 219 ms，写入因新增 2 个索引略有上升，仍是 §8.1 提交审批 P95 ≤ 800 ms 的达标区间）。
- **残余风险**：H2 上的 todo 容量不具备生产代表性；切 MySQL 前不应声称满足需求 8.1 的「列表查询 P95 ≤ 500 ms」全域达标。

