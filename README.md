# 审批中心（Approval Center）V1

后端 Spring Boot 2.7.18 + Java 8 + MyBatis-Plus + H2/MySQL，前端 Vue 2.7.16 + Element UI 2.15.7（零构建静态 SPA），实现审批模板配置、审批发起、待办处理、审批轨迹的完整闭环。

需求来源：docs/审批中心系统需求规格说明书.md（V1.0）
设计契约：team/2026-12-14-101700/PLAN.md（技术栈、DDL、接口、状态枚举的唯一权威）

## 一、快速开始

1. 构建（本机无外网，必须带 -o）：  mvn -o -DskipTests package
2. 运行（默认 H2 文件库，自动建表并装载演示数据）：  java -jar target/approval-center-1.0.0.jar
3. 打开：http://127.0.0.1:8080/
4. 开发看 H2 控制台用 --spring.profiles.active=dev：  java -jar target/approval-center-1.0.0.jar --spring.profiles.active=dev  →  http://127.0.0.1:8080/h2-console/ （非 dev 环境 spring.h2.console.enabled=false，控制台不存在，访问 /h2-console/ 返回 40400）

演示账号（口令见 src/main/resources/db/h2/data.sql 注释）：

| 账号 | 姓名 | 角色 | 口令 |
| --- | --- | --- | --- |
| admin | 系统管理员 | 超级管理员（全权限） | Admin@123 |
| zhang.lei | 张雷 | 技术部负责人 | Test@123 |
| li.na | 李娜 | 人事部负责人 | Test@123 |
| wang.fang | 王芳 | 普通员工 | Test@123 |
| zhao.min | 赵敏 | 普通员工 | Test@123 |

## 二、技术栈（离线可用性已实测）

| 层 | 组件 | 版本 | 说明 |
| --- | --- | --- | --- |
| 运行时 | JDK | 1.8.0_503 | 需求约束 |
| 框架 | Spring Boot | 2.7.18 | 2.x 最后版本，Java 8 兼容 |
| ORM | MyBatis-Plus | 3.5.3.2 | 分页 + 逻辑删除 + 审计填充 |
| 数据库 | H2 / MySQL | 1.4.195 / 8.0.27 | 默认 H2，--spring.profiles.active=mysql 切 MySQL |
| 工具 | Hutool / Lombok | 5.8.25 / 1.18.30 | |
| 前端 | Vue / Element UI / axios | 2.7.16 / 2.15.7 / 1.13.4 | 零构建，UMD 本地托管 |

与需求文档的偏差（离线环境所致，已在 PLAN 附录 B 登记）：

1. 无 spring-boot-starter-security 与 jjwt —— 鉴权改为自研拦截器 + JDK HmacSHA256 自签令牌，口令用 PBKDF2-HMAC-SHA256(10000 轮)。
2. 无 Node 构建链路 —— 前端为零构建静态 SPA，源码即产物，src/main/resources/static 由 Spring Boot 直接托管。
3. Element UI 实际可用版本为 2.15.7（本地 npm 缓存无 2.15.14）。

## 三、工程结构

- pom.xml
- src/main/java/com/ac/
  - ApprovalCenterApplication.java
  - common/    公共层：统一响应、异常、traceId、MyBatis 插件、工具、初始化装载
  - security/  鉴权：令牌、拦截器、RequirePerm、UserContext
  - system/    系统管理：用户/部门/角色/菜单/字典/登录
  - form/      表单定义
  - flow/      流程模型 / 实例 / 任务 / 引擎
- src/main/resources/
  - application.yml（默认 H2）、application-mysql.yml
  - db/mysql 与 db/h2：13 张表 DDL 与演示数据，两套脚本一一对应
  - static/：前端（index.html + js/ + css/ + vendor/）
- docs/ 需求规格说明书

## 四、接口约定

统一响应：{code, msg, data, traceId}

| 错误码 | 含义 |
| --- | --- |
| 0 | 成功 |
| 40001 | 参数校验失败 |
| 40100 | 未登录或令牌失效 |
| 40101 / 40102 | 口令错误 / 账号停用 |
| 40300 | 无权限 |
| 40400 | 资源不存在 |
| 40900 | 数据冲突（如账号重复） |
| 50000 | 系统内部错误 |
| 61001 ~ 61008 | 流程业务错误（未发布、状态不允许、非当前处理人、任务已处理、退回目标非法等） |

所有主键以字符串返回（雪花 ID 精度保护）。

## 五、数据库

13 张表：sys_user / sys_dept / sys_role / sys_user_role / sys_menu / sys_role_menu / sys_dict / form_def / flow_model / flow_instance / flow_task / flow_record / biz_seq。

- 开发演示：H2 文件库 ./data/approval，删除 data/ 目录即可回到首次安装状态。
- 生产：先执行 db/mysql/schema.sql 与 data.sql，再以 --spring.profiles.active=mysql 启动。

## 七、表单管理（创建表单）

「管理 → 表单管理」(#/form)：列表展示表单名称、编码、字段数、版本、状态，支持新增、编辑、发布、预览。

表单设计器（结构化，非 JSON 文本框）：

- 基础信息：表单编码（编辑时只读）、名称、备注、栏数（1-4）。
- 字段行：fieldKey、标签、控件类型（text/textarea/number/amount/date/datetime/select/radio/checkbox/dept/user/attachment）、是否必填、占宽、占位提示、字典类型、手工选项、数值区间/精度、最大长度/正则；支持上移下移、删除、新增。
- 右侧实时预览：用 Element UI 真实渲染当前字段，所见即员工填写时看到的样子。
- 校验：fieldKey 必填且字母数字下划线、同表单内唯一；选择类字段必须配字典或选项；min 不能大于 max；无字段不允许保存。
- 保存后需点「发布」，状态才会变为已发布，之后才能在新建流程模型时被绑定。

**关于「附件」控件**：V1 没有文件上传能力（离线环境未引入对象存储），附件字段在填写页是一个文本框，填文件名称或 http(s) 链接（多个用逗号分隔），详情页会渲染成链接列表。真正的文件上传与下载在 V1.1。
流程模型弹窗里若表单下拉为空，旁边有「+ 新建表单」直接跳转，并提示「请先创建并发布表单，再回来绑定」。

## 九、可视化流程设计器


在「模板管理」页新建/编辑流程模型时，弹窗内提供两个页签：

- **画布视图**：原生 SVG 手写（零外部库）。五类节点（开始/审批/条件/抄送/结束）可拖入画布，拖动吸附网格，从节点右侧锚点拖到目标左侧锚点生成带箭头的连线，右侧属性面板编辑名称/编码/审批人规则/签核模式/条件表达式。支持滚轮缩放、拖动画布、Delete 删除、「载入示例」一键生成请假样例。
- **JSON 视图**：直接编辑 node_json（PLAN §5.2 字段）。

保存前前端做四项基本校验（唯一开始节点、至少一个结束节点、无孤立节点、条件节点必须有一条默认边），不通过则阻止提交并高亮问题节点；最终合法性以后端发布校验为准（失败返回 61008 并原样展示原因）。

## 八、性能基线

见 team/2026-12-14-101700/LOADTEST.md。要点：

| 场景 | 并发 | P95 |
| --- | --- | --- |
| GET /instances/mine | 10 | 23.3 ms |
| GET /instances/mine | 50 | 77.3 ms |
| GET /tasks/todo | 50 | 827 ms（H2 上限，MySQL 预期 50-150 ms） |
| POST /instances | 50 | 544-685 ms，0 错误 |

复现：scripts/loadtest.js（node 零依赖），--phase=read/write/approve/all。
## 十、抄送（cc）

流程里可以放 `cc` 类型节点：引擎经过时**不阻塞**、不产生待办，只给指定人员写一条抄送记录，然后自动继续流转。

- 收件人看「工作台 → 抄送我的」(#/cc)：单号、标题、流程、节点、发起人、抄送时间，未读用红色标签，菜单带未读角标（60 秒刷新）。
- 点开「查看」会先置已读再跳详情；只能置已读自己的记录（否则 40300）。
- 抄送人是参与人，可以打开该单据详情；详情页「流程轨迹」下方有「抄送人」区块，区分已读/未读。
- 抄送人可以包含发起人本人；解析不到人时直接跳过该节点，不会卡住流程。
## 十一、转办与加签

在待办页（#/todo）和审批详情页里，当前处理人可以：

- **转办**：把自己的任务转给同事，原任务标记为已转办并从自己待办消失，对方拿到新任务；不能转给自己。
- **加签（后加签）**：自己同意之后，先由被加签人处理，全部加签人处理完流程才继续；加签任务与主任务同节点，轨迹里可查到。
- **前加签**：V1 未支持，提交时返回 `61009 前加签暂未支持`，界面上该选项置灰并标注 V1.1。

加签「流程何时继续」的确切语义：主任务已同意 **且** 该节点全部加签任务都处理完，最后一个动作提交时才推进到下一节点；加签人先处理只会停住等待主任务，处理顺序不影响结果。

## 十二、人员与部门选择（登录即可读）

普通员工（EMPLOYEE）没有 `system:user:list` / `system:dept:list` 权限，但发起审批时要选人和选部门，因此提供两个登录即可读的最小接口：

| 接口 | 说明 |
| --- | --- |
| GET /api/v1/users/options?keyword=&limit= | 返回启用用户的 id/姓名/账号/部门，limit 默认 50 上限 100 |
| GET /api/v1/depts/options | 返回启用部门的扁平列表（id/deptName/parentId），前端自己拼层级 |

管理端仍走 `GET /users`、`GET /depts/tree`（需要对应权限），权限没有被放宽。
## 十三、附件上传

「附件」控件现在是真实文件上传（不再是填文件名）：

- 发起页选择文件 → 前端先校验扩展名与 20MB 上限 → `POST /api/v1/files/upload`（multipart，字段名 file）→ 返回文件 id 后写入表单值数组 `[{fileId, fileName}]`。
- 允许类型：pdf / jpg / jpeg / png / gif / doc / docx / xls / xlsx / ppt / pptx / txt / zip；后端还会校验文件头魔数，把 exe 改名成 pdf 会被拒。
- 详情页点击文件名下载：前端带 Authorization 取 blob 再另存，不会因 `<a href>` 丢令牌。
- 文件落本地磁盘 `./data/uploads/年月/uuid.扩展名`，元数据在 `sys_file` 表。
- 旧数据（值是文本的附件字段）仍按文本渲染，不报错。

接口：

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | /api/v1/files/upload | multipart，字段 file，登录即可 |
| GET | /api/v1/files/{id} | 下载二进制（带鉴权） |
| GET | /api/v1/files/{id}/meta | 文件元信息 |
## 十四、设计器：审批人规则怎么填

在画布上选中审批节点，右侧「审批人规则」下拉：

| 规则 | 「规则值」怎么填 | 落库值 |
| --- | --- | --- |
| 指定用户 USER | 多选下拉，可按姓名/账号搜索，选项显示「姓名（账号）」 | 用户 id（如 `1002`） |
| 指定角色 ROLE | 多选下拉，选项显示「角色名（角色编码）」 | **角色编码**（如 `EMPLOYEE`），不是角色 id |
| 部门主管 DEPT_LEADER | 无需填写，运行时按发起人所在部门解析 | 空 |
| 发起人本人 INITIATOR | 无需填写，运行时按发起人本人解析 | 空 |

切换规则类型会自动清空上一类型的值并提示，避免把用户 id 当成角色编码用；「已选值（写入 JSON）」一行会直接显示真正写进 node_json 的值，方便核对。

人员与角色下拉分别来自 `GET /users/options`、`GET /roles/options`（都只需登录）；若接口不可用，控件退化为可输入下拉并提示，不会丢已有值。
## 十五、统计报表（#/report）

概览 6 卡（今日发起/待办/今日已办/通过率/平均耗时/超时任务）、纯 SVG 趋势图（发起 vs 完成 + 平均耗时折线）、流程排行、部门对比、节点耗时（卡点）、人员产出。

人员产出表需要 system:user:list，普通员工看到的是「仅管理员可见」灰条，不影响其它区块。

## 十六、委托与超时（#/delegate）

**委托**：委托人把自己的审批权在指定时间段内交给受托人。V1 语义：委托生效期间**新任务直接派给受托人**（任务标 DELEGATE、记原处理人），原处理人不再持有该任务；委托到期后新任务不再委托，已生成任务保持不动。

**超时**：系统按配置每 5 分钟扫描过期任务：

| 配置项（sys_config） | 默认 | 说明 |
| --- | --- | --- |
| task.timeout.remind.enabled | true | 是否写超时提醒记录 |
| task.timeout.action | NONE | NONE / AUTO_APPROVE / TRANSFER_LEADER |
| task.timeout.auto.hours | 72 | 超期多少小时后执行自动动作 |

管理员可手工触发一次扫描：POST /api/v1/tasks/timeout/scan。

## 十七、OpenAPI 与回调

第三方通过应用密钥调用 /open/v1 接口，签名算法：

待签串 = appKey + timestamp + nonce + 请求体原始字节；X-Sign = hex(HMAC-SHA256(appSecret, 待签串))
请求头：X-App-Key / X-Timestamp / X-Nonce / X-Sign。时间戳偏差超过 5 分钟或 nonce 重放都会被拒。

| 接口 | 说明 |
| --- | --- |
| POST /open/v1/instances | 发起审批（需 idempotencyKey，重复提交返回同一实例） |
| GET /open/v1/instances/{instanceNo} | 查询实例状态与当前处理人 |
| GET /open/v1/ping | 校验签名并返回 appKey |

审批结束（通过/拒绝/终止）时向应用配置的回调地址推送 INSTANCE_FINISHED 事件，同样带签名，失败按 1/5/30 分钟重试三次，仍失败进死信，可在「开放应用」页手工重放。

管理端在「管理 → 开放应用」创建应用，**AppSecret 只在创建/重置时显示一次**；应用创建后可「编辑」（应用名称、回调地址、备注；AppKey 与密钥不可改）、可「停用」或重新「启用」（停用后第三方调用被拒、回调停止）。

客户端示例：scripts/open-client.py（仅依赖标准库）；接口文档：docs/open-api.md。
## 十八、部门管理（#/dept）

「管理 → 部门管理」维护组织架构：树形表格展示，可展开收起、按名称过滤；支持新增一级部门、新增子部门、编辑、删除。

- 字段：部门名称、编码（全局唯一）、上级部门（可选根）、负责人、排序号、状态、备注。
- 删除有保护：**有子部门或在职用户时拒绝**并说明原因（例如「该部门下仍有 2 名在职用户，不能删除」）。
- 不能把部门挂到自己的子孙下（会形成环）。
- 权限：菜单与列表要 `system:dept:list`，维护操作要 `system:dept:edit`（种子菜单已含该标识，ADMIN 与流程管理员可用）。

接口：`GET /depts/tree`、`POST /depts`、`PUT /depts/{id}`、`DELETE /depts/{id}`。
## 十九、抄送人怎么配

抄送有三条入口，都已经可用：

| 场景 | 在哪配 |
| --- | --- |
| 流程里的抄送节点 | 画布选中「抄送」节点，右侧面板「抄送人规则」选规则（指定用户/指定角色/部门主管/部门全员/发起人），再在「抄送人」下拉里选人 |
| 发起时临时追加 | 发起审批页第 2 步表单下方「抄送人（可选）」，按姓名/账号搜索选人（最多 20 人） |
| 多节点自动抄送 | 流程里放多个 cc 节点，各自配不同的抄送人 |

抄送**不产生待办、不阻塞流程**，被抄送人能在「抄送我的」看到单据并打开详情。

抄送节点没配规则时：保存会给出提示，后端发布期**放行但打 WARN**（不会静默失败）；若配了规则但配错（例如指定的表单字段不存在），发布期会以 61008 拒绝。

接口：`POST /instances` 支持可选 `ccUsers: [userId...]`。
## 二十、角色、菜单、字典管理

三个管理页都在「管理」分组下，仅管理员可用（分别要求 system:role:list / system:menu:list / system:dict:list，写操作要求 *:edit）。

### 角色管理 #/role
- 列表：名称、编码、数据权限（全部数据/本部门/本部门及以下/仅本人/自定义）、排序号、状态、备注。
- 新增/编辑：角色编码、名称、数据权限、排序号、状态、备注。
- **分配权限**：树形勾选菜单与按钮（勾选父节点会带出子节点；半选父节点也会随保存一起提交）。保存调 PUT /roles/{id}/menus。
- 内置角色（ADMIN / FLOW_ADMIN / EMPLOYEE）不能删除，编码也不能改；角色下还有用户时删除会被拒（40900）。

### 菜单管理 #/menu
- 树形表格展示 M 目录 / C 菜单 / F 按钮；可新增、编辑、新增子菜单、删除。
- 新增菜单时 C 类型必须填路由路径，F 类型必须填权限标识；不能把菜单挂到自己的子孙下；有子菜单时不能删除。

### 字典管理 #/dict
- 左侧是字典类型（来自 GET /dicts/types），右侧是该类型的字典项（GET /dicts/{type}?all=true，含停用项）。
- 可新增字典项、编辑（字典类型与字典值不可改）、删除；同一类型下 dictCode 唯一。
- 发起页/详情页仍走 GET /dicts/{type}（默认只返回启用项），行为不变。

接口一览：

| 域 | 接口 |
| --- | --- |
| 角色 | GET /roles、GET /roles/{id}、POST /roles、PUT /roles/{id}、DELETE /roles/{id}、PUT /roles/{id}/menus |
| 菜单 | GET /menus/tree、POST /menus、PUT /menus/{id}、DELETE /menus/{id} |
| 字典 | GET /dicts/types、GET /dicts/{type}?all=true、POST /dicts、PUT /dicts/{id}、DELETE /dicts/{id} |
## 二十一、侧边栏与菜单管理的关系

左侧菜单栏**不再硬编码**，完全由后端 `GET /api/v1/menus/routers` 驱动（按当前登录用户的角色授权返回目录 M 与菜单 C，已按 sortNo 排序，status=0 或 visible=0 的不返回）：

- 在「菜单管理」里新增/改名/排序/隐藏菜单，刷新页面后侧边栏立即同步；
- 在「角色管理 → 分配权限」里给角色勾选或取消菜单，该角色用户下次请求起侧边栏同步变化；
- 侧边栏分组来自顶层目录（工作台 / 管理），菜单项来自子节点；图标取菜单的 icon；角标只保留待办（/todo）与抄送未读（/cc）；
- 接口失败时侧边栏显示空列表与「菜单加载失败，点击重试」，不会回退到旧硬编码；
- **分组可折叠**：点击分组标题（「工作台」/「管理」）可收起/展开该组下全部菜单；侧边栏顶部有「收起全部 / 展开全部」；折叠状态保存在浏览器 localStorage（`ac_menu_collapsed_v1`）；直接打开某个页面（如 #/user）时会自动展开它所在的分组。

种子菜单共 39 条（目录/菜单/按钮），角色授权共 69 条：

| 角色 | 可见工作台 | 可见管理 |
| --- | --- | --- |
| ADMIN | 待办 / 我发起的 / 已办 / 发起审批 / 抄送我的 / 我的委托 | 模板管理 / 用户管理 / 表单管理 / 部门管理 / 统计报表 / 开放应用 / 角色管理 / 菜单管理 / 字典管理 |
| FLOW_ADMIN | 同左（6 项） | 模板管理 / 表单管理 / 部门管理 / 统计报表 |
| EMPLOYEE | 同左（6 项） | 无 |

注意：演示数据里没有 FLOW_ADMIN 用户（5 个账号是 admin=ADMIN，其余 4 个=EMPLOYEE）；要看流程管理员视角，在「用户管理」把某个用户的角色改成流程管理员即可。
## 二十二、P0 补全：修改密码、消息中心、撤回、数据权限

### 修改密码
顶栏用户下拉 →「修改密码」（个人信息弹窗里也有入口）：原密码 + 新密码 + 确认。新密码 8–32 位且至少包含大写字母、小写字母、数字、特殊字符四类中的三类。修改成功后需重新登录。接口：`POST /api/v1/auth/change-password`。

### 消息中心（#/message）
- 侧边栏「工作台 → 消息中心」（种子菜单 40，三个角色都可见），带未读角标；
- 类型：待办提醒 TODO / 审批结果 RESULT / 抄送知会 CC / 催办·超时 URGE / 系统公告 SYSTEM；
- 支持按类型/仅看未读/关键字筛选、单条已读、全部已读、删除；点击标题跳转审批详情（自动置已读）；
- 消息由系统自动产生（best-effort，不影响主流程）：新任务→待办提醒；抄送→抄送知会；审批通过/拒绝/撤回/终止→审批结果；超时提醒→催办。

接口：`GET /messages`、`GET /messages/count`、`POST /messages/{id}/read`、`POST /messages/read-all`、`DELETE /messages/{id}`（只能看/改自己的消息）。

### 发起人撤回
审批中且第一个节点尚未处理时，详情页与「我发起的」列表出现「撤回」按钮（接口 `POST /instances/{id}/withdraw`，已有）。

### 数据权限
- 角色管理支持 dataScope=5「自定义」时勾选部门（新增表 sys_role_dept）；
- 生效范围：`GET /users`（列表与详情）、`GET /instances/{id}` 非参与人访问、6 个统计报表接口；
- 规则：管理员（perms 含 *）不受限；否则合并启用角色的范围：1 全部 / 2 本部门 / 3 本部门及以下 / 5 自定义部门并集 / 4 仅本人；只要任一角色有部门范围就按并集+本人可见；审批参与人（发起人/处理人/抄送人）始终可看详情；
- 说明：配置了 `system:user:list` 的角色才会用到用户列表的数据范围；普通员工查看详情仍以参与人为主。
## 二十三、流程「回调」节点（webhook）

需求：审批流程里某一步完成后，通过 HTTP 请求触发外部事件。设计器里新增了一种节点类型 **回调（callback）**：

- 位置：模板管理 → 画布 → 左侧节点栏「回调」。把上一个审批节点连到回调节点，再从回调节点连到下一节点；
- 节点属性：回调地址（必填，http/https）、请求方法（POST/GET）、请求头（JSON 对象字符串）、请求体模板（POST 用）、超时秒数（1-30，默认 5）；
- 行为：流程走到回调节点时**自动通过**（不产生待办、不阻塞、不产生 flow_record），引擎在事务提交后异步发起 HTTP 请求，然后立即继续下一节点；
- 失败处理：超时/连接失败/非 2xx 只记入回调日志并自动按 1 分钟、5 分钟、30 分钟重试三次，仍失败转死信；**任何失败都不影响审批主流程**；
- 回调日志：管理员侧边栏「回调日志」（#/callback-log）可查每条记录（单号、节点、URL、方法、状态、响应码、重试次数、错误/响应摘要），失败记录可手工重放。

请求体/URL 占位符（请求时替换）：
`${instanceId}` `${instanceNo}` `${title}` `${flowCode}` `${flowName}` `${initiatorId}` `${initiatorName}` `${deptId}` `${deptName}` `${status}` `${nodeCode}` `${nodeName}` `${timestamp}` `${formData.字段标识}`
（headers 不做替换；渲染后的请求在首次发送时固化，重试/重放原样重发。）

示例 DSL 节点：

```json
{ "nodeCode": "n_cb", "nodeType": "callback", "nodeName": "通知ERP",
  "callbackUrl": "http://127.0.0.1:9000/hook", "callbackMethod": "POST",
  "callbackHeaders": "{\"X-Token\":\"abc\"}", "callbackBody": "{\"instanceNo\":\"${instanceNo}\"}",
  "callbackTimeoutSeconds": 5 }
```

接口（需 system:user:list）：`GET /api/v1/callbacks`（按 instanceNo/status 分页）、`POST /api/v1/callbacks/{id}/replay`、`POST /api/v1/callbacks/test`（发一次测试请求，不落库）。

本地接收端示例：scripts/flow-callback-receiver.js（node 运行，监听端口可配）。
## 二十四、操作日志 / 登录日志与催办

### 日志（FR-SYS-05）
- 自动采集：登录成功/失败写 `sys_log_login`（账号、IP、终端、结果、说明，不含口令）；所有 `/api/**` 写操作（POST/PUT/DELETE）经拦截器写 `sys_log_oper`（模块、动作、方法、URI、请求参数已脱敏、HTTP 状态、耗时、操作人、IP、traceId）；密码/密钥/token 字段值替换为 `******`。
- 保留 180 天，每天 03:20 自动清理（`app.log.retention.enabled` 可关）。
- 页面：管理 →「操作日志」(`#/log`)，两个页签：登录日志 / 操作日志，支持筛选、分页、CSV 导出（带 BOM，Excel 可直接打开）；路径 `#/log`，菜单为种子菜单 42（仅 ADMIN）。
- 接口：`GET /api/v1/logs/login`、`GET /api/v1/logs/oper`、`GET /api/v1/logs/login/export`、`GET /api/v1/logs/oper/export`，均需 `system:user:list`。

### 催办（FR-APV-09）
- 发起人或管理员在审批中的单据详情页点「催办」：给当前所有待办人发一条 URGE 消息（消息中心可见），并在流程轨迹追加一条「催办」记录。
- 同一实例 4 小时内只能催办一次（`sys_config` 键 `task.urge.interval.minutes`，默认 240；设为 0 不限频），超限返回 40001 并提示剩余分钟。
- 接口：`POST /api/v1/instances/{id}/urge`；详情返回 `canUrge` 控制按钮是否显示。
## 二十五、草稿与审批查询

### 草稿（#/draft）
- 发起页第 2 步可点「保存草稿」；编辑过表单后每 60 秒自动静默保存（同一草稿更新，失败不打扰）；提交审批时自动带 draftId，成功后草稿被清除。
- 「工作台 → 我的草稿」(`#/draft`)：列出草稿（流程、标题、更新时间），可「继续编辑」（回到发起页自动回填标题与表单）或删除；支持关键字、分页。
- 草稿 30 天未更新自动清理（`app.draft.cleanup.enabled` 可关）。
- 接口：`POST /api/v1/drafts`（新建/更新）、`GET /api/v1/drafts`、`GET /api/v1/drafts/{id}`、`DELETE /api/v1/drafts/{id}`（登录即可，仅本人草稿）；`POST /instances` 支持可选 `draftId`。

### 审批查询（#/query，仅管理员）
- 「管理 → 审批查询」(`#/query`)：关键字（单号/标题）、流程、状态（审批中/已通过/已拒绝/已撤销/已终止）、部门、发起时间范围，查询后点行可进入详情；
- 「导出 CSV」按当前筛选导出 `instances.csv`（含 BOM，Excel 可直接打开），最多 1 万行；
- 自动叠加数据权限（非管理员只看本部门/本人范围）；接口 `GET /api/v1/instances`（分页查询）与 `GET /api/v1/instances/export` 均需 `system:user:list`。
## 二十六、表单设计器：字段拖动排序

表单管理 → 新建/编辑表单 → 字段列表：每个字段左上角有拖动排序手柄（<i class="el-icon-rank"></i>），**按住手柄上下拖动即可调整字段顺序**（拖动时被拖字段半透明、目标位置顶部出现蓝色插入线），松开即生效并同步右侧预览；原来的上移/下移按钮保留作为辅助。

## 二十七、流程 / 表单版本管理

每次「发布」都会生成一个新版本快照（历史版本只增不删）：

- 模板管理 / 表单管理列表的操作列新增 **「版本」** 按钮：弹窗列出所有版本（版本号、发布时间、发布人、备注、是否当前版本）；
- **查看**：只读查看该版本的 nodeJson / schemaJson（格式化显示）；
- **对比**：选择任意两个版本，展示节点/连线/字段级差异（新增、删除、修改及每个字段的 from → to）；无差异会提示一致；
- **回滚**：把历史版本内容覆盖为当前草稿（状态变草稿，版本号不变），确认后需重新点「发布」才会生成新版本；对当前已发布版本回滚会被拒（40001）；
- **在途实例版本锁定**：实例提交时记录当时的流程版本号，之后运行时（审批推进、退回、可退回节点计算）都按该版本的流程定义执行，发布新版本不会改变在途单据的审批路径；
- 存量数据：启动时自动为现有流程/表单的当前版本补一条快照，老库无需手工处理。

接口：`GET /flows/{id}/versions`、`GET /flows/{id}/versions/{versionNo}`、`GET /flows/{id}/versions/compare?from=&to=`、`POST /flows/{id}/versions/{versionNo}/rollback`；表单对应 `/forms/{id}/versions...`。
## 二十七、MySQL 部署与验收

应用已通过 MySQL 8.0.26 真机验收（详见 docs/MySQL真机验收报告.md）：应用启动时自动执行 `db/mysql/schema.sql` 建表、空库时执行 `db/mysql/data.sql` 装载演示数据，老库幂等补列/补种子。

使用 MySQL 的步骤：

1. 准备 MySQL 8 库：`CREATE DATABASE approval_center DEFAULT CHARACTER SET utf8mb4;`
2. 修改 `src/main/resources/application-mysql.yml` 里的 url/username/password（或启动时用命令行覆盖 `--spring.datasource.url=... --spring.datasource.username=... --spring.datasource.password=...`）；
3. `java -jar target/approval-center-1.0.0.jar --spring.profiles.active=mysql`；
4. 首次启动看日志 `[init] 演示数据装载完成，sys_user=5`，以后启动为「演示数据已存在，跳过装载」。
## 二十八、Docker 打包与运行

仓库根目录提供 `Dockerfile`（多阶段构建）和 `.dockerignore`：

- 构建阶段：`maven:3.8.6-openjdk-8` → `mvn -B -DskipTests clean package`（前端是零构建静态资源，已随 `src/main/resources/static` 打进 jar）；
- 运行阶段：`eclipse-temurin:8-jre` → 只拷贝 `approval-center-1.0.0.jar`，默认工作目录 `/app`，数据目录 `/app/data` 声明为 VOLUME（H2 文件库与上传附件都在这里）；
- 首次构建需要能访问 Docker Hub 与 Maven 仓库（或配置镜像加速/私服）。

```bash
# 构建镜像
docker build -t approval-center:1.0.0 .

# 运行（默认 H2 文件库，数据持久化到命名卷）
docker run -d --name approval-center -p 8080:8080 -v approval-data:/app/data approval-center:1.0.0

# 切换 MySQL：启动参数覆盖数据源（SPRING_PROFILES_ACTIVE=mysql 让应用加载 MySQL 脚本与驱动配置）
docker run -d --name approval-center -p 8080:8080 \
  -e SPRING_PROFILES_ACTIVE=mysql \
  -e SPRING_DATASOURCE_URL='jdbc:mysql://mysql-host:3306/approval_center?useUnicode=true&characterEncoding=utf8&useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai' \
  -e SPRING_DATASOURCE_USERNAME=root -e SPRING_DATASOURCE_PASSWORD=root \
  approval-center:1.0.0
```

可调环境变量：`JAVA_OPTS`（如 `-Xms512m -Xmx1g`）、`SPRING_PROFILES_ACTIVE`（`h2` 默认 / `mysql`）、`SPRING_DATASOURCE_*`、`AC_TOKEN_SECRET`（生产必须设置，否则用默认密钥会打 WARN）。
## 六、常见问题

1. mvn 报找不到依赖：本机无外网，务必加 -o；依赖白名单见 PLAN §0.4。
2. 8080 被占用：加 --server.port=8081。
3. 页面 404：先 mvn -o package 重新打包，静态资源是打进 jar 的。
4. 想重置演示数据：停止服务，删除 data/ 目录后重启。
5. 生产部署必须用环境变量 AC_TOKEN_SECRET 覆盖令牌密钥（形如 `AC_TOKEN_SECRET=<随机串> java -jar ...`）；未设置时启动日志打 WARN，令牌沿用代码内默认密钥，存在伪造风险。
6. 排查未知路径：/api/v1/not-exist 与静态资源 404 统一返回 {"code":40400,"msg":"资源不存在","data":null,"traceId":"..."}，HTTP 状态码保留 404。
