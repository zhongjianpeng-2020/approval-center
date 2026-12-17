package com.ac.common.init;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;

/**
 * 初始化装载器（PLAN 2.5）：
 * 1) 先确保 schema 存在（schema.sql 全部 CREATE TABLE IF NOT EXISTS，可重复执行）；
 * 2) 再按 sys_user 行数判断是否装载演示数据，为 0 才执行 data.sql，否则跳过并打印 skip 日志。
 * 因此二次启动既不重复插入，也不会出现主键/唯一键冲突。
 */
@Component
@Order(1)
public class DataInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DataInitializer.class);

    /**
     * 系统管理三域（角色 / 菜单 / 字典）种子菜单 25-30：追加在 data.sql 里，
     * 但 data.sql 只在空库（sys_user=0）时执行；已存在数据的老库由 ensureSystemManageSeed 幂等补齐，
     * 否则升级后老库永远没有这三个菜单页，非 ADMIN 角色也无从授权。
     */
    private static final long[] SYSTEM_MENU_SEED_IDS = {25L, 26L, 27L, 28L, 29L, 30L};
    private static final String[] SYSTEM_MENU_SEED_SQL = {
            "INSERT INTO sys_menu (id, parent_id, menu_name, menu_type, path, perm, icon, sort_no, visible, status, created_by, updated_by) VALUES (25, 4, '角色管理', 'C', '/role', 'system:role:list', 'el-icon-s-custom', 8, 1, 1, 1001, 1001)",
            "INSERT INTO sys_menu (id, parent_id, menu_name, menu_type, path, perm, icon, sort_no, visible, status, created_by, updated_by) VALUES (26, 4, '菜单管理', 'C', '/menu', 'system:menu:list', 'el-icon-menu', 9, 1, 1, 1001, 1001)",
            "INSERT INTO sys_menu (id, parent_id, menu_name, menu_type, path, perm, icon, sort_no, visible, status, created_by, updated_by) VALUES (27, 4, '字典管理', 'C', '/dict', 'system:dict:list', 'el-icon-notebook-2', 10, 1, 1, 1001, 1001)",
            "INSERT INTO sys_menu (id, parent_id, menu_name, menu_type, path, perm, icon, sort_no, visible, status, created_by, updated_by) VALUES (28, 25, '角色维护', 'F', NULL, 'system:role:edit', NULL, 1, 1, 1, 1001, 1001)",
            "INSERT INTO sys_menu (id, parent_id, menu_name, menu_type, path, perm, icon, sort_no, visible, status, created_by, updated_by) VALUES (29, 26, '菜单维护', 'F', NULL, 'system:menu:edit', NULL, 1, 1, 1, 1001, 1001)",
            "INSERT INTO sys_menu (id, parent_id, menu_name, menu_type, path, perm, icon, sort_no, visible, status, created_by, updated_by) VALUES (30, 27, '字典维护', 'F', NULL, 'system:dict:edit', NULL, 1, 1, 1, 1001, 1001)"
    };

    /** 角色菜单种子关联起始 id（与 data.sql 的 5044-5049 对齐）；按权限最小化只补给 ADMIN(role_id=1)。 */
    private static final long ROLE_MENU_SEED_START_ID = 5044L;

    /**
     * 侧边栏路由补全菜单 31-44（工作台：已办/发起审批/抄送我的/我的委托/消息中心/我的草稿；管理：表单管理/部门管理/统计报表/开放应用/部门维护/回调日志/操作日志/审批查询）。
     * 与 25-30 同理：data.sql 只在空库（sys_user=0）执行，老库由 ensureRouterMenuSeed 幂等补齐。
     */
    private static final long[] ROUTER_MENU_SEED_IDS = {31L, 32L, 33L, 34L, 35L, 36L, 37L, 38L, 39L, 40L, 41L, 42L, 43L, 44L};
    private static final String[] ROUTER_MENU_SEED_SQL = {
            "INSERT INTO sys_menu (id, parent_id, menu_name, menu_type, path, perm, icon, sort_no, visible, status, created_by, updated_by) VALUES (31, 1, '已办', 'C', '/done', 'apv:task:list', 'el-icon-finished', 3, 1, 1, 1001, 1001)",
            "INSERT INTO sys_menu (id, parent_id, menu_name, menu_type, path, perm, icon, sort_no, visible, status, created_by, updated_by) VALUES (32, 1, '发起审批', 'C', '/start', 'apv:instance:add', 'el-icon-circle-plus-outline', 4, 1, 1, 1001, 1001)",
            "INSERT INTO sys_menu (id, parent_id, menu_name, menu_type, path, perm, icon, sort_no, visible, status, created_by, updated_by) VALUES (33, 1, '抄送我的', 'C', '/cc', 'apv:instance:list', 'el-icon-message', 5, 1, 1, 1001, 1001)",
            "INSERT INTO sys_menu (id, parent_id, menu_name, menu_type, path, perm, icon, sort_no, visible, status, created_by, updated_by) VALUES (34, 1, '我的委托', 'C', '/delegate', NULL, 'el-icon-share', 6, 1, 1, 1001, 1001)",
            "INSERT INTO sys_menu (id, parent_id, menu_name, menu_type, path, perm, icon, sort_no, visible, status, created_by, updated_by) VALUES (35, 4, '表单管理', 'C', '/form', 'form:def:list', 'el-icon-document', 3, 1, 1, 1001, 1001)",
            "INSERT INTO sys_menu (id, parent_id, menu_name, menu_type, path, perm, icon, sort_no, visible, status, created_by, updated_by) VALUES (36, 4, '部门管理', 'C', '/dept', 'system:dept:list', 'el-icon-office-building', 4, 1, 1, 1001, 1001)",
            "INSERT INTO sys_menu (id, parent_id, menu_name, menu_type, path, perm, icon, sort_no, visible, status, created_by, updated_by) VALUES (37, 4, '统计报表', 'C', '/report', 'report:view', 'el-icon-s-data', 5, 1, 1, 1001, 1001)",
            "INSERT INTO sys_menu (id, parent_id, menu_name, menu_type, path, perm, icon, sort_no, visible, status, created_by, updated_by) VALUES (38, 4, '开放应用', 'C', '/openapp', 'system:user:list', 'el-icon-connection', 6, 1, 1, 1001, 1001)",
            "INSERT INTO sys_menu (id, parent_id, menu_name, menu_type, path, perm, icon, sort_no, visible, status, created_by, updated_by) VALUES (39, 4, '部门维护', 'F', NULL, 'system:dept:edit', NULL, 7, 1, 1, 1001, 1001)",
            "INSERT INTO sys_menu (id, parent_id, menu_name, menu_type, path, perm, icon, sort_no, visible, status, created_by, updated_by) VALUES (40, 1, '消息中心', 'C', '/message', NULL, 'el-icon-bell', 7, 1, 1, 1001, 1001)",
            "INSERT INTO sys_menu (id, parent_id, menu_name, menu_type, path, perm, icon, sort_no, visible, status, created_by, updated_by) VALUES (41, 4, '回调日志', 'C', '/callback-log', 'system:user:list', 'el-icon-connection', 11, 1, 1, 1001, 1001)",
            "INSERT INTO sys_menu (id, parent_id, menu_name, menu_type, path, perm, icon, sort_no, visible, status, created_by, updated_by) VALUES (42, 4, '操作日志', 'C', '/log', 'system:user:list', 'el-icon-document', 12, 1, 1, 1001, 1001)",
            "INSERT INTO sys_menu (id, parent_id, menu_name, menu_type, path, perm, icon, sort_no, visible, status, created_by, updated_by) VALUES (43, 1, '我的草稿', 'C', '/draft', NULL, 'el-icon-edit-outline', 8, 1, 1, 1001, 1001)",
            "INSERT INTO sys_menu (id, parent_id, menu_name, menu_type, path, perm, icon, sort_no, visible, status, created_by, updated_by) VALUES (44, 4, '审批查询', 'C', '/query', 'system:user:list', 'el-icon-search', 13, 1, 1, 1001, 1001)"
    };

    /**
     * 新增菜单 31-44 的种子授权（与 data.sql 的 5050-5078 对齐，行顺序即 id 顺序）：{role_id, menu_id}。
     * ADMIN(1) 14 条（31-39 + 40 消息中心 + 41 回调日志 + 42 操作日志 + 43 我的草稿 + 44 审批查询）；
     * FLOW_ADMIN(2) 7 条（31-37，不含 38 开放应用）+ 43 我的草稿；
     * EMPLOYEE(3) 4 条（31-34）+ 43 我的草稿；消息中心(40) 三个角色均授权；回调日志(41)、操作日志(42) 与审批查询(44) 仅 ADMIN
     * （对应 data.sql 的 5070-5072、5073、5074、5075-5077 与 5078）。
     */
    private static final long ROLE_MENU_ROUTER_SEED_START_ID = 5050L;
    private static final long[][] ROLE_MENU_ROUTER_SEED = {
            {1L, 31L}, {1L, 32L}, {1L, 33L}, {1L, 34L}, {1L, 35L}, {1L, 36L}, {1L, 37L}, {1L, 38L}, {1L, 39L},
            {2L, 31L}, {2L, 32L}, {2L, 33L}, {2L, 34L}, {2L, 35L}, {2L, 36L}, {2L, 37L},
            {3L, 31L}, {3L, 32L}, {3L, 33L}, {3L, 34L},
            {1L, 40L}, {2L, 40L}, {3L, 40L},
            {1L, 41L}, {1L, 42L},
            {1L, 43L}, {2L, 43L}, {3L, 43L},
            {1L, 44L}
    };

    private final DataSource dataSource;
    private final Resource schemaScript;
    private final Resource dataScript;

    public DataInitializer(DataSource dataSource,
                           @Value("${app.init.schema-script:classpath:db/h2/schema.sql}") Resource schemaScript,
                           @Value("${app.init.data-script:classpath:db/h2/data.sql}") Resource dataScript) {
        this.dataSource = dataSource;
        this.schemaScript = schemaScript;
        this.dataScript = dataScript;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            ensureSchema(connection);
            // 已存在的老库不会被 CREATE TABLE IF NOT EXISTS 改结构，这里按「列不存在才 ALTER」补齐新增列
            ensureColumn(connection, "flow_task", "sign_type", "VARCHAR(10)");
            ensureColumn(connection, "flow_task", "original_assignee_id", "BIGINT");
            ensureColumn(connection, "flow_task", "original_assignee_name", "VARCHAR(50)");
            ensureColumn(connection, "flow_instance", "approver_selections_json", "VARCHAR(4000)");
            // 部门备注列（组织架构维护 V1 补列）：tree 需回显 remark，老库缺列时按需补
            ensureColumn(connection, "sys_dept", "remark", "VARCHAR(500)");
            int userCount = countUsers(connection);
            if (userCount > 0) {
                // 老库不重跑 data.sql，单独幂等补齐系统管理三域（角色/菜单/字典）的种子菜单与 ADMIN 授权
                ensureSystemManageSeed(connection);
                // 侧边栏路由补全：老库幂等补齐 31-44 菜单与 ADMIN/FLOW_ADMIN/EMPLOYEE 的关联授权
                ensureRouterMenuSeed(connection);
                // 版本策略（FR-FLOW-05）：老库/存量 flow_model、form_def 补齐当前版本快照，幂等
                backfillVersionSnapshots(connection);
                log.info("[init] 演示数据已存在（sys_user={}），跳过装载：{}", userCount, dataScript.getFilename());
                return;
            }
            if (!dataScript.exists()) {
                log.warn("[init] 未找到初始化脚本，跳过装载：{}", dataScript);
                return;
            }
            log.info("[init] 开始装载演示数据：{}", dataScript);
            ScriptUtils.executeSqlScript(connection, new EncodedResource(dataScript, StandardCharsets.UTF_8));
            int after = countUsers(connection);
            log.info("[init] 演示数据装载完成，sys_user={}", after);
            // 新库装载演示数据后立即补版本快照（对已存在的快照幂等跳过）
            backfillVersionSnapshots(connection);
        }
    }

    private void ensureSchema(Connection connection) throws SQLException {
        // 每次启动都执行一次建表脚本：schema.sql 全部是 CREATE TABLE IF NOT EXISTS /
        // CREATE INDEX IF NOT EXISTS，对已有库完全幂等；这样新增表（如 flow_cc）在
        // 老库上也会被自动补建，而不是「sys_user 已存在就整段跳过」留下缺表。
        log.info("[init] 执行建表脚本（幂等，已存在的表自动跳过）：{}", schemaScript.getFilename());
        ScriptUtils.executeSqlScript(connection, new EncodedResource(schemaScript, StandardCharsets.UTF_8));
    }

    /**
     * 幂等补列：information_schema 里查不到该列才执行 ALTER TABLE ... ADD COLUMN。
     * H2 1.4 与 MySQL 8 的 information_schema.columns 都含 table_name / column_name，
     * 且两者都支持 `ALTER TABLE t ADD COLUMN c type`，因此同一段逻辑覆盖两套库。
     */
    private void ensureColumn(Connection connection, String table, String column, String definition)
            throws SQLException {
        int exists = 0;
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS "
                        + "WHERE LOWER(TABLE_NAME) = LOWER(?) AND LOWER(COLUMN_NAME) = LOWER(?)")) {
            statement.setString(1, table);
            statement.setString(2, column);
            try (ResultSet resultSet = statement.executeQuery()) {
                if (resultSet.next()) {
                    exists = resultSet.getInt(1);
                }
            }
        }
        if (exists > 0) {
            return;
        }
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("ALTER TABLE " + table + " ADD COLUMN " + column + " " + definition);
        }
        log.info("[init] 老库补列完成：{}.{} {}", table, column, definition);
    }

    /**
     * 幂等补齐种子菜单 25-30 与 ADMIN(role_id=1) 的 sys_role_menu 关联：
     * 每行都按主键 / (role_id, menu_id) 判存在再插入，重复启动不会重复写入，也不会撞唯一键；
     * 按权限最小化只给 ADMIN 授权，FLOW_ADMIN / EMPLOYEE 不自动追加，需要时由角色管理界面授予。
     */
    private void ensureSystemManageSeed(Connection connection) throws SQLException {
        for (int i = 0; i < SYSTEM_MENU_SEED_IDS.length; i++) {
            long menuId = SYSTEM_MENU_SEED_IDS[i];
            if (countRows(connection, "SELECT COUNT(*) FROM sys_menu WHERE id = " + menuId) > 0) {
                continue;
            }
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate(SYSTEM_MENU_SEED_SQL[i]);
            }
            log.info("[init] 老库补种子菜单：sys_menu id={}", menuId);
        }
        if (countRows(connection, "SELECT COUNT(*) FROM sys_role WHERE id = 1 AND deleted = 0") == 0) {
            return;
        }
        long nextId = ROLE_MENU_SEED_START_ID;
        for (long menuId : SYSTEM_MENU_SEED_IDS) {
            if (countRows(connection, "SELECT COUNT(*) FROM sys_role_menu WHERE role_id = 1 AND menu_id = " + menuId) > 0) {
                continue;
            }
            while (countRows(connection, "SELECT COUNT(*) FROM sys_role_menu WHERE id = " + nextId) > 0) {
                nextId++;
            }
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("INSERT INTO sys_role_menu (id, role_id, menu_id, created_by, updated_by) "
                        + "VALUES (" + nextId + ", 1, " + menuId + ", 1001, 1001)");
            }
            log.info("[init] 老库补 ADMIN 菜单授权：sys_role_menu id={} menu_id={}", nextId, menuId);
            nextId++;
        }
    }

    /**
     * 幂等补齐侧边栏路由菜单 31-44（含消息中心 40、回调日志 41、操作日志 42、我的草稿 43、审批查询 44）与 ADMIN / FLOW_ADMIN / EMPLOYEE 的 sys_role_menu 关联：
     * 菜单按主键、授权按 (role_id, menu_id) 判存在再插入（唯一键不含 deleted，已逻辑删除的旧关联视为已存在、保持原状），
     * 重复启动不重复写入、不撞唯一键；老库中角色（被逻辑删除）不存在时跳过该角色的授权。
     */
    private void ensureRouterMenuSeed(Connection connection) throws SQLException {
        for (int i = 0; i < ROUTER_MENU_SEED_IDS.length; i++) {
            long menuId = ROUTER_MENU_SEED_IDS[i];
            if (countRows(connection, "SELECT COUNT(*) FROM sys_menu WHERE id = " + menuId) > 0) {
                continue;
            }
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate(ROUTER_MENU_SEED_SQL[i]);
            }
            log.info("[init] 老库补侧边栏种子菜单：sys_menu id={}", menuId);
        }
        long nextId = ROLE_MENU_ROUTER_SEED_START_ID;
        for (long[] seed : ROLE_MENU_ROUTER_SEED) {
            long roleId = seed[0];
            long menuId = seed[1];
            if (countRows(connection, "SELECT COUNT(*) FROM sys_role WHERE id = " + roleId + " AND deleted = 0") == 0) {
                continue;
            }
            if (countRows(connection, "SELECT COUNT(*) FROM sys_role_menu WHERE role_id = " + roleId
                    + " AND menu_id = " + menuId) > 0) {
                continue;
            }
            while (countRows(connection, "SELECT COUNT(*) FROM sys_role_menu WHERE id = " + nextId) > 0) {
                nextId++;
            }
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("INSERT INTO sys_role_menu (id, role_id, menu_id, created_by, updated_by) "
                        + "VALUES (" + nextId + ", " + roleId + ", " + menuId + ", 1001, 1001)");
            }
            log.info("[init] 老库补侧边栏菜单授权：sys_role_menu id={} role_id={} menu_id={}", nextId, roleId, menuId);
            nextId++;
        }
    }

    /**
     * 版本快照幂等回填：对每个 version_no>=1 且版本表无对应记录的 flow_model / form_def 补一条当前版本快照。
     * 发布人/发布时间取 updated_by / updated_time，发布人姓名联 sys_user.real_name；
     * 快照 id 用 max(id)+1 顺序分配（历史数据量小；应用内新写入用雪花 id，不冲突）。
     */
    private void backfillVersionSnapshots(Connection connection) throws SQLException {
        int flowCount = backfillFlowVersions(connection);
        int formCount = backfillFormVersions(connection);
        if (flowCount > 0 || formCount > 0) {
            log.info("[init] 版本快照回填完成：flow_model_version={} form_def_version={}", flowCount, formCount);
        }
    }

    private int backfillFlowVersions(Connection connection) throws SQLException {
        String query = "SELECT m.flow_code, m.version_no, m.flow_name, m.category, m.form_code, m.node_json, m.remark, "
                + "m.updated_by, m.updated_time, u.real_name FROM flow_model m "
                + "LEFT JOIN sys_user u ON u.id = m.updated_by "
                + "WHERE m.version_no >= 1 AND NOT EXISTS (SELECT 1 FROM flow_model_version v "
                + "WHERE v.flow_code = m.flow_code AND v.version_no = m.version_no)";
        long nextId = maxId(connection, "flow_model_version") + 1L;
        int count = 0;
        try (Statement statement = connection.createStatement(); ResultSet rs = statement.executeQuery(query)) {
            while (rs.next()) {
                Timestamp publishTime = rs.getTimestamp("updated_time");
                if (publishTime == null) {
                    publishTime = new Timestamp(System.currentTimeMillis());
                }
                Timestamp now = new Timestamp(System.currentTimeMillis());
                long publisher = rs.getLong("updated_by");
                Long publishedBy = rs.wasNull() ? null : Long.valueOf(publisher);
                try (PreparedStatement ps = connection.prepareStatement(
                        "INSERT INTO flow_model_version (id, flow_code, version_no, flow_name, category, form_code, "
                                + "node_json, remark, published_by, published_by_name, publish_time, created_by, "
                                + "created_time, updated_by, updated_time, deleted) "
                                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)")) {
                    ps.setLong(1, nextId++);
                    ps.setString(2, rs.getString("flow_code"));
                    ps.setInt(3, rs.getInt("version_no"));
                    ps.setString(4, rs.getString("flow_name"));
                    ps.setString(5, rs.getString("category"));
                    ps.setString(6, rs.getString("form_code"));
                    ps.setString(7, rs.getString("node_json"));
                    ps.setString(8, rs.getString("remark"));
                    ps.setObject(9, publishedBy);
                    ps.setString(10, rs.getString("real_name"));
                    ps.setTimestamp(11, publishTime);
                    ps.setObject(12, publishedBy);
                    ps.setTimestamp(13, now);
                    ps.setObject(14, publishedBy);
                    ps.setTimestamp(15, now);
                    ps.executeUpdate();
                }
                count++;
            }
        }
        return count;
    }

    private int backfillFormVersions(Connection connection) throws SQLException {
        String query = "SELECT f.id, f.form_code, f.form_name, f.version_no, f.schema_json, f.remark, "
                + "f.updated_by, f.updated_time, u.real_name FROM form_def f "
                + "LEFT JOIN sys_user u ON u.id = f.updated_by "
                + "WHERE f.version_no >= 1 AND NOT EXISTS (SELECT 1 FROM form_def_version v "
                + "WHERE v.form_id = f.id AND v.version_no = f.version_no)";
        long nextId = maxId(connection, "form_def_version") + 1L;
        int count = 0;
        try (Statement statement = connection.createStatement(); ResultSet rs = statement.executeQuery(query)) {
            while (rs.next()) {
                Timestamp publishTime = rs.getTimestamp("updated_time");
                if (publishTime == null) {
                    publishTime = new Timestamp(System.currentTimeMillis());
                }
                Timestamp now = new Timestamp(System.currentTimeMillis());
                long publisher = rs.getLong("updated_by");
                Long publishedBy = rs.wasNull() ? null : Long.valueOf(publisher);
                try (PreparedStatement ps = connection.prepareStatement(
                        "INSERT INTO form_def_version (id, form_id, form_code, form_name, version_no, schema_json, "
                                + "remark, published_by, published_by_name, publish_time, created_by, created_time, "
                                + "updated_by, updated_time, deleted) "
                                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)")) {
                    ps.setLong(1, nextId++);
                    ps.setLong(2, rs.getLong("id"));
                    ps.setString(3, rs.getString("form_code"));
                    ps.setString(4, rs.getString("form_name"));
                    ps.setInt(5, rs.getInt("version_no"));
                    ps.setString(6, rs.getString("schema_json"));
                    ps.setString(7, rs.getString("remark"));
                    ps.setObject(8, publishedBy);
                    ps.setString(9, rs.getString("real_name"));
                    ps.setTimestamp(10, publishTime);
                    ps.setObject(11, publishedBy);
                    ps.setTimestamp(12, now);
                    ps.setObject(13, publishedBy);
                    ps.setTimestamp(14, now);
                    ps.executeUpdate();
                }
                count++;
            }
        }
        return count;
    }

    private long maxId(Connection connection, String table) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("SELECT COALESCE(MAX(id), 0) FROM " + table)) {
            if (resultSet.next()) {
                return resultSet.getLong(1);
            }
            return 0L;
        }
    }

    private int countRows(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            if (resultSet.next()) {
                return resultSet.getInt(1);
            }
            return 0;
        }
    }

    private int countUsers(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("SELECT COUNT(*) FROM sys_user")) {
            if (resultSet.next()) {
                return resultSet.getInt(1);
            }
            return 0;
        }
    }
}
