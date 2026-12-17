-- 审批中心 V1 建表脚本（H2 1.4.195，MODE=MySQL）
-- 本文件是 db/mysql/schema.sql 按 PLAN 2.4 规则 H1-H8 的机械转换，禁止手工改结构：
--   H1 表尾 ENGINE/CHARSET/COMMENT 整段删除
--   H2 列级 COMMENT 删除（注释只保留在 MySQL 版）
--   H3 MEDIUMTEXT -> CLOB
--   H4 DATETIME   -> TIMESTAMP
--   H5 表内 UNIQUE KEY -> CONSTRAINT uk UNIQUE (...)
--   H6 表内 KEY -> 独立语句 CREATE INDEX IF NOT EXISTS
--   H7 无反引号
--   H8 无 AUTO_INCREMENT / UNSIGNED / ON UPDATE CURRENT_TIMESTAMP
-- 表数 25（含 V1.3 新增 open_app / open_callback_log / open_instance、V1.4 新增 msg_notice、P1 新增 sys_log_login / sys_log_oper）、列数、唯一约束名、索引名与 MySQL 版一一对应。

-- ============ 组织与权限 ============
CREATE TABLE IF NOT EXISTS sys_user (
  id           BIGINT       NOT NULL,
  username     VARCHAR(50)  NOT NULL,
  password     VARCHAR(128) NOT NULL,
  salt         VARCHAR(32)  NOT NULL,
  real_name    VARCHAR(50)  NOT NULL,
  user_no      VARCHAR(50)  NULL,
  dept_id      BIGINT       NULL,
  phone        VARCHAR(20)  NULL,
  email        VARCHAR(100) NULL,
  leader_id    BIGINT       NULL,
  status       TINYINT      NOT NULL DEFAULT 1,
  remark       VARCHAR(255) NULL,
  created_by   BIGINT       NULL,
  created_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by   BIGINT       NULL,
  updated_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT      NOT NULL DEFAULT 0,
  version_no   INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  CONSTRAINT uk_sys_user_username UNIQUE (username)
);
CREATE INDEX IF NOT EXISTS idx_sys_user_dept ON sys_user (dept_id);

CREATE TABLE IF NOT EXISTS sys_dept (
  id           BIGINT       NOT NULL,
  parent_id    BIGINT       NOT NULL DEFAULT 0,
  dept_code    VARCHAR(50)  NOT NULL,
  dept_name    VARCHAR(100) NOT NULL,
  leader_id    BIGINT       NULL,
  sort_no      INT          NOT NULL DEFAULT 0,
  status       TINYINT      NOT NULL DEFAULT 1,
  remark       VARCHAR(500) NULL,
  created_by   BIGINT       NULL,
  created_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by   BIGINT       NULL,
  updated_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT      NOT NULL DEFAULT 0,
  version_no   INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  CONSTRAINT uk_sys_dept_code UNIQUE (dept_code)
);
CREATE INDEX IF NOT EXISTS idx_sys_dept_parent ON sys_dept (parent_id);

CREATE TABLE IF NOT EXISTS sys_role (
  id           BIGINT       NOT NULL,
  role_code    VARCHAR(50)  NOT NULL,
  role_name    VARCHAR(50)  NOT NULL,
  data_scope   TINYINT      NOT NULL DEFAULT 4,
  sort_no      INT          NOT NULL DEFAULT 0,
  status       TINYINT      NOT NULL DEFAULT 1,
  remark       VARCHAR(255) NULL,
  created_by   BIGINT       NULL,
  created_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by   BIGINT       NULL,
  updated_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT      NOT NULL DEFAULT 0,
  version_no   INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  CONSTRAINT uk_sys_role_code UNIQUE (role_code)
);

CREATE TABLE IF NOT EXISTS sys_user_role (
  id           BIGINT NOT NULL,
  user_id      BIGINT NOT NULL,
  role_id      BIGINT NOT NULL,
  created_by   BIGINT NULL,
  created_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by   BIGINT NULL,
  updated_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT NOT NULL DEFAULT 0,
  version_no   INT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  CONSTRAINT uk_sys_user_role UNIQUE (user_id, role_id)
);
CREATE INDEX IF NOT EXISTS idx_sys_user_role_role ON sys_user_role (role_id);

CREATE TABLE IF NOT EXISTS sys_menu (
  id           BIGINT       NOT NULL,
  parent_id    BIGINT       NOT NULL DEFAULT 0,
  menu_name    VARCHAR(50)  NOT NULL,
  menu_type    CHAR(1)      NOT NULL,
  path         VARCHAR(200) NULL,
  perm         VARCHAR(100) NULL,
  icon         VARCHAR(50)  NULL,
  sort_no      INT          NOT NULL DEFAULT 0,
  visible      TINYINT      NOT NULL DEFAULT 1,
  status       TINYINT      NOT NULL DEFAULT 1,
  created_by   BIGINT       NULL,
  created_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by   BIGINT       NULL,
  updated_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT      NOT NULL DEFAULT 0,
  version_no   INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS idx_sys_menu_parent ON sys_menu (parent_id);

CREATE TABLE IF NOT EXISTS sys_role_menu (
  id           BIGINT NOT NULL,
  role_id      BIGINT NOT NULL,
  menu_id      BIGINT NOT NULL,
  created_by   BIGINT NULL,
  created_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by   BIGINT NULL,
  updated_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT NOT NULL DEFAULT 0,
  version_no   INT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  CONSTRAINT uk_sys_role_menu UNIQUE (role_id, menu_id)
);
CREATE INDEX IF NOT EXISTS idx_sys_role_menu_menu ON sys_role_menu (menu_id);

-- 角色自定义数据范围部门关联（需求 9.2，data_scope=5 自定义）：唯一键不含 deleted，逻辑删除的行仍占位
CREATE TABLE IF NOT EXISTS sys_role_dept (
  id           BIGINT NOT NULL,
  role_id      BIGINT NOT NULL,
  dept_id      BIGINT NOT NULL,
  created_by   BIGINT NULL,
  created_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by   BIGINT NULL,
  updated_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT NOT NULL DEFAULT 0,
  version_no   INT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  CONSTRAINT uk_sys_role_dept UNIQUE (role_id, dept_id)
);
CREATE INDEX IF NOT EXISTS idx_sys_role_dept_role ON sys_role_dept (role_id);

CREATE TABLE IF NOT EXISTS sys_dict (
  id           BIGINT       NOT NULL,
  dict_type    VARCHAR(50)  NOT NULL,
  dict_code    VARCHAR(50)  NOT NULL,
  dict_label   VARCHAR(100) NOT NULL,
  sort_no      INT          NOT NULL DEFAULT 0,
  tag_type     VARCHAR(20)  NULL,
  status       TINYINT      NOT NULL DEFAULT 1,
  created_by   BIGINT       NULL,
  created_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by   BIGINT       NULL,
  updated_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT      NOT NULL DEFAULT 0,
  version_no   INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  CONSTRAINT uk_sys_dict UNIQUE (dict_type, dict_code)
);


-- ============ 附件（V1.2 新增，附件接入真实文件上传；与 MySQL 版同名表结构一一对应）============
CREATE TABLE IF NOT EXISTS sys_file (
  id            BIGINT       NOT NULL,
  file_name     VARCHAR(128) NOT NULL,
  original_name VARCHAR(255) NOT NULL,
  content_type  VARCHAR(128) NOT NULL,
  file_size     BIGINT       NOT NULL,
  storage_path  VARCHAR(255) NOT NULL,
  md5           VARCHAR(32)  NOT NULL,
  uploader_id   BIGINT       NOT NULL,
  uploader_name VARCHAR(50)  NOT NULL,
  created_by    BIGINT       NULL,
  created_time  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by    BIGINT       NULL,
  updated_time  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted       TINYINT      NOT NULL DEFAULT 0,
  version_no    INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS idx_sys_file_uploader ON sys_file (uploader_id);

-- ============ 表单与流程定义 ============
CREATE TABLE IF NOT EXISTS form_def (
  id           BIGINT       NOT NULL,
  form_code    VARCHAR(50)  NOT NULL,
  form_name    VARCHAR(100) NOT NULL,
  version_no   INT          NOT NULL DEFAULT 1,
  status       TINYINT      NOT NULL DEFAULT 0,
  schema_json  CLOB         NOT NULL,
  remark       VARCHAR(255) NULL,
  created_by   BIGINT       NULL,
  created_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by   BIGINT       NULL,
  updated_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT      NOT NULL DEFAULT 0,
  version_no_row INT        NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  CONSTRAINT uk_form_def_code UNIQUE (form_code)
);

CREATE TABLE IF NOT EXISTS flow_model (
  id             BIGINT       NOT NULL,
  flow_code      VARCHAR(50)  NOT NULL,
  flow_name      VARCHAR(100) NOT NULL,
  category       VARCHAR(50)  NULL,
  form_code      VARCHAR(50)  NOT NULL,
  version_no     INT          NOT NULL DEFAULT 1,
  status         TINYINT      NOT NULL DEFAULT 0,
  allow_withdraw TINYINT      NOT NULL DEFAULT 1,
  node_json      CLOB         NOT NULL,
  remark         VARCHAR(255) NULL,
  created_by     BIGINT       NULL,
  created_time   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by     BIGINT       NULL,
  updated_time   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted        TINYINT      NOT NULL DEFAULT 0,
  version_no_row INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  CONSTRAINT uk_flow_model_code UNIQUE (flow_code)
);
CREATE INDEX IF NOT EXISTS idx_flow_model_form ON flow_model (form_code);

-- ============ 版本快照（只增不删；version_no 是业务版本号，非乐观锁列，故快照表不设 version_no_row） ============
CREATE TABLE IF NOT EXISTS flow_model_version (
  id                BIGINT       NOT NULL,
  flow_code         VARCHAR(50)  NOT NULL,
  version_no        INT          NOT NULL,
  flow_name         VARCHAR(100) NOT NULL,
  category          VARCHAR(50)  NULL,
  form_code         VARCHAR(50)  NOT NULL,
  node_json         CLOB         NOT NULL,
  remark            VARCHAR(500) NULL,
  published_by      BIGINT       NULL,
  published_by_name VARCHAR(50)  NULL,
  publish_time      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  created_by        BIGINT       NULL,
  created_time      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by        BIGINT       NULL,
  updated_time      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted           TINYINT      NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  CONSTRAINT uk_flow_model_version UNIQUE (flow_code, version_no)
);
CREATE INDEX IF NOT EXISTS idx_flow_model_version_time ON flow_model_version (flow_code, publish_time);

CREATE TABLE IF NOT EXISTS form_def_version (
  id                BIGINT       NOT NULL,
  form_id           BIGINT       NOT NULL,
  form_code         VARCHAR(50)  NOT NULL,
  form_name         VARCHAR(100) NOT NULL,
  version_no        INT          NOT NULL,
  schema_json       CLOB         NOT NULL,
  remark            VARCHAR(500) NULL,
  published_by      BIGINT       NULL,
  published_by_name VARCHAR(50)  NULL,
  publish_time      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  created_by        BIGINT       NULL,
  created_time      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by        BIGINT       NULL,
  updated_time      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted           TINYINT      NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  CONSTRAINT uk_form_def_version UNIQUE (form_id, version_no)
);
CREATE INDEX IF NOT EXISTS idx_form_def_version_time ON form_def_version (form_id, publish_time);

-- ============ 流程运行 ============
CREATE TABLE IF NOT EXISTS flow_instance (
  id               BIGINT       NOT NULL,
  instance_no      VARCHAR(40)  NOT NULL,
  flow_code        VARCHAR(50)  NOT NULL,
  flow_name        VARCHAR(100) NOT NULL,
  flow_version     INT          NOT NULL,
  form_code        VARCHAR(50)  NOT NULL,
  form_version     INT          NOT NULL,
  title            VARCHAR(200) NOT NULL,
  form_data_json   CLOB         NOT NULL,
  form_schema_json CLOB         NOT NULL,
  -- SELF_SELECT 节点的审批人选择快照 {"<nodeCode>":["<userId>"]}；无则为 NULL
  approver_selections_json VARCHAR(4000) NULL,
  initiator_id     BIGINT       NOT NULL,
  initiator_name   VARCHAR(50)  NOT NULL,
  dept_id          BIGINT       NULL,
  dept_name        VARCHAR(100) NULL,
  current_node_code VARCHAR(50) NULL,
  current_node_name VARCHAR(100) NULL,
  status           TINYINT      NOT NULL DEFAULT 1,
  start_time       TIMESTAMP    NULL,
  end_time         TIMESTAMP    NULL,
  duration_seconds INT          NULL,
  created_by       BIGINT       NULL,
  created_time     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by       BIGINT       NULL,
  updated_time     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted          TINYINT      NOT NULL DEFAULT 0,
  version_no       INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  CONSTRAINT uk_flow_instance_no UNIQUE (instance_no)
);
CREATE INDEX IF NOT EXISTS idx_flow_instance_initiator ON flow_instance (initiator_id, status);
CREATE INDEX IF NOT EXISTS idx_flow_instance_status ON flow_instance (status);
-- P0-1：我发起的列表 (initiator_id + start_time DESC + id DESC) 覆盖过滤与排序，免 filesort
CREATE INDEX IF NOT EXISTS idx_flow_instance_initiator_start ON flow_instance (initiator_id, start_time DESC, id DESC);

CREATE TABLE IF NOT EXISTS flow_task (
  id             BIGINT       NOT NULL,
  instance_id    BIGINT       NOT NULL,
  instance_no    VARCHAR(40)  NOT NULL,
  node_code      VARCHAR(50)  NOT NULL,
  node_name      VARCHAR(100) NOT NULL,
  node_type      VARCHAR(20)  NOT NULL,
  task_status    TINYINT      NOT NULL DEFAULT 0,
  assignee_id    BIGINT       NOT NULL,
  assignee_name  VARCHAR(50)  NOT NULL,
  sign_mode      VARCHAR(10)  NOT NULL DEFAULT 'ANY',
  sort_no        INT          NOT NULL DEFAULT 1,
  source_type    TINYINT      NOT NULL DEFAULT 0,
  source_task_id BIGINT       NULL,
  -- 委托任务的原处理人（source_type=3 DELEGATE 时非空；实际处理人 assignee_id 为受托人）
  original_assignee_id   BIGINT      NULL,
  original_assignee_name VARCHAR(50) NULL,
  -- 加签形态：NULL 非加签 / BEFORE 前加签 / AFTER 后加签
  sign_type      VARCHAR(10)  NULL,
  opinion        VARCHAR(500) NULL,
  create_time    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  handle_time    TIMESTAMP    NULL,
  due_time       TIMESTAMP    NULL,
  timeout_flag   TINYINT      NOT NULL DEFAULT 0,
  created_by     BIGINT       NULL,
  created_time   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by     BIGINT       NULL,
  updated_time   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted        TINYINT      NOT NULL DEFAULT 0,
  version_no     INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS idx_flow_task_todo ON flow_task (assignee_id, task_status, create_time);
CREATE INDEX IF NOT EXISTS idx_flow_task_instance ON flow_task (instance_id, node_code);
-- P0-1：待办只取待处理态，附带 instance_id 供连表/计数走覆盖索引
CREATE INDEX IF NOT EXISTS idx_flow_task_assignee_status ON flow_task (assignee_id, task_status, instance_id);
-- P0-1：按实例定位任务（approve/returnableNodes/invalidate 等）
CREATE INDEX IF NOT EXISTS idx_flow_task_instance_id ON flow_task (instance_id);
-- 需求 4.6.5：超时扫描（task_status=0 AND due_time < now）走该索引
CREATE INDEX IF NOT EXISTS idx_flow_task_timeout ON flow_task (task_status, due_time);

CREATE TABLE IF NOT EXISTS flow_record (
  id               BIGINT       NOT NULL,
  instance_id      BIGINT       NOT NULL,
  task_id          BIGINT       NULL,
  node_code        VARCHAR(50)  NULL,
  node_name        VARCHAR(100) NULL,
  action           VARCHAR(20)  NOT NULL,
  operator_id      BIGINT       NOT NULL,
  operator_name    VARCHAR(50)  NOT NULL,
  opinion          VARCHAR(500) NULL,
  target_node_code VARCHAR(50)  NULL,
  client_type      VARCHAR(20)  NULL DEFAULT 'WEB',
  ip               VARCHAR(50)  NULL,
  trace_id         VARCHAR(64)  NULL,
  created_by       BIGINT       NULL,
  created_time     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by       BIGINT       NULL,
  updated_time     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted          TINYINT      NOT NULL DEFAULT 0,
  version_no       INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS idx_flow_record_instance ON flow_record (instance_id, created_time);

-- 抄送（V1.1 新增，MySQL 版同名表结构一一对应）：抄送节点不生成任务，只落记录，读状态由接收人置已读
CREATE TABLE IF NOT EXISTS flow_cc (
  id           BIGINT       NOT NULL,
  instance_id  BIGINT       NOT NULL,
  node_code    VARCHAR(50)  NOT NULL,
  node_name    VARCHAR(100) NULL,
  user_id      BIGINT       NOT NULL,
  read_flag    TINYINT      NOT NULL DEFAULT 0,
  read_time    TIMESTAMP    NULL,
  remark       VARCHAR(255) NULL,
  created_by   BIGINT       NULL,
  created_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by   BIGINT       NULL,
  updated_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT      NOT NULL DEFAULT 0,
  version_no   INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS idx_flow_cc_user_read ON flow_cc (user_id, read_flag);
CREATE INDEX IF NOT EXISTS idx_flow_cc_instance ON flow_cc (instance_id);

-- 自定义回调节点日志（flow_callback_log）：流程走到 nodeType=callback 节点时写入待发记录（status=0），
-- 事务提交后异步发送 HTTP；失败按 1/5/30 分钟三次重试，三次仍失败保持 status=2 死信。
-- callback_headers / timeout_seconds 持久化节点配置，使重试与手工重放能按原配置重发（需求字段清单未列，属必要补充）。
CREATE TABLE IF NOT EXISTS flow_callback_log (
  id               BIGINT        NOT NULL,
  instance_id      BIGINT        NOT NULL,
  instance_no      VARCHAR(40)   NULL,
  flow_code        VARCHAR(64)   NULL,
  node_code        VARCHAR(50)   NOT NULL,
  node_name        VARCHAR(100)  NULL,
  url              VARCHAR(1000) NOT NULL,
  method           VARCHAR(10)   NOT NULL DEFAULT 'POST',
  request_body     CLOB          NULL,
  callback_headers CLOB          NULL,
  timeout_seconds  INT           NULL DEFAULT 5,
  response_code    INT           NULL,
  response_body    VARCHAR(2000) NULL,
  error            VARCHAR(500)  NULL,
  status           TINYINT       NOT NULL DEFAULT 0,
  retry_count      INT           NOT NULL DEFAULT 0,
  next_retry_time  TIMESTAMP     NULL,
  created_time     TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_time     TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted          TINYINT       NOT NULL DEFAULT 0,
  version_no       INT           NOT NULL DEFAULT 0,
  PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS idx_flow_callback_log_instance ON flow_callback_log (instance_id);
CREATE INDEX IF NOT EXISTS idx_flow_callback_log_scan ON flow_callback_log (status, next_retry_time);

-- 站内信 / 消息中心（V1.4 新增，MySQL 版同名表结构一一对应）：按接收人查未读、按时间倒序分页
CREATE TABLE IF NOT EXISTS msg_notice (
  id           BIGINT       NOT NULL,
  user_id      BIGINT       NOT NULL,
  title        VARCHAR(200) NOT NULL,
  content      VARCHAR(500) NULL,
  msg_type     VARCHAR(20)  NOT NULL,
  instance_id  BIGINT       NULL,
  instance_no  VARCHAR(40)  NULL,
  read_flag    TINYINT      NOT NULL DEFAULT 0,
  read_time    TIMESTAMP    NULL,
  created_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT      NOT NULL DEFAULT 0,
  version_no   INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS idx_msg_notice_user_read ON msg_notice (user_id, read_flag);
CREATE INDEX IF NOT EXISTS idx_msg_notice_user_time ON msg_notice (user_id, created_time);

CREATE TABLE IF NOT EXISTS biz_seq (
  id           BIGINT      NOT NULL,
  seq_key      VARCHAR(64) NOT NULL,
  seq_value    BIGINT      NOT NULL DEFAULT 0,
  created_by   BIGINT      NULL,
  created_time TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by   BIGINT      NULL,
  updated_time TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT     NOT NULL DEFAULT 0,
  version_no   INT         NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  CONSTRAINT uk_biz_seq_key UNIQUE (seq_key)
);

-- 系统参数（需求 4.6.5）：键值字符串，读取时无记录即用代码默认值
CREATE TABLE IF NOT EXISTS sys_config (
  id           BIGINT       NOT NULL,
  config_key   VARCHAR(100) NOT NULL,
  config_value VARCHAR(500) NULL,
  remark       VARCHAR(255) NULL,
  created_by   BIGINT       NULL,
  created_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by   BIGINT       NULL,
  updated_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT      NOT NULL DEFAULT 0,
  version_no   INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  CONSTRAINT uk_sys_config_key UNIQUE (config_key)
);

-- 委托（需求 4.6.4）：flow_scope 空 = 全部流程，否则逗号分隔 flowCode
CREATE TABLE IF NOT EXISTS flow_delegate (
  id             BIGINT       NOT NULL,
  delegator_id   BIGINT       NOT NULL,
  delegator_name VARCHAR(50)  NOT NULL,
  delegate_id    BIGINT       NOT NULL,
  delegate_name  VARCHAR(50)  NOT NULL,
  flow_scope     VARCHAR(500) NULL,
  start_time     TIMESTAMP    NOT NULL,
  end_time       TIMESTAMP    NOT NULL,
  status         TINYINT      NOT NULL DEFAULT 1,
  remark         VARCHAR(255) NULL,
  created_by     BIGINT       NULL,
  created_time   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by     BIGINT       NULL,
  updated_time   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted        TINYINT      NOT NULL DEFAULT 0,
  version_no     INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS idx_flow_delegate_delegate ON flow_delegate (delegate_id, status);
CREATE INDEX IF NOT EXISTS idx_flow_delegate_delegator ON flow_delegate (delegator_id, status);

-- ============ 开放平台（V1.3 新增：第三方发起/查询 + 审批结果回调）============
CREATE TABLE IF NOT EXISTS open_app (
  id           BIGINT       NOT NULL,
  app_key      VARCHAR(64)  NOT NULL,
  app_secret   VARCHAR(128) NOT NULL,
  app_name     VARCHAR(100) NOT NULL,
  callback_url VARCHAR(500) NULL,
  status       TINYINT      NOT NULL DEFAULT 1,
  remark       VARCHAR(255) NULL,
  created_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT      NOT NULL DEFAULT 0,
  version_no   INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  CONSTRAINT uk_open_app_key UNIQUE (app_key)
);
CREATE INDEX IF NOT EXISTS idx_open_app_key ON open_app (app_key);

CREATE TABLE IF NOT EXISTS open_callback_log (
  id              BIGINT       NOT NULL,
  app_key         VARCHAR(64)  NOT NULL,
  event_type      VARCHAR(50)  NOT NULL,
  instance_no     VARCHAR(40)  NOT NULL,
  payload         CLOB         NOT NULL,
  response_code   INT          NULL,
  response_body   CLOB         NULL,
  retry_count     INT          NOT NULL DEFAULT 0,
  status          TINYINT      NOT NULL DEFAULT 0,
  next_retry_time TIMESTAMP    NULL,
  created_time    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_time    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted         TINYINT      NOT NULL DEFAULT 0,
  PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS idx_open_callback_log_scan ON open_callback_log (app_key, status, next_retry_time);

CREATE TABLE IF NOT EXISTS open_instance (
  id              BIGINT       NOT NULL,
  app_key         VARCHAR(64)  NOT NULL,
  idempotency_key VARCHAR(128) NOT NULL,
  instance_id     BIGINT       NULL,
  instance_no     VARCHAR(40)  NULL,
  created_time    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_time    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted         TINYINT      NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  CONSTRAINT uk_open_instance_idem UNIQUE (app_key, idempotency_key)
);
CREATE INDEX IF NOT EXISTS idx_open_instance_instance ON open_instance (instance_id);

-- ============ 日志（P1 新增：FR-SYS-05 登录日志 / 操作日志，MySQL 版同名表结构一一对应）============
-- 登录日志：登录成功与失败都记一条；message 只写失败原因（账号不存在/口令错误/账号已停用），绝不写口令。
CREATE TABLE IF NOT EXISTS sys_log_login (
  id           BIGINT       NOT NULL,
  username     VARCHAR(50)  NULL,
  user_id      BIGINT       NULL,
  ip           VARCHAR(64)  NULL,
  user_agent   VARCHAR(255) NULL,
  result       TINYINT      NOT NULL DEFAULT 0,
  message      VARCHAR(200) NULL,
  login_time   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  created_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT      NOT NULL DEFAULT 0,
  version_no   INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS idx_sys_log_login_username_time ON sys_log_login (username, login_time);
CREATE INDEX IF NOT EXISTS idx_sys_log_login_time ON sys_log_login (login_time);

-- 操作日志：只记写操作（非 GET；OPTIONS/HEAD 排除），由 OperLogInterceptor 在 afterCompletion 采集；
-- request_params 已脱敏（password/oldPassword/newPassword/appSecret/secret/token/salt 等键的值替换为 ******）并截断 2000 字符。
CREATE TABLE IF NOT EXISTS sys_log_oper (
  id             BIGINT        NOT NULL,
  module         VARCHAR(50)   NULL,
  action         VARCHAR(50)   NULL,
  method         VARCHAR(10)   NULL,
  uri            VARCHAR(200)  NULL,
  request_params VARCHAR(2000) NULL,
  http_status    INT           NULL,
  result_code    INT           NULL,
  cost_ms        INT           NULL,
  operator_id    BIGINT        NULL,
  operator_name  VARCHAR(50)   NULL,
  ip             VARCHAR(64)   NULL,
  trace_id       VARCHAR(64)   NULL,
  created_time   TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_time   TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted        TINYINT       NOT NULL DEFAULT 0,
  version_no     INT           NOT NULL DEFAULT 0,
  PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS idx_sys_log_oper_operator_time ON sys_log_oper (operator_id, created_time);
CREATE INDEX IF NOT EXISTS idx_sys_log_oper_time ON sys_log_oper (created_time);
CREATE INDEX IF NOT EXISTS idx_sys_log_oper_module ON sys_log_oper (module);

-- ============ 草稿（P1 新增：FR-APV-03 草稿保存与恢复，MySQL 版同名表结构一一对应）============
-- 草稿按 user_id 归属，只有本人可读写；form_data 存表单 JSON 字符串；updated_time 超过 30 天由定时任务清理。
CREATE TABLE IF NOT EXISTS flow_draft (
  id           BIGINT       NOT NULL,
  user_id      BIGINT       NOT NULL,
  flow_code    VARCHAR(64)  NOT NULL,
  flow_name    VARCHAR(100) NULL,
  form_code    VARCHAR(64)  NULL,
  title        VARCHAR(200) NULL,
  form_data    CLOB         NULL,
  created_by   BIGINT       NULL,
  created_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by   BIGINT       NULL,
  updated_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT      NOT NULL DEFAULT 0,
  version_no   INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS idx_flow_draft_user_time ON flow_draft (user_id, updated_time);

