/* 审批中心 · 主框架（侧边菜单 + 顶栏 + 退出登录），非路由页，包裹所有受保护页面
 * 侧边菜单数据来源：GET /api/v1/menus/routers（当前用户被授权的菜单树）。
 * 转换规则：顶层 M 目录 → 分组标题；其 children 里的 C 菜单 → 侧边栏菜单项。
 * fail-closed：routers 请求失败或返回空时只显示空列表 + 可点击重试提示，绝不回退到前端硬编码菜单；
 * 加载中清空列表，不闪出旧菜单。路由表（js/app.js）与各页面权限校验保持不变。
 */
window.APP = window.APP || {};
(function (A) {
  'use strict';

  var DEFAULT_ICON = 'el-icon-menu';
  var MENU_LOAD_ERROR = '菜单加载失败，点击重试';

  function toStr(value) {
    return (value === null || value === undefined) ? '' : String(value);
  }

  function trim(value) {
    return toStr(value).replace(/^\s+|\s+$/g, '');
  }

  function isArray(value) {
    return Object.prototype.toString.call(value) === '[object Array]';
  }

  /* 隐藏兜底：后端已过滤 visible=0，前端再过滤一层（兼容数字 0 / 字符串 '0' / false）。 */
  function isHidden(node) {
    return node.visible === 0 || node.visible === '0' || node.visible === false;
  }

  function menuTypeOf(node) {
    return trim(node.menuType).toUpperCase();
  }

  /* 路由是 hash 路由，index 必须以 / 开头；后端配置缺少前导 / 时补齐。 */
  function normalizePath(path) {
    var p = trim(path);
    if (!p) { return ''; }
    if (p.charAt(0) !== '/') { p = '/' + p; }
    return p;
  }

  /* 修改密码前端校验（与后端规则一致）：新口令 8-32 位，且大写 / 小写 / 数字 / 特殊字符四类至少含三类；
   * 空白字符计入长度但不计入任何一类（与后端 Character.isWhitespace 判定一致）。 */
  function passwordClassCount(value) {
    var pwd = toStr(value);
    var count = 0;
    if (/[A-Z]/.test(pwd)) { count += 1; }
    if (/[a-z]/.test(pwd)) { count += 1; }
    if (/[0-9]/.test(pwd)) { count += 1; }
    if (/[^A-Za-z0-9\s]/.test(pwd)) { count += 1; }
    return count;
  }

  /* 角标按路径映射：/todo（待办数）、/cc（抄送未读数）与 /message（消息未读数）显示角标，其它路径不显示。 */
  function badgeKindOf(path) {
    if (path === '/todo') { return 'todo'; }
    if (path === '/cc') { return 'cc'; }
    if (path === '/message') { return 'message'; }
    return '';
  }

  /* routers 响应树 → 侧边栏分组结构 [{key, title, items:[{path,text,icon,badge}]}]。
   * - 顶级节点只取 M（目录）作为分组标题；其 children 只取 C（菜单）作为菜单项；
   * - 后端已按 sortNo 排好序，这里保持响应顺序，不在前端重新排序；
   * - children 为空（或过滤后为空）的分组不渲染，未授权菜单自然不会出现在响应里；
   * - visible=0 的目录/菜单一律跳过。 */
  function buildMenuGroups(tree) {
    if (!isArray(tree)) { return []; }
    var groups = [];
    for (var i = 0; i < tree.length; i++) {
      var node = tree[i];
      if (!node || typeof node !== 'object') { continue; }
      if (isHidden(node) || menuTypeOf(node) !== 'M') { continue; }
      var items = [];
      var children = isArray(node.children) ? node.children : [];
      for (var j = 0; j < children.length; j++) {
        var child = children[j];
        if (!child || typeof child !== 'object') { continue; }
        if (isHidden(child) || menuTypeOf(child) !== 'C') { continue; }
        var path = normalizePath(child.path);
        /* 没有可跳转 path 的菜单项不渲染，避免生成点击后无反应的死菜单 */
        if (!path) { continue; }
        items.push({
          path: path,
          text: trim(child.menuName) || path,
          icon: trim(child.icon) || DEFAULT_ICON,
          badge: badgeKindOf(path)
        });
      }
      if (!items.length) { continue; }
      groups.push({
        key: (node.id === null || node.id === undefined) ? ('menu-group-' + i) : toStr(node.id),
        title: trim(node.menuName),
        items: items
      });
    }
    return groups;
  }

  var COLLAPSED_KEY = 'ac_menu_collapsed_v1';

  window.Vue.component('layout-page', {
    props: {
      view: { type: String, default: '' },
      params: { type: Object, default: function () { return {}; } },
      pageTitle: { type: String, default: '' },
      path: { type: String, default: '' }
    },
    data: function () {
      return {
        todoCount: 0,
        ccCount: 0,
        messageCount: 0,
        profileVisible: false,
        passwordVisible: false,
        passwordSubmitting: false,
        passwordError: '',
        passwordForm: { oldPassword: '', newPassword: '', confirmPassword: '' },
        timer: null,
        /* 以下三个字段驱动侧边栏菜单的三种状态：加载中 / 已加载 / 失败或空 */
        menuGroups: [],
        menuLoading: false,
        menuError: '',
        menuRequestSeq: 0,
        /* 可折叠分组：{ groupKey: true } 表示该分组已收起，持久化到 localStorage */
        collapsedGroups: {}
      };
    },
    computed: {
      displayName: function () {
        var user = A.auth.user || {};
        return user.realName || user.username || '未登录';
      },
      userInfo: function () { return A.auth.user || {}; },
      rolesText: function () {
        var roles = A.auth.roles || [];
        return roles.length ? roles.join('、') : '—';
      },
      activeMenu: function () {
        if (this.path.indexOf('/instance') === 0) { return '/todo'; }
        return this.path;
      }
    },

    methods: {
      /* ---------- 分组折叠 ---------- */
      loadCollapsed: function () {
        var saved = {};
        try {
          var raw = window.localStorage ? window.localStorage.getItem(COLLAPSED_KEY) : null;
          if (raw) {
            var parsed = JSON.parse(raw);
            if (parsed && typeof parsed === 'object' && !isArray(parsed)) { saved = parsed; }
          }
        } catch (e) { saved = {}; }
        this.collapsedGroups = saved;
      },
      saveCollapsed: function () {
        try {
          if (window.localStorage) { window.localStorage.setItem(COLLAPSED_KEY, JSON.stringify(this.collapsedGroups || {})); }
        } catch (e) { /* 本地存储不可用时只在本次会话生效 */ }
      },
      isGroupCollapsed: function (key) {
        return !!(this.collapsedGroups && this.collapsedGroups[key]);
      },
      toggleGroup: function (key) {
        var next = {};
        var current = this.collapsedGroups || {};
        for (var k in current) { if (Object.prototype.hasOwnProperty.call(current, k)) { next[k] = current[k]; } }
        if (next[key]) { delete next[key]; } else { next[key] = true; }
        this.collapsedGroups = next;
        this.saveCollapsed();
      },
      collapseAll: function () {
        var next = {};
        for (var i = 0; i < this.menuGroups.length; i++) { next[this.menuGroups[i].key] = true; }
        this.collapsedGroups = next;
        this.saveCollapsed();
      },
      expandAll: function () {
        this.collapsedGroups = {};
        this.saveCollapsed();
      },
      /* 当前路由所在分组自动展开（直接输 URL 或从别处跳转时当前菜单不至于被折叠隐藏） */
      expandActiveGroup: function (path) {
        var target = path || this.activeMenu;
        if (!target) { return; }
        for (var i = 0; i < this.menuGroups.length; i++) {
          var g = this.menuGroups[i];
          for (var j = 0; j < g.items.length; j++) {
            if (g.items[j].path === target && this.isGroupCollapsed(g.key)) {
              var next = {};
              for (var k in this.collapsedGroups) {
                if (Object.prototype.hasOwnProperty.call(this.collapsedGroups, k) && k !== g.key) { next[k] = this.collapsedGroups[k]; }
              }
              this.collapsedGroups = next;
              this.saveCollapsed();
              return;
            }
          }
        }
      },
      /* 菜单只来自 GET /menus/routers；失败/为空（含非数组响应）一律 fail-closed，不回退到任何本地列表。 */
      loadMenus: function () {
        var self = this;
        var seq = this.menuRequestSeq + 1;
        this.menuRequestSeq = seq;
        this.menuLoading = true;
        this.menuError = '';
        /* 先清空：重试或重新加载过程中不闪出旧菜单 */
        this.menuGroups = [];
        var request;
        try {
          request = (A.api && typeof A.api.routers === 'function')
            ? A.api.routers()
            : Promise.reject(new Error('routers 接口未加载'));
        } catch (e) {
          request = Promise.reject(e);
        }
        Promise.resolve(request).then(function (data) {
          if (seq !== self.menuRequestSeq) { return; }
          var groups = buildMenuGroups(data);
          self.menuGroups = groups;
          if (!groups.length) { self.menuError = MENU_LOAD_ERROR; }
          self.menuLoading = false;
          self.expandActiveGroup(self.activeMenu);
        }).catch(function () {
          if (seq !== self.menuRequestSeq) { return; }
          self.menuGroups = [];
          self.menuError = MENU_LOAD_ERROR;
          self.menuLoading = false;
        });
      },
      activeMenuFor: function (val) {
        if (String(val || '').indexOf('/instance') === 0) { return '/todo'; }
        return val;
      },
      onMenuSelect: function (index) {
        /* el-menu 的 index 即路由 path（以 / 开头），交由 APP.go 走 hash 路由 */
        A.go(index);
      },
      loadTodoCount: function () {
        var self = this;
        A.api.taskCount().then(function (data) {
          self.todoCount = (data && data.todoCount) || 0;
        }).catch(function () { /* 角标失败静默，不影响页面 */ });
      },
      loadCcCount: function () {
        var self = this;
        A.api.ccCount().then(function (data) {
          self.ccCount = (data && data.unreadCount) || 0;
        }).catch(function () { /* 未读抄送角标为增强项，失败静默 */ });
      },
      /* 消息未读数角标：GET /messages/count -> {unreadCount}；失败静默，不影响页面 */
      loadMessageCount: function () {
        var self = this;
        if (!A.api || typeof A.api.messageCount !== 'function') { return; }
        A.api.messageCount().then(function (data) {
          self.messageCount = (data && data.unreadCount) || 0;
        }).catch(function () { /* 未读消息角标为增强项，失败静默 */ });
      },
      refreshBadges: function () {
        this.loadTodoCount();
        this.loadCcCount();
        this.loadMessageCount();
      },
      /* badge 按路由路径映射：/todo → 待办数（todo-count:refresh 刷新），/cc → 抄送未读数（cc-count:refresh 刷新），
       * /message → 消息未读数（message-count:refresh 刷新） */
      badgeValue: function (item) {
        if (!item) { return 0; }
        var kind = badgeKindOf(item.path);
        if (kind === 'cc') { return this.ccCount || 0; }
        if (kind === 'todo') { return this.todoCount || 0; }
        if (kind === 'message') { return this.messageCount || 0; }
        return 0;
      },
      onCommand: function (command) {
        if (command === 'profile') {
          this.profileVisible = true;
        } else if (command === 'changePassword') {
          this.openChangePassword();
        } else if (command === 'logout') {
          this.logout();
        }
      },
      logout: function () {
        var self = this;
        this.$confirm('确定退出登录吗？', '提示', {
          type: 'warning',
          confirmButtonText: '退出',
          cancelButtonText: '取消'
        }).then(function () {
          return A.api.logout().catch(function () { /* 接口失败也允许本地退出 */ });
        }).then(function () {
          self.doLogout();
        }).catch(function () { /* 取消确认框 */ });
      },
      doLogout: function () {
        A.clearAuth();
        A.go('/login', true);
      },
      /* 打开修改密码弹窗：清空上次输入与错误提示；个人信息弹窗同步关闭 */
      openChangePassword: function () {
        this.profileVisible = false;
        this.passwordForm = { oldPassword: '', newPassword: '', confirmPassword: '' };
        this.passwordError = '';
        this.passwordSubmitting = false;
        this.passwordVisible = true;
      },
      /* 前端校验（与后端规则一致）：两次新密码一致；新密码 8-32 位且至少含
       * 大写 / 小写 / 数字 / 特殊字符四类中的三类。返回空串表示通过。 */
      checkPasswordForm: function () {
        var form = this.passwordForm || {};
        if (!form.oldPassword) { return '请输入原密码'; }
        if (!form.newPassword) { return '请输入新密码'; }
        if (form.newPassword.length < 8 || form.newPassword.length > 32) {
          return '新密码长度需为 8-32 位（当前 ' + form.newPassword.length + ' 位）';
        }
        var classes = passwordClassCount(form.newPassword);
        if (classes < 3) {
          return '新密码至少需包含大写字母、小写字母、数字、特殊字符四类中的三类（当前仅含 ' + classes + ' 类）';
        }
        if (form.newPassword === form.oldPassword) { return '新密码不能与原密码相同'; }
        if (!form.confirmPassword) { return '请再次输入新密码'; }
        if (form.confirmPassword !== form.newPassword) { return '两次输入的新密码不一致'; }
        return '';
      },
      submitChangePassword: function () {
        var self = this;
        if (this.passwordSubmitting) { return; }
        this.passwordError = '';
        var error = this.checkPasswordForm();
        if (error) {
          this.passwordError = error;
          return;
        }
        this.passwordSubmitting = true;
        A.api.changePassword(this.passwordForm.oldPassword, this.passwordForm.newPassword).then(function () {
          self.passwordVisible = false;
          self.passwordForm = { oldPassword: '', newPassword: '', confirmPassword: '' };
          self.$message.success('密码已修改，请重新登录');
          A.clearAuth();
          A.go('/login', true);
        }).catch(function (err) {
          /* 接口 silent：原样展示后端 msg（40001 原密码不正确 / 新口令复杂度不满足等） */
          self.passwordError = (err && err.message) ? String(err.message) : '密码修改失败，请稍后重试';
        }).then(function () {
          self.passwordSubmitting = false;
        });
      }
    },
    watch: {
      /* 路由变化时，若目标菜单所在分组处于收起状态则自动展开 */
      path: function (val) { this.expandActiveGroup(this.activeMenuFor ? this.activeMenuFor(val) : val); },
      activeMenu: function (val) { this.expandActiveGroup(val); }
    },
    created: function () {
      this.loadCollapsed();
      this.loadMenus();
      this.loadTodoCount();
      this.loadCcCount();
      this.loadMessageCount();
      this.timer = window.setInterval(this.refreshBadges, 60000);
      A.bus.$on('todo-count:refresh', this.loadTodoCount);
      A.bus.$on('cc-count:refresh', this.loadCcCount);
      A.bus.$on('message-count:refresh', this.loadMessageCount);
    },
    beforeDestroy: function () {
      if (this.timer) { window.clearInterval(this.timer); }
      A.bus.$off('todo-count:refresh', this.loadTodoCount);
      A.bus.$off('cc-count:refresh', this.loadCcCount);
      A.bus.$off('message-count:refresh', this.loadMessageCount);
    },
    template: `
<div class="layout-root">
  <aside class="layout-aside">
    <div class="layout-logo"><i class="el-icon-s-check"></i><span>审批中心</span></div>
    <div v-if="menuLoading" class="layout-menu-tip">菜单加载中…</div>
    <div v-else-if="menuError" class="layout-menu-tip layout-menu-tip--error" role="button" tabindex="0" @click="loadMenus" @keyup.enter="loadMenus">{{ menuError }}</div>
    <div v-if="!menuLoading && !menuError && menuGroups.length" class="menu-tools">
      <span class="menu-tool" role="button" tabindex="0" @click="collapseAll" @keyup.enter="collapseAll"><i class="el-icon-d-arrow-left"></i> 收起全部</span>
      <span class="menu-tool" role="button" tabindex="0" @click="expandAll" @keyup.enter="expandAll"><i class="el-icon-d-arrow-right"></i> 展开全部</span>
    </div>
    <el-menu :default-active="activeMenu" class="layout-menu" background-color="#1f2d3d" text-color="#bfcbd9" active-text-color="#409eff" @select="onMenuSelect">
      <template v-for="group in menuGroups">
        <li :key="'g-' + group.key" class="menu-group-title" role="button" tabindex="0" :aria-expanded="isGroupCollapsed(group.key) ? 'false' : 'true'" :title="isGroupCollapsed(group.key) ? '点击展开 ' + group.title : '点击收起 ' + group.title" @click="toggleGroup(group.key)" @keyup.enter="toggleGroup(group.key)">
          <span class="menu-group-name">{{ group.title }}</span>
          <i class="menu-group-arrow" :class="isGroupCollapsed(group.key) ? 'el-icon-arrow-right' : 'el-icon-arrow-down'"></i>
        </li>
        <el-menu-item v-for="item in group.items" v-show="!isGroupCollapsed(group.key)" :key="item.path" :index="item.path">
          <i :class="item.icon"></i>
          <span slot="title">{{ item.text }}</span>
          <el-badge v-if="badgeValue(item) > 0" :value="badgeValue(item)" type="danger" class="menu-badge"></el-badge>
        </el-menu-item>
      </template>
    </el-menu>
  </aside>
  <section class="layout-main">
    <header class="layout-header">
      <div class="layout-title">{{ pageTitle }}</div>
      <div class="layout-user">
        <span class="layout-username"><i class="el-icon-user"></i>{{ displayName }}</span>
        <el-dropdown trigger="click" @command="onCommand">
          <span class="layout-dropdown"><i class="el-icon-arrow-down"></i></span>
          <el-dropdown-menu slot="dropdown">
            <el-dropdown-item command="profile">个人信息</el-dropdown-item>
            <el-dropdown-item command="changePassword">修改密码</el-dropdown-item>
            <el-dropdown-item command="logout" divided>退出登录</el-dropdown-item>
          </el-dropdown-menu>
        </el-dropdown>
      </div>
    </header>
    <main class="layout-body"><component :is="view" :key="path" :params="params"></component></main>
  </section>
  <el-dialog title="个人信息" :visible.sync="profileVisible" width="440px">
    <div class="profile-line"><span>账号</span><b>{{ userInfo.username || '—' }}</b></div>
    <div class="profile-line"><span>姓名</span><b>{{ userInfo.realName || '—' }}</b></div>
    <div class="profile-line"><span>部门</span><b>{{ userInfo.deptName || '—' }}</b></div>
    <div class="profile-line"><span>角色</span><b>{{ rolesText }}</b></div>
    <span slot="footer">
      <el-button @click="openChangePassword">修改密码</el-button>
      <el-button type="primary" @click="profileVisible = false">关闭</el-button>
    </span>
  </el-dialog>
  <el-dialog title="修改密码" :visible.sync="passwordVisible" width="440px" :close-on-click-modal="false">
    <el-alert v-if="passwordError" :title="passwordError" type="error" show-icon :closable="false" style="margin-bottom: 12px;"></el-alert>
    <el-form label-width="96px" size="small" @submit.native.prevent>
      <el-form-item label="原密码" required>
        <el-input type="password" v-model="passwordForm.oldPassword" placeholder="请输入原密码" autocomplete="current-password" show-password></el-input>
      </el-form-item>
      <el-form-item label="新密码" required>
        <el-input type="password" v-model="passwordForm.newPassword" placeholder="8-32 位，含大写/小写/数字/特殊字符四类中的三类" autocomplete="new-password" show-password></el-input>
      </el-form-item>
      <el-form-item label="确认新密码" required>
        <el-input type="password" v-model="passwordForm.confirmPassword" placeholder="请再次输入新密码" autocomplete="new-password" show-password @keyup.enter.native="submitChangePassword"></el-input>
      </el-form-item>
    </el-form>
    <div class="dialog-tip">新密码需为 8-32 位，且至少包含大写字母、小写字母、数字、特殊字符四类中的三类。</div>
    <span slot="footer">
      <el-button @click="passwordVisible = false">取消</el-button>
      <el-button type="primary" :loading="passwordSubmitting" @click="submitChangePassword">确定</el-button>
    </span>
  </el-dialog>
</div>
`
  });
})(window.APP);
