# 审批中心 V1 · 设计与实施计划（PLAN.md）

- run: 2026-12-14-101700
- 作者: architect（架构师）
- 状态: 已冻结（V1 契约基线）
- 需求基线: docs/审批中心系统需求规格说明书.md V1.0，重点第 3/4/5/6/7 章
- 治理: 本文件是全项目**唯一权威设计文件**；技术栈版本、DDL、接口契约、状态枚举一律以本文件为准，AUTHORITY.md 只做治理与索引，不另定义。

## 0 基线与边界

### 0.1 本期范围（IN）

登录鉴权、用户/部门/角色/菜单/字典、表单定义（含发布）、流程模型（含发布与静态校验）、发起审批、待办与审批（同意/拒绝/退回）、我的申请、审批轨迹、初始化演示数据。

### 0.2 不做（OUT，V1 明确不实现）

草稿、撤回后回草稿、加签、转办、委托、催办、超时动作、抄送页面与抄送任务、会签内的依次审批（SEQ）、并行网关、统计报表、导出、消息通知渠道、OpenAPI、SSO、附件上传、表单设计器（拖拽）、流程设计器（画布）。
说明：DSL 中允许出现 nodeType=cc 的节点，引擎按「空过节点」处理（不生成任务、不阻塞、不写记录）；发布校验不拒绝 cc 节点，但 V1 无抄送 UI。

### 0.3 环境硬约束 → 设计决策（逐条可执行，不留二选一）

| # | 硬约束 | 决策 | 影响 |
| --- | --- | --- | --- |
| C1 | JDK 1.8 | 源码级别 1.8；Spring Boot 2.7.18；不使用 var/record/switch 表达式/文本块 | 全部后端代码 |
| C2 | Maven 离线（~/.m2 已有 2.7.18 全套） | 依赖白名单，见 0.4；**不引入** jjwt、spring-security、knife4j、redis、minio、easyexcel、xxl-job、druid、hutool、lombok、mapstruct | 令牌/口令用 JDK 内置密码学实现 |
| C3 | 无外网 | 前端不得引用任何 CDN；vendor 资产必须落到仓库 web/vendor/ | 首屏、字体、图标 |
| C4 | 前端可能退化为零构建 | 采用**零构建静态 SPA**：手写 index.html + ES5 级别 js + 本地 vendor UMD，由后端静态资源直接托管；不引入 webpack/vite/@vue/cli | 无 .vue 单文件组件，无 npm 运行期依赖 |
| C5 | 无 MySQL 保证 | 默认 profile=h2（H2 2.1.x 文件库，MODE=MySQL）；同时提供 MySQL 8.0 脚本与 profile=mysql | DDL 必须同时可跑，见 2.4 |
| C6 | 无 Redis | 单号用 biz_seq 表原子自增；不使用分布式锁与缓存；幂等由唯一约束 + 状态条件更新保证 | 实例号生成、任务重复处理 |
| C7 | 单模块交付 | 单 Maven 模块，用包边界替代模块边界，禁止跨包直接调 Mapper | 见第 1 章 |
| C8 | 无 Lombok | 实体/DTO 手写 getter/setter | 后端代码量增加，可控 |

### 0.4 依赖白名单（pom.xml 只允许以下依赖）

| 依赖 | 版本来源 | 作用域 | 备注 |
| --- | --- | --- | --- |
| spring-boot-starter-parent | 2.7.18 | parent | 版本锁定 |
| spring-boot-starter-web | BOM | compile | MVC + Jackson + Tomcat |
| spring-boot-starter-validation | BOM | compile | @Valid 参数校验 |
| mybatis-plus-boot-starter | 3.5.3.2（显式） | compile | ORM、分页、逻辑删除、自动填充 |
| com.h2database:h2 | BOM | runtime | 默认库 |
| mysql:mysql-connector-java | BOM | runtime | 仅 profile=mysql 使用 |
| spring-boot-starter-test | BOM | test | 单元测试 |

降级规则（由 BE-01 探测，探测结果记入 docs/RUN.md）：
- R1: 若 mybatis-plus-boot-starter 离线不可用 → 改为 spring-boot-starter-jdbc + 手写 RowMapper，**表结构、接口契约、包结构不变**。
- R2: 若 h2 离线不可用 → 只能使用 profile=mysql，且必须本机 MySQL 8 可达；此情况上报 architect。

### 0.5 运行形态

- 可执行 jar：approval-center-1.0.0.jar，端口 8080，context-path /。
- 静态资源：classpath:/static/ 与 file:./web/（顺序在后，覆盖前者），因此 index.html 放在 web/index.html。
- 启动命令：java -jar target/approval-center-1.0.0.jar --spring.profiles.active=h2
- 健康探测：GET /api/v1/ping → data 为字符串 pong。

## 1 模块与包结构

### 1.1 工程形态

单 Maven 模块：groupId com.ac，artifactId approval-center，version 1.0.0，packaging jar，java.version 1.8。

### 1.2 目录树

~~~
approval-center/
  pom.xml
  docs/                     需求文档（已有）
  web/                      前端零构建静态产物（后端托管）
    index.html
    vendor/                 vue/vue-router/axios/element-ui 的 UMD 资产
    css/app.css
    js/app.js  js/api.js  js/router.js  js/store.js  js/utils.js
    js/views/login.js  layout.js  todo.js  mine.js  instance.js  template.js  user.js
    js/components/approve-dialog.js  form-renderer.js  flow-trace.js  json-editor.js
  scripts/smoke.sh
  src/main/java/com/ac/...
  src/main/resources/
    application.yml
    db/mysql/schema.sql  db/mysql/data.sql
    db/h2/schema.sql     db/h2/data.sql
  src/test/java/com/ac/...
~~~

### 1.3 包结构（逐字，后端实现必须照此建包）

~~~
com.ac
├── ApprovalCenterApplication
├── common
│   ├── web        Result、PageResult、ResultCode、BizException、GlobalExceptionHandler、TraceIdFilter、WebMvcConfig、PingController
│   ├── security   RequirePerm（注解）、AuthInterceptor、TokenService、PasswordService、LoginUser、UserContext
│   ├── mybatis    MybatisPlusConfig、AuditMetaObjectHandler
│   ├── init       DataInitializer
│   └── util       JsonUtils、PageUtils
├── system
│   ├── entity     SysUser、SysDept、SysRole、SysUserRole、SysMenu、SysRoleMenu、SysDict
│   ├── mapper     SysUserMapper、SysDeptMapper、SysRoleMapper、SysUserRoleMapper、SysMenuMapper、SysRoleMenuMapper、SysDictMapper
│   ├── service    AuthService、UserService、DeptService、RoleService、MenuService、DictService（接口）
│   ├── service.impl 同名 Impl
│   ├── controller AuthController、UserController、DeptController、RoleController、MenuController、DictController
│   └── dto        LoginReq、LoginResp、UserInfoResp、UserQuery、UserSaveReq、UserVO、DeptTreeVO、MenuTreeVO、RoleVO、DictItemVO
├── form
│   ├── entity     FormDef
│   ├── mapper     FormDefMapper
│   ├── service    FormDefService（impl/FormDefServiceImpl）
│   ├── controller FormDefController
│   └── dto        FormQuery、FormSaveReq、FormVO
└── flow
    ├── model      entity/FlowModel、mapper/FlowModelMapper、service/FlowModelService、controller/FlowModelController、dto/FlowModelSaveReq、FlowModelVO、FlowStartableVO
    ├── engine     FlowEngine、ApproverResolver、ConditionEvaluator、FlowDslValidator、FlowDsl、NodeDef、EdgeDef、ApproverRule
    ├── instance   entity/FlowInstance、mapper/FlowInstanceMapper、service/InstanceService、controller/InstanceController、dto/SubmitReq、InstanceVO、InstanceDetailVO、InstanceBriefVO、ReturnableNodeVO
    └── task       entity/FlowTask、FlowRecord、BizSeq；mapper/FlowTaskMapper、FlowRecordMapper、BizSeqMapper；service/TaskService、RecordService；controller/TaskController；dto/TaskBriefVO、ApproveReq、ReturnReq、TaskCountVO
~~~

### 1.4 分层与编码规约

1. Controller 只做参数校验与编排，返回 Result；绝不直接调 Mapper。
2. Service 承载业务与事务（@Transactional 加在 Service 实现方法上），一次审批动作 = 一个事务。
3. Mapper 只做单表 CRUD 与少量聚合查询，禁止写业务分支。
4. 跨包调用只走 Service 接口，禁止跨包注入 Mapper。
5. 时间：JDK8 LocalDateTime，Jackson 全局格式 yyyy-MM-dd HH:mm:ss，时区 Asia/Shanghai（spring.jackson.time-zone=GMT+8）。
6. 异常：业务失败抛 BizException(code,msg)，由 GlobalExceptionHandler 统一转 Result；未捕获异常 → 50000 且 msg 不含堆栈。
7. 所有写操作填充 created_by/created_time/updated_by/updated_time（AuditMetaObjectHandler）。

## 2 数据库设计

### 2.1 通用约定

1. 主键：BIGINT，雪花算法（MyBatis-Plus IdType.ASSIGN_ID），**不使用 AUTO_INCREMENT**，故 DDL 无自增列。
2. 审计字段（所有业务表）：created_by BIGINT、created_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP、updated_by BIGINT、updated_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP。
3. 逻辑删除：deleted TINYINT NOT NULL DEFAULT 0（0 未删除、1 已删除），MyBatis-Plus logic-delete-field=deleted。
4. 乐观锁：version_no INT NOT NULL DEFAULT 0（不用 MySQL 的 version 命名，避免与函数名歧义）。
5. 外键：不做数据库级外键约束，应用层保证；只建唯一约束与查询索引。
6. 命名：表名与列名全小写下划线；不使用反引号；不使用关键字做列名（故用 action、version_no、dict_type）。
7. 字符集：utf8mb4 / utf8mb4_general_ci（H2 忽略）。
8. 金额/数量：DECIMAL(18,2)；布尔语义一律 TINYINT 0/1。

### 2.2 表清单（13 张）

| 表名 | 中文名 | 本期用途 |
| --- | --- | --- |
| sys_user | 用户表 | 登录、发起人、审批人 |
| sys_dept | 部门表 | 树形组织、DEPT_LEADER 解析 |
| sys_role | 角色表 | 权限集合、ROLE 审批人规则 |
| sys_user_role | 用户角色关联 | 多对多 |
| sys_menu | 菜单表 | 菜单与按钮权限标识 |
| sys_role_menu | 角色菜单关联 | 多对多 |
| sys_dict | 数据字典 | 请假类型等下拉 |
| form_def | 表单定义 | 当前版本 Schema |
| flow_model | 流程模型 | 当前版本 DSL，发布态 |
| flow_instance | 流程实例 | 单据主表 + 表单快照 |
| flow_task | 审批任务 | 待办与已办 |
| flow_record | 审批记录 | 轨迹（只增不改） |
| biz_seq | 单号序列 | 实例号原子发号 |

与需求 6.2 的差异（有意简化，已登记）：sys_dict_type/sys_dict_data 合并为单表 sys_dict；form_def_version 不单独建表（版本号随 form_def 递增，快照存实例）；flow_model_version 不单独建表（版本号 + node_json 随模型更新，实例侧固化 flow_version 与轨迹）；flow_form_snapshot 合并进 flow_instance（form_data_json/form_schema_json）；flow_cc、flow_delegate、msg_*、rpt_*、sys_config、sys_log_* 本期不建。

### 2.3 DDL（MySQL 8.0 权威版本，逐字）

~~~sql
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
  KEY idx_flow_instance_status (status)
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
  source_type    TINYINT      NOT NULL DEFAULT 0 COMMENT '0正常 1加签 2转办 3委托（V1 仅 0）',
  source_task_id BIGINT       NULL,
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
  KEY idx_flow_task_instance (instance_id, node_code)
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
~~~

注：form_def 与 flow_model 同时存在业务字段 version_no（业务版本）与 version_no_row（乐观锁），实现时乐观锁列映射到 version_no_row，禁止混用。

### 2.4 H2 兼容（MySQL → H2 机械替换规则）

H2 版本：2.1.214（Spring Boot 2.7.18 BOM 管理）。连接串（默认 profile=h2）：

~~~
jdbc:h2:file:./data/approval;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_ON_EXIT=FALSE;AUTO_SERVER=TRUE
~~~

db/h2/schema.sql 必须由 db/mysql/schema.sql 按下列规则逐条转换，不允许手工改结构：

| # | MySQL 写法 | H2 写法 | 说明 |
| --- | --- | --- | --- |
| H1 | 表尾 ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='x' | 整段删除 | H2 无引擎与字符集 |
| H2 | 列级 COMMENT 'x' | 删除 | 保持两边脚本结构一致，注释只留在 MySQL 版 |
| H3 | MEDIUMTEXT | CLOB | H2 无 MEDIUMTEXT |
| H4 | DATETIME | TIMESTAMP | H2 的 DATETIME 在 MySQL 模式下可用，但 TIMESTAMP 语义更明确 |
| H5 | 表内 UNIQUE KEY uk (a,b) | CONSTRAINT uk UNIQUE (a,b) 写在列定义后 | H2 不支持 MySQL 的表内 KEY 语法 |
| H6 | 表内 KEY idx (a) | 移出为独立语句 CREATE INDEX IF NOT EXISTS idx ON t(a) | 同上 |
| H7 | 反引号 | 全部删除 | 本 DDL 未使用反引号，转换后也不得添加 |
| H8 | AUTO_INCREMENT / UNSIGNED / ON UPDATE CURRENT_TIMESTAMP | 禁止使用 | 主键由雪花生成；updated_time 由应用填充 |

H2 注意点（实现必须遵守，均已在 DDL 中规避）：
1. 不使用 ON UPDATE CURRENT_TIMESTAMP（H2 不支持）。
2. 不使用 UNSIGNED、TINYINT(1)、枚举类型。
3. 列名全小写；连接串 DATABASE_TO_LOWER=TRUE，DDL 中不得写带双引号的大写标识符。
4. H2 文件库单实例独占，AUTO_SERVER=TRUE 允许同机多连接；不要多进程同时跑。
5. CREATE TABLE IF NOT EXISTS 在 MySQL 8 与 H2 2.x 均可用，保证重复启动幂等。
6. H2 不做存储过程与触发器，所有业务逻辑在 Java 层。
7. 分页由 MyBatis-Plus 插件生成 LIMIT/OFFSET，两边一致；禁止手写 LIMIT 1,10 这种 MySQL 专有语法。
8. MySQL 侧索引名全局唯一，H2 侧亦同；脚本中索引名已带表名前缀。

### 2.5 初始化数据（data.sql，由 DataInitializer 幂等装载）

装载策略：ApplicationRunner 检查 sys_user 表 count；为 0 才执行 data.sql；否则跳过并打印 skip 日志。所有 id 为固定值，便于前端与冒烟脚本引用。

| 表 | 行数 | 内容 |
| --- | --- | --- |
| sys_dept | 3 | 1 集团总部(parent 0, leader 1001)；2 技术部(parent 1, leader 1002)；3 人事部(parent 1, leader 1003) |
| sys_user | 5 | 1001 admin/Admin@123 系统管理员 部门1；1002 zhang.lei/Test@123 张雷 部门2；1003 li.na/Test@123 李娜 部门3；1004 wang.fang/Test@123 王芳 部门2 上级1002；1005 zhao.min/Test@123 赵敏 部门3 上级1003 |
| sys_role | 3 | 1 ADMIN 超级管理员 data_scope=1；2 FLOW_ADMIN 流程管理员 data_scope=3；3 EMPLOYEE 普通员工 data_scope=4 |
| sys_user_role | 5 | 1001→1；1002→3；1003→3；1004→3；1005→3 |
| sys_menu | 23 | M1 工作台 /（无 perm）；C2 待办 /todo apv:task:list；C3 我发起的 /mine apv:instance:list；M4 管理 /admin（无 perm）；C5 模板管理 /template flow:model:list；C6 用户管理 /user system:user:list；F7 system:user:add（父6）；F8 system:user:edit（父6）；F9 system:user:remove（父6）；F10 form:def:add（父5）；F11 form:def:edit（父5）；F12 form:def:publish（父5）；F13 flow:model:add（父5）；F14 flow:model:edit（父5）；F15 flow:model:publish（父5）；F16 apv:instance:add（父2）；F17 apv:task:approve（父2）；F18 apv:instance:withdraw（父3）；F19 system:dept:list（父6）；F20 system:role:list（父6）；F21 system:menu:list（父6）；F22 form:def:list（父5）；F23 apv:instance:terminate（父4） |
| sys_role_menu | — | ADMIN 全 23 条；FLOW_ADMIN 1,2,3,4,5,10,11,12,13,14,15,22；EMPLOYEE 1,2,3,16,17,18 |
| sys_dict | 8 | leave_type: 事假/年假/病假/调休；flow_category: 人事/财务/采购/行政（4 条，共 8 条） |
| form_def | 1 | id 3001，leave_form 请假申请，status=1，version_no=1，schema 见 3.5 示例 |
| flow_model | 1 | id 4001，leave_flow 请假审批，category 人事，form_code leave_form，status=1，version_no=1，node_json 见 5.2 示例 |

口令装载细节：口令列存 hex(pbkdf2(password, salt, 10000, 256bit))。BE-02 必须先提供 CLI（com.ac.common.util.PasswordCli，main 方法接收明文与盐，打印 hex）生成 5 个用户的摘要后写入 data.sql；盐为 32 位十六进制随机串，可固定写死以便复现。

### 2.6 枚举与状态字典（前后端逐字一致）

实例状态 flow_instance.status（TINYINT）：

| 值 | 名称 | 可流转至 | 触发 |
| --- | --- | --- | --- |
| 0 | 草稿 DRAFT | 1 | V1 不产生（无草稿） |
| 1 | 审批中 RUNNING | 2,3,5 | 提交成功 |
| 2 | 已通过 APPROVED | 无 | 到达 end 节点 |
| 3 | 已拒绝 REJECTED | 无 | 任一审批节点拒绝 |
| 4 | 已撤销 WITHDRAWN | 无 | 发起人撤回（V1 不回草稿） |
| 5 | 已终止 TERMINATED | 无 | 管理员终止 |

任务状态 flow_task.task_status（TINYINT）：

| 值 | 名称 | 说明 |
| --- | --- | --- |
| 0 | 待处理 PENDING | 新生成 |
| 1 | 已同意 APPROVED | 处理人同意 |
| 2 | 已拒绝 REJECTED | 处理人拒绝 |
| 3 | 已转办 TRANSFERRED | V1 不产生 |
| 4 | 已退回 RETURNED | 执行退回的任务 |
| 5 | 已失效 INVALID | 或签他人已处理、实例拒绝/撤销/终止、同节点其他任务 |
| 6 | 已加签 ADD_SIGNED | V1 不产生 |

节点类型 nodeType（字符串）：start、approval、cc、condition、end。
审批人规则 ruleType（字符串）：USER、ROLE、DEPT_LEADER、INITIATOR（以上 V1 实现）；LEADER_LEVEL、DEPT_MEMBER、SELF_SELECT、FORM_FIELD（V1 保留，发布校验 61008 拒绝）。
签核模式 signMode（字符串）：ANY、ALL（V1 实现）；SEQ（V1 发布校验 61008 拒绝）。
记录动作 flow_record.action（字符串）：SUBMIT、APPROVE、REJECT、RETURN、WITHDRAW、TERMINATE。
条件运算符 operator（字符串）：EQ、NE、GT、GE、LT、LE、CONTAINS、NOT_CONTAINS、IS_EMPTY、NOT_EMPTY。
布尔类字段：status 0/1、deleted 0/1、timeout_flag 0/1、allow_withdraw 0/1、visible 0/1。

## 3 REST 接口清单

### 3.1 通用约定

1. 前缀 /api/v1；资源复数；动作用方法表达；路径变量用 {id}。
2. 响应包（所有接口，含错误）：{ "code": 0, "msg": "success", "data": {...}, "traceId": "8f3c..." }。
3. 成功 code=0；失败 code 见 3.2，msg 为可直接展示的中文；data 为 null。
4. 分页请求参数：pageNum（从 1 开始，默认 1）、pageSize（默认 10，最大 100）。分页响应 data：{ "list": [], "total": 0, "pageNum": 1, "pageSize": 10 }。
5. 鉴权：请求头 Authorization: Bearer <token>；未登录/令牌失效 → 40100。
6. 追踪：请求头 X-Trace-Id 可传入（不传则服务端生成），响应头 X-Trace-Id 回写，body traceId 同值。
7. 时间：请求与响应均为字符串 yyyy-MM-dd HH:mm:ss，时区 Asia/Shanghai。
8. 幂等：写操作支持请求头 Idempotency-Key（V1 仅实例提交使用，重复键返回首次结果）。
9. Content-Type: application/json;charset=UTF-8。
10. 权限：接口级权限标识见总表「权限」列，无权限 → 40300；权限标识全集共 21 个（system:user:list/add/edit/remove、system:dept:list、system:role:list、system:menu:list、form:def:list/add/edit/publish、flow:model:list/add/edit/publish、apv:instance:add/withdraw/terminate、apv:task:list/approve）。
11. 超管通配：role_code=ADMIN 的用户，GET /auth/userinfo 的 perms 返回 ["*"]，@RequirePerm 拦截器遇 "*" 直接放行；其余角色按 sys_role_menu 展开具体标识。

### 3.2 错误码

| code | 含义 | 触发场景 |
| --- | --- | --- |
| 0 | 成功 | — |
| 40001 | 参数校验失败 | 必填缺失、格式错、表单 Schema 校验失败 |
| 40100 | 未登录或令牌失效 | 无 token、token 过期、签名错 |
| 40101 | 账号或口令错误 | 登录失败 |
| 40102 | 账号已停用 | status=0 或 deleted=1 |
| 40300 | 无权限 | 缺少权限标识、非实例参与人 |
| 40400 | 资源不存在 | id 查不到 |
| 40900 | 数据冲突或重复提交 | 账号重复、编码重复、被引用禁止修改 |
| 42900 | 请求过于频繁 | V1 预留 |
| 50000 | 系统内部错误 | 未捕获异常 |
| 61001 | 流程未发布或已停用 | 发起时 flow_model.status != 1 |
| 61002 | 流程状态不允许操作 | 实例状态非 1 时做审批/退回/撤回 |
| 61003 | 非当前处理人 | 任务 assignee 与登录用户不符 |
| 61004 | 任务已处理 | task_status != 0 |
| 61005 | 退回目标非法 | 目标节点不在已完成节点集 |
| 61006 | 审批人为空 | 审批人解析结果为空 |
| 61007 | 下一节点解析失败 | 无匹配连线、超出跳转上限、DSL 与实例不一致 |
| 61008 | 流程定义非法 | 发布校验失败、含 V1 不支持的规则 |

### 3.3 接口总表（38 个，含 ping）

| # | 方法 | 路径 | 权限 | 入参要点 | 出参 data 要点 |
| --- | --- | --- | --- | --- | --- |
| 1 | GET | /api/v1/ping | 公开 | 无 | "pong" |
| 2 | POST | /api/v1/auth/login | 公开 | body: username, password | token, tokenType="Bearer", expiresIn=7200, userId, username, realName |
| 3 | POST | /api/v1/auth/logout | 已登录 | 无 | null |
| 4 | GET | /api/v1/auth/userinfo | 已登录 | 无 | userId, username, realName, deptId, deptName, roles[], perms[] |
| 5 | GET | /api/v1/users | system:user:list | pageNum, pageSize, keyword（账号/姓名/工号）, deptId, status | 分页；项：id, username, realName, userNo, deptId, deptName, phone, email, leaderId, leaderName, status, roleIds[], roleNames[], createdTime |
| 6 | GET | /api/v1/users/{id} | system:user:list | id | 同上单项 |
| 7 | POST | /api/v1/users | system:user:add | username, password, realName, userNo, deptId, phone, email, leaderId, status, roleIds[], remark | { id } |
| 8 | PUT | /api/v1/users/{id} | system:user:edit | realName, userNo, deptId, phone, email, leaderId, status, roleIds[], remark（username 不可改，password 不经此接口） | null |
| 9 | DELETE | /api/v1/users/{id} | system:user:remove | id（逻辑停用 status=0） | null |
| 10 | POST | /api/v1/users/{id}/reset-password | system:user:edit | newPassword | null |
| 11 | GET | /api/v1/depts/tree | system:dept:list | status（可选，默认只返回 1） | 树：id, parentId, deptName, deptCode, leaderId, leaderName, sortNo, status, children[] |
| 12 | GET | /api/v1/roles | system:role:list | status（可选） | 列表：id, roleCode, roleName, dataScope, status |
| 13 | GET | /api/v1/menus/tree | system:menu:list | 无 | 树：id, parentId, menuName, menuType, path, perm, icon, sortNo, children[] |
| 14 | GET | /api/v1/dicts/{dictType} | 已登录 | dictType 路径变量 | 列表：dictCode, dictLabel, tagType, sortNo |
| 15 | GET | /api/v1/forms | form:def:list | pageNum, pageSize, keyword | 分页；项：id, formCode, formName, versionNo, status, fieldCount, updatedTime |
| 16 | GET | /api/v1/forms/{id} | form:def:list | id | id, formCode, formName, versionNo, status, schemaJson（字符串）, remark |
| 17 | POST | /api/v1/forms | form:def:add | formCode, formName, schemaJson, remark | { id } |
| 18 | PUT | /api/v1/forms/{id} | form:def:edit | formName, schemaJson, remark | null |
| 19 | POST | /api/v1/forms/{id}/publish | form:def:publish | 无 | null（versionNo+1，status=1） |
| 20 | GET | /api/v1/flows | flow:model:list | pageNum, pageSize, keyword, status | 分页；项：id, flowCode, flowName, category, formCode, formName, versionNo, status, updatedTime |
| 21 | GET | /api/v1/flows/{id} | flow:model:list | id | id, flowCode, flowName, category, formCode, formName, versionNo, status, nodeJson, allowWithdraw, remark |
| 22 | POST | /api/v1/flows | flow:model:add | flowCode, flowName, category, formCode, nodeJson, allowWithdraw, remark | { id } |
| 23 | PUT | /api/v1/flows/{id} | flow:model:edit | flowName, category, formCode, nodeJson, allowWithdraw, remark | null |
| 24 | POST | /api/v1/flows/{id}/publish | flow:model:publish | 无 | null（校验 5.7 全部通过才成功） |
| 25 | POST | /api/v1/flows/{id}/disable | flow:model:publish | 无 | null（status=2） |
| 26 | GET | /api/v1/flows/startable | 已登录 | 无 | 列表：flowCode, flowName, category, formCode, formName, remark, fieldCount |
| 27 | POST | /api/v1/instances | apv:instance:add | flowCode, title, formData（对象）, Idempotency-Key（头） | instanceId, instanceNo, status |
| 28 | GET | /api/v1/instances/mine | 已登录 | pageNum, pageSize, status（可选，逗号分隔）, flowCode, keyword | 分页；项：id, instanceNo, title, flowCode, flowName, status, currentNodeName, startTime, endTime |
| 29 | GET | /api/v1/instances/{id} | 已登录（参与人） | id | instance{...}, formSchema, formData, records[], currentTasks[], canApprove, canWithdraw |
| 30 | GET | /api/v1/instances/{id}/returnable-nodes | 已登录（当前处理人） | id | 列表：nodeCode, nodeName |
| 31 | POST | /api/v1/instances/{id}/withdraw | apv:instance:withdraw | 无 | null |
| 32 | POST | /api/v1/instances/{id}/terminate | apv:instance:terminate | reason | null |
| 33 | GET | /api/v1/tasks/todo | apv:task:list | pageNum, pageSize, flowCode, keyword, timeoutOnly（0/1） | 分页；项：taskId, instanceId, instanceNo, title, flowName, initiatorName, nodeName, startTime, dueTime, timeoutFlag, taskStatus |
| 34 | GET | /api/v1/tasks/done | apv:task:list | pageNum, pageSize, flowCode, keyword | 分页；项：taskId, instanceId, instanceNo, title, flowName, nodeName, taskStatus, opinion, handleTime |
| 35 | GET | /api/v1/tasks/count | 已登录 | 无 | { todoCount } |
| 36 | POST | /api/v1/tasks/{taskId}/approve | apv:task:approve | opinion | instanceStatus, currentNodeCode, currentNodeName |
| 37 | POST | /api/v1/tasks/{taskId}/reject | apv:task:approve | opinion | instanceStatus |
| 38 | POST | /api/v1/tasks/{taskId}/return | apv:task:approve | opinion, targetNodeCode | instanceStatus, currentNodeCode, currentNodeName |

（共 38 个 = 1 个 ping + 37 个业务接口；编号 1-38 连续，实现时按编号对账。）

### 3.4 关键接口明细

**登录 POST /api/v1/auth/login**

请求：
~~~json
{ "username": "admin", "password": "Admin@123" }
~~~
响应 data：
~~~json
{ "token": "eyJhbGciOiJIUzI1NiJ9.xxx.yyy", "tokenType": "Bearer", "expiresIn": 7200,
  "userId": 1001, "username": "admin", "realName": "系统管理员" }
~~~
失败：40101 账号或口令错误 / 40102 账号已停用。口令校验：hex(pbkdf2(明文, salt, 10000, 256)) 与库值等值比较。

**当前用户 GET /api/v1/auth/userinfo** → data：
~~~json
{ "userId": 1002, "username": "zhang.lei", "realName": "张雷", "deptId": 2, "deptName": "技术部",
  "roles": ["EMPLOYEE"],
  "perms": ["apv:task:list", "apv:instance:add", "apv:task:approve"] }
~~~

**发起审批 POST /api/v1/instances**

请求头：Authorization、Idempotency-Key（可选）、X-Trace-Id（可选）
~~~json
{ "flowCode": "leave_flow", "title": "王芳的请假申请（3.5 天）",
  "formData": { "leaveType": "annual", "startDate": "2026-12-15", "endDate": "2026-12-19", "days": 4, "reason": "年假出行" } }
~~~
响应 data：{ "instanceId": 5001, "instanceNo": "AP20261214000001", "status": 1 }
校验顺序：1) flow 发布态（61001）；2) 表单必填/类型/长度按 form_def.schema_json（40001）；3) 审批人解析（61006）；4) 生成实例 + 首节点任务。

**实例详情 GET /api/v1/instances/{id}** → data：
~~~json
{ "instance": { "id": 5001, "instanceNo": "AP20261214000001", "title": "王芳的请假申请（3.5 天）",
    "flowCode": "leave_flow", "flowName": "请假审批", "status": 1,
    "initiatorId": 1004, "initiatorName": "王芳", "deptName": "技术部",
    "currentNodeCode": "n_leader", "currentNodeName": "直属主管审批",
    "startTime": "2026-12-14 10:30:00", "endTime": null },
  "formSchema": "<form_def.schema_json 原文>",
  "formData": { "leaveType": "annual", "days": 4 },
  "records": [
    { "recordId": 7001, "nodeCode": "n_start", "nodeName": "开始", "action": "SUBMIT",
      "operatorId": 1004, "operatorName": "王芳", "opinion": "提交审批", "targetNodeCode": null,
      "createTime": "2026-12-14 10:30:00" }
  ],
  "currentTasks": [
    { "taskId": 6001, "nodeCode": "n_leader", "nodeName": "直属主管审批",
      "assigneeId": 1002, "assigneeName": "张雷", "taskStatus": 0, "createTime": "2026-12-14 10:30:00" }
  ],
  "canApprove": false,
  "canWithdraw": true }
~~~
规则：非参与人（发起人/处理人/记录操作人）→ 40300。canApprove = 当前登录人存在 task_status=0 的任务；canWithdraw = 发起人本人 且 instance.status=1 且 records 中无 APPROVE/REJECT。

**待办 GET /api/v1/tasks/todo** → data.list 项：
~~~json
{ "taskId": 6001, "instanceId": 5001, "instanceNo": "AP20261214000001", "title": "王芳的请假申请（3.5 天）",
  "flowName": "请假审批", "initiatorName": "王芳", "nodeName": "直属主管审批",
  "startTime": "2026-12-14 10:30:00", "dueTime": "2026-12-15 10:30:00", "timeoutFlag": 0, "taskStatus": 0 }
~~~
排序：create_time DESC（默认）。

**同意 POST /api/v1/tasks/{taskId}/approve** body：{ "opinion": "同意" } → data：{ "instanceStatus": 1, "currentNodeCode": "n_cond", "currentNodeName": "请假天数判断" }；若推进到 end，data 为 { "instanceStatus": 2, "currentNodeCode": "n_end", "currentNodeName": "结束" }。

**拒绝 POST /api/v1/tasks/{taskId}/reject** body：{ "opinion": "不同意" } → data：{ "instanceStatus": 3 }。

**退回 POST /api/v1/tasks/{taskId}/return** body：{ "opinion": "请补充材料", "targetNodeCode": "n_leader" } → data：{ "instanceStatus": 1, "currentNodeCode": "n_leader", "currentNodeName": "直属主管审批" }。

**表单保存 POST /api/v1/forms** body：
~~~json
{ "formCode": "leave_form", "formName": "请假申请", "schemaJson": "...", "remark": "演示表单" }
~~~
schemaJson 必须是合法 JSON 且能被 3.5 结构解析，否则 40001。formCode 全局唯一，重复 40900。

**流程发布 POST /api/v1/flows/{id}/publish**：无 body；失败返回 61008 并把首个失败项写进 msg，例如「流程定义非法：条件节点 n_cond 缺少默认连线」。

### 3.5 表单 Schema 结构（form_def.schema_json，逐字）

~~~json
{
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
}
~~~

字段名与取值：
- widget 枚举：input、textarea、number、amount、date、datetime、select、radio、checkbox、dept、user、text。
- fields 项必含：fieldKey、label、widget、required、span；可选：readonly、hidden、placeholder、defaultValue、dictType、options、rules。
- rules 支持：required（与字段 required 同义且以字段为准）、maxLength、min、max、precision、pattern。
- options 项结构：{ "label": "显示名", "value": "存储值" }；dictType 非空时前端优先取字典接口，options 忽略。
- 后端校验只做：必填、类型（number/amount 为数值，date/datetime 匹配日期格式）、maxLength、min/max、pattern；不做跨字段联动（V1 不做联动）。

### 3.6 统一响应对照（前端 api.js 必读）

- HTTP 200 且 code=0 → resolve(data)，页面只拿 data。
- code=40100 → 清 token、跳 #/login，不弹错误。
- code 其他非 0 → ElMessage.error(msg)，reject。
- HTTP 非 200 → 同样按 body code 处理；无 body 时提示「网络异常」。
- 请求头固定带 Authorization 与 X-Trace-Id（前端可选生成），Content-Type: application/json。

## 4 前端页面与路由清单

### 4.1 运行形态（零构建）

1. 纯静态：web/index.html 直接以 script 标签加载 web/vendor/ 下 UMD 资产与本项目 js，浏览器直接跑。
2. vendor 清单（必须从本机 npm 缓存复制到 web/vendor/，文件名逐字）：
   - vue.min.js（Vue 2.7.16 完整版，含模板编译器；禁止 vue.runtime.min.js）
   - vue-router.min.js（3.6.5）
   - axios.min.js（1.6.8）
   - element-ui.js（2.15.14）+ element-ui.css + fonts/element-icons.woff、element-icons.ttf
3. 组件写法：Vue.component 注册 + template 字符串；不使用 .vue 文件（无 webpack 编译器）。
4. 状态：不用 Vuex，用 Vue.observable 单例（web/js/store.js）：{ token, user, perms, menus }。
5. 路由：hash 模式，由后端静态资源直接托管 index.html，无需 rewrite 规则。
6. 静态托管：Spring Boot 配置 spring.web.resources.static-locations=classpath:/static/,file:./web/，启动后访问 http://127.0.0.1:8080/ 即 index.html。
7. 兼容：Chrome/Edge 最近两个大版本；ES5 语法为主（可用 let/const 与箭头函数），禁用可选链与 ??。

### 4.2 路由表（逐字）

| # | 路径（hash） | name | 组件文件 | 是否需要登录 | 挂载布局 | 对应菜单 |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | #/login | login | js/views/login.js | 否 | 无 | — |
| 2 | #/ | — | 重定向到 #/todo | 是 | 是 | — |
| 3 | #/todo | todo | js/views/todo.js | 是 | 是 | 待办 |
| 4 | #/mine | mine | js/views/mine.js | 是 | 是 | 我发起的 |
| 5 | #/instance/:id | instance | js/views/instance.js | 是 | 是 | 待办/我发起的跳入 |
| 6 | #/template | template | js/views/template.js | 是 | 是 | 模板管理 |
| 7 | #/user | user | js/views/user.js | 是 | 是 | 用户管理 |
| 8 | 其他 | — | 重定向到 #/todo | 是 | 是 | — |

路由守卫：store.token 为空且目标非 login → replace(#/login)；已登录访问 #/login → replace(#/todo)。

### 4.3 页面要点

**登录页（#/login）**：居中卡片，标题「审批中心」，账号/口令输入框，回车提交，按钮 loading；校验失败展示后端 msg；成功后存 token 与 user，拉 userinfo 与 menus，跳 #/todo。

**布局（js/views/layout.js，非路由页）**：左侧 el-menu（按 perms 过滤菜单项，菜单与路由 path 一一对应）、顶部右侧用户名下拉（个人信息只读、退出登录）；主体 region 用 router-view 渲染子页；待办数量角标由 GET /tasks/count 每 60 秒刷新。

**待办（#/todo）**：筛选（流程下拉、关键字、仅超时开关）；表格列：标题（点击进详情）、单号、流程、发起人、当前节点、发起时间、剩余时限、状态；操作列：同意/拒绝/退回（退回弹窗需选目标节点，选项来自 /instances/{id}/returnable-nodes）；分页 pageNum/pageSize；同意/拒绝/退回弹窗共用 approve-dialog.js，opinion 必填 ≤500 字。

**我发起的（#/mine）**：状态筛选（全部/审批中/已通过/已拒绝/已撤销）、流程筛选、关键字；表格：标题、单号、流程、当前节点、状态标签（el-tag 颜色映射见 4.4）、发起时间、结束时间；操作列：查看详情。

**详情（#/instance/:id）**：上：单据标题、单号、状态标签、发起人/部门/时间；左：表单快照渲染（form-renderer.js 按 schema_json 的 fields 与 widget 只读渲染）；右：时间轴（flow-trace.js 渲染 records，节点名+处理人+动作中文+意见+时间，当前节点高亮）；底部：若 canApprove 显示操作按钮区（与待办同一弹窗组件）。不显示任何编辑入口。

**模板管理（#/template）**：el-tabs 两个 tab。
- tab「表单定义」：列表（表单名/编码/版本/状态/更新时间）+ 新建/编辑/发布；编辑弹窗含 formCode（新建可填、编辑只读）、formName、schemaJson 文本域 + JSON.parse 预校验、remark。
- tab「流程模型」：列表（流程名/编码/分类/绑定表单/版本/状态）+ 新建/编辑/发布/停用；编辑弹窗含 flowCode（新建可填、编辑只读）、flowName、category（字典 flow_category 下拉）、formCode（已发布表单下拉）、nodeJson 文本域 + JSON 校验、allowWithdraw 开关、remark。发布失败把后端 msg 原样展示（含失败项）。

**用户管理（#/user）**：筛选（关键字、部门树选择、状态下拉）；表格：账号、姓名、部门、手机、角色、状态、创建时间；新建/编辑弹窗：username（新建可填、编辑只读）、realName、userNo、deptId（el-cascader 或 el-select 树，取 /depts/tree）、roleIds 多选、phone、email、leaderId（人员下拉，取 /users）、status 开关、重置口令按钮；停用二次确认。

### 4.4 展示映射约定

实例状态 → 文案/标签：1 审批中 warning、2 已通过 success、3 已拒绝 danger、4 已撤销 info、5 已终止 info。
任务状态 → 文案：0 待处理、1 已同意、2 已拒绝、4 已退回、5 已失效。
动作 → 文案：SUBMIT 提交、APPROVE 同意、REJECT 拒绝、RETURN 退回、WITHDRAW 撤回、TERMINATE 终止。
超时标识：timeoutFlag=1 → 行内 el-tag danger「超时」。

## 5 流程引擎简化实现说明

### 5.1 范围与原则

1. 只做「线性主干 + 条件分支」：从 start 出发，经 approval / cc / condition 节点，到达 end。
2. 任务表驱动：待办即 flow_task；实例当前节点即 flow_instance.current_node_code；所有流转由任务状态变化触发，不引入内存态流程对象。
3. 不做并行网关、不做会签内依次审批、不做加签转办委托、不做定时超时动作（只算 due_time 与 timeout_flag 供展示）。
4. 一个审批动作 = 一个数据库事务；所有状态变更带「前置状态条件」更新，天然防并发双处理。

### 5.2 节点 DSL（node_json，逐字）

~~~json
{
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
}
~~~

字段约束：
- nodeType ∈ start|approval|cc|condition|end；start 恰好 1 个，end 至少 1 个。
- approval 节点必含 approverRule.ruleType（V1 允许 USER/ROLE/DEPT_LEADER/INITIATOR）与 signMode（ANY/ALL）；values 对 USER 为用户 id 字符串数组、对 ROLE 为角色编码数组、对 DEPT_LEADER/INITIATOR 为空数组。
- edgeType ∈ normal|condition|default；condition/default 只允许从 condition 节点出发；每个 condition 节点必须有且仅有一条 default 出边。
- 非 condition 节点有且仅有一条 normal 出边（end 节点无出边）。
- expressions 项：{ field, operator, value }；operator ∈ EQ/NE/GT/GE/LT/LE/IN/IS_EMPTY/NOT_EMPTY 之并集见 2.6；value 对 IN 为数组，其余为标量或字符串。
- 节点在拓扑上必须无环（由发布校验判定，不依赖引擎）。

### 5.3 审批人解析（ApproverResolver）

输入：rule、实例（发起人、部门）、表单数据。输出：去重后的启用用户列表（status=1 且 deleted=0）。

| ruleType | 解析 | 空结果 |
| --- | --- | --- |
| USER | values 中用户 id 逐个查 sys_user | 61006 |
| ROLE | values 为角色编码 → sys_role → sys_user_role → sys_user | 61006 |
| DEPT_LEADER | 实例 dept_id 指向部门的 sys_dept.leader_id；为空则向上找 parent 部门，最多 5 层 | 61006 |
| INITIATOR | 实例 initiator_id | 不可能为空 |

V1 不做：LEADER_LEVEL、DEPT_MEMBER、SELF_SELECT、FORM_FIELD（发布期即拒绝）。

### 5.4 流转算法（按步骤实现）

提交（InstanceService.submit）：
1. 校验 flow_model.status=1 且 deleted=0，否则 61001；校验表单（3.5 规则）40001。
2. 生成 instance_no：biz_seq 按 key = "instance:" + yyyyMMdd 原子自增（先 UPDATE ... SET seq_value = seq_value + 1 WHERE seq_key=?，影响 0 行则 INSERT，再 SELECT 取值）；格式 AP + yyyyMMdd + 6 位左补零。
3. 插入 flow_instance：status=1、current_node_code/name=start 节点、form_data_json/form_schema_json 快照、start_time=now。
4. 写 flow_record：action=SUBMIT、node_code=start、operator=发起人。
5. 推进到 start 的下一节点（advance，见下）。

处理（TaskService.approve / reject / return）：先做「前置校验 → 条件更新 → 记录 → 推进」四步，细节见 5.5、5.6。

推进 advance(instance, fromNodeCode)：
1. node = DSL 节点；若 nodeType=end → 实例 status=2、end_time=now、duration_seconds 计算，事务结束。
2. 若 nodeType=approval → 解析审批人，生成任务（每人一条 task_status=0、sign_mode、due_time=now+dueHours、timeout_flag=0），实例 current_node 更新为该节点，事务结束。
3. 若 nodeType=cc → 不生成任务、不写记录，取唯一 normal 出边继续（跳转计数 +1，最多 50 跳）。
4. 若 nodeType=condition → 按 5.4.1 选边得到 to，跳转计数 +1，若 to 为 condition 继续，否则按上面规则处理（最多 50 跳，超限 61007）。
5. 若 nodeType=start → 取唯一 normal 出边继续。

5.4.1 条件选边（ConditionEvaluator）：
- 取出边：先 condition 边按 priority 升序逐条求值，命中即选；都不中再取 default 边；没有 default → 61007。
- 表达式的真值：按 logic=AND/OR 组合 expressions；空 expressions 视为 true。
- 取值：字段优先从 form_data_json 取；特殊字段支持 initiatorDeptId（取实例 dept_id）、initiatorId。
- 比较：数值型字段（number/amount）与 value 都转 BigDecimal 比较；日期按 yyyy-MM-dd 字符串字典序比较（V1 已约束格式，等价于时间序）；字符串 EQ/NE 精确匹配，CONTAINS 子串，IS_EMPTY 判空字符串/空数组/null。

节点完成判定（approve 之后）：
- signMode=ANY：本人同意即节点完成；同节点其他 task_status=0 的任务置 5。
- signMode=ALL：仅当同节点不存在 task_status=0 的任务时节点完成，否则事务结束（实例 current_node 不变）。
- 节点完成 → advance(instance, 当前节点)。

### 5.5 退回 / 撤回 / 终止

退回（TaskService.returnTask）：
1. 校验：instance.status=1（61002）；task.task_status=0（61004）；task.assignee_id=当前用户（61003）；目标节点 ∈ 该实例已完成审批节点集（61005）。已完成节点集 = SELECT DISTINCT node_code FROM flow_record WHERE instance_id=? AND action='APPROVE'。
2. 事务内：当前任务 task_status=4、handle_time=now、opinion 落库；同实例同节点其他 task_status=0 的任务置 5；写 record（action=RETURN、target_node_code）；解析目标节点审批人并重建任务（task_status=0，due_time 重算，source_type=0）；更新实例 current_node_code/name 为目标节点。
3. 退回后不恢复历史任务，只按目标节点重新生成任务；从目标节点继续按 advance 线性推进。

撤回（仅发起人）：instance.status 必须=1 且 records 中不存在 APPROVE/REJECT；否则 61002。事务内：当前节点所有 task_status=0 → 5；实例 status=4、end_time=now；record action=WITHDRAW。撤回后不回到草稿（V1 无草稿）。

终止：权限 apv:instance:terminate（ADMIN）；实例 status=1 → 5、end_time=now；所有待处理任务 → 5；record action=TERMINATE（opinion 存 reason）。

### 5.6 并发、幂等与一致性

1. 任务处理采用条件更新：UPDATE flow_task SET task_status=?, handle_time=?, opinion=? WHERE id=? AND task_status=0；影响行数=0 → 61004。先做归属校验再更新，保证 61003 与 61004 可区分。
2. 实例推进同理：UPDATE flow_instance SET ... WHERE id=? AND status=1 AND version_no=?（乐观锁）；影响行数=0 → 61002。
3. 提交幂等：Idempotency-Key 非空时，实例表不加列，改用 biz_seq 之外的轻量做法——V1 采用「同 initiator + 同 flowCode + 同 form_data_json 摘要 + 60 秒内」查重，命中直接返回已有实例（避免重复点击）。
4. 单号唯一由 uk_flow_instance_no 兜底，冲突时重试一次后报 40900。
5. 事务边界：Service 方法级 @Transactional(rollbackFor=Exception.class)；引擎内部不嵌套新事务。

### 5.7 发布期静态校验（FlowDslValidator，任一失败 → 61008 并返回首项 msg）

1. JSON 可解析，且含 flowCode/startNode/nodes/edges。
2. startNode 指向的节点存在且 nodeType=start；start 节点恰好 1 个；end 节点至少 1 个。
3. 所有节点 nodeCode 唯一且非空；nodeType 合法。
4. 除 end 外每个节点恰好有 1 条 normal 出边（condition 节点除外：允许 0 条 normal，但 condition 边与 default 边合计 ≥1）；end 无出边。
5. 每个 condition 节点恰好 1 条 default 出边，且 condition 出边的 expressions 均含合法 operator。
6. 从 start 节点出发可遍历到全部节点（无孤立节点）。注意：条件分支的 default 边是遍历必走边，故用「全部出边」做可达性。
7. 无环：从 start 做 DFS 检测回边，存在环 → 拒绝（退回能力不靠环实现）。
8. approval 节点 approverRule.ruleType ∈ {USER,ROLE,DEPT_LEADER,INITIATOR}，signMode ∈ {ANY,ALL}；USER 的 values 非空且用户存在；ROLE 的 values 非空且角色存在。
9. 引用的 form_code 存在且 form_def.status=1。

## 6 任务拆解索引

详见 TASKS.json（15 项：后端 BE-01..BE-10，前端 FE-01..FE-05）。

| 任务 | 主题 | 依赖 | 对应本文件章节 |
| --- | --- | --- | --- |
| BE-01 | 工程骨架与公共层 | — | 0.4、1、3.1、3.2 |
| BE-02 | DDL 与初始化数据 | BE-01 | 2.3、2.4、2.5 |
| BE-03 | 登录鉴权与权限拦截 | BE-02 | 3.3(2-4)、3.2 |
| BE-04 | 系统管理接口 | BE-03 | 3.3(5-14) |
| BE-05 | 表单定义接口 | BE-03 | 3.3(15-19)、3.5 |
| BE-06 | 流程模型与发布校验 | BE-05 | 3.3(20-26)、5.2、5.7 |
| BE-07 | 流程引擎与发起审批 | BE-06 | 3.3(27)、5.3、5.4 |
| BE-08 | 待办与审批动作 | BE-07 | 3.3(30-38)、5.5、5.6 |
| BE-09 | 实例查询与详情轨迹 | BE-08 | 3.3(28-29)、3.4 |
| BE-10 | 演示数据与冒烟脚本 | BE-09 | 2.5、3.4 |
| FE-01 | 静态骨架、登录与请求封装 | BE-03 | 4.1、4.2、3.6 |
| FE-02 | 布局与待办页 | FE-01、BE-08 | 4.3、4.4 |
| FE-03 | 我发起的与详情轨迹 | FE-02、BE-09 | 4.3、3.4 |
| FE-04 | 模板管理页 | FE-01、BE-06 | 4.3、5.2 |
| FE-05 | 用户管理页与联调收尾 | FE-04、BE-04 | 4.3、3.3(5-10) |

## 附录 A 风险登记

| ID | 风险 | 触发条件 | 处置 |
| --- | --- | --- | --- |
| R1 | mybatis-plus 离线缺失 | mvn -o 解析失败 | 降级 spring-jdbc，契约不变（0.4） |
| R2 | h2 离线缺失 | 同上 | 强制 profile=mysql，需本机 MySQL |
| R3 | 前端 vendor 资产缺失 | web/vendor 无 element-ui.js | 由 FE-01 从 npm 缓存复制；仍失败则上报 architect，改用手写 CSS 极简版（接口不变） |
| R4 | 端口 8080 被占 | 启动失败 | 改用 --server.port=18080，验证命令同步 |
| R5 | 雪花 id 前端精度丢失 | JS Number 53 位 | 后端 Jackson 把 Long 序列化为字符串（long 全局配置），前端按字符串处理 id |
| R6 | H2 与 MySQL 脚本漂移 | 手改结构 | 只允许按 2.4 规则机械转换，REVIEW 检查表/列/索引数一致 |

## 附录 B 版本与变更记录

- 2026-12-14 10:38（编排者修订）：① pom 允许 lombok 1.18.30 —— 已验证在 ~/.m2 且离线可编译通过，用于消除样板代码；② 前端第三方库实际可用版本为 element-ui 2.15.7（缓存无 2.15.14），UMD 资产已解包到 src/main/resources/static/vendor/{vue,element-ui,axios}，FE 直接引用，不自行下载；③ spring-boot-starter-security 与 jjwt 在本机 m2 中确认缺失，维持"自研拦截器 + HMAC 令牌"方案。

| 版本 | 日期 | 作者 | 变更 |
| --- | --- | --- | --- |
| V1.0 | 2026-12-14 | architect | 首版冻结：包结构、13 张表 DDL、38 个接口、8 个前端路由、引擎简化实现与 15 项任务拆解 |
