# 权威声明（AUTHORITY.md）

- run: 2026-12-14-101700
- 作者: architect（架构师）
- 定位: **治理文件**。本文件不定义任何技术细节，只声明谁权威、覆盖什么、冲突怎么判、改动怎么走。
- 唯一权威文件: **team/2026-12-14-101700/PLAN.md**

## 1 权威声明

1. 本 run 的技术事实只有一个来源：PLAN.md。技术栈版本、DDL、接口契约、状态枚举，均以 PLAN.md 的对应章节为准。
2. 本文件第 3 节只是「速查副本」，为并行开发时减少翻页而存在；副本与 PLAN.md 冲突时，**一律以 PLAN.md 为准**，且必须在当天修正副本。
3. TASKS.json 描述「谁做什么、怎么算做完」，不描述契约；任务的 acceptance 与 verify 不得与 PLAN.md 冲突。
4. 代码、注释、提交信息、REVIEW/TEST 记录均不得成为新的事实来源；它们的职责是**符合** PLAN.md。
5. 需求文档 docs/审批中心系统需求规格说明书.md 定义「要不要」，PLAN.md 定义「怎么做」；两者冲突（例如需求写 MySQL 主从、本期只跑 H2）以 PLAN.md 的本期裁剪为准。

## 2 权威域与章节索引

| 权威域 | 唯一来源章节 | 覆盖内容 | 冻结状态 |
| --- | --- | --- | --- |
| 技术栈版本 | PLAN 0.3、0.4、1.1 | JDK/Spring Boot/MyBatis-Plus/H2/MySQL 版本；依赖白名单；禁止引入的依赖；降级规则 R1/R2 | 冻结 |
| DDL | PLAN 2.1、2.2、2.3、2.4、2.5 | 13 张表结构、字段类型、索引与唯一约束、通用审计字段、H2 转换规则 H1-H8、初始化数据 | 冻结 |
| 接口契约 | PLAN 3.1、3.2、3.3、3.4、3.5、3.6 | 响应包、错误码、38 个接口的路径/入参/出参、表单 Schema、分页与鉴权约定 | 冻结 |
| 状态枚举 | PLAN 2.6 | 实例状态 0-5、任务状态 0-6、节点类型、审批人规则、签核模式、记录动作、条件运算符 | 冻结 |
| 前端形态 | PLAN 4.1、4.2、4.4 | 零构建静态 SPA、vendor 清单、8 条路由、展示文案映射 | 冻结 |
| 流程引擎 | PLAN 5.1-5.7 | DSL 结构、审批人解析、流转算法、退回/撤回/终止、发布期 9 项校验 | 冻结 |
| 任务拆解 | TASKS.json | 15 项任务的 owner/dependsOn/acceptance/verify/changedPathsHint | 随 PLAN 演进 |

## 3 冻结常量速查（副本，冲突以 PLAN 为准）

响应包：**{ code, msg, data, traceId }**，成功 code=0；错误码见 PLAN 3.2（40001/40100/40101/40102/40300/40400/40900/42900/50000/61001-61008）。
分页：请求 pageNum（从 1 起）、pageSize（默认 10，最大 100）；响应 data = { list, total, pageNum, pageSize }。
时间：字符串 yyyy-MM-dd HH:mm:ss，时区 Asia/Shanghai。
前缀：/api/v1；鉴权头 Authorization: Bearer <token>；追踪头 X-Trace-Id。
实例状态：0 草稿、1 审批中、2 已通过、3 已拒绝、4 已撤销、5 已终止。
任务状态：0 待处理、1 已同意、2 已拒绝、3 已转办、4 已退回、5 已失效、6 已加签。
记录动作：SUBMIT、APPROVE、REJECT、RETURN、WITHDRAW、TERMINATE。
节点类型：start、approval、cc、condition、end。
审批人规则：V1 实现 USER、ROLE、DEPT_LEADER、INITIATOR；保留 LEADER_LEVEL、DEPT_MEMBER、SELF_SELECT、FORM_FIELD（发布期 61008 拒绝）。
签核模式：ANY、ALL；SEQ 发布期拒绝。
表名：sys_user、sys_dept、sys_role、sys_user_role、sys_menu、sys_role_menu、sys_dict、form_def、flow_model、flow_instance、flow_task、flow_record、biz_seq（共 13 张）。
前端路由：`#/login`、`#/todo`、`#/mine`、`#/instance/:id`、`#/template`、`#/user`，默认重定向 `#/todo`。

## 4 冲突裁决顺序

1. PLAN.md 对应章节（最终依据）。
2. TASKS.json 中该任务的 acceptance/verify（只裁「做什么算完」，不得改字段名或路径）。
3. REVIEW.md / TEST.md 的结论（可指出 PLAN 有误，但不能自行改契约）。
4. 代码现状（现状与 PLAN 不一致时，改代码，不改 PLAN）。

裁决规则：
- 接口路径、字段名、枚举值、表名/列名出现分歧 → 立即停手，按 PLAN 执行，并把分歧写进汇报。
- 发现 PLAN 确有错误（例如 H2 无法执行某 DDL）→ 走第 5 节变更协议，不得私自变更。
- 前端与后端对同一字段理解不一致 → 以 PLAN 中该接口的「出参要点」与 3.4 示例为准；示例与表格冲突时以 3.4 示例为准。

## 5 变更协议（任何契约改动都必须走完）

1. 提出：由发现方在汇报中写明「章节 + 现状 + 建议 + 影响任务」。
2. 决策：architect 确认后修改 PLAN.md 对应章节，并同步修正本文件第 3 节副本。
3. 记录：在 PLAN.md 附录 B 追加一行变更记录（版本、日期、作者、变更摘要），版本号 V1.0 → V1.1。
4. 广播：同时通知 backend 与 frontend 任务负责人；受影响任务的 acceptance 在 TASKS.json 中同步更新。
5. 禁止事项：不得在代码里「先兼容两种写法」；不得新增未登记的接口、字段、枚举值；不得删除已发布的接口。

## 6 落地检查清单（reviewer 逐项核对）

1. 所有接口路径与 PLAN 3.3 逐字一致（含复数、连字符、{id} 位置）。
2. 响应包四字段齐全，错误路径也带 traceId；错误码取 PLAN 3.2，不自造。
3. 表名、列名、类型与 PLAN 2.3 一致；H2 脚本与 MySQL 脚本表/列/索引数量一致（PLAN 2.4）。
4. 枚举值只使用 PLAN 2.6 中的取值，中文文案只出现在 PLAN 4.4 的映射表里。
5. 前端路由路径与 PLAN 4.2 一致，菜单 path 与路由 path 一一对应。
6. 流程 DSL 字段名与 PLAN 5.2 一致；发布校验 9 项全部实现（PLAN 5.7）。
7. 未引入 PLAN 0.4 白名单之外的依赖；未引用任何外网 CDN。

## 7 附：本期明确不做（防止被"顺手实现"）

草稿、加签、转办、委托、催办、超时动作、抄送页面、依次审批、并行网关、统计报表、导出、消息通知、OpenAPI、SSO、附件上传、拖拽式设计器。出现即视为范围蔓延，reviewer 直接打回。
