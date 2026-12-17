-- 审批中心 V1 演示数据（PLAN 2.5），由 com.ac.common.init.DataInitializer 幂等装载：
-- 仅当 sys_user 行数为 0 时执行本脚本，二次启动自动跳过，不会重复插入。
-- 口令摘要由 com.ac.common.util.PasswordCli 生成：
--   hex(PBKDF2-HMAC-SHA256(password UTF-8, hexToBytes(salt), 10000 轮, 256 bit))
--   salt 固定为 32 位十六进制随机串，便于复现；用法见 PLAN 2.5。

-- 3 个部门：1 集团总部、2 技术部、3 人事部
INSERT INTO sys_dept (id, parent_id, dept_code, dept_name, leader_id, sort_no, status, created_by, updated_by) VALUES
(1, 0, 'HQ', '集团总部', 1001, 1, 1, 1001, 1001),
(2, 1, 'TECH', '技术部', 1002, 2, 1, 1001, 1001),
(3, 1, 'HR', '人事部', 1003, 3, 1, 1001, 1001);

-- 5 个用户：admin/Admin@123，其余 Test@123
INSERT INTO sys_user (id, username, password, salt, real_name, user_no, dept_id, phone, email, leader_id, status, remark, created_by, updated_by) VALUES
(1001, 'admin', 'feb88cc3d6b35a8f7f3e3402bc63ed534ddc277215ab8dfd065bfb81b45048a5', 'a1b2c3d4e5f60718293a4b5c6d7e8f90', '系统管理员', '0001', 1, NULL, NULL, NULL, 1, NULL, 1001, 1001),
(1002, 'zhang.lei', 'c97d9782983bc1cddfc2c0c77f54a109bd20a050f1dbc1698607e88f920156c8', 'b1c2d3e4f5061728394a5b6c7d8e9f01', '张雷', '0002', 2, NULL, NULL, 1001, 1, NULL, 1001, 1001),
(1003, 'li.na', 'a7442545040cf1f860684d75a74b04b7573d76f1e1ebc8c886ce3aac8efd8436', 'c1d2e3f405162738495a6b7c8d9e0f12', '李娜', '0003', 3, NULL, NULL, 1001, 1, NULL, 1001, 1001),
(1004, 'wang.fang', '6adf2b8ca3c6d31137447ab714461e2924d197d29d696356d55a030f58c2dcf4', 'd1e2f30415263748596a7b8c9d0e1f23', '王芳', '0004', 2, NULL, NULL, 1002, 1, NULL, 1001, 1001),
(1005, 'zhao.min', '0c87d414d683bfe45f1c08c78fe9e735f89d31242f63a725ad551fddbe6c9095', 'e1f2031425364758697a8b9c0d1e2f34', '赵敏', '0005', 3, NULL, NULL, 1003, 1, NULL, 1001, 1001);

-- 3 个角色
INSERT INTO sys_role (id, role_code, role_name, data_scope, sort_no, status, remark, created_by, updated_by) VALUES
(1, 'ADMIN', '超级管理员', 1, 1, 1, '系统内置超级管理员', 1001, 1001),
(2, 'FLOW_ADMIN', '流程管理员', 3, 2, 1, '可维护表单与流程模型', 1001, 1001),
(3, 'EMPLOYEE', '普通员工', 4, 3, 1, '仅可发起与处理自己的审批', 1001, 1001);

-- 5 条用户角色关联
INSERT INTO sys_user_role (id, user_id, role_id, created_by, updated_by) VALUES
(1, 1001, 1, 1001, 1001),
(2, 1002, 3, 1001, 1001),
(3, 1003, 3, 1001, 1001),
(4, 1004, 3, 1001, 1001),
(5, 1005, 3, 1001, 1001);

-- 44 条菜单与按钮权限（25-30 为角色/菜单/字典管理页面及维护按钮；31-39 为侧边栏路由补全：已办/发起审批/抄送我的/我的委托/表单管理/部门管理/统计报表/开放应用/部门维护；40 为消息中心；41 为自定义回调节点日志；42 为操作日志；43 为我的草稿；44 为审批查询）
INSERT INTO sys_menu (id, parent_id, menu_name, menu_type, path, perm, icon, sort_no, visible, status, created_by, updated_by) VALUES
(1, 0, '工作台', 'M', '/', NULL, 'el-icon-s-home', 1, 1, 1, 1001, 1001),
(2, 1, '待办', 'C', '/todo', 'apv:task:list', 'el-icon-s-order', 1, 1, 1, 1001, 1001),
(3, 1, '我发起的', 'C', '/mine', 'apv:instance:list', 'el-icon-document', 2, 1, 1, 1001, 1001),
(4, 0, '管理', 'M', '/admin', NULL, 'el-icon-setting', 2, 1, 1, 1001, 1001),
(5, 4, '模板管理', 'C', '/template', 'flow:model:list', 'el-icon-s-grid', 1, 1, 1, 1001, 1001),
(6, 4, '用户管理', 'C', '/user', 'system:user:list', 'el-icon-user', 2, 1, 1, 1001, 1001),
(7, 6, '新增用户', 'F', NULL, 'system:user:add', NULL, 1, 1, 1, 1001, 1001),
(8, 6, '编辑用户', 'F', NULL, 'system:user:edit', NULL, 2, 1, 1, 1001, 1001),
(9, 6, '删除用户', 'F', NULL, 'system:user:remove', NULL, 3, 1, 1, 1001, 1001),
(10, 5, '新增表单', 'F', NULL, 'form:def:add', NULL, 1, 1, 1, 1001, 1001),
(11, 5, '编辑表单', 'F', NULL, 'form:def:edit', NULL, 2, 1, 1, 1001, 1001),
(12, 5, '发布表单', 'F', NULL, 'form:def:publish', NULL, 3, 1, 1, 1001, 1001),
(13, 5, '新增流程', 'F', NULL, 'flow:model:add', NULL, 4, 1, 1, 1001, 1001),
(14, 5, '编辑流程', 'F', NULL, 'flow:model:edit', NULL, 5, 1, 1, 1001, 1001),
(15, 5, '发布流程', 'F', NULL, 'flow:model:publish', NULL, 6, 1, 1, 1001, 1001),
(16, 2, '发起审批', 'F', NULL, 'apv:instance:add', NULL, 1, 1, 1, 1001, 1001),
(17, 2, '审批任务', 'F', NULL, 'apv:task:approve', NULL, 2, 1, 1, 1001, 1001),
(18, 3, '撤回', 'F', NULL, 'apv:instance:withdraw', NULL, 1, 1, 1, 1001, 1001),
(19, 6, '部门查询', 'F', NULL, 'system:dept:list', NULL, 4, 1, 1, 1001, 1001),
(20, 6, '角色查询', 'F', NULL, 'system:role:list', NULL, 5, 1, 1, 1001, 1001),
(21, 6, '菜单查询', 'F', NULL, 'system:menu:list', NULL, 6, 1, 1, 1001, 1001),
(22, 5, '表单查询', 'F', NULL, 'form:def:list', NULL, 7, 1, 1, 1001, 1001),
(23, 4, '终止实例', 'F', NULL, 'apv:instance:terminate', NULL, 3, 1, 1, 1001, 1001),
  (24, 6, '部门维护', 'F', NULL, 'system:dept:edit', NULL, 7, 1, 1, 1001, 1001),
  -- 系统管理三域（角色 / 菜单 / 字典）：页面挂在「管理」目录(4)下，维护按钮挂在各自页面下
  (25, 4, '角色管理', 'C', '/role', 'system:role:list', 'el-icon-s-custom', 8, 1, 1, 1001, 1001),
  (26, 4, '菜单管理', 'C', '/menu', 'system:menu:list', 'el-icon-menu', 9, 1, 1, 1001, 1001),
  (27, 4, '字典管理', 'C', '/dict', 'system:dict:list', 'el-icon-notebook-2', 10, 1, 1, 1001, 1001),
  (28, 25, '角色维护', 'F', NULL, 'system:role:edit', NULL, 1, 1, 1, 1001, 1001),
  (29, 26, '菜单维护', 'F', NULL, 'system:menu:edit', NULL, 1, 1, 1, 1001, 1001),
  (30, 27, '字典维护', 'F', NULL, 'system:dict:edit', NULL, 1, 1, 1, 1001, 1001),
  -- 侧边栏路由补全（31-39）：工作台下补 已办/发起审批/抄送我的/我的委托；管理下补 表单管理/部门管理/统计报表/开放应用/部门维护
  (31, 1, '已办', 'C', '/done', 'apv:task:list', 'el-icon-finished', 3, 1, 1, 1001, 1001),
  (32, 1, '发起审批', 'C', '/start', 'apv:instance:add', 'el-icon-circle-plus-outline', 4, 1, 1, 1001, 1001),
  (33, 1, '抄送我的', 'C', '/cc', 'apv:instance:list', 'el-icon-message', 5, 1, 1, 1001, 1001),
  (34, 1, '我的委托', 'C', '/delegate', NULL, 'el-icon-share', 6, 1, 1, 1001, 1001),
  (35, 4, '表单管理', 'C', '/form', 'form:def:list', 'el-icon-document', 3, 1, 1, 1001, 1001),
  (36, 4, '部门管理', 'C', '/dept', 'system:dept:list', 'el-icon-office-building', 4, 1, 1, 1001, 1001),
  (37, 4, '统计报表', 'C', '/report', 'report:view', 'el-icon-s-data', 5, 1, 1, 1001, 1001),
  (38, 4, '开放应用', 'C', '/openapp', 'system:user:list', 'el-icon-connection', 6, 1, 1, 1001, 1001),
  (39, 4, '部门维护', 'F', NULL, 'system:dept:edit', NULL, 7, 1, 1, 1001, 1001),
  -- 消息中心（40）：工作台下的站内信页面，挂在「工作台」目录(1)下，三个角色均可见
  (40, 1, '消息中心', 'C', '/message', NULL, 'el-icon-bell', 7, 1, 1, 1001, 1001),
  -- 回调日志（41）：管理目录(4)下的自定义回调节点日志页面（sort_no=11，紧随字典管理之后；仅 ADMIN 授权）
  -- 操作日志（42）：管理目录(4)下的操作日志/登录日志页面（sort_no=12，紧随回调日志之后；仅 ADMIN 授权）
  (41, 4, '回调日志', 'C', '/callback-log', 'system:user:list', 'el-icon-connection', 11, 1, 1, 1001, 1001),
  (42, 4, '操作日志', 'C', '/log', 'system:user:list', 'el-icon-document', 12, 1, 1, 1001, 1001),
  -- 我的草稿（43）：工作台下的草稿列表页面（sort_no=8，紧随消息中心之后；三个角色均可见；接口仅需登录）
  -- 审批查询（44）：管理目录(4)下的全量审批查询/导出页面（sort_no=13，紧随操作日志之后；仅 ADMIN 授权）
  (43, 1, '我的草稿', 'C', '/draft', NULL, 'el-icon-edit-outline', 8, 1, 1, 1001, 1001),
  (44, 4, '审批查询', 'C', '/query', 'system:user:list', 'el-icon-search', 13, 1, 1, 1001, 1001);

-- 78 条角色菜单关联：ADMIN 44 条（全量，含回调日志 41、操作日志 42、我的草稿 43、审批查询 44）；FLOW_ADMIN 21 条（工作台 6 页面 + 模板/表单/部门/统计报表 + 消息中心；不含 25-27 与 38 开放应用）；EMPLOYEE 11 条（待办/我发起的/已办/发起审批/抄送我的/我的委托/消息中心）
INSERT INTO sys_role_menu (id, role_id, menu_id, created_by, updated_by) VALUES
(5001, 1, 1, 1001, 1001),
(5002, 1, 2, 1001, 1001),
(5003, 1, 3, 1001, 1001),
(5004, 1, 4, 1001, 1001),
(5005, 1, 5, 1001, 1001),
(5006, 1, 6, 1001, 1001),
(5007, 1, 7, 1001, 1001),
(5008, 1, 8, 1001, 1001),
(5009, 1, 9, 1001, 1001),
(5010, 1, 10, 1001, 1001),
(5011, 1, 11, 1001, 1001),
(5012, 1, 12, 1001, 1001),
(5013, 1, 13, 1001, 1001),
(5014, 1, 14, 1001, 1001),
(5015, 1, 15, 1001, 1001),
(5016, 1, 16, 1001, 1001),
(5017, 1, 17, 1001, 1001),
(5018, 1, 18, 1001, 1001),
(5019, 1, 19, 1001, 1001),
(5020, 1, 20, 1001, 1001),
(5021, 1, 21, 1001, 1001),
(5022, 1, 22, 1001, 1001),
(5023, 1, 23, 1001, 1001),
(5024, 2, 1, 1001, 1001),
(5025, 2, 2, 1001, 1001),
(5026, 2, 3, 1001, 1001),
(5027, 2, 4, 1001, 1001),
(5028, 2, 5, 1001, 1001),
(5029, 2, 10, 1001, 1001),
(5030, 2, 11, 1001, 1001),
(5031, 2, 12, 1001, 1001),
(5032, 2, 13, 1001, 1001),
(5033, 2, 14, 1001, 1001),
(5034, 2, 15, 1001, 1001),
(5035, 2, 22, 1001, 1001),
(5036, 3, 1, 1001, 1001),
(5037, 3, 2, 1001, 1001),
(5038, 3, 3, 1001, 1001),
(5039, 3, 16, 1001, 1001),
(5040, 3, 17, 1001, 1001),
(5041, 3, 18, 1001, 1001),
  (5042, 2, 24, 1001, 1001),
  (5043, 1, 24, 1001, 1001),
  (5044, 1, 25, 1001, 1001),
  (5045, 1, 26, 1001, 1001),
  (5046, 1, 27, 1001, 1001),
  (5047, 1, 28, 1001, 1001),
  (5048, 1, 29, 1001, 1001),
  (5049, 1, 30, 1001, 1001),
  (5050, 1, 31, 1001, 1001),
  (5051, 1, 32, 1001, 1001),
  (5052, 1, 33, 1001, 1001),
  (5053, 1, 34, 1001, 1001),
  (5054, 1, 35, 1001, 1001),
  (5055, 1, 36, 1001, 1001),
  (5056, 1, 37, 1001, 1001),
  (5057, 1, 38, 1001, 1001),
  (5058, 1, 39, 1001, 1001),
  -- FLOW_ADMIN(2)：31-37 共 7 条（不含 38 开放应用：需要 system:user:list；不含 25-27 系统管理）
  (5059, 2, 31, 1001, 1001),
  (5060, 2, 32, 1001, 1001),
  (5061, 2, 33, 1001, 1001),
  (5062, 2, 34, 1001, 1001),
  (5063, 2, 35, 1001, 1001),
  (5064, 2, 36, 1001, 1001),
  (5065, 2, 37, 1001, 1001),
  -- EMPLOYEE(3)：31-34 共 4 条（保持普通员工可见 待办/已办/发起审批/我发起的/抄送我的/我的委托）
  (5066, 3, 31, 1001, 1001),
  (5067, 3, 32, 1001, 1001),
  (5068, 3, 33, 1001, 1001),
  (5069, 3, 34, 1001, 1001),
  -- 消息中心（40）：ADMIN / FLOW_ADMIN / EMPLOYEE 三个角色均可见
  (5070, 1, 40, 1001, 1001),
  (5071, 2, 40, 1001, 1001),
  (5072, 3, 40, 1001, 1001),
  -- 回调日志（41）：仅 ADMIN 可见（老库由 DataInitializer.ensureRouterMenuSeed 回填同一行）
  (5073, 1, 41, 1001, 1001),
  -- 操作日志（42）：仅 ADMIN 可见（老库由 DataInitializer.ensureRouterMenuSeed 回填同一行）
  (5074, 1, 42, 1001, 1001),
  -- 我的草稿（43）：ADMIN / FLOW_ADMIN / EMPLOYEE 三个角色均可见（老库由 DataInitializer.ensureRouterMenuSeed 回填同一行）
  (5075, 1, 43, 1001, 1001),
  (5076, 2, 43, 1001, 1001),
  (5077, 3, 43, 1001, 1001),
  -- 审批查询（44）：仅 ADMIN 可见（老库由 DataInitializer.ensureRouterMenuSeed 回填同一行）
  (5078, 1, 44, 1001, 1001);

-- 8 条字典：leave_type 4 条 + flow_category 4 条
INSERT INTO sys_dict (id, dict_type, dict_code, dict_label, sort_no, tag_type, status, created_by, updated_by) VALUES
(1, 'leave_type', 'personal', '事假', 1, NULL, 1, 1001, 1001),
(2, 'leave_type', 'annual', '年假', 2, NULL, 1, 1001, 1001),
(3, 'leave_type', 'sick', '病假', 3, NULL, 1, 1001, 1001),
(4, 'leave_type', 'compensatory', '调休', 4, NULL, 1, 1001, 1001),
(5, 'flow_category', 'hr', '人事', 1, NULL, 1, 1001, 1001),
(6, 'flow_category', 'finance', '财务', 2, NULL, 1, 1001, 1001),
(7, 'flow_category', 'purchase', '采购', 3, NULL, 1, 1001, 1001),
(8, 'flow_category', 'admin', '行政', 4, NULL, 1, 1001, 1001);

-- 1 张已发布表单：leave_form 请假申请（schema 见 PLAN 3.5）
INSERT INTO form_def (id, form_code, form_name, version_no, status, schema_json, remark, created_by, updated_by) VALUES
(3001, 'leave_form', '请假申请', 1, 1, '{
  "version": 1,
  "cols": 2,
  "fields": [
    { "fieldKey": "leaveType", "label": "请假类型", "widget": "select", "required": true,
      "readonly": false, "hidden": false, "placeholder": "请选择", "defaultValue": "",
      "dictType": "leave_type", "options": [], "span": 12, "rules": { "maxLength": 50 } },
    { "fieldKey": "startDate", "label": "开始日期", "widget": "date", "required": true,
      "span": 12, "rules": {} },
    { "fieldKey": "endDate", "label": "结束日期", "widget": "date", "required": true,
      "span": 12, "rules": {} },
    { "fieldKey": "days", "label": "请假天数", "widget": "number", "required": true,
      "span": 12, "rules": { "min": 0.5, "max": 365, "precision": 1 } },
    { "fieldKey": "reason", "label": "请假事由", "widget": "textarea", "required": true,
      "span": 24, "rules": { "maxLength": 500 } }
  ]
}', '演示表单', 1001, 1001);

-- 1 条已发布流程：leave_flow 请假审批（DSL 见 PLAN 5.2）
INSERT INTO flow_model (id, flow_code, flow_name, category, form_code, version_no, status, allow_withdraw, node_json, remark, created_by, updated_by) VALUES
(4001, 'leave_flow', '请假审批', '人事', 'leave_form', 1, 1, 1, '{
  "flowCode": "leave_flow",
  "startNode": "n_start",
  "nodes": [
    { "nodeCode": "n_start", "nodeType": "start", "nodeName": "开始" },
    { "nodeCode": "n_leader", "nodeType": "approval", "nodeName": "直属主管审批",
      "approverRule": { "ruleType": "DEPT_LEADER", "values": [] },
      "signMode": "ANY", "allowReturn": true, "dueHours": 24 },
    { "nodeCode": "n_cond", "nodeType": "condition", "nodeName": "请假天数判断" },
    { "nodeCode": "n_hr", "nodeType": "approval", "nodeName": "人事审批",
      "approverRule": { "ruleType": "USER", "values": ["1003"] },
      "signMode": "ANY", "allowReturn": true, "dueHours": 24 },
    { "nodeCode": "n_end", "nodeType": "end", "nodeName": "结束" }
  ],
  "edges": [
    { "edgeType": "normal", "from": "n_start", "to": "n_leader", "priority": 1, "logic": "AND", "expressions": [] },
    { "edgeType": "normal", "from": "n_leader", "to": "n_cond", "priority": 1, "logic": "AND", "expressions": [] },
    { "edgeType": "condition", "from": "n_cond", "to": "n_hr", "priority": 1, "logic": "AND",
      "expressions": [ { "field": "days", "operator": "GE", "value": 3 } ] },
    { "edgeType": "default", "from": "n_cond", "to": "n_end", "priority": 99, "logic": "AND", "expressions": [] },
    { "edgeType": "normal", "from": "n_hr", "to": "n_end", "priority": 1, "logic": "AND", "expressions": [] }
  ]
}', '演示流程', 1001, 1001);
