/* 审批中心 · 角色管理 #/role
 * 后端契约（FE 与 BE 并行实现，逐字）：
 *   1 GET    /api/v1/roles?status=     角色列表（需要 system:role:list）
 *       元素 {id, roleCode, roleName, dataScope, sortNo, status, remark, createdTime}
 *   2 GET    /api/v1/roles/{id}        角色详情 + menuIds + deptIds: ["<deptId>", ...]
 *   3 POST   /api/v1/roles             body {roleCode, roleName, dataScope, sortNo, status, remark, menuIds?, deptIds?} -> {id}
 *   4 PUT    /api/v1/roles/{id}        body 同上
 *   5 DELETE /api/v1/roles/{id}        内置角色 / 有用户 40900
 *   6 PUT    /api/v1/roles/{id}/menus  body {menuIds: ["<menuId>", ...]}
 *   7 GET    /api/v1/depts/options     自定义数据权限的部门候选（登录即可）：扁平 [{id, deptName, parentId}]
 *   dataScope 枚举：1 全部数据 / 2 本部门 / 3 本部门及以下 / 4 仅本人 / 5 自定义
 *   deptIds 仅 dataScope=5 时有效；页面在 dataScope!=5 时提交 []（后端忽略并清空）。
 *
 * 页面：
 *   - 列表：角色名称 / 角色编码 / 数据权限（中文映射）/ 排序号 / 状态 tag / 备注 / 创建时间 /
 *     操作（编辑、分配权限、删除）；顶部「新增角色」。
 *   - 新增 / 编辑弹窗：角色编码、角色名称、数据权限（5 项）、排序号、状态开关、备注；
 *     数据权限选 5（自定义）时显示多选部门控件（el-select multiple filterable，选项来自 /depts/options，
 *     按 parentId 拼层级后以缩进展示部门名称），选中部门 id 以字符串数组 form.deptIds 随表单提交；
 *     切换到其他数据权限时隐藏控件，提交 deptIds: []。未选部门允许保存，但提示「未选择部门时只能看到本人数据」。
 *     编辑弹窗打开时额外 GET /roles/{id} 回填 deptIds（与「分配权限」的 menuIds 回填互不影响）。
 *   - 分配权限弹窗：el-tree（show-checkbox / node-key=id / default-checked-keys）渲染 /menus/tree，
 *     节点显示菜单名 + 权限标识小字；打开时先 GET /roles/{id} 取 menuIds 回填；
 *     保存调 PUT /roles/{id}/menus，提交 getCheckedKeys().concat(getHalfCheckedKeys()) 并去重，
 *     确保半选父节点一并落库（只存子节点会导致菜单树渲染缺父级）。
 *     回填细节：只把 menuIds 中的叶子节点交给 default-checked-keys。Element UI 对非叶子 key 会连同
 *     整棵子树一起勾选；由叶子反推父级全选 / 半选状态，保存时再通过 half-checked 还原父节点 ID，
 *     这样 FLOW_ADMIN 这类「父菜单只授权部分子菜单」的角色不会被误勾全部子菜单。
 *     种子数据里还存在「只授权父菜单、其下按钮一个都没授权」的节点（如 FLOW_ADMIN 的工作台 / 待办 /
 *     我发起的）：Element 非 check-strictly 树无法显示这种状态，弹窗内会给出提示，
 *     保存时把这些「仅父级授权」的 ID 原样保留，避免打开再保存就把原有菜单授权清掉。
 *   - 内置角色 ADMIN / FLOW_ADMIN / EMPLOYEE：删除按钮置灰并提示「内置角色不能删除」。
 *   - 降级：40900 原样展示后端 msg；40300 / 无权限码显示「仅管理员可见」空状态；
 *     40400 / 网络失败行内可读报错，不白屏、不伪造数据。
 */
window.APP = window.APP || {};
(function (A) {
  'use strict';

  var PERM = 'system:role:list';
  var BUILTIN_ROLES = ['ADMIN', 'FLOW_ADMIN', 'EMPLOYEE'];
  var DATA_SCOPE_OPTIONS = [
    { value: 1, label: '全部数据' },
    { value: 2, label: '本部门' },
    { value: 3, label: '本部门及以下' },
    { value: 4, label: '仅本人' },
    { value: 5, label: '自定义' }
  ];

  function toStr(value) {
    return (value === null || value === undefined) ? '' : String(value);
  }

  function trim(value) {
    return toStr(value).replace(/^\s+|\s+$/g, '');
  }

  function isArray(value) {
    return Object.prototype.toString.call(value) === '[object Array]';
  }

  function isEmptyId(value) {
    return value === null || value === undefined || value === '';
  }

  function errorMessage(err, fallback) {
    if (err && err.message) { return String(err.message); }
    return fallback || '接口暂不可用';
  }

  /* deptIds 归一化：统一为去重后的部门 id 字符串数组（后端 Long 序列化为字符串）。 */
  function normalizeDeptIds(value) {
    var out = [];
    var seen = {};
    (isArray(value) ? value : []).forEach(function (raw) {
      var id = trim(toStr(raw));
      if (!id || seen[id]) { return; }
      seen[id] = true;
      out.push(id);
    });
    return out;
  }

  /* GET /depts/options 返回扁平列表 [{id, deptName, parentId}]（id / parentId 均为字符串）：
   * 按 parentId 拼层级后输出「缩进 + 部门名称」选项，value 存部门 id（数据权限要提交 id 数组而非名称）；
   * parentId 为空、为 0 或找不到父节点（脏数据）时作为根；层级最多展开 20 层，成环脏数据不会死循环。 */
  function buildDeptSelectOptions(rows) {
    var byId = {};
    var nodes = [];
    (rows || []).forEach(function (row) {
      if (!row || isEmptyId(row.id)) { return; }
      var id = trim(toStr(row.id));
      if (!id || byId[id]) { return; }
      var parentId = trim(toStr(row.parentId));
      if (parentId === '0') { parentId = ''; }
      var node = {
        id: id,
        parentId: parentId,
        name: trim(toStr(row.deptName)) || id,
        children: []
      };
      byId[id] = node;
      nodes.push(node);
    });
    var roots = [];
    nodes.forEach(function (node) {
      var parent = node.parentId ? byId[node.parentId] : null;
      if (parent && parent !== node) { parent.children.push(node); }
      else { roots.push(node); }
    });
    function indent(depth) {
      var text = '';
      for (var i = 0; i < depth; i++) { text += '　　'; }
      return text;
    }
    var out = [];
    (function walk(items, depth) {
      (items || []).forEach(function (item) {
        out.push({ value: item.id, label: indent(depth) + item.name, depth: depth });
        if (item.children.length && depth < 20) { walk(item.children, depth + 1); }
      });
    })(roots, 0);
    return out;
  }

  function normalizeRole(row) {
    var scope = (row && row.dataScope !== null && row.dataScope !== undefined && row.dataScope !== '')
      ? Number(row.dataScope) : 4;
    if (isNaN(scope)) { scope = 4; }
    return {
      id: toStr(row && row.id),
      roleCode: toStr(row && row.roleCode),
      roleName: toStr(row && row.roleName),
      dataScope: scope,
      sortNo: (row && row.sortNo !== null && row.sortNo !== undefined && row.sortNo !== '') ? Number(row.sortNo) : 0,
      status: Number(row && row.status) === 0 ? 0 : 1,
      remark: toStr(row && row.remark),
      createdTime: toStr(row && row.createdTime)
    };
  }

  function EMPTY_ROLE_FORM() {
    return {
      roleCode: '',
      roleName: '',
      dataScope: 4,
      sortNo: 0,
      status: 1,
      remark: '',
      deptIds: []
    };
  }

  /* 菜单树归一化：id / parentId 统一为字符串（后端 Long 序列化为字符串）；
   * 根节点的 parentId=0 / null 归一为 ''；children 为空时删除该键，避免树形表格出现空展开箭头。 */
  function normalizeMenuTree(nodes) {
    var out = [];
    (isArray(nodes) ? nodes : []).forEach(function (node) {
      if (!node || isEmptyId(node.id)) { return; }
      var parentId = toStr(node.parentId);
      var item = {
        id: toStr(node.id),
        parentId: parentId === '0' ? '' : parentId,
        menuName: toStr(node.menuName),
        menuType: toStr(node.menuType).toUpperCase(),
        path: toStr(node.path),
        perm: toStr(node.perm),
        icon: toStr(node.icon),
        sortNo: (node.sortNo === null || node.sortNo === undefined) ? 0 : Number(node.sortNo),
        visible: Number(node.visible) === 0 ? 0 : 1,
        status: Number(node.status) === 0 ? 0 : 1
      };
      var children = normalizeMenuTree(node.children);
      if (children.length) { item.children = children; }
      out.push(item);
    });
    return out;
  }

  /* 收集树中所有节点 id、以及非叶子（父节点）id */
  function collectMenuIds(nodes, all, parents) {
    (isArray(nodes) ? nodes : []).forEach(function (node) {
      if (!node || !node.id) { return; }
      all[node.id] = true;
      if (node.children && node.children.length) {
        parents[node.id] = true;
        collectMenuIds(node.children, all, parents);
      }
    });
  }

  /* menuIds -> default-checked-keys：只保留树中存在的叶子节点 id。
   * 非叶子（半选父节点）不直接勾选，由 el-tree 根据叶子勾选状态自动推导全选 / 半选；
   * 保存时 getCheckedKeys() + getHalfCheckedKeys() 会把父节点 ID 重新补回。 */
  function leafCheckedKeys(nodes, menuIds) {
    var all = {};
    var parents = {};
    collectMenuIds(nodes, all, parents);
    var seen = {};
    var out = [];
    (isArray(menuIds) ? menuIds : []).forEach(function (raw) {
      var id = toStr(raw);
      if (!id || !all[id] || parents[id] || seen[id]) { return; }
      seen[id] = true;
      out.push(id);
    });
    return out;
  }

  /* 找出「只授权了父级菜单、其下没有任何已授权叶子节点」的原配置节点（如 FLOW_ADMIN 的工作台 / 待办 /
   * 我发起的）。Element UI 非 check-strictly 树无法表示「父节点勾选而子节点未勾选」，这些 ID 在树上
   * 不会显示为勾选；保存时若丢弃会误删原有菜单授权，因此单独记录并在提交时原样保留。 */
  function orphanMenuIds(nodes, menuIds) {
    var all = {};
    var parents = {};
    collectMenuIds(nodes, all, parents);
    var granted = {};
    (isArray(menuIds) ? menuIds : []).forEach(function (raw) {
      var id = toStr(raw);
      if (id && all[id]) { granted[id] = true; }
    });
    function hasGrantedLeaf(node) {
      var children = node.children || [];
      if (!children.length) { return granted[node.id] === true; }
      for (var i = 0; i < children.length; i++) {
        if (hasGrantedLeaf(children[i])) { return true; }
      }
      return false;
    }
    var out = [];
    function walk(list) {
      (list || []).forEach(function (node) {
        if (granted[node.id] && parents[node.id] && !hasGrantedLeaf(node)) {
          out.push(node.id);
        }
        if (node.children && node.children.length) { walk(node.children); }
      });
    }
    walk(nodes);
    return out;
  }

  function requiredText(label, max, maxMessage) {
    return [
      {
        validator: function (rule, value, callback) {
          if (!trim(value)) {
            callback(new Error('请输入' + label));
            return;
          }
          callback();
        },
        trigger: 'blur'
      },
      { max: max, message: maxMessage, trigger: 'blur' }
    ];
  }

  window.Vue.component('role-page', {
    props: {
      params: { type: Object, default: function () { return {}; } }
    },
    data: function () {
      return {
        loading: false,
        denied: false,
        loadError: '',
        actionError: '',
        rows: [],
        dialogVisible: false,
        dialogMode: 'create',
        currentId: '',
        saving: false,
        formError: '',
        roleForm: EMPTY_ROLE_FORM(),
        roleRules: {
          roleCode: requiredText('角色编码', 50, '角色编码不超过 50 字'),
          roleName: requiredText('角色名称', 50, '角色名称不超过 50 字'),
          dataScope: [
            { required: true, message: '请选择数据权限', trigger: 'change' }
          ],
          sortNo: [
            { type: 'number', min: 0, max: 9999, message: '排序号需为 0-9999 的整数', trigger: 'change' }
          ]
        },
        dataScopeOptions: DATA_SCOPE_OPTIONS,
        /* 自定义数据权限（dataScope=5）的部门选项：GET /depts/options 扁平数据拼层级后的 [{value, label}] */
        deptOptions: [],
        deptOptionsLoading: false,
        deptOptionsLoaded: false,
        deptOptionsError: '',
        deptRequestSeq: 0,
        /* 编辑弹窗角色详情（回填 deptIds）；编辑时详情未返回 / 失败不盲目用空数组覆盖原配置 */
        editDetailLoading: false,
        editDetailError: '',
        editDetailSeq: 0,
        /* 分配权限 */
        permVisible: false,
        permLoading: false,
        permLoaded: false,
        permSaving: false,
        permError: '',
        permActionError: '',
        permRole: { id: '', roleName: '', roleCode: '' },
        permTreeKey: 0,
        checkedLeafKeys: [],
        permOrphanKeys: [],
        menuTree: [],
        menuTreeLoaded: false
      };
    },
    computed: {
      dialogTitle: function () {
        return this.dialogMode === 'edit' ? '编辑角色' : '新增角色';
      },
      canManage: function () {
        var auth = A.auth || {};
        if (auth.ready !== true) { return false; }
        var perms = auth.perms || [];
        if (perms.length === 0) { return false; }
        if (perms.indexOf('*') >= 0) { return true; }
        return perms.indexOf(PERM) >= 0;
      },
      /* el-select 的选项：部门选项里查不到的已选 id（部门被删 / 选项接口失败）补成兜底项，
       * 避免回填的 deptIds 只显示成一串 id 或标签空白。 */
      deptSelectOptions: function () {
        var out = (this.deptOptions || []).slice();
        var known = {};
        out.forEach(function (opt) { known[opt.value] = true; });
        var selected = (this.roleForm && this.roleForm.deptIds) || [];
        selected.forEach(function (raw) {
          var id = toStr(raw);
          if (!id || known[id]) { return; }
          known[id] = true;
          out.push({ value: id, label: '未知部门（' + id + '）', depth: 0, missing: true });
        });
        return out;
      },
      orphanTip: function () {
        if (!this.permOrphanKeys || !this.permOrphanKeys.length) { return ''; }
        var self = this;
        var names = [];
        function walk(nodes) {
          (nodes || []).forEach(function (node) {
            if (self.permOrphanKeys.indexOf(node.id) >= 0) { names.push(node.menuName || node.id); }
            if (node.children && node.children.length) { walk(node.children); }
          });
        }
        walk(this.menuTree);
        return '原配置中以下节点只授权了父级菜单、未授权其下按钮，树中无法勾选，保存时会自动保留：' + (names.join('、') || '—');
      }
    },
    created: function () {
      if (!this.canManage) {
        this.denied = true;
        return;
      }
      this.loadList();
    },
    methods: {
      /* ---------- 展示包装 ---------- */
      dataScopeText: function (value) {
        var scope = Number(value);
        for (var i = 0; i < DATA_SCOPE_OPTIONS.length; i++) {
          if (DATA_SCOPE_OPTIONS[i].value === scope) { return DATA_SCOPE_OPTIONS[i].label; }
        }
        if (value === null || value === undefined || value === '') { return '—'; }
        return '未知（' + toStr(value) + '）';
      },
      statusText: function (status) {
        return Number(status) === 0 ? '停用' : '正常';
      },
      statusTag: function (status) {
        return Number(status) === 0 ? 'info' : 'success';
      },
      isBuiltin: function (row) {
        return BUILTIN_ROLES.indexOf(toStr(row && row.roleCode).toUpperCase()) >= 0;
      },
      fmtTime: function (value) {
        if (!value) { return '—'; }
        return A.formatDateTime ? A.formatDateTime(value) : toStr(value);
      },
      emptyText: function (value) {
        return (value === null || value === undefined || value === '') ? '—' : String(value);
      },
      sortText: function (value) {
        return (value === null || value === undefined || value === '') ? '0' : String(value);
      },
      /* ---------- 列表 ---------- */
      loadList: function () {
        var self = this;
        if (!this.canManage) {
          this.denied = true;
          this.rows = [];
          return;
        }
        this.loading = true;
        this.loadError = '';
        A.api.roleList().then(function (data) {
          var list = isArray(data) ? data : ((data && data.list) || []);
          self.rows = list.map(normalizeRole);
          self.denied = false;
        }).catch(function (err) {
          self.rows = [];
          if (err && Number(err.code) === 40300) {
            self.denied = true;
          } else if (err && Number(err.code) === 40400) {
            self.loadError = '角色列表接口尚未就绪（40400）：' + errorMessage(err);
          } else {
            self.loadError = '角色列表加载失败：' + errorMessage(err);
          }
        }).then(function () {
          self.loading = false;
        });
      },
      /* ---------- 弹窗：新增 / 编辑共用 ---------- */
      clearValidate: function () {
        var self = this;
        this.$nextTick(function () {
          if (self.$refs.roleForm) { self.$refs.roleForm.clearValidate(); }
        });
      },
      openCreate: function () {
        this.dialogMode = 'create';
        this.currentId = '';
        this.formError = '';
        this.editDetailError = '';
        this.editDetailLoading = false;
        this.editDetailSeq += 1;
        this.roleForm = EMPTY_ROLE_FORM();
        this.dialogVisible = true;
        this.loadDeptOptions(false);
        this.clearValidate();
      },
      openEdit: function (row) {
        if (!row) { return; }
        this.dialogMode = 'edit';
        this.currentId = toStr(row.id);
        this.formError = '';
        this.editDetailError = '';
        this.roleForm = {
          roleCode: toStr(row.roleCode),
          roleName: toStr(row.roleName),
          dataScope: Number(row.dataScope) || 4,
          sortNo: Number(row.sortNo) || 0,
          status: Number(row.status) === 0 ? 0 : 1,
          remark: toStr(row.remark),
          deptIds: []
        };
        this.dialogVisible = true;
        this.loadDeptOptions(false);
        /* 列表元素不带 deptIds，编辑弹窗打开时单独取一次详情回填（与分配权限各自独立请求） */
        this.loadEditDetail(this.currentId);
        this.clearValidate();
      },
      /* ---------- 自定义数据权限：部门选项 / 编辑详情回填 ---------- */
      loadDeptOptions: function (force) {
        var self = this;
        if (this.deptOptionsLoading) { return; }
        if (this.deptOptionsLoaded && !force) { return; }
        var seq = ++this.deptRequestSeq;
        this.deptOptionsLoading = true;
        this.deptOptionsError = '';
        A.api.deptOptions().then(function (data) {
          if (seq !== self.deptRequestSeq) { return; }
          var rows = isArray(data) ? data : ((data && data.list) || []);
          self.deptOptions = buildDeptSelectOptions(rows);
          self.deptOptionsLoaded = true;
        }).catch(function (err) {
          if (seq !== self.deptRequestSeq) { return; }
          self.deptOptions = [];
          self.deptOptionsLoaded = false;
          if (err && Number(err.code) === 40300) {
            self.deptOptionsError = '当前账号无权读取部门选项';
          } else {
            self.deptOptionsError = errorMessage(err, '部门选项暂不可用');
          }
        }).then(function () {
          if (seq !== self.deptRequestSeq) { return; }
          self.deptOptionsLoading = false;
        });
      },
      loadEditDetail: function (id) {
        var self = this;
        var roleId = toStr(id);
        var seq = ++this.editDetailSeq;
        this.editDetailLoading = true;
        this.editDetailError = '';
        if (!roleId) {
          this.editDetailLoading = false;
          return;
        }
        A.api.roleDetail(roleId).then(function (data) {
          if (seq !== self.editDetailSeq) { return; }
          if (self.dialogVisible !== true || self.dialogMode !== 'edit' || self.currentId !== roleId) { return; }
          var detail = data || {};
          self.roleForm.deptIds = normalizeDeptIds(detail.deptIds);
          self.formError = '';
        }).catch(function (err) {
          if (seq !== self.editDetailSeq) { return; }
          if (err && Number(err.code) === 40300) {
            self.editDetailError = '仅管理员可见（缺少 system:role:list 权限），无法读取已配置的自定义部门';
          } else {
            self.editDetailError = '角色详情加载失败，无法回填自定义部门：' + errorMessage(err, '接口暂不可用');
          }
        }).then(function () {
          if (seq !== self.editDetailSeq) { return; }
          self.editDetailLoading = false;
        });
      },
      buildPayload: function () {
        var form = this.roleForm;
        var scope = Number(form.dataScope) || 4;
        return {
          roleCode: trim(form.roleCode),
          roleName: trim(form.roleName),
          dataScope: scope,
          sortNo: Number(form.sortNo) || 0,
          status: Number(form.status) === 0 ? 0 : 1,
          remark: trim(form.remark),
          /* 仅 dataScope=5 提交所选部门 id；其他数据权限明确提交 []，由后端忽略并清空部门范围 */
          deptIds: scope === 5 ? normalizeDeptIds(form.deptIds) : []
        };
      },
      submit: function () {
        var self = this;
        if (this.saving) { return; }
        if (this.dialogMode === 'edit' && this.editDetailLoading) {
          this.formError = '正在读取角色详情，请稍候再保存';
          return;
        }
        if (!this.$refs.roleForm) { return; }
        this.$refs.roleForm.validate(function (valid) {
          if (!valid) { return; }
          var payload = self.buildPayload();
          var isEdit = self.dialogMode === 'edit';
          /* 编辑时详情读取失败且仍为自定义：无法确认原有 deptIds，不允许用空数组误清空 */
          if (isEdit && payload.dataScope === 5 && self.editDetailError) {
            self.formError = '角色详情读取失败，无法回填自定义部门；请先点击「重试加载角色详情」，或改用其他数据权限后再保存。';
            return;
          }
          /* 自定义但未选部门：不阻断保存，仅提示实际数据范围等同「仅本人」 */
          if (payload.dataScope === 5 && payload.deptIds.length === 0) {
            self.$message.warning('未选择部门时只能看到本人数据');
          }
          var request = isEdit
            ? A.api.roleUpdate(self.currentId, payload)
            : A.api.roleCreate(payload);
          self.saving = true;
          self.formError = '';
          request.then(function () {
            self.$message.success(isEdit ? '保存成功' : '新增成功');
            self.dialogVisible = false;
            self.loadList();
          }).catch(function (err) {
            if (err && Number(err.code) === 40300) {
              self.denied = true;
              self.dialogVisible = false;
              return;
            }
            /* 40900（角色编码重复 / 内置角色不可改等）等业务错误：原样展示后端 msg */
            self.formError = errorMessage(err, '保存失败，请稍后重试');
          }).then(function () {
            self.saving = false;
          });
        });
      },
      /* ---------- 删除（二次确认） ---------- */
      removeRow: function (row) {
        var self = this;
        if (!row) { return; }
        if (this.isBuiltin(row)) {
          this.$message.warning('内置角色不能删除');
          return;
        }
        var name = toStr(row.roleName) || toStr(row.roleCode) || toStr(row.id);
        this.actionError = '';
        this.$confirm('确定删除角色「' + name + '」吗？删除后不可恢复。', '删除角色', {
          type: 'warning',
          confirmButtonText: '删除',
          cancelButtonText: '取消'
        }).then(function () {
          return A.api.roleRemove(row.id);
        }).then(function () {
          self.$message.success('已删除');
          self.loadList();
        }).catch(function (err) {
          if (!err) { return; }
          if (typeof err === 'string') { return; } /* 取消确认框 */
          if (err && Number(err.code) === 40300) {
            self.denied = true;
            return;
          }
          /* 40900（内置角色 / 仍有用户关联等）：后端 msg 原样透出，不另编文案 */
          self.actionError = errorMessage(err, '删除失败，请稍后重试');
        });
      },
      /* ---------- 分配权限 ---------- */
      fetchMenuTree: function () {
        var self = this;
        return A.api.menuTree().then(function (data) {
          self.menuTree = normalizeMenuTree(isArray(data) ? data : ((data && data.list) || []));
          self.menuTreeLoaded = true;
          return { ok: true };
        }).catch(function (err) {
          self.menuTree = [];
          self.menuTreeLoaded = false;
          return { ok: false, err: err };
        });
      },
      openPermission: function (row) {
        var self = this;
        var id = toStr(row && row.id);
        if (!id) {
          this.$message.warning('该角色缺少 id，无法分配权限');
          return;
        }
        this.permRole = {
          id: id,
          roleName: toStr(row.roleName),
          roleCode: toStr(row.roleCode)
        };
        this.permVisible = true;
        this.permLoaded = false;
        this.permLoading = true;
        this.permError = '';
        this.permActionError = '';
        this.checkedLeafKeys = [];
        this.permOrphanKeys = [];
        this.permTreeKey += 1;

        var menuReady = this.menuTreeLoaded ? Promise.resolve({ ok: true }) : this.fetchMenuTree();
        var detailReady = A.api.roleDetail(id).then(function (data) {
          return { ok: true, data: data };
        }, function (err) {
          return { ok: false, err: err };
        });

        Promise.all([menuReady, detailReady]).then(function (results) {
          if (self.permVisible !== true) { return; }
          var menuRes = results[0];
          var detailRes = results[1];
          if (!menuRes.ok) {
            var menuErr = menuRes.err;
            if (menuErr && Number(menuErr.code) === 40300) {
              self.permError = '仅管理员可见（缺少 system:menu:list 权限，无法加载菜单树）';
            } else {
              self.permError = '菜单树加载失败：' + errorMessage(menuErr);
            }
            self.permLoading = false;
            return;
          }
          if (!detailRes.ok) {
            var detailErr = detailRes.err;
            if (detailErr && Number(detailErr.code) === 40300) {
              self.permError = '仅管理员可见（缺少 system:role:list 权限）';
            } else if (detailErr && Number(detailErr.code) === 40400) {
              self.permError = '角色详情获取失败（40400，角色不存在或接口未就绪）：' + errorMessage(detailErr);
            } else {
              self.permError = '角色详情加载失败：' + errorMessage(detailErr);
            }
            self.permLoading = false;
            return;
          }
          var detail = detailRes.data || {};
          var menuIds = isArray(detail.menuIds) ? detail.menuIds
            : (isArray(detail.menuIdList) ? detail.menuIdList : []);
          self.checkedLeafKeys = leafCheckedKeys(self.menuTree, menuIds);
          self.permOrphanKeys = orphanMenuIds(self.menuTree, menuIds);
          /* 先落 checkedLeafKeys 再渲染树：el-tree 仅在创建时读取 default-checked-keys */
          self.$nextTick(function () {
            if (self.permVisible !== true) { return; }
            self.permLoaded = true;
            self.permLoading = false;
          });
        });
      },
      savePermission: function () {
        var self = this;
        if (this.permSaving) { return; }
        var tree = this.$refs.permTree;
        if (!tree) {
          this.permActionError = '菜单树尚未加载完成，请稍后重试';
          return;
        }
        /* 关键：半选父节点也要提交，否则只存子节点会导致菜单树渲染缺父级 */
        var checked = tree.getCheckedKeys() || [];
        var halfChecked = tree.getHalfCheckedKeys ? (tree.getHalfCheckedKeys() || []) : [];
        var menuIds = [];
        var seen = {};
        checked.concat(halfChecked).forEach(function (raw) {
          var key = toStr(raw);
          if (!key || seen[key]) { return; }
          seen[key] = true;
          menuIds.push(key);
        });
        /* 仅父级授权（其下没有任何已授权叶子）的节点在树中无法勾选，按原配置原样保留 */
        (this.permOrphanKeys || []).forEach(function (raw) {
          var key = toStr(raw);
          if (!key || seen[key]) { return; }
          seen[key] = true;
          menuIds.push(key);
        });
        this.permSaving = true;
        this.permActionError = '';
        A.api.roleSetMenus(this.permRole.id, menuIds).then(function () {
          self.$message.success('权限已保存');
          self.permVisible = false;
          self.loadList();
        }).catch(function (err) {
          if (err && Number(err.code) === 40300) {
            self.denied = true;
            self.permVisible = false;
            return;
          }
          /* 40900 等业务错误：原样展示后端 msg */
          self.permActionError = errorMessage(err, '权限保存失败，请稍后重试');
        }).then(function () {
          self.permSaving = false;
        });
      }
    },
    template: `
<div class="page role-page">
  <div class="page-toolbar">
    <div class="toolbar-row">
      <div class="page-sub">
        维护角色与数据权限：新增 / 编辑角色、分配菜单权限、删除角色。<br>
        内置角色（ADMIN、FLOW_ADMIN、EMPLOYEE）不能删除；角色仍被用户关联时后端会拒绝删除（40900），页面原样展示后端返回的原因。
      </div>
      <div class="toolbar-actions" v-if="!denied">
        <el-button type="primary" size="small" icon="el-icon-plus" @click="openCreate">新增角色</el-button>
      </div>
    </div>
    <el-form :inline="true" size="small" class="filter-form" v-if="!denied" @submit.native.prevent>
      <el-form-item>
        <el-button type="text" icon="el-icon-refresh-right" @click="loadList">刷新</el-button>
        <span class="page-sub">共 {{ rows.length }} 个角色</span>
      </el-form-item>
    </el-form>
  </div>

  <div v-if="denied" class="empty-state">
    <i class="el-icon-lock"></i>
    <p>仅管理员可见</p>
    <p class="empty-sub">角色管理需要 system:role:list 权限，当前账号无权查看，请联系管理员。</p>
  </div>

  <div v-else class="table-card">
    <el-alert v-if="loadError" :title="loadError" type="error" show-icon :closable="false" class="page-alert"></el-alert>
    <el-alert v-if="actionError" :title="actionError" type="error" show-icon class="page-alert" @close="actionError = ''"></el-alert>
    <el-table v-loading="loading" :data="rows" border stripe size="small" class="data-table">
      <el-table-column label="角色名称" min-width="150" show-overflow-tooltip>
        <template slot-scope="scope">
          <span>{{ scope.row.roleName || '—' }}</span>
          <el-tag v-if="isBuiltin(scope.row)" size="mini" type="info" class="role-builtin-tag">内置</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="角色编码" width="150" show-overflow-tooltip>
        <template slot-scope="scope"><span class="role-code">{{ emptyText(scope.row.roleCode) }}</span></template>
      </el-table-column>
      <el-table-column label="数据权限" width="120" align="center">
        <template slot-scope="scope">{{ dataScopeText(scope.row.dataScope) }}</template>
      </el-table-column>
      <el-table-column label="排序号" width="80" align="center">
        <template slot-scope="scope">{{ sortText(scope.row.sortNo) }}</template>
      </el-table-column>
      <el-table-column label="状态" width="80" align="center">
        <template slot-scope="scope">
          <el-tag size="mini" :type="statusTag(scope.row.status)">{{ statusText(scope.row.status) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="备注" min-width="160" show-overflow-tooltip>
        <template slot-scope="scope">{{ emptyText(scope.row.remark) }}</template>
      </el-table-column>
      <el-table-column label="创建时间" width="165">
        <template slot-scope="scope">{{ fmtTime(scope.row.createdTime) }}</template>
      </el-table-column>
      <el-table-column label="操作" width="205" fixed="right">
        <template slot-scope="scope">
          <el-button type="text" size="mini" @click="openEdit(scope.row)">编辑</el-button>
          <el-button type="text" size="mini" @click="openPermission(scope.row)">分配权限</el-button>
          <el-tooltip :disabled="!isBuiltin(scope.row)" content="内置角色不能删除" placement="top">
            <span class="role-op-wrap" :title="isBuiltin(scope.row) ? '内置角色不能删除' : ''">
              <el-button type="text" size="mini" class="text-danger" :disabled="isBuiltin(scope.row)" @click="removeRow(scope.row)">删除</el-button>
            </span>
          </el-tooltip>
        </template>
      </el-table-column>
      <template slot="empty">
        <el-empty :image-size="80" description="暂无角色数据，点击右上角「新增角色」开始维护"></el-empty>
      </template>
    </el-table>
  </div>

  <el-dialog :title="dialogTitle" :visible.sync="dialogVisible" width="600px" :close-on-click-modal="false">
    <el-alert v-if="formError" :title="formError" type="error" show-icon :closable="false" class="page-alert"></el-alert>
    <el-alert v-if="editDetailError" :title="editDetailError" type="warning" show-icon :closable="false" class="page-alert"></el-alert>
    <div v-if="editDetailError" style="margin: 6px 0 2px; text-align: right;">
      <el-button type="text" size="mini" icon="el-icon-refresh-right" @click="loadEditDetail(currentId)">重试加载角色详情</el-button>
    </div>
    <el-form ref="roleForm" :model="roleForm" :rules="roleRules" label-width="92px" size="small">
      <el-row :gutter="16">
        <el-col :span="12">
          <el-form-item label="角色编码" prop="roleCode">
            <el-input v-model="roleForm.roleCode" maxlength="50" placeholder="如：AUDITOR"></el-input>
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="角色名称" prop="roleName">
            <el-input v-model="roleForm.roleName" maxlength="50" placeholder="如：审计员"></el-input>
          </el-form-item>
        </el-col>
      </el-row>
      <el-row :gutter="16">
        <el-col :span="12">
          <el-form-item label="数据权限" prop="dataScope">
            <el-select v-model="roleForm.dataScope" style="width: 100%">
              <el-option v-for="item in dataScopeOptions" :key="item.value" :label="item.label" :value="item.value"></el-option>
            </el-select>
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="排序号" prop="sortNo">
            <el-input-number v-model="roleForm.sortNo" :min="0" :max="9999" :step="1" controls-position="right" style="width: 100%"></el-input-number>
          </el-form-item>
        </el-col>
      </el-row>
      <el-form-item label="自定义部门" prop="deptIds" v-if="roleForm.dataScope === 5">
        <el-select v-model="roleForm.deptIds" multiple filterable clearable collapse-tags
          :loading="deptOptionsLoading" :disabled="editDetailLoading"
          placeholder="请选择可查看数据的部门（可多选）" style="width: 100%">
          <el-option v-for="opt in deptSelectOptions" :key="opt.value" :label="opt.label" :value="opt.value"></el-option>
        </el-select>
        <div class="form-hint" style="margin-top: 4px;">选项按上级部门层级缩进展示；可跨多个部门多选。</div>
        <div class="form-hint" v-if="deptOptionsLoading" style="margin-top: 2px;">部门选项加载中…</div>
        <div class="form-hint" v-else-if="deptOptionsError" style="margin-top: 2px;">
          部门选项加载失败：{{ deptOptionsError }}
          <el-button type="text" size="mini" @click="loadDeptOptions(true)">重试</el-button>
        </div>
        <div class="form-hint" v-else-if="!deptOptions.length" style="margin-top: 2px;">暂无可选部门；此时保存数据权限等同「仅本人」。</div>
        <div class="form-hint" v-if="(roleForm.deptIds || []).length === 0" style="margin-top: 2px; color: #e6a23c;">未选择部门时只能看到本人数据</div>
        <div class="form-hint" v-if="dialogMode === 'edit' && editDetailLoading" style="margin-top: 2px;">正在读取角色已配置的部门…</div>
      </el-form-item>
      <el-form-item label="状态">
        <el-switch v-model="roleForm.status" :active-value="1" :inactive-value="0" active-text="正常" inactive-text="停用"></el-switch>
      </el-form-item>
      <el-form-item label="备注">
        <el-input type="textarea" v-model="roleForm.remark" :rows="3" :maxlength="255" show-word-limit placeholder="选填"></el-input>
      </el-form-item>
    </el-form>
    <span slot="footer">
      <el-button @click="dialogVisible = false">取消</el-button>
      <el-button type="primary" :loading="saving" :disabled="editDetailLoading" @click="submit">保存</el-button>
    </span>
  </el-dialog>

  <el-dialog title="分配权限" :visible.sync="permVisible" width="600px" :close-on-click-modal="false">
    <div class="role-perm-head" v-if="permRole.roleName || permRole.roleCode">
      <span>角色：<b>{{ permRole.roleName || permRole.roleCode || '—' }}</b></span>
      <span class="role-perm-code" v-if="permRole.roleCode">{{ permRole.roleCode }}</span>
    </div>
    <el-alert v-if="permError" :title="permError" type="error" show-icon :closable="false" class="page-alert"></el-alert>
    <el-alert v-if="permActionError" :title="permActionError" type="error" show-icon class="page-alert" @close="permActionError = ''"></el-alert>
    <el-alert v-if="orphanTip" :title="orphanTip" type="info" show-icon :closable="false" class="page-alert"></el-alert>
    <div v-loading="permLoading" class="role-perm-body">
      <div v-if="permLoaded" class="role-perm-tree">
        <div class="role-perm-tip">勾选需要授权的菜单与按钮；半选中的父级菜单保存时会自动一并提交。</div>
        <el-tree ref="permTree" :key="permTreeKey" :data="menuTree" show-checkbox node-key="id"
          default-expand-all :default-checked-keys="checkedLeafKeys"
          :props="{ label: 'menuName', children: 'children' }" :expand-on-click-node="false">
          <span class="role-tree-node" slot-scope="{ node, data }">
            <span class="role-tree-name">{{ data.menuName || data.id }}</span>
            <span v-if="data.perm" class="role-tree-perm">{{ data.perm }}</span>
            <el-tag v-if="data.status === 0" size="mini" type="info" class="role-tree-disabled">停用</el-tag>
          </span>
        </el-tree>
      </div>
      <div v-else-if="!permLoading && !permError" class="role-perm-placeholder">暂无可分配的菜单数据</div>
    </div>
    <span slot="footer">
      <el-button @click="permVisible = false">取消</el-button>
      <el-button type="primary" :loading="permSaving" :disabled="!permLoaded" @click="savePermission">保存</el-button>
    </span>
  </el-dialog>
</div>
`
  });
})(window.APP);
