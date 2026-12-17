# 审查（REVIEW）

审查范围：安全（鉴权、敏感数据）、正确性（流程流转）、一致性（契约对齐）。结论 **pass（P1 无阻塞项）**。

## 通过项

1. 鉴权：JWT 形态自签令牌（HmacSHA256 + Base64URL），载荷含 userId/username/iat/exp，服务端逐请求重查用户，删除/停用后旧令牌立即 40102。
2. 越权：@RequirePerm 注解 + 拦截器双层校验；admin 用 * 通配；非管理员按 sys_role_menu 展开；审批动作另校验任务归属（61003）。
3. 会话上下文：UserContext 为 ThreadLocal，afterCompletion 强制 clear()，避免线程池串号。
4. 口令：PBKDF2-HMAC-SHA256 10000 轮 + 16 字节随机盐，data.sql 只存摘要，明文仅出现在注释里的演示说明。
5. 脱敏与错误：未捕获异常统一 50000 且对外不含堆栈；traceId 贯穿响应头与 body。
6. 数据：逻辑删除 + 乐观锁 + 审计字段自动填充；ID 全字符串返回避免 JS 精度丢失。

## 待办（P2/P3，不阻塞本次交付）

| 编号 | 问题 | 建议 |
| --- | --- | --- |
| FIND-1 | /h2-console/** 在鉴权拦截器里被排除，任何能访问端口的人可进控制台 | 生产 profile 关闭 spring.h2.console.enabled，或仅 dev 放行 |
| FIND-2 | 令牌密钥有代码内默认值 app.security.token-secret | 生产必须用环境变量覆盖，并支持轮换 |
| FIND-3 | 令牌 2 小时固定过期，无刷新机制 | V1.1 增加 refresh token 或滑动续期 |
| FIND-4 | 未知路径返回 Spring 默认 error body（非 40400） | 统一 NoHandlerFoundException 映射 |
| FIND-5 | 演示数据里技术部负责人是张雷本人，DEPT_LEADER 规则可自审 | 演示数据改为跨级审批更真实 |
| FIND-6 | 缺少并发压测证据 | 交付前补 100/500 并发基线 |

## 第二轮修复状态（已验证）

| 编号 | 状态 | 证据 |
| --- | --- | --- |
| FIND-1 h2-console 暴露 | 已修复 | 非 dev 下 /h2-console/ 返回 40400，控制台只在 dev profile 打开 |
| FIND-2 令牌密钥硬编码 | 已修复 | 改为 AC_TOKEN_SECRET，用默认值且非 dev 时启动 WARN |
| FIND-4 未知路径非 40400 | 已修复 | 新增 ApiErrorController 统一 40400 |
| FIND-5 自审 | 已修复 | ApproverResolver 剔除发起人→上溯→兜底 admin；实测张雷待办=0、admin 收到任务 |
| 新增 P0 员工无法发起审批 | 已修复 | 新增登录即可读的 GET /flows/{flowCode}/form-schema |
| 新增 已办时间筛选 | 已修复 | /tasks/done 支持 startTime/endTime |
| FIND-3 令牌无刷新 | 未处理 | V1.1 backlog |
| FIND-6 并发压测 | 未处理 | 交付前补充项 |

## 撤销说明

本轮为编排者与测试人员联合复核，未发现需要撤销的臆测缺陷；backend3 在实现中自查出一处引擎真实缺陷（advance() 从已完成节点起步导致同一节点重复生成任务）并已修复，属有效发现。
