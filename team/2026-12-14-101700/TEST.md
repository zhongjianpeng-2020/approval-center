# 测试（TEST）

测试环境：JDK 1.8.0_503 · Maven 3.8.9（离线 -o）· H2 1.4.195（文件库）· 本机无 MySQL。
执行方式：删除 data/ 目录 → mvn -o package → java -jar 启动 → 真实 HTTP 调用（curl），日志见 app.log。

## 1. 构建与启动

| 项 | 命令 | 结果 |
| --- | --- | --- |
| 离线构建 | mvn -o -DskipTests package | BUILD SUCCESS，136 个 java 源文件 |
| 启动 | java -jar target/approval-center-1.0.0.jar | Started ApprovalCenterApplication in 4.784 seconds |
| 首次初始化 | 删除 data/ 后启动 | 自动建 13 表 + 装载 3 部门/5 用户/3 角色/23 菜单/8 字典/1 表单/1 流程 |
| 二次启动 | 不删 data/ | 打印「演示数据已存在（sys_user=5），跳过装载」，无重复插入 |
| 运行期错误 | grep -c ERROR app.log | 0 |

## 2. 静态资源

| 资源 | HTTP | 大小 |
| --- | --- | --- |
| /（index.html） | 200 | - |
| /vendor/vue/vue.min.js | 200 | 107679 B |
| /vendor/element-ui/index.js | 200 | 590640 B |
| /vendor/element-ui/index.css | 200 | 241612 B |
| /vendor/element-ui/fonts/element-icons.woff | 200 | 28200 B |

## 3. 主链路（真实 curl，全新数据库）

| 步骤 | 请求 | 结果 |
| --- | --- | --- |
| 1 | POST /auth/login（admin / Admin@123） | code=0，返回 token + userId=1001 |
| 2 | POST /auth/login（wang.fang / Test@123） | code=0 |
| 3 | GET /flows/startable | 返回 leave_flow（请假审批，formCode=leave_form，fieldCount=5） |
| 4 | POST /instances（days=4） | instanceNo=AP20261214000001，status=1 |
| 5 | GET /tasks/todo（zhang.lei） | 1 条待办，节点=直属主管审批 |
| 6 | POST /tasks/{id}/approve（同意） | instanceStatus=1，currentNodeCode=n_hr（条件分支命中人事审批） |
| 7 | GET /tasks/todo（li.na） | 1 条待办，节点=人事审批 |
| 8 | POST /tasks/{id}/approve（人事同意） | instanceStatus=2，currentNode=n_end |
| 9 | GET /instances/mine（wang.fang） | status=2 |
| 10 | GET /instances/{id} | 轨迹 SUBMIT → APPROVE → APPROVE 三条 |

## 4. 负向用例

| 用例 | 期望 | 实际 |
| --- | --- | --- |
| 无 token 访问 /tasks/todo | 40100 | {"code":40100,"msg":"未登录或令牌失效"} |
| 错误口令登录 | 40101 | {"code":40101,"msg":"账号或口令错误"} |
| 已删除/停用账号登录 | 40102 | 通过（backend 轮次实测） |
| 非管理员访问 /users | 40300 | 通过（backend 轮次实测） |
| 重复账号新增 | 40900 | 通过 |
| 不存在的任务审批 | 40400 | {"code":40400,"msg":"任务不存在"} |
| 非当前处理人审批 | 61003 | 通过（backend 轮次实测） |
| 重复处理同一任务 | 61004 | 通过 |
| 退回非法目标节点 | 61005 | 通过 |
| 未发布流程发起 | 61001 | 通过 |
| 表单 Schema 非法 | 40001 | 通过 |

## 5. 第二轮迭代验收（安全收口 + 发起页）

| 用例 | 期望 | 实际 |
| --- | --- | --- |
| GET /h2-console/（非 dev） | 不可访问 | HTTP 404 + body 40400 |
| GET /api/v1/not-exist | 40400 | code=40400 资源不存在 |
| 员工读表单列表 GET /forms | 40300 | 40300（未放开权限） |
| 员工读 GET /flows/leave_flow/form-schema | 200 | 200，返回 5 字段 schema |
| 发起时缺必填字段 | 40001 | 40001 参数校验失败：请假类型不能为空 |
| 张雷发起请假（部门负责人是他本人） | 不产生自审任务 | 张雷待办 total=0，任务落到 admin，admin 同意后 status=2 |
| 已办按处理时间过滤 | 支持 | startTime/endTime 生效，total=1 |
| 静态资源 | 200 | index / start.js / done.js 均 200 |

## 7. 第三轮迭代（设计器 + 性能修复 + 压测）

### 7.1 可视化流程设计器

| 用例 | 结果 |
| --- | --- |
| designer.js 静态资源 | 200，index.html 已引入（1 处） |
| 设计器产出 DSL 发布 | code=0，status=1，versionNo=2 |
| 故意删除默认边后发布 | 61008 流程定义非法：条件节点 n_cond 必须有且仅有 1 条默认连线 |
| 前端模板编译 | vendor Vue 2.7.16 编译 flow-designer 与 template-page 均通过 |
| 前端四项校验 | 缺开始/缺默认边/孤立节点/无结束 均被拦截并高亮 |

### 7.2 性能修复（对照 LOADTEST.md）

| 场景 | 修复前 P95 | 修复后 P95 | 结论 |
| --- | --- | --- | --- |
| GET /instances/mine 并发 10 | 2266 ms | 23.3 ms | 达标 |
| GET /instances/mine 并发 50 | 15014 ms（50% 超时） | 77.3 ms | 达标 |
| GET /tasks/todo 并发 50 | 631 ms | 827 ms | 未达标（H2 行扫描上限） |
| GET /tasks/todo 并发 100 | 7684 ms | 2022 ms | 未达标（同上） |
| POST /instances 并发 50 × 2 轮（含重启） | 1 次 50000 | 0 次 50000、单号零重复 | 达标 |

### 7.3 最终集成复验（clean 构建后全新数据库）

| 用例 | 结果 |
| --- | --- |
| 静态资源 designer/template/start/done/css | 全部 200 |
| /h2-console/ | 404 + 40400 |
| 发起 → 待办 → 同意 → 详情 | instanceNo=AP20261214000001，status=2 |
| /instances/mine | total=1 |
| /api/v1/not-exist | 40400 |
| 运行日志 ERROR 数 | 0 |
## 8. 第四轮补口（表单管理页）

用户走查发现：新建流程模型必须绑定表单，但界面上没有创建表单的入口。

| 用例 | 结果 |
| --- | --- |
| GET /js/views/form.js | 200（clean 构建后重新打包） |
| index.html 引入 form.js | 1 处 |
| layout.js 含「表单管理」菜单 | 2 处（primaryMenus / adminMenus） |
| 种子表单列表 | leave_form |
| POST /api/v1/forms 创建一张表单 | code=0，返回 id |
| POST /forms/{id}/publish | code=0，versionNo+1、status=1 |
| 列表复查 | leave_form + expense_form |
| 重复 formCode | 40900 表单编码已存在 |
| schemaJson 非法 | 40001 表单 Schema 不是合法 JSON |
| vendor Vue 编译 12 个模板 | 12/12 通过 |
| 运行日志 ERROR | 0 |

注：验收用的 expense_form 已随库重置清除，当前为全新演示数据。
## 9. 第四轮缺陷修复（attachment 控件）

用户报障：创建「附件」类型字段的表单保存失败，返回 `40001 参数校验失败：表单字段 code_docs 的 widget 不合法：attachment`。

根因：前端表单设计器提供 12 种控件（含 attachment），后端 FormSchemaValidator 的白名单只有 11 种（缺 attachment），
属「同一枚举多处拷贝、逐渐分叉」。

| 用例 | 结果 |
| --- | --- |
| FormWidgetContractTest（12 控件逐个） | Tests run: 3, Failures: 0 |
| 创建含 attachment 字段的表单 | code=0 |
| 发布该表单 | code=0 |
| 新建流程模型绑定该表单 | code=0 |
| 发布流程 → 出现在 /flows/startable | 是 |
| 发起实例（附件值填「a.pdf, http://example.com/a.pdf」） | code=0，instanceNo=AP...0002 |
| 详情回读 formData | {title, code_docs} 原样保留，formSchema 含 attachment |

注：验证数据已随库重置清除。
## 10. 第五轮功能（抄送 cc）

| 用例 | 结果 |
| --- | --- |
| flow_cc 表双脚本一致性 | 14 列名称/类型/可空/默认值全等 |
| 引擎经过 cc 节点 | 写 1 条抄送记录、不生成 flow_task、自动流转到 end |
| 发起 → 审批 → 抄送 → 结束 | instanceNo=AP...0201，status=2 |
| GET /cc/count（收件人） | unreadCount=1 |
| GET /cc/my（收件人） | 1 条，readFlag=0 |
| POST /cc/{id}/read 本人 | code=0，unreadCount 变 0 |
| POST /cc/{id}/read 非本人 | 40300 无权操作该抄送记录：非本人 |
| 抄送人查看详情 | code=0（修复前非参与人 40300） |
| 详情 ccUsers | [{userName:王芳, readFlag:1}]，原有 7 个字段全保留 |
| 全量单测 | Tests run: 20, Failures: 0 |
| 前端静态资源 | cc.js=200、form.js=200 |
| 运行日志 ERROR | 0 |

## 11. 枚举契约测试（防前后端分叉）

| 枚举 | 断言 |
| --- | --- |
| nodeType | start/approval/condition/cc/end 全接受；foo 拒绝 |
| edgeType | normal/condition/default 全接受；foo 拒绝 |
| approverRule.ruleType | USER/ROLE/DEPT_LEADER/INITIATOR 全接受；FOO 拒绝 |
| signMode | ANY/ALL 全接受；SEQ 拒绝 |
| 未实现规则 | LEADER_LEVEL/DEPT_MEMBER/SELF_SELECT/FORM_FIELD 当前被拒绝（与前端一致） |
## 12. 第六轮功能（转办 / 加签 / 人员部门接口）

| 用例 | 结果 |
| --- | --- |
| 转办给他人 | 原处理人待办消失，新处理人待办出现，currentTasks.sourceType=TRANSFER |
| 转办后对方同意 | instanceStatus=2 |
| 转给自己 | 40001 参数校验失败：不能转办给自己 |
| 非当前处理人操作 | 61003 |
| 已处理任务再操作 | 61004 |
| 后加签 li.na | 主任务同意后 **不结束**，停在同节点，li.na 待办出现，status 仍=1 |
| 加签人同意后 | instanceStatus=2 |
| 多人加签 | 全部处理完才推进 |
| 前加签 | 61009 前加签暂未支持，且不生成任务 |
| 员工读 /users/options | code=0（含 id/姓名/账号/部门） |
| 员工读 /depts/options | code=0，3 条 |
| 员工读 /users | 仍 40300（权限未放宽） |
| 员工读 /depts/tree | 仍 40300 |
| 员工读 /flows/{code}/form-schema | code=0 |
| 员工发起页无权限告警 | 0 条（此前有黄色 alert 降级） |
| 全量单测 | Tests run: 36, Failures: 0 |
| 运行日志 ERROR | 0 |
## 13. 第七轮功能（附件真实上传）

| 用例 | 结果 |
| --- | --- |
| 上传 sample.png（56 字节） | code=0，返回 id/fileName/size/contentType |
| 下载并比对 md5 | **一致**，大小 56 字节 |
| Content-Disposition | attachment; filename*=UTF-8''sample.png |
| GET /files/{id}/meta | 返回文件名/大小/类型/上传人/时间 |
| 未登录上传 | 40100 |
| 把 exe 改名 .pdf 上传 | 40001 文件头不是 PDF 魔数 |
| 超过 20MB | 40001（MockMvc 用例覆盖） |
| 附件字段值传数组 | 正常通过 |
| 附件字段必填但传空数组 | 40001 附件不能为空 |
| 附件数组项缺 fileId | 40001 |
| 旧字符串值 | 仍按文本处理，不报错 |
| 建表→发布→发起→详情回读 | formData.files=[{fileId,fileName}] 原样保留 |
| 前端上传控件 | 服务器上 start.js 含 el-upload、api.js 含 fileUpload |
| 全量单测 | Tests run: 51, Failures: 0 |
| 运行日志 ERROR | 0 |
## 14. 第八轮（设计器审批人下拉）

| 用例 | 结果 |
| --- | --- |
| 员工读 /roles/options | code=0，3 条（ADMIN/FLOW_ADMIN/EMPLOYEE） |
| 员工读 /roles | 仍 40300（权限未放宽） |
| 员工读 /users/options | code=0 |
| 建含 USER 规则(1002) 的流程并发布 | code=0 |
| 建含 ROLE 规则(EMPLOYEE) 的流程并发布 | code=0 |
| ROLE 流程实际路由 | currentTasks 落到 1002/1003/1005（发起人 1004 被剔除） |
| 服务端 designer.js 含 roleOptions 逻辑 | 是 |
| 全量单测 | Tests run: 55, Failures: 0 |
| 日志 ERROR | 0 |
## 15. 第九~十二轮（报表 / 前加签+4规则 / 委托+超时 / OpenAPI）

| 用例 | 结果 |
| --- | --- |
| 报表 overview | {todayStart:2, todoCount:0, doneToday:2, passRate:1.0, avgDurationSeconds:49} |
| 报表 trend | 14 天数组 |
| 报表 by-user（员工） | 40300（管理员 200） |
| 前加签 BEFORE | 加签后本人 canApprove=false → 前置人同意 → 本人恢复 → 终审 status=2 |
| LEADER_LEVEL=2 | 王芳发起 → 落到 1001（王芳→张雷→admin） |
| FORM_FIELD | 填「李娜」→ 1003；填「张三」→ 61006 指明字段与值 |
| SELF_SELECT | 未选 → 61010；选 1004 → 1004 |
| 委托后任务路由 | 张雷委托给李娜后，王芳发起的单派给李娜（张雷待办 0），任务 sourceType=DELEGATE 且记原处理人 |
| 超时扫描 | scanned=1, reminded=1；二次扫描 reminded=0（去重）；AUTO_APPROVE 时 status=2 且轨迹写「系统超时自动通过」 |
| OpenAPI 未签名 ping | 40100 缺少签名请求头 |
| OpenAPI 幂等 | 同一 idempotencyKey 重复提交返回同一 instanceNo，重启后仍幂等 |
| 回调 | 签名校验 OK，日志 status=1，手工重放成功 |
| 全量单测 | Tests run: 104, Failures: 0 |
| 前端资源 | delegate/openapp/report/form/cc/start/done 均 200 |
| 运行日志 ERROR | 0 |
## 16. 第十三轮（部门管理）

| 用例 | 结果 |
| --- | --- |
| GET /depts/tree | 返回树（含 remark/leaderName） |
| POST /depts 新建「验收部」 | code=0，返回字符串 id |
| PUT /depts/{id} 改名 | code=0 |
| DELETE /depts/{id} | code=0，树上消失 |
| 删除有在职用户的部门（技术部） | 40900 该部门下仍有 2 名在职用户，不能删除 |
| 删除有子部门的部门 | 40900 |
| 普通员工建部门 | 40300 |
| 前端 dept.js | 200（服务端已含） |
| 全量单测 | Tests run: 115, Failures: 0 |
| 日志 ERROR | 0 |
## 17. 第十四轮（抄送人配置）

| 用例 | 结果 |
| --- | --- |
| 5 个演示账号登录 | admin/zhang.lei/li.na/wang.fang/zhao.min 全部 code=0 |
| 发起时 ccUsers=["1005"] | code=0，实例创建 |
| 详情 ccUsers | [("1005","赵敏",readFlag=0)] |
| currentTasks | 只有直属主管 1 条（抄送未产生待办） |
| 赵敏 /cc/my | total=1 |
| 赵敏待办 | total=0（抄送不产生任务） |
| 非法 ccUsers | 40001 ccUsers 中的用户不存在或已删除：9999 |
| 设计器服务端代码含 cc 规则面板 | isRuleNode 命中 |
| 发起页含 ccUsers | 命中 |
| 全量单测 | Tests run: 123, Failures: 0 |
| 日志 ERROR | 0 |
## 18. 第十五轮（抄送人清空修复）

| 用例 | 结果 |
| --- | --- |
| 发起页「重新加载表单」后已选抄送人 | 清空（reloadSchema 内重置 ccUsers 并重取默认人员列表） |
| 切换到另一个流程 | 清空抄送人（避免串到新流程） |
| 同一流程返回上一步再进入 | 保留已填内容（含抄送人） |
| start.js 语法 | node --check 通过 |
| 服务端静态资源含修复标记 | reload-fix=1、switch-fix=1 |
| 全量单测 | Tests run: 123, Failures: 0 |
## 19. 第十六轮（角色/菜单/字典管理）

| 用例 | 结果 |
| --- | --- |
| 角色列表 | 3 个种子角色（ADMIN/FLOW_ADMIN/EMPLOYEE） |
| 新增角色（menuIds=[2,3]） | code=0，详情 menuIds 正确 |
| 分配权限 PUT /roles/{id}/menus | code=0，menuIds 变为 [1,2,3,23] |
| 删除内置角色 ADMIN | 40900 内置角色不能删除：ADMIN（超级管理员） |
| 删除新建角色 | code=0 |
| 菜单树 | 30 个节点（含新菜单 25-30） |
| 新增菜单 / 删除菜单 | code=0 / code=0 |
| 字典类型汇总 | flow_category(4)、leave_type(4) |
| 新增字典项 / 全量查询 / 删除 | code=0 / [a1] / code=0 |
| 员工读角色列表 / 字典类型 | 40300 / 40300 |
| 前端 role.js / menu.js / dict.js | 均 200，index.html 已引入 |
| 全量单测 | Tests run: 141, Failures: 0 |
| 运行日志 ERROR | 0 |
## 20. 第十七轮（侧边栏与菜单同步）

| 用例 | 结果 |
| --- | --- |
| 全新库菜单/授权条数 | sys_menu=39、sys_role_menu=69 |
| admin routers | 工作台 6 项 + 管理 9 项 |
| wang.fang(EMPLOYEE) routers | 仅工作台 6 项，无管理菜单 |
| zhang.lei routers | 同 EMPLOYEE（仅工作台 6 项） |
| FLOW_ADMIN routers（临时绑定验证） | 工作台 6 项 + 管理 4 项（模板/表单/部门/统计报表） |
| visible=0 | routers 中该菜单消失，改回 1 恢复 |
| status=0 | 同上 |
| 老库升级 | 不删库启动即幂等回填 31-39 与授权 |
| 服务端 layout.js | 含 routers 逻辑，无硬编码菜单项 |
| 全量单测 | Tests run: 146, Failures: 0 |
| 运行日志 ERROR | 0 |
## 21. 第十八轮补（侧边栏滚动）

| 用例 | 结果 |
| --- | --- |
| 侧边栏菜单项总数（admin） | 15 项（工作台 6 + 管理 9） |
| 根因 | 菜单改按 sys_menu.sortNo 排序后，菜单管理/字典管理从第 12/13 位下移到第 14/15 位；.layout-menu 缺少滚动且 .layout-root overflow:hidden，超出视口被裁剪 |
| 修复 | .layout-menu 增加 flex:1 1 auto; min-height:0; overflow-y:auto 及细滚动条 |
| 服务端 CSS 含修复 | overflow-y:auto 命中 |
| 全量单测 | Tests run: 146, Failures: 0 |
## 22. 第十九轮（P0 补全）

| 用例 | 结果 |
| --- | --- |
| 5 个演示账号登录 | 全部 code=0 |
| admin 侧边栏 | 工作台 7 项（含消息中心）+ 管理 9 项 |
| 修改密码（Test@123 → NewPass@456） | code=0；旧密码登录 40101；新密码登录 0 |
| 改密错误原密码 / 弱口令 | 40001（提示缺哪些字符类） |
| 改密后改回 Test@123 | code=0 |
| 提交带抄送 → 消息 | 张雷 unread=1（TODO）、赵敏 unread=1（CC） |
| 同意后 | 王芳 unread=1（RESULT） |
| read-all | updated=1，未读变 0 |
| 我发起的 canWithdraw | true；撤回 code=0 |
| 新建 scope=5 角色带 deptIds | code=0，详情返回 deptIds=["2"] |
| 改 scope=3 并新建技术部用户 | /users 只返回技术部 3 人；查人事部用户 40300 |
| scope=3 非参与人看技术部实例 | code=0；看人事部实例 40300（backend 真机验证） |
| 全量单测 | Tests run: 168, Failures: 0 |
| 前端 message.js / role.js | 200 |
| 运行日志 ERROR | 0 |
## 23. 第二十轮（流程回调节点）

| 用例 | 结果 |
| --- | --- |
| 回调成功流程发布 | create code=0、publish code=0 |
| 审批完成经过回调节点 | 实例直接 n_end，status=2（不产生待办、不阻塞） |
| 接收端实际收到 | 1 次 POST /hook，X-Token=abc，body={instanceNo:AP20261216000001,title:cb success,step:n_cb}（占位符替换正确） |
| GET /callbacks 成功记录 | status=1、responseCode=200 |
| 回调指向不可达端口 | 实例仍 status=2 正常结束；日志 status=2、error=ConnectException |
| 前端回调日志页资源 | callback.js=200、designer 含 callbackUrl |
| 全量单测 | Tests run: 180, Failures: 0 |
| 运行日志 ERROR | 0 |
## 24. 第二十二轮（日志 + 催办）

| 用例 | 结果 |
| --- | --- |
| 登录后查 /logs/login | total=1，admin/结果=1/登录成功 |
| 新增角色后查 /logs/oper | 模块=角色管理、动作=新增、POST /api/v1/roles、参数含 roleCode |
| 登录接口操作日志脱敏 | password 值为 ****** |
| 登录日志 CSV 导出 | Content-Type: text/csv;charset=UTF-8，Content-Disposition login-logs.csv，BOM 存在 |
| 发起审批后详情 canUrge | true，canWithdraw=true |
| 发起人催办 | code=0；处理人收到 1 条 URGE 消息；轨迹出现 URGE |
| 4 小时内再次催办 | 40001 催办过于频繁，请稍后再试（剩余 240 分钟） |
| 非发起人催办 | 40300 |
| 前端资源 | log.js=200、index 引入 log.js、instance.js 含 canUrge |
| 全量单测 | Tests run: 188, Failures: 0 |
| 运行日志 ERROR | 0 |
## 25. 第二十三轮（草稿 + 审批查询）

| 用例 | 结果 |
| --- | --- |
| 王芳保存草稿 | code=0，返回 id |
| 我的草稿列表 | total=1，标题/流程名正确 |
| 草稿详情 formData 回读 | 字段完整 |
| 其他用户读取该草稿 | 40300 |
| 提交带 draftId | code=0，实例 AP20261217000001；提交后草稿列表 total=0 |
| admin 审批查询 status=1 | total=1，字段含单号/发起人/状态/当前节点 |
| keyword 查询 | total=1 |
| 普通员工调 /instances | 40300 |
| CSV 导出 | Content-Type text/csv;charset=UTF-8，instances.csv，BOM，2 行 |
| 前端资源 | draft.js=200、query.js=200、start.js 含 draftCreate |
| 全量单测 | Tests run: 201, Failures: 0 |
| 运行日志 ERROR | 0 |
## 26. 第二十四轮（版本管理）

| 用例 | 结果 |
| --- | --- |
| 全新库启动后 leave_flow 版本 | 自动回填 v1（current=true，发布人=系统管理员） |
| 发布 v2 后版本列表 | [(2, current=true), (1, false)] |
| compare 1→2（定义相同） | nodeChanges=0、edgeChanges=0、otherChanges=0 |
| 回滚到 v1 | code=0；流程 status=0（草稿）、versionNo 保持 2 |
| 回滚后再发布 | 生成 v3；列表 [(3,true),(2,false),(1,false)] |
| 表单版本 | 初始 v1；发布 v2；compare 字段/元数据差异（定义相同则为 0）；回滚 v1 code=0 |
| 服务端静态资源 | template.js 含 flowVersions、form.js 含 formVersions、api.js 含封装 |
| 差异对比与在途锁定单测 | FlowVersionApiTest 7 例通过（含在途实例按 v1 结束、新实例按 v2 走 n_hr） |
| 全量单测 | Tests run: 208, Failures: 0 |
| 运行日志 ERROR | 0 |
## 27. 第二十五轮（MySQL 真机验收）

| 用例 | 结果 |
| --- | --- |
| MySQL 8.0.26 容器 3307 + 应用 mysql profile 8081 首次启动 | Started in 4.454s；建表 28 张；演示数据 sys_user=5；版本快照回填 1/1 |
| 5 账号登录 / 菜单 | 通过（工作台 8、管理 12） |
| 发起→待办→同意→消息/抄送 | 通过（TODO/CC/RESULT 未读数正确） |
| 撤回 / 草稿（新建、恢复、带 draftId 提交后清除） | 通过 |
| 流程版本发布 v2 / compare / 回滚 / 再发布 v3 | 通过 |
| 表单版本发布 v2 | 通过 |
| 数据权限（scope=5 保存、scope=3 用户列表过滤、越权 40300、非参与人本部门实例可看） | 通过 |
| 审批查询 / CSV 导出 | 通过（BOM 正确） |
| 催办 / 限频 / URGE 消息 / 轨迹 | 通过 |
| 登录日志 / 操作日志 | total 6 / 21 |
| 重启幂等 | 跳过装载；数据保留；无错误 |
## 28. 第二十六轮（侧边栏分组折叠）

| 用例 | 结果 |
| --- | --- |
| vendor Vue 编译 layout 模板 | render=function，staticRenderFns=2 |
| 模板标记 | menu-group-title / toggleGroup / collapseAll / expandAll / isGroupCollapsed 全部存在 |
| 折叠逻辑 | toggleGroup('4') → collapsed4=true 且写入 localStorage；再点恢复展开 |
| 收起全部 / 展开全部 | collapsedGroups 变为全部 key / 清空 |
| 路由切换自动展开 | 导航到 /user 后仅保留组 1 折叠、组 4 自动展开 |
| 服务端资源 | layout.js 含 toggleGroup（2 处）、menu-group-title；app.css 含 menu-group-title 样式（3 处） |
| 服务 | ping=200，日志 0 ERROR |
## 29. 第二十七轮（折叠蓝线修复）

| 用例 | 结果 |
| --- | --- |
| .menu-group-title:focus | outline: none（鼠标点击不再出现蓝线） |
| .menu-group-title:focus-visible | 仅键盘聚焦时显示淡蓝描边 |
| 服务端 CSS | 含 focus-visible 与 focus{outline:none} 规则 |
| 服务 | ping=200，日志 0 ERROR |

## 30. 第二十八轮（表单字段拖动排序）

| 用例 | 结果 |
| --- | --- |
| form.js 语法 | node --check 通过 |
| 拖动方法 | onFieldDragStart / onFieldDragOver / onFieldDrop / onFieldDragEnd 已添加，drop 时 splice 调整 fields 顺序 |
| 服务端 form.js | 含 onFieldDrop（2 处） |
| 服务端 app.css | 含 .field-card--drag-over 样式 |
| 服务 | ping=200，0 ERROR |

## 31. 第二十九轮（Dockerfile 与工程清理）

| 用例 | 结果 |
| --- | --- |
| Dockerfile 语法静态检查 | `docker build --check .` 通过（exit 0，加载 Dockerfile 成功） |
| 镜像实际构建 | 未完成：本机 Docker Hub 不可达、本地无 maven/eclipse-temurin 基础镜像，无法拉取 |
| H2 演示服务 | 重启后 ping=200，日志 0 ERROR |
| 工程清理 | 已删除根目录开发期日志、临时验证脚本、logs/、tools/、空 backend/、旧 data/；scripts/ 仅保留 4 个演示/压测脚本；新增 .dockerignore 与 .gitignore |

## 32. 第三十轮（开放应用编辑/启用）

| 用例 | 结果 |
| --- | --- |
| 新建测试应用 | code=0 |
| PUT /open-apps/{id} 修改名称/回调地址/备注 | code=0，列表回读为新值 |
| 停用后列表 status | 0 |
| 启用后列表 status | 1 |
| 非法 callbackUrl（ftp://） | 40001 callbackUrl 必须以 http:// 或 https:// 开头 |
| 服务端 openapp.js | 含 submitEdit（2 处）与 openAppEnable |
| 全量单测 | Tests run: 213, Failures: 0 |
| 服务 | ping=200，测试应用已清理 |

## 33. 第三十一轮（OpenAPI 发起人字段）

| 用例 | 结果 |
| --- | --- |
| initiatorId=1004 | 实例发起人=王芳、部门=技术部，首节点待办落到张雷（DEPT_LEADER 按发起人部门解析） |
| initiatorUsername=zhang.lei | 实例发起人=张雷 |
| 不传发起人 | 回退默认 admin（兼容老调用） |
| initiatorId=999999 | 40001 发起人不存在或已停用：999999 |
| id 与 username 冲突 | 40001 initiatorId 与 initiatorUsername 指向不同用户 |
| initiatorId 非数字 | 40001 initiatorId 必须为数字用户ID |
| 全量单测 | Tests run: 220, Failures: 0 |
| 文档/脚本 | docs/open-api.md 已补字段说明；scripts/open-client.py 支持 --initiator-id / --initiator-username |
| 服务 | ping=200，测试数据已清理 |

## 6. 未实跑项（如实标注）

1. **浏览器端人工走查**：宿主沙箱限制 headless Chrome/Edge 启动（mojo 命名管道拒绝访问），未做真实浏览器 Console/Network 检查；替代验证为静态资源 200 + 全部 JS 通过 node --check + vendor Vue 编译器对 7 个组件模板编译通过。
2. **MySQL 真实库**：本机无 MySQL 客户端与服务，application-mysql.yml 仅做 profile 加载烟测（用 H2 覆盖数据源），MySQL 版 schema.sql / data.sql 未在真实库执行。
3. **并发与压测**：未做 500 并发压测，仅验证单请求链路与任务状态条件更新（WHERE task_status=0）。
4. **跨角色并联调**：前后端未在同一浏览器会话内做完整点击流验证，仅验证接口契约字段一致。
