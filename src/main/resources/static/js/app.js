/* 审批中心 · 应用入口：登录状态（token 持久化）、hash 路由表、路由守卫、根实例挂载
 * 路由表逐字对应 PLAN 4.2；不使用 vue-router（vendor 未提供），手写 hash 路由。
 */
window.APP = window.APP || {};
(function (A) {
  'use strict';

  var DEFAULT_ROUTE = '/todo';
  var LOGIN_ROUTE = '/login';

  if (!window.Vue || !window.ELEMENT || !window.axios) {
    var host = document.getElementById('app') || document.body;
    host.innerHTML = '<div class="boot-error">前端依赖加载失败：请检查 /vendor/ 下的 vue、element-ui、axios 静态资源是否存在。</div>';
    return;
  }

  window.Vue.use(window.ELEMENT);

  /* ---------------- 登录状态（token 存 localStorage） ---------------- */
  /* ready：/auth/userinfo 是否已成功返回（perms/roles 可用）。布局 hasPerm 依此 fail-closed。 */
  var auth = {
    token: A.getToken(),
    user: A.storage.getJson(A.USER_KEY) || null,
    perms: [],
    roles: [],
    ready: false
  };
  /* 启动引导状态：loading -> done/failed；failed 时清 token 并跳登录 */
  var boot = { phase: 'idle', error: '' };
  A.boot = boot;
  A.auth = auth;

  A.setAuth = function (loginData) {
    auth.token = (loginData && loginData.token) || '';
    auth.user = loginData ? {
      userId: loginData.userId,
      username: loginData.username,
      realName: loginData.realName
    } : null;
    A.setToken(auth.token, auth.user);
  };

  A.setUserInfo = function (info) {
    if (!info) { return; }
    auth.user = {
      userId: info.userId,
      username: info.username,
      realName: info.realName,
      deptId: info.deptId,
      deptName: info.deptName
    };
    auth.perms = info.perms || [];
    auth.roles = info.roles || [];
    /* 权限已就绪：登录成功后与刷新引导（GET /auth/userinfo）都会走到这里 */
    auth.ready = true;
    A.setToken(auth.token, auth.user);
  };

  A.clearAuth = function () {
    auth.token = '';
    auth.user = null;
    auth.perms = [];
    auth.roles = [];
    auth.ready = false;
    A.clearToken();
  };

  A.isAuthed = function () { return !!auth.token; };

  /* 40100 统一跳登录（由 js/api.js 调用） */
  A.onUnauthorized = function () {
    A.clearAuth();
    boot.phase = 'failed';
    boot.error = '登录状态已失效，请重新登录';
    go(LOGIN_ROUTE, true);
  };

  /* ---------------- 路由表（PLAN 4.2 逐字） ---------------- */
  var routes = [
    { path: LOGIN_ROUTE, view: 'login-page', title: '登录', auth: false },
    { path: '/todo', view: 'todo-page', title: '待办', auth: true },
    { path: '/done', view: 'done-page', title: '已办', auth: true },
    { path: '/cc', view: 'cc-page', title: '抄送我的', auth: true },
    /* 消息中心：登录即可访问（菜单由后端种子菜单 40 提供，侧边栏自动出现） */
    { path: '/message', view: 'message-page', title: '消息中心', auth: true },
    /* 我的委托：登录即可访问（路由 auth:true，菜单 perm 为 null） */
    { path: '/delegate', view: 'delegate-page', title: '我的委托', auth: true },
    { path: '/start', view: 'start-page', title: '发起审批', auth: true },
    /* 我的草稿：登录即可访问（菜单由后端种子菜单 43 提供，侧边栏自动出现） */
    { path: '/draft', view: 'draft-page', title: '我的草稿', auth: true },
    { path: '/mine', view: 'mine-page', title: '我发起的', auth: true },
    /* 审批查询：仅要求登录；菜单由后端种子菜单 44 提供（侧边栏自动出现）；
     * 页面内接口 40300（需要 system:user:list）时降级为「仅管理员可见」 */
    { path: '/query', view: 'query-page', title: '审批查询', auth: true },
    { path: '/instance/:id', view: 'instance-page', title: '审批详情', auth: true },
    { path: '/template', view: 'template-page', title: '模板管理', auth: true },
    { path: '/form', view: 'form-page', title: '表单管理', auth: true },
    { path: '/user', view: 'user-page', title: '用户管理', auth: true },
    /* 部门管理：仅要求登录 + 页面内权限码 / 40300 兜底降级为「仅管理员可见」（菜单可见性由 system:dept:list 控制） */
    { path: '/dept', view: 'dept-page', title: '部门管理', auth: true },
    /* 角色管理 / 菜单管理 / 字典管理：仅要求登录；菜单可见性分别由 system:role:list / system:menu:list / system:dict:list 控制，
     * 页面内 40300 / 权限码不满足时降级为「仅管理员可见」空状态 */
    { path: '/role', view: 'role-page', title: '角色管理', auth: true },
    { path: '/menu', view: 'menu-page', title: '菜单管理', auth: true },
    { path: '/dict', view: 'dict-page', title: '字典管理', auth: true },
    /* 统计报表：仅要求登录；菜单可见性由 report:view 控制（见 js/views/layout.js） */
    { path: '/report', view: 'report-page', title: '统计报表', auth: true },
    /* 开放应用：仅要求登录；菜单可见性由 system:user:list 控制，页面内 40300 / 权限码降级为「仅管理员可见」 */
    { path: '/openapp', view: 'openapp-page', title: '开放应用', auth: true },
    /* 回调日志：仅要求登录；菜单由后端种子菜单 41 提供（侧边栏自动出现）；
     * 页面内无 system:user:list 权限码 / 接口 40300 时降级为「仅管理员可见」 */
    { path: '/callback-log', view: 'callback-page', title: '回调日志', auth: true },
    /* 操作日志：仅要求登录；菜单由后端种子菜单 42 提供（侧边栏自动出现）；
     * 页面内接口 40300 时各页签降级为「仅管理员可见」 */
    { path: '/log', view: 'log-page', title: '操作日志', auth: true },
    { path: '/layout', redirect: DEFAULT_ROUTE }
  ];
  A.routes = routes;

  function currentPath() {
    var raw = window.location.hash || '';
    if (raw.charAt(0) === '#') { raw = raw.slice(1); }
    if (raw.indexOf('?') >= 0) { raw = raw.slice(0, raw.indexOf('?')); }
    if (raw && raw.charAt(0) !== '/') { raw = '/' + raw; }
    return raw;
  }

  function splitPath(path) {
    return path.split('/').filter(function (part) { return part !== ''; });
  }

  function matchRoute(path) {
    var segments = splitPath(path);
    for (var i = 0; i < routes.length; i++) {
      var route = routes[i];
      if (route.redirect) { continue; }
      var pattern = splitPath(route.path);
      if (pattern.length !== segments.length) { continue; }
      var params = {};
      var matched = true;
      for (var j = 0; j < pattern.length; j++) {
        if (pattern[j].charAt(0) === ':') {
          params[pattern[j].slice(1)] = decodeURIComponent(segments[j]);
        } else if (pattern[j] !== segments[j]) {
          matched = false;
          break;
        }
      }
      if (matched) { return { route: route, params: params }; }
    }
    return null;
  }

  /* hash 跳转：replace=true 不新增历史记录 */
  function go(path, replace) {
    var target = '#' + path;
    if (window.location.hash === target) { return; }
    var url = window.location.pathname + window.location.search + target;
    if (replace && window.location.replace) {
      window.location.replace(url);
    } else {
      window.location.hash = target;
    }
  }
  A.go = go;

  /* ---------------- 页面状态（根实例 data） ---------------- */
  var state = {
    ready: false,
    view: null,
    path: '',
    title: '',
    params: {},
    /* booted=false：登录态引导未完成，根实例只渲染加载态，不渲染 layout，避免权限未就绪先闪一帧菜单 */
    booted: false,
    bootMsg: '正在加载审批中心…',
    bootError: ''
  };

  function resolve() {
    /* 登录态引导完成前不解析路由（fail-closed，避免布局在 perms 为空时先渲染） */
    if (!state.booted) { return; }
    var path = currentPath();
    if (!path || path === '/') { go(DEFAULT_ROUTE, true); return; }
    var matched = matchRoute(path);
    if (!matched) { go(DEFAULT_ROUTE, true); return; }
    var route = matched.route;
    /* 路由守卫：未登录访问受保护页 -> #/login；已登录访问 #/login -> #/todo */
    if (route.auth !== false && !auth.token) { go(LOGIN_ROUTE, true); return; }
    if (route.auth === false && auth.token) { go(DEFAULT_ROUTE, true); return; }
    state.view = route.view;
    state.path = path;
    state.title = route.title;
    state.params = matched.params;
    state.ready = true;
  }

  window.Vue.config.errorHandler = function (err) {
    if (window.console && window.console.error) { window.console.error(err); }
    A.toastError('页面渲染异常：' + (err && err.message ? err.message : err));
  };

  /* 事件总线（待办角标刷新等） */
  A.bus = new window.Vue();

  var root = new window.Vue({
    el: '#app',
    data: state,
    template: [
      '<div class="app-root">',
      '  <login-page v-if="ready && view === \'login-page\'"></login-page>',
      '  <layout-page v-else-if="ready && view" :view="view" :params="params" :page-title="title" :path="path"></layout-page>',
      '  <div v-else class="boot-loading"><i v-if="!bootError" class="el-icon-loading"></i> {{ bootError || bootMsg }}</div>',
      '</div>'
    ].join('\n')
  });

  /* ---------------- 启动引导（修复刷新后权限菜单全显示） ----------------
   * 历史缺陷：userinfo 只在 login.js 登录成功时调用；F5 后内存 auth.perms 为空，
   * layout.hasPerm 对空 perms fail-open 放行，用户/模板/表单/报表菜单对任何角色都显示。
   * 修复后启动顺序：
   *   1) 无 token：不请求 userinfo，直接交给路由守卫 -> #/login；
   *   2) 有 token：先 GET /auth/userinfo 拉回 user/roles/perms，成功后再挂载路由与布局；
   *   3) userinfo 失败或 40100：清 token、跳 #/login，并给出可读提示。
   * booted=false 期间根实例只渲染加载态，绝不渲染 layout（与 layout.hasPerm 的 fail-closed 双保险）。
   */
  function startRouting() {
    boot.phase = 'done';
    boot.error = '';
    state.bootError = '';
    state.bootMsg = '正在加载审批中心…';
    state.booted = true;
    if (!window.location.hash) { go(DEFAULT_ROUTE, true); }
    resolve();
  }

  function userInfoFailText(err) {
    var code = err && err.code;
    var msg = (err && err.message) ? String(err.message) : '';
    if (code === 40100) { return '登录状态已失效（token 过期或已在别处退出），请重新登录'; }
    return '登录状态校验失败：' + (msg || '无法获取用户权限信息') + '，请重新登录';
  }

  function bootFail(message) {
    boot.phase = 'failed';
    boot.error = message;
    A.clearAuth();
    A.toastError(message);
    /* 直接落到登录页：即使 location.replace 未触发页面重载，也不会停在空白加载态 */
    state.booted = true;
    state.bootError = message;
    state.bootMsg = '正在加载审批中心…';
    state.view = 'login-page';
    state.path = LOGIN_ROUTE;
    state.title = '登录';
    state.params = {};
    state.ready = true;
    go(LOGIN_ROUTE, true);
  }

  function bootstrap() {
    boot.phase = 'loading';
    boot.error = '';
    state.booted = false;
    state.ready = false;
    state.bootError = '';
    state.bootMsg = auth.token ? '正在校验登录状态…' : '正在加载审批中心…';
    /* 无 token：不请求 /auth/userinfo，直接进登录守卫 */
    if (!auth.token) {
      state.bootMsg = '正在加载审批中心…';
      startRouting();
      return;
    }
    var settled = false;
    function settle() {
      if (settled) { return false; }
      settled = true;
      return true;
    }
    A.api.userinfo().then(function (info) {
      if (!settle()) { return; }
      if (!info || typeof info !== 'object') {
        bootFail('登录状态校验失败：服务端未返回用户权限信息，请重新登录');
        return;
      }
      /* 先落 perms/roles（setUserInfo 内置 auth.ready=true），再挂载路由与布局 */
      A.setUserInfo(info);
      startRouting();
    }).catch(function (err) {
      if (!settle()) { return; }
      bootFail(userInfoFailText(err));
    });
  }

  A.bootstrapAuth = bootstrap;
  A.startRouting = startRouting;

  window.addEventListener('hashchange', function () {
    if (state.booted) { resolve(); }
  });

  /* 先挂载根实例（ready=false，仅显示加载态），再走登录态引导 */
  bootstrap();
  /* 兜底：极端情况下 hashchange 未触发时补一次解析 */
  window.setTimeout(function () { if (state.booted && !state.ready) { resolve(); } }, 120);

  A.root = root;
})(window.APP);
