-- ============ 组织与权限 ============
CREATE TABLE IF NOT EXISTS sys_user (
  id           BIGINT       NOT NULL COMMENT '主键',
  username     VARCHAR(50)  NOT NULL COMMENT '登录账号',
  password     VARCHAR(128) NOT NULL COMMENT '口令摘要 hex(pbkdf2(password,salt,10000,256))',
  salt         VARCHAR(32)  NOT NULL COMMENT '盐，16 字节随机数 hex',
  real_name    VARCHAR(50)  NOT NULL COMMENT '姓名',
  user_no      VARCHAR(50)  NULL     COMMENT '工号',
  dept_id      BIGINT       NULL     COMMENT '部门ID',
  phone        VARCHAR(20)  NULL,
  email        VARCHAR(100) NULL,
  leader_id    BIGINT       NULL     COMMENT '直属上级用户ID',
  status       TINYINT      NOT NULL DEFAULT 1 COMMENT '1正常 0停用',
  remark       VARCHAR(255) NULL,
  created_by   BIGINT       NULL,
  created_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by   BIGINT       NULL,
  updated_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT      NOT NULL DEFAULT 0,
  version_no   INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_sys_user_username (username),
  KEY idx_sys_user_dept (dept_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户表';

CREATE TABLE IF NOT EXISTS sys_dept (
  id           BIGINT       NOT NULL,
  parent_id    BIGINT       NOT NULL DEFAULT 0 COMMENT '上级部门ID，0 为根',
  dept_code    VARCHAR(50)  NOT NULL COMMENT '部门编码',
  dept_name    VARCHAR(100) NOT NULL,
  leader_id    BIGINT       NULL     COMMENT '部门负责人用户ID',
  sort_no      INT          NOT NULL DEFAULT 0,
  status       TINYINT      NOT NULL DEFAULT 1 COMMENT '1正常 0停用',
  remark       VARCHAR(500) NULL     COMMENT '备注',
  created_by   BIGINT       NULL,
  created_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by   BIGINT       NULL,
  updated_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT      NOT NULL DEFAULT 0,
  version_no   INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_sys_dept_code (dept_code),
  KEY idx_sys_dept_parent (parent_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='部门表';

CREATE TABLE IF NOT EXISTS sys_role (
  id           BIGINT       NOT NULL,
  role_code    VARCHAR(50)  NOT NULL COMMENT '角色编码',
  role_name    VARCHAR(50)  NOT NULL,
  data_scope   TINYINT      NOT NULL DEFAULT 4 COMMENT '1全部 2本部门 3本部门及以下 4仅本人 5自定义',
  sort_no      INT          NOT NULL DEFAULT 0,
  status       TINYINT      NOT NULL DEFAULT 1,
  remark       VARCHAR(255) NULL,
  created_by   BIGINT       NULL,
  created_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by   BIGINT       NULL,
  updated_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT      NOT NULL DEFAULT 0,
  version_no   INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_sys_role_code (role_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色表';

CREATE TABLE IF NOT EXISTS sys_user_role (
  id           BIGINT NOT NULL,
  user_id      BIGINT NOT NULL,
  role_id      BIGINT NOT NULL,
  created_by   BIGINT NULL,
  created_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by   BIGINT NULL,
  updated_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT NOT NULL DEFAULT 0,
  version_no   INT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_sys_user_role (user_id, role_id),
  KEY idx_sys_user_role_role (role_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户角色关联表';

CREATE TABLE IF NOT EXISTS sys_menu (
  id           BIGINT       NOT NULL,
  parent_id    BIGINT       NOT NULL DEFAULT 0,
  menu_name    VARCHAR(50)  NOT NULL,
  menu_type    CHAR(1)      NOT NULL COMMENT 'M目录 C菜单 F按钮',
  path         VARCHAR(200) NULL     COMMENT '前端路由路径，如 /todo',
  perm         VARCHAR(100) NULL     COMMENT '权限标识，如 system:user:list',
  icon         VARCHAR(50)  NULL,
  sort_no      INT          NOT NULL DEFAULT 0,
  visible      TINYINT      NOT NULL DEFAULT 1,
  status       TINYINT      NOT NULL DEFAULT 1,
  created_by   BIGINT       NULL,
  created_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by   BIGINT       NULL,
  updated_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT      NOT NULL DEFAULT 0,
  version_no   INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  KEY idx_sys_menu_parent (parent_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='菜单表';

CREATE TABLE IF NOT EXISTS sys_role_menu (
  id           BIGINT NOT NULL,
  role_id      BIGINT NOT NULL,
  menu_id      BIGINT NOT NULL,
  created_by   BIGINT NULL,
  created_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by   BIGINT NULL,
  updated_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT NOT NULL DEFAULT 0,
  version_no   INT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_sys_role_menu (role_id, menu_id),
  KEY idx_sys_role_menu_menu (menu_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色菜单关联表';

CREATE TABLE IF NOT EXISTS sys_role_dept (
  id           BIGINT NOT NULL,
  role_id      BIGINT NOT NULL,
  dept_id      BIGINT NOT NULL,
  created_by   BIGINT NULL,
  created_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by   BIGINT NULL,
  updated_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT NOT NULL DEFAULT 0,
  version_no   INT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_sys_role_dept (role_id, dept_id),
  KEY idx_sys_role_dept_role (role_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色自定义数据范围部门关联表（data_scope=5）';

CREATE TABLE IF NOT EXISTS sys_dict (
  id           BIGINT       NOT NULL,
  dict_type    VARCHAR(50)  NOT NULL COMMENT '字典类型，如 leave_type',
  dict_code    VARCHAR(50)  NOT NULL COMMENT '字典值',
  dict_label   VARCHAR(100) NOT NULL COMMENT '显示名',
  sort_no      INT          NOT NULL DEFAULT 0,
  tag_type     VARCHAR(20)  NULL     COMMENT '前端标签颜色 success/warning/danger/info',
  status       TINYINT      NOT NULL DEFAULT 1,
  created_by   BIGINT       NULL,
  created_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by   BIGINT       NULL,
  updated_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT      NOT NULL DEFAULT 0,
  version_no   INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_sys_dict (dict_type, dict_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='数据字典表';


-- ============ 附件（V1.2 新增，附件接入真实文件上传）============
CREATE TABLE IF NOT EXISTS sys_file (
  id            BIGINT       NOT NULL COMMENT '主键',
  file_name     VARCHAR(128) NOT NULL COMMENT '存储文件名：uuid.扩展名',
  original_name VARCHAR(255) NOT NULL COMMENT '原始文件名（用户上传时的名字，含中文）',
  content_type  VARCHAR(128) NOT NULL COMMENT 'MIME 类型',
  file_size     BIGINT       NOT NULL COMMENT '字节数',
  storage_path  VARCHAR(255) NOT NULL COMMENT '相对存储根目录的路径，如 202612/uuid.png',
  md5           VARCHAR(32)  NOT NULL COMMENT '内容 MD5',
  uploader_id   BIGINT       NOT NULL COMMENT '上传人用户ID',
  uploader_name VARCHAR(50)  NOT NULL COMMENT '上传人姓名（冗余，详情免连表）',
  created_by    BIGINT       NULL,
  created_time  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by    BIGINT       NULL,
  updated_time  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted       TINYINT      NOT NULL DEFAULT 0,
  version_no    INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  KEY idx_sys_file_uploader (uploader_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='附件文件表';

-- ============ 表单与流程定义 ============
CREATE TABLE IF NOT EXISTS form_def (
  id           BIGINT       NOT NULL,
  form_code    VARCHAR(50)  NOT NULL COMMENT '表单编码',
  form_name    VARCHAR(100) NOT NULL,
  version_no   INT          NOT NULL DEFAULT 1 COMMENT '当前版本号，发布 +1',
  status       TINYINT      NOT NULL DEFAULT 0 COMMENT '0草稿 1已发布 2已停用',
  schema_json  MEDIUMTEXT   NOT NULL COMMENT '表单 Schema，见 3.5',
  remark       VARCHAR(255) NULL,
  created_by   BIGINT       NULL,
  created_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by   BIGINT       NULL,
  updated_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT      NOT NULL DEFAULT 0,
  version_no_row INT        NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_form_def_code (form_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='表单定义表';

CREATE TABLE IF NOT EXISTS flow_model (
  id             BIGINT       NOT NULL,
  flow_code      VARCHAR(50)  NOT NULL COMMENT '流程编码',
  flow_name      VARCHAR(100) NOT NULL,
  category       VARCHAR(50)  NULL     COMMENT '分类，取 dict flow_category',
  form_code      VARCHAR(50)  NOT NULL COMMENT '绑定表单编码',
  version_no     INT          NOT NULL DEFAULT 1,
  status         TINYINT      NOT NULL DEFAULT 0 COMMENT '0草稿 1已发布 2已停用',
  allow_withdraw TINYINT      NOT NULL DEFAULT 1,
  node_json      MEDIUMTEXT   NOT NULL COMMENT '流程 DSL，见 5.2',
  remark         VARCHAR(255) NULL,
  created_by     BIGINT       NULL,
  created_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by     BIGINT       NULL,
  updated_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted        TINYINT      NOT NULL DEFAULT 0,
  version_no_row INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_flow_model_code (flow_code),
  KEY idx_flow_model_form (form_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='流程模型表';

-- ============ 版本快照（只增不删；version_no 是业务版本号，非乐观锁列，故快照表不设 version_no_row） ============
CREATE TABLE IF NOT EXISTS flow_model_version (
  id                BIGINT       NOT NULL,
  flow_code         VARCHAR(50)  NOT NULL COMMENT '流程编码',
  version_no        INT          NOT NULL COMMENT '流程版本号，发布时 +1',
  flow_name         VARCHAR(100) NOT NULL,
  category          VARCHAR(50)  NULL,
  form_code         VARCHAR(50)  NOT NULL,
  node_json         MEDIUMTEXT   NOT NULL COMMENT '发布时的完整流程 DSL 快照',
  remark            VARCHAR(500) NULL,
  published_by      BIGINT       NULL,
  published_by_name VARCHAR(50)  NULL,
  publish_time      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  created_by        BIGINT       NULL,
  created_time      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by        BIGINT       NULL,
  updated_time      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted           TINYINT      NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_flow_model_version (flow_code, version_no),
  KEY idx_flow_model_version_time (flow_code, publish_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='流程模型版本快照表';

CREATE TABLE IF NOT EXISTS form_def_version (
  id                BIGINT       NOT NULL,
  form_id           BIGINT       NOT NULL,
  form_code         VARCHAR(50)  NOT NULL,
  form_name         VARCHAR(100) NOT NULL,
  version_no        INT          NOT NULL COMMENT '表单版本号，发布时 +1',
  schema_json       MEDIUMTEXT   NOT NULL COMMENT '发布时的完整表单 Schema 快照',
  remark            VARCHAR(500) NULL,
  published_by      BIGINT       NULL,
  published_by_name VARCHAR(50)  NULL,
  publish_time      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  created_by        BIGINT       NULL,
  created_time      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by        BIGINT       NULL,
  updated_time      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted           TINYINT      NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_form_def_version (form_id, version_no),
  KEY idx_form_def_version_time (form_id, publish_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='表单定义版本快照表';

-- ============ 流程运行 ============
CREATE TABLE IF NOT EXISTS flow_instance (
  id               BIGINT       NOT NULL,
  instance_no      VARCHAR(40)  NOT NULL COMMENT '单号 AP+yyyyMMdd+6位',
  flow_code        VARCHAR(50)  NOT NULL,
  flow_name        VARCHAR(100) NOT NULL,
  flow_version     INT          NOT NULL,
  form_code        VARCHAR(50)  NOT NULL,
  form_version     INT          NOT NULL,
  title            VARCHAR(200) NOT NULL,
  form_data_json   MEDIUMTEXT   NOT NULL COMMENT '表单数据快照',
  form_schema_json MEDIUMTEXT   NOT NULL COMMENT '表单定义快照',
  approver_selections_json VARCHAR(4000) NULL COMMENT 'SELF_SELECT 发起时审批人选择快照 {"<nodeCode>":["<userId>"]}',
  initiator_id     BIGINT       NOT NULL,
  initiator_name   VARCHAR(50)  NOT NULL,
  dept_id          BIGINT       NULL,
  dept_name        VARCHAR(100) NULL,
  current_node_code VARCHAR(50) NULL,
  current_node_name VARCHAR(100) NULL,
  status           TINYINT      NOT NULL DEFAULT 1 COMMENT '见 2.6',
  start_time       DATETIME     NULL,
  end_time         DATETIME     NULL,
  duration_seconds INT          NULL,
  created_by       BIGINT       NULL,
  created_time     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by       BIGINT       NULL,
  updated_time     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted          TINYINT      NOT NULL DEFAULT 0,
  version_no       INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_flow_instance_no (instance_no),
  KEY idx_flow_instance_initiator (initiator_id, status),
  KEY idx_flow_instance_status (status),
  KEY idx_flow_instance_initiator_start (initiator_id, start_time DESC, id DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='流程实例表';

CREATE TABLE IF NOT EXISTS flow_task (
  id             BIGINT       NOT NULL,
  instance_id    BIGINT       NOT NULL,
  instance_no    VARCHAR(40)  NOT NULL COMMENT '冗余，待办列表免连表',
  node_code      VARCHAR(50)  NOT NULL,
  node_name      VARCHAR(100) NOT NULL,
  node_type      VARCHAR(20)  NOT NULL COMMENT 'approval',
  task_status    TINYINT      NOT NULL DEFAULT 0 COMMENT '见 2.6',
  assignee_id    BIGINT       NOT NULL,
  assignee_name  VARCHAR(50)  NOT NULL,
  sign_mode      VARCHAR(10)  NOT NULL DEFAULT 'ANY' COMMENT 'ANY 或签 ALL 会签',
  sort_no        INT          NOT NULL DEFAULT 1,
  source_type    TINYINT      NOT NULL DEFAULT 0 COMMENT '0正常 1转办 2加签 3委托',
  source_task_id BIGINT       NULL,
  original_assignee_id   BIGINT      NULL COMMENT '委托任务的原处理人（source_type=3 时非空）',
  original_assignee_name VARCHAR(50) NULL COMMENT '委托任务的原处理人姓名',
  sign_type      VARCHAR(10)  NULL COMMENT '加签形态：NULL 非加签 / BEFORE 前加签 / AFTER 后加签',
  opinion        VARCHAR(500) NULL COMMENT '处理意见',
  create_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  handle_time    DATETIME     NULL,
  due_time       DATETIME     NULL,
  timeout_flag   TINYINT      NOT NULL DEFAULT 0,
  created_by     BIGINT       NULL,
  created_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by     BIGINT       NULL,
  updated_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted        TINYINT      NOT NULL DEFAULT 0,
  version_no     INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  KEY idx_flow_task_todo (assignee_id, task_status, create_time),
  KEY idx_flow_task_instance (instance_id, node_code),
  KEY idx_flow_task_assignee_status (assignee_id, task_status, instance_id),
  KEY idx_flow_task_instance_id (instance_id),
  KEY idx_flow_task_timeout (task_status, due_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='审批任务表';

CREATE TABLE IF NOT EXISTS flow_record (
  id               BIGINT       NOT NULL,
  instance_id      BIGINT       NOT NULL,
  task_id          BIGINT       NULL,
  node_code        VARCHAR(50)  NULL,
  node_name        VARCHAR(100) NULL,
  action           VARCHAR(20)  NOT NULL COMMENT '见 2.6',
  operator_id      BIGINT       NOT NULL,
  operator_name    VARCHAR(50)  NOT NULL,
  opinion          VARCHAR(500) NULL,
  target_node_code VARCHAR(50)  NULL COMMENT '退回目标节点',
  client_type      VARCHAR(20)  NULL DEFAULT 'WEB',
  ip               VARCHAR(50)  NULL,
  trace_id         VARCHAR(64)  NULL,
  created_by       BIGINT       NULL,
  created_time     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by       BIGINT       NULL,
  updated_time     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted          TINYINT      NOT NULL DEFAULT 0,
  version_no       INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  KEY idx_flow_record_instance (instance_id, created_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='审批记录表';

CREATE TABLE IF NOT EXISTS flow_cc (
  id           BIGINT       NOT NULL COMMENT '主键',
  instance_id  BIGINT       NOT NULL COMMENT '流程实例ID',
  node_code    VARCHAR(50)  NOT NULL COMMENT '抄送节点编码',
  node_name    VARCHAR(100) NULL     COMMENT '抄送节点名称',
  user_id      BIGINT       NOT NULL COMMENT '抄送接收人用户ID',
  read_flag    TINYINT      NOT NULL DEFAULT 0 COMMENT '0未读 1已读',
  read_time    DATETIME     NULL     COMMENT '置已读时间',
  remark       VARCHAR(255) NULL     COMMENT '备注',
  created_by   BIGINT       NULL,
  created_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by   BIGINT       NULL,
  updated_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT      NOT NULL DEFAULT 0,
  version_no   INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  KEY idx_flow_cc_user_read (user_id, read_flag),
  KEY idx_flow_cc_instance (instance_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='流程抄送表';

CREATE TABLE IF NOT EXISTS flow_callback_log (
  id               BIGINT        NOT NULL COMMENT '主键',
  instance_id      BIGINT        NOT NULL COMMENT '流程实例ID',
  instance_no      VARCHAR(40)   NULL     COMMENT '流程实例单号',
  flow_code        VARCHAR(64)   NULL     COMMENT '流程编码',
  node_code        VARCHAR(50)   NOT NULL COMMENT '回调节点编码',
  node_name        VARCHAR(100)  NULL     COMMENT '回调节点名称',
  url              VARCHAR(1000) NOT NULL COMMENT '回调地址（占位符替换后）',
  method           VARCHAR(10)   NOT NULL DEFAULT 'POST' COMMENT 'POST/GET',
  request_body     MEDIUMTEXT    NULL     COMMENT '占位符替换后的请求体（GET 为 NULL）',
  callback_headers MEDIUMTEXT    NULL     COMMENT '请求头 JSON（持久化供重试/重放原样重发）',
  timeout_seconds  INT           NULL DEFAULT 5 COMMENT '请求超时秒数（1-30）',
  response_code    INT           NULL     COMMENT 'HTTP 响应码',
  response_body    VARCHAR(2000) NULL     COMMENT 'HTTP 响应体（截断 2000 字符）',
  error            VARCHAR(500)  NULL     COMMENT '失败原因（截断 500 字符）',
  status           TINYINT       NOT NULL DEFAULT 0 COMMENT '0待发/待重试 1成功 2失败/死信',
  retry_count      INT           NOT NULL DEFAULT 0 COMMENT '已重试次数（0-3）',
  next_retry_time  DATETIME      NULL     COMMENT '下次可发送时间（1/5/30 分钟退避；成功/死信为 NULL）',
  created_time     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_time     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted          TINYINT       NOT NULL DEFAULT 0,
  version_no       INT           NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  KEY idx_flow_callback_log_instance (instance_id),
  KEY idx_flow_callback_log_scan (status, next_retry_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='自定义回调节点日志表';

CREATE TABLE IF NOT EXISTS msg_notice (
  id           BIGINT       NOT NULL COMMENT '主键',
  user_id      BIGINT       NOT NULL COMMENT '接收人用户ID',
  title        VARCHAR(200) NOT NULL COMMENT '消息标题',
  content      VARCHAR(500) NULL     COMMENT '消息内容',
  msg_type     VARCHAR(20)  NOT NULL COMMENT 'TODO待办提醒 RESULT审批结果 CC抄送知会 URGE催办/超时 SYSTEM系统公告',
  instance_id  BIGINT       NULL     COMMENT '关联流程实例ID',
  instance_no  VARCHAR(40)  NULL     COMMENT '关联流程实例单号',
  read_flag    TINYINT      NOT NULL DEFAULT 0 COMMENT '0未读 1已读',
  read_time    DATETIME     NULL     COMMENT '置已读时间',
  created_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT      NOT NULL DEFAULT 0,
  version_no   INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  KEY idx_msg_notice_user_read (user_id, read_flag),
  KEY idx_msg_notice_user_time (user_id, created_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='站内信/消息中心表';

CREATE TABLE IF NOT EXISTS biz_seq (
  id           BIGINT      NOT NULL,
  seq_key      VARCHAR(64) NOT NULL COMMENT '如 instance:20261214',
  seq_value    BIGINT      NOT NULL DEFAULT 0,
  created_by   BIGINT      NULL,
  created_time DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by   BIGINT      NULL,
  updated_time DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT     NOT NULL DEFAULT 0,
  version_no   INT         NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_biz_seq_key (seq_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='单号序列表';

CREATE TABLE IF NOT EXISTS sys_config (
  id           BIGINT       NOT NULL,
  config_key   VARCHAR(100) NOT NULL COMMENT '参数键，如 task.timeout.action',
  config_value VARCHAR(500) NULL     COMMENT '参数值（字符串）',
  remark       VARCHAR(255) NULL,
  created_by   BIGINT       NULL,
  created_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by   BIGINT       NULL,
  updated_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT      NOT NULL DEFAULT 0,
  version_no   INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_sys_config_key (config_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='系统参数表';

CREATE TABLE IF NOT EXISTS flow_delegate (
  id             BIGINT       NOT NULL COMMENT '主键',
  delegator_id   BIGINT       NOT NULL COMMENT '委托人用户ID',
  delegator_name VARCHAR(50)  NOT NULL COMMENT '委托人姓名',
  delegate_id    BIGINT       NOT NULL COMMENT '受托人用户ID',
  delegate_name  VARCHAR(50)  NOT NULL COMMENT '受托人姓名',
  flow_scope     VARCHAR(500) NULL     COMMENT '空=全部流程，否则逗号分隔 flowCode',
  start_time     DATETIME     NOT NULL COMMENT '委托开始时间（含）',
  end_time       DATETIME     NOT NULL COMMENT '委托结束时间（含）',
  status         TINYINT      NOT NULL DEFAULT 1 COMMENT '1生效中 0已停用',
  remark         VARCHAR(255) NULL,
  created_by     BIGINT       NULL,
  created_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by     BIGINT       NULL,
  updated_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted        TINYINT      NOT NULL DEFAULT 0,
  version_no     INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  KEY idx_flow_delegate_delegate (delegate_id, status),
  KEY idx_flow_delegate_delegator (delegator_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='委托表';


-- ============ 开放平台（V1.3 新增：第三方发起/查询 + 审批结果回调）============
CREATE TABLE IF NOT EXISTS open_app (
  id           BIGINT       NOT NULL COMMENT '主键',
  app_key      VARCHAR(64)  NOT NULL COMMENT '应用标识（全局唯一）',
  app_secret   VARCHAR(128) NOT NULL COMMENT 'HMAC-SHA256 密钥，仅创建/重置时下发一次',
  app_name     VARCHAR(100) NOT NULL COMMENT '应用名称',
  callback_url VARCHAR(500) NULL     COMMENT '回调地址，空则不发回调',
  status       TINYINT      NOT NULL DEFAULT 1 COMMENT '1启用 0停用',
  remark       VARCHAR(255) NULL,
  created_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT      NOT NULL DEFAULT 0,
  version_no   INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_open_app_key (app_key),
  KEY idx_open_app_key (app_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='开放平台应用表';

CREATE TABLE IF NOT EXISTS open_callback_log (
  id              BIGINT       NOT NULL COMMENT '主键，同时作为回调 X-Event-Id 供第三方幂等',
  app_key         VARCHAR(64)  NOT NULL COMMENT '所属应用',
  event_type      VARCHAR(50)  NOT NULL COMMENT '事件类型：INSTANCE_FINISHED',
  instance_no     VARCHAR(40)  NOT NULL COMMENT '流程实例单号',
  payload         MEDIUMTEXT   NOT NULL COMMENT '回调报文 JSON',
  response_code   INT          NULL     COMMENT '第三方 HTTP 状态码',
  response_body   MEDIUMTEXT   NULL     COMMENT '第三方响应体（截断保留）',
  retry_count     INT          NOT NULL DEFAULT 0 COMMENT '已重试次数（0~3）',
  status          TINYINT      NOT NULL DEFAULT 0 COMMENT '0待发 1成功 2失败/死信',
  next_retry_time DATETIME     NULL     COMMENT '下次重试时间，1/5/30 分钟退避',
  created_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted         TINYINT      NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  KEY idx_open_callback_log_scan (app_key, status, next_retry_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='开放平台回调日志表';

CREATE TABLE IF NOT EXISTS open_instance (
  id              BIGINT       NOT NULL COMMENT '主键',
  app_key         VARCHAR(64)  NOT NULL COMMENT '所属应用',
  idempotency_key VARCHAR(128) NOT NULL COMMENT '第三方幂等键',
  instance_id     BIGINT       NULL     COMMENT '首次创建的流程实例ID',
  instance_no     VARCHAR(40)  NULL     COMMENT '首次创建的流程实例单号',
  created_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted         TINYINT      NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_open_instance_idem (app_key, idempotency_key),
  KEY idx_open_instance_instance (instance_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='开放平台实例幂等映射表';

-- ============ 日志（P1 新增：FR-SYS-05 登录日志 / 操作日志）============
CREATE TABLE IF NOT EXISTS sys_log_login (
  id           BIGINT       NOT NULL COMMENT '主键',
  username     VARCHAR(50)  NULL     COMMENT '登录账号（截断 50）',
  user_id      BIGINT       NULL     COMMENT '用户ID（账号不存在时为 NULL）',
  ip           VARCHAR(64)  NULL     COMMENT '客户端IP（X-Forwarded-For 优先，其次 remoteAddr）',
  user_agent   VARCHAR(255) NULL     COMMENT 'User-Agent（截断 255）',
  result       TINYINT      NOT NULL DEFAULT 0 COMMENT '1成功 0失败',
  message      VARCHAR(200) NULL     COMMENT '结果说明（失败原因，绝不写口令）',
  login_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '登录时间',
  created_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT      NOT NULL DEFAULT 0,
  version_no   INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  KEY idx_sys_log_login_username_time (username, login_time),
  KEY idx_sys_log_login_time (login_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='登录日志表';

CREATE TABLE IF NOT EXISTS sys_log_oper (
  id             BIGINT        NOT NULL COMMENT '主键',
  module         VARCHAR(50)   NULL     COMMENT '业务模块（按 URI 第一段映射，未知用第一段）',
  action         VARCHAR(50)   NULL     COMMENT '操作类型（POST新增/PUT修改/DELETE删除/其它用方法名）',
  method         VARCHAR(10)   NULL     COMMENT 'HTTP 方法',
  uri            VARCHAR(200)  NULL     COMMENT '请求 URI（含 query，截断 200；query 中敏感值已脱敏）',
  request_params VARCHAR(2000) NULL     COMMENT '请求参数（query 与 body 拼接，敏感键脱敏，截断 2000）',
  http_status    INT           NULL     COMMENT 'HTTP 状态码',
  result_code    INT           NULL     COMMENT '业务响应码（响应 JSON 的 code，解析不到为 NULL）',
  cost_ms        INT           NULL     COMMENT '耗时毫秒',
  operator_id    BIGINT        NULL     COMMENT '操作人ID（未登录/登录接口为 NULL）',
  operator_name  VARCHAR(50)   NULL     COMMENT '操作人姓名（无登录上下文为 NULL）',
  ip             VARCHAR(64)   NULL     COMMENT '客户端IP',
  trace_id       VARCHAR(64)   NULL     COMMENT '链路 traceId',
  created_time   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_time   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted        TINYINT       NOT NULL DEFAULT 0,
  version_no     INT           NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  KEY idx_sys_log_oper_operator_time (operator_id, created_time),
  KEY idx_sys_log_oper_time (created_time),
  KEY idx_sys_log_oper_module (module)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='操作日志表';

-- ============ 草稿（P1 新增：FR-APV-03 草稿保存与恢复，与 H2 版同名表结构一一对应）============
CREATE TABLE IF NOT EXISTS flow_draft (
  id           BIGINT       NOT NULL COMMENT '主键',
  user_id      BIGINT       NOT NULL COMMENT '草稿归属用户ID',
  flow_code    VARCHAR(64)  NOT NULL COMMENT '流程编码',
  flow_name    VARCHAR(100) NULL     COMMENT '流程名称（保存时从 flow_model 取）',
  form_code    VARCHAR(64)  NULL     COMMENT '表单编码（保存时从 flow_model 取）',
  title        VARCHAR(200) NULL     COMMENT '草稿标题',
  form_data    MEDIUMTEXT   NULL     COMMENT '表单数据 JSON',
  created_by   BIGINT       NULL,
  created_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by   BIGINT       NULL,
  updated_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted      TINYINT      NOT NULL DEFAULT 0,
  version_no   INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  KEY idx_flow_draft_user_time (user_id, updated_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='审批草稿表';

