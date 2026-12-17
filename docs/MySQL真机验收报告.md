# MySQL 真机验收报告

- 日期：2026-12-17
- 被测版本：`target/approval-center-1.0.0.jar`（208 单测版本，版本管理功能已包含）
- 数据库：MySQL 8.0.26（Docker 镜像 `mysql:8.0.26`，容器名 `approval-mysql-accept`，映射 127.0.0.1:3307→3306，字符集 utf8mb4）
- 应用：`java -jar target/approval-center-1.0.0.jar --spring.profiles.active=mysql --server.port=8081`，数据源指向 3307 的 `approval_center` 库（通过命令行覆盖 application-mysql.yml 的 url/port）
- 方法：不手工执行 SQL，由应用启动时 DataInitializer 读取 `db/mysql/schema.sql` 与 `db/mysql/data.sql` 实际建表与装载（模拟真实首次部署）；随后用真实 HTTP 请求跑核心业务链路；最后重启验证幂等。

## 一、建表与初始化

| 检查项 | 结果 |
| --- | --- |
| 启动 | `Started ApprovalCenterApplication in 4.454 seconds`，`GET /api/v1/ping` 200 |
| 建表脚本 | `[init] 执行建表脚本（幂等，已存在的表自动跳过）：schema.sql`，无 SQL 异常 |
| 表数量 | `information_schema.tables` = **28**，与设计一致（含 flow_model_version / form_def_version / flow_draft / msg_notice / sys_log_login / sys_log_oper / flow_callback_log / sys_role_dept 等） |
| 演示数据 | `[init] 演示数据装载完成，sys_user=5` |
| 版本快照回填 | `[init] 版本快照回填完成：flow_model_version=1 form_def_version=1` |
| sys_menu | 44 条 |
| sys_role_menu | 首装 78 条（后续测试新增角色/授权后为 81） |
| sys_dict | 8 条 |
| form_def / form_def_version | 1 / 1（发布后 2） |
| flow_model / flow_model_version | 1 / 1（发布后 3） |

## 二、核心链路（真实 HTTP，8081）

| 场景 | 结果 |
| --- | --- |
| 5 个演示账号登录 | admin/wang.fang/zhang.lei/li.na/zhao.min 全部成功 |
| 侧边栏菜单（/menus/routers） | 工作台 8 项、管理 12 项（admin） |
| 王芳发起请假（带 ccUsers=1005） | `AP20261217000001`；张雷未读 1（TODO），赵敏未读 1（CC） |
| 张雷同意 | instanceStatus=2；王芳未读 1（RESULT）；详情 ccUsers 正确、records=[SUBMIT, APPROVE] |
| 我发起的 canWithdraw + 撤回 | canWithdraw=true；POST withdraw code=0 |
| 草稿 | 新建 code=0；列表 total=1；详情 formData.days=2；带 draftId 提交成功；提交后草稿列表 total=0 |
| 流程版本 | 初始 v1（回填）；发布 → v2；compare 1→2 无差异；回滚 v1 code=0；再发布 → v3 |
| 表单版本 | 初始 v1；发布 → v2 |
| 数据权限 | 建 dataScope=5 角色（deptIds=[2]）回读正确；改 scope=3 并建技术部用户 → /users 只返回技术部 3 人；查人事部用户 40300；非参与人看技术部实例 code=0 |
| 审批查询（管理员） | status=2 total=1，keyword 查询正确；普通员工 40300 |
| 导出 CSV | `Content-Type: text/csv;charset=UTF-8`，`instances.csv`，BOM 存在 |
| 催办 | 首次 code=0；4 小时内再次 40001 限频；张雷收到 URGE 消息；轨迹 [SUBMIT, URGE]；canUrge=true |
| 日志 | /logs/login total=6、/logs/oper total=21（含登录、角色、流程发布等操作） |

## 三、重启幂等

停止 8081 应用 → 用同一个 MySQL 库重启：

```
Started ApprovalCenterApplication in 3.86 seconds
[init] 执行建表脚本（幂等，已存在的表自动跳过）：schema.sql
[init] 演示数据已存在（sys_user=6），跳过装载：data.sql
errors=0
```

重启后数据仍在（instances total=4），未重复插入种子数据，无唯一键冲突、无 500。

## 四、过程中发现与说明

1. **验收脚本自身的一次误报**：版本回滚把 leave_flow 置为草稿（status=0）后继续发起实例，接口按正确语义返回 `61001 流程未发布或已停用`；重新发布后一切正常。不是 MySQL 问题，反而验证了回滚→需重新发布的约束在 MySQL 上同样生效。
2. 唯一键/逻辑删除相关行为（角色编码、字典、角色菜单复活等）在 MySQL 上与 H2 一致（本次验证覆盖了角色新增、角色菜单/部门范围、菜单授权等写入）。
3. MySQL 的 TEXT/MEDIUMTEXT/CLOB 大字段（node_json、schema_json、form_data、request_params 等）读写正常（版本对比、草稿、日志查询均已跑通）。
4. 为保证不影响本机已有 MySQL 实例，测试容器使用 3307 端口；`application-mysql.yml` 默认仍是 3306/root/root，生产请按实际修改或用环境变量覆盖。
5. 测试完成后已停止 8081 应用并删除容器；H2 演示服务（8080）不受影响，仍以干净演示数据运行。
6. 本次未覆盖：MySQL 主从/高可用、大数据量下的报表与待办查询性能（并发压测是另一项未完成工作）。

## 五、结论

**通过**。MySQL 8.0.26 上首次建表、种子装载、版本快照回填、核心审批链路、数据权限、版本管理、草稿、报表/导出、日志、催办、消息中心、重启幂等全部正常，无 SQL 语法错误、无运行时 500；`db/mysql/schema.sql` 与 `db/mysql/data.sql` 可实际执行。
