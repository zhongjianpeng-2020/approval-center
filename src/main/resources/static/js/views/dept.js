/* 审批中心 · 部门管理 #/dept（组织架构维护）
 * 列表：GET /api/v1/depts/tree?status=（需要 system:dept:list）；el-table 树形（row-key=id + tree-props children），
 *       列：部门名称 / 编码 / 负责人 / 排序号 / 状态 / 备注 / 操作；支持节点展开收起与按名称关键字过滤。
 * 新增 / 编辑：POST /api/v1/depts、PUT /api/v1/depts/{id}，body {deptName, deptCode, parentId, leaderId, sortNo, status, remark}
 *       共用同一弹窗；上级部门用 el-cascader（部门树，含「根部门」选项即一级部门）；
 *       负责人用 GET /api/v1/users/options?limit=100 远程搜索（登录即可，返回 {id, realName, username, deptName}）。
 * 删除：DELETE /api/v1/depts/{id}；存在子部门或在职用户时后端返回 40900，页面**原样展示后端 msg**，不另编文案。
 * 权限：列表 40300（或权限码不含 system:dept:list）时整页显示「仅管理员可见」，与开放应用页一致的降级方式。
 */
window.APP = window.APP || {};
(function (A) {
  'use strict';

  /* el-cascader 的「根部门」哨兵值：选中表示 parentId=null（一级部门），提交前映射回 null */
  var ROOT_ID = '__root__';
  var PERM = 'system:dept:list';
  var ROOT_OPTION = { id: ROOT_ID, label: '根部门（一级部门）' };

  function toStr(value) {
    return (value === null || value === undefined) ? '' : String(value);
  }

  function isEmptyId(value) {
    return value === null || value === undefined || value === '';
  }

  function trim(value) {
    return toStr(value).replace(/^\s+|\s+$/g, '');
  }

  function isArray(value) {
    return Object.prototype.toString.call(value) === '[object Array]';
  }

  /* 部门树归一化：id / parentId / leaderId 统一为字符串（后端 Long 序列化为字符串，PLAN 附录 A R5），
   * children 为空时删除该键，保证 el-table 树形不会渲染空展开箭头。 */
  function normalizeTree(nodes) {
    var out = [];
    (isArray(nodes) ? nodes : []).forEach(function (node) {
      if (!node || isEmptyId(node.id)) { return; }
      var item = {
        id: toStr(node.id),
        parentId: isEmptyId(node.parentId) ? '' : toStr(node.parentId),
        deptName: toStr(node.deptName),
        deptCode: toStr(node.deptCode),
        leaderId: isEmptyId(node.leaderId) ? '' : toStr(node.leaderId),
        leaderName: toStr(node.leaderName),
        sortNo: (node.sortNo === null || node.sortNo === undefined) ? 0 : Number(node.sortNo),
        status: Number(node.status) === 0 ? 0 : 1,
        remark: toStr(node.remark)
      };
      var children = normalizeTree(node.children);
      if (children.length) { item.children = children; }
      out.push(item);
    });
    return out;
  }

  /* el-cascader 选项：排除正在编辑的节点及其子树（不能把自己设为上级） */
  function labelTree(nodes, excludeId) {
    var out = [];
    (isArray(nodes) ? nodes : []).forEach(function (node) {
      if (excludeId && node.id === excludeId) { return; }
      var item = { id: node.id, label: node.deptName || node.deptCode || node.id };
      var children = labelTree(node.children, excludeId);
      if (children.length) { item.children = children; }
      out.push(item);
    });
    return out;
  }

  /* 关键字过滤（按部门名称）：命中节点保留，并保留其祖先链以维持树形层级 */
  function filterTree(nodes, keyword) {
    var out = [];
    (isArray(nodes) ? nodes : []).forEach(function (node) {
      var children = filterTree(node.children, keyword);
      var hit = node.deptName.toLowerCase().indexOf(keyword) >= 0;
      if (!hit && !children.length) { return; }
      var copy = {
        id: node.id, parentId: node.parentId, deptName: node.deptName, deptCode: node.deptCode,
        leaderId: node.leaderId, leaderName: node.leaderName, sortNo: node.sortNo,
        status: node.status, remark: node.remark
      };
      if (children.length) { copy.children = children; }
      out.push(copy);
    });
    return out;
  }

  function countNodes(nodes) {
    var total = 0;
    (isArray(nodes) ? nodes : []).forEach(function (node) {
      total += 1 + countNodes(node.children);
    });
    return total;
  }

  var EMPTY_FORM = function (parentId) {
    return {
      deptName: '',
      deptCode: '',
      parentId: parentId || ROOT_ID,
      leaderId: '',
      sortNo: 0,
      status: 1,
      remark: ''
    };
  };

  window.Vue.component('dept-page', {
    props: {
      params: { type: Object, default: function () { return {}; } }
    },
    data: function () {
      return {
        loading: false,
        denied: false,
        loadError: '',
        actionError: '',
        tree: [],
        keyword: '',
        tableKey: 0,
        expandAll: true,
        mode: 'create',
        currentId: '',
        dialogVisible: false,
        saving: false,
        deptForm: EMPTY_FORM(),
        deptRules: {
          deptName: [
            { required: true, message: '请输入部门名称', trigger: 'blur' },
            { max: 50, message: '部门名称不超过 50 字', trigger: 'blur' }
          ],
          deptCode: [
            { required: true, message: '请输入部门编码', trigger: 'blur' },
            { max: 50, message: '部门编码不超过 50 字', trigger: 'blur' }
          ],
          sortNo: [
            { type: 'number', min: 0, max: 9999, message: '排序号需为 0-9999 的整数', trigger: 'change' }
          ]
        },
        cascaderProps: {
          value: 'id',
          label: 'label',
          children: 'children',
          checkStrictly: true,
          emitPath: false
        },
        leaderOptions: [],
        leaderLoading: false,
        leaderTimer: null
      };
    },
    computed: {
      dialogTitle: function () {
        return this.mode === 'edit' ? '编辑部门' : '新增部门';
      },
      canManage: function () {
        var auth = A.auth || {};
        if (auth.ready !== true) { return false; }
        var perms = auth.perms || [];
        if (perms.indexOf('*') >= 0) { return true; }
        return perms.indexOf(PERM) >= 0;
      },
      displayRows: function () {
        var keyword = trim(this.keyword).toLowerCase();
        if (!keyword) { return this.tree; }
        return filterTree(this.tree, keyword);
      },
      cascaderOptions: function () {
        var excludeId = this.mode === 'edit' ? this.currentId : '';
        return [ROOT_OPTION].concat(labelTree(this.tree, excludeId));
      }
    },
    watch: {
      /* 过滤后需要重新展开：el-table 的 default-expand-all 只在创建时生效，改 key 重建表格以恢复全展开 */
      keyword: function () {
        this.tableKey += 1;
      }
    },
    created: function () {
      this.loadTree();
      this.searchLeaders('');
    },
    beforeDestroy: function () {
      if (this.leaderTimer) { window.clearTimeout(this.leaderTimer); }
    },
    methods: {
      /* ---------- 展示包装 ---------- */
      statusText: function (status) {
        return Number(status) === 0 ? '停用' : '正常';
      },
      statusTag: function (status) {
        return Number(status) === 0 ? 'info' : 'success';
      },
      sortText: function (value) {
        return (value === null || value === undefined || value === '') ? '0' : String(value);
      },
      emptyText: function (value) {
        return value === null || value === undefined || value === '' ? '—' : String(value);
      },
      /* ---------- 列表 ---------- */
      loadTree: function () {
        var self = this;
        if (!this.canManage) {
          this.denied = true;
          this.tree = [];
          return;
        }
        this.loading = true;
        this.loadError = '';
        A.api.deptTree().then(function (data) {
          self.tree = normalizeTree(isArray(data) ? data : ((data && data.list) || []));
          self.denied = false;
        }).catch(function (err) {
          self.tree = [];
          if (err && Number(err.code) === 40300) {
            self.denied = true;
          } else {
            self.loadError = '部门树加载失败：' + ((err && err.message) || '接口暂不可用');
          }
        }).then(function () {
          self.loading = false;
        });
      },
      resetFilter: function () {
        this.keyword = '';
      },
      /* ---------- 负责人远程搜索（GET /users/options?limit=100，登录即可） ---------- */
      searchLeaders: function (query) {
        var self = this;
        var keyword = trim(query);
        if (this.leaderTimer) { window.clearTimeout(this.leaderTimer); }
        this.leaderTimer = window.setTimeout(function () {
          self.leaderLoading = true;
          A.api.userOptions({ keyword: keyword, limit: 100 }).then(function (data) {
            var list = isArray(data) ? data : ((data && data.list) || []);
            var options = [];
            list.forEach(function (user) {
              var id = toStr(user && user.id);
              if (!id) { return; }
              var name = toStr(user.realName) || toStr(user.username) || id;
              var account = toStr(user.username);
              options.push({ value: id, label: account ? (name + '（' + account + '）') : name });
            });
            self.leaderOptions = self.keepSelectedLeader(options);
          }).catch(function () {
            /* 选人下拉为增强项：接口未就绪时静默降级，不影响部门其它字段保存 */
          }).then(function () {
            self.leaderLoading = false;
          });
        }, keyword ? 250 : 0);
      },
      keepSelectedLeader: function (options) {
        var list = options.slice();
        var current = toStr(this.deptForm && this.deptForm.leaderId);
        if (!current) { return list; }
        var exists = list.some(function (item) { return item.value === current; });
        if (exists) { return list; }
        var known = null;
        for (var i = 0; i < this.leaderOptions.length; i++) {
          if (this.leaderOptions[i].value === current) { known = this.leaderOptions[i]; break; }
        }
        if (known) { list.unshift(known); }
        return list;
      },
      seedLeader: function (id, name) {
        var value = toStr(id);
        if (!value) { return; }
        var exists = this.leaderOptions.some(function (item) { return item.value === value; });
        if (exists) { return; }
        this.leaderOptions.unshift({ value: value, label: toStr(name) || value });
      },
      /* ---------- 弹窗：新增 / 编辑共用一个表单 ---------- */
      clearValidate: function () {
        var self = this;
        this.$nextTick(function () {
          if (self.$refs.deptForm) { self.$refs.deptForm.clearValidate(); }
        });
      },
      openCreateRoot: function () {
        this.mode = 'create';
        this.currentId = '';
        this.actionError = '';
        this.deptForm = EMPTY_FORM(ROOT_ID);
        this.dialogVisible = true;
        this.clearValidate();
      },
      openCreateChild: function (row) {
        this.mode = 'create';
        this.currentId = '';
        this.actionError = '';
        this.deptForm = EMPTY_FORM(toStr(row && row.id));
        this.dialogVisible = true;
        this.clearValidate();
      },
      openEdit: function (row) {
        this.mode = 'edit';
        this.currentId = toStr(row && row.id);
        this.actionError = '';
        this.deptForm = {
          deptName: toStr(row && row.deptName),
          deptCode: toStr(row && row.deptCode),
          parentId: (row && !isEmptyId(row.parentId)) ? toStr(row.parentId) : ROOT_ID,
          leaderId: (row && !isEmptyId(row.leaderId)) ? toStr(row.leaderId) : '',
          sortNo: Number(row && row.sortNo) || 0,
          status: Number(row && row.status) === 0 ? 0 : 1,
          remark: toStr(row && row.remark)
        };
        if (row && !isEmptyId(row.leaderId)) { this.seedLeader(row.leaderId, row.leaderName); }
        this.dialogVisible = true;
        this.clearValidate();
        this.searchLeaders(toStr(row && row.leaderName));
      },
      buildPayload: function () {
        var form = this.deptForm;
        var parentId = toStr(form.parentId);
        return {
          deptName: trim(form.deptName),
          deptCode: trim(form.deptCode),
          parentId: (parentId === ROOT_ID || !parentId) ? null : parentId,
          leaderId: toStr(form.leaderId) || null,
          sortNo: Number(form.sortNo) || 0,
          status: Number(form.status) === 0 ? 0 : 1,
          remark: trim(form.remark)
        };
      },
      submit: function () {
        var self = this;
        if (!this.$refs.deptForm) { return; }
        this.$refs.deptForm.validate(function (valid) {
          if (!valid) { return; }
          var payload = self.buildPayload();
          var request = self.mode === 'edit'
            ? A.api.deptUpdate(self.currentId, payload)
            : A.api.deptCreate(payload);
          self.saving = true;
          self.actionError = '';
          request.then(function () {
            self.$message.success(self.mode === 'edit' ? '保存成功' : '新增成功');
            self.dialogVisible = false;
            self.loadTree();
          }).catch(function (err) {
            if (err && Number(err.code) === 40300) {
              self.denied = true;
              self.dialogVisible = false;
              return;
            }
            /* 业务错误（40900 编码重复 / 上级非法等）：原样展示后端 msg，不另编文案 */
            var msg = (err && err.message) ? String(err.message) : '';
            if (msg) { self.actionError = msg; }
          }).then(function () {
            self.saving = false;
          });
        });
      },
      /* ---------- 删除（二次确认） ---------- */
      removeRow: function (row) {
        var self = this;
        if (!row) { return; }
        var name = toStr(row.deptName) || toStr(row.id);
        this.actionError = '';
        this.$confirm('确定删除部门「' + name + '」吗？删除后不可恢复。', '删除部门', {
          type: 'warning',
          confirmButtonText: '删除',
          cancelButtonText: '取消'
        }).then(function () {
          return A.api.deptRemove(row.id);
        }).then(function () {
          self.$message.success('已删除');
          self.loadTree();
        }).catch(function (err) {
          if (!err) { return; }
          if (err && Number(err.code) === 40300) {
            self.denied = true;
            return;
          }
          if (typeof err === 'string') { return; } /* 取消确认框 */
          /* 40900（该部门下还有子部门 / 该部门下存在在职用户）：后端 msg 原样透出 */
          var msg = (err && err.message) ? String(err.message) : '';
          if (msg) { self.actionError = msg; }
        });
      },
      /* ---------- 模板辅助 ---------- */
      totalCount: function () {
        return countNodes(this.tree);
      }
    },
    template: `
<div class="page dept-page">
  <div class="page-toolbar">
    <div class="toolbar-row">
      <div class="page-sub">
        维护组织架构：树形展示部门层级，支持按名称过滤、新增一级 / 子部门、编辑与删除。<br>
        部门下仍有子部门或存在在职用户时后端会拒绝删除（40900），页面直接展示后端返回的原因。
      </div>
      <div class="toolbar-actions" v-if="!denied">
        <el-button type="primary" size="small" icon="el-icon-plus" @click="openCreateRoot">新增一级部门</el-button>
      </div>
    </div>
    <el-form :inline="true" size="small" class="filter-form" v-if="!denied" @submit.native.prevent>
      <el-form-item label="部门名称">
        <el-input v-model="keyword" clearable placeholder="输入关键字按名称过滤" style="width: 240px"></el-input>
      </el-form-item>
      <el-form-item>
        <el-button icon="el-icon-refresh" @click="resetFilter">重置</el-button>
        <el-button type="text" icon="el-icon-refresh-right" @click="loadTree">刷新</el-button>
        <span class="page-sub">共 {{ totalCount() }} 个部门</span>
      </el-form-item>
    </el-form>
  </div>

  <div v-if="denied" class="empty-state">
    <i class="el-icon-lock"></i>
    <p>仅管理员可见</p>
    <p class="empty-sub">部门管理需要 system:dept:list 权限，当前账号无权查看，请联系管理员。</p>
  </div>

  <div v-else class="table-card">
    <el-alert v-if="loadError" :title="loadError" type="error" show-icon :closable="false" class="page-alert"></el-alert>
    <el-alert v-if="actionError" :title="actionError" type="error" show-icon class="page-alert" @close="actionError = ''"></el-alert>
    <el-table :key="tableKey" v-loading="loading" :data="displayRows" row-key="id" border stripe size="small"
      :default-expand-all="expandAll" :tree-props="{ children: 'children' }" class="data-table">
      <el-table-column prop="deptName" label="部门名称" min-width="220" show-overflow-tooltip></el-table-column>
      <el-table-column label="编码" width="150" show-overflow-tooltip>
        <template slot-scope="scope">{{ emptyText(scope.row.deptCode) }}</template>
      </el-table-column>
      <el-table-column label="负责人" width="140" show-overflow-tooltip>
        <template slot-scope="scope">{{ emptyText(scope.row.leaderName) }}</template>
      </el-table-column>
      <el-table-column label="排序号" width="90" align="center">
        <template slot-scope="scope">{{ sortText(scope.row.sortNo) }}</template>
      </el-table-column>
      <el-table-column label="状态" width="90" align="center">
        <template slot-scope="scope">
          <el-tag size="mini" :type="statusTag(scope.row.status)">{{ statusText(scope.row.status) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="备注" min-width="160" show-overflow-tooltip>
        <template slot-scope="scope">{{ emptyText(scope.row.remark) }}</template>
      </el-table-column>
      <el-table-column label="操作" width="215" fixed="right">
        <template slot-scope="scope">
          <el-button type="text" size="mini" @click="openCreateChild(scope.row)">新增子部门</el-button>
          <el-button type="text" size="mini" @click="openEdit(scope.row)">编辑</el-button>
          <el-button type="text" size="mini" class="text-danger" @click="removeRow(scope.row)">删除</el-button>
        </template>
      </el-table-column>
      <template slot="empty">
        <el-empty :image-size="80" description="暂无部门数据，点击右上角「新增一级部门」开始维护组织架构"></el-empty>
      </template>
    </el-table>
  </div>

  <el-dialog :title="dialogTitle" :visible.sync="dialogVisible" width="620px" :close-on-click-modal="false">
    <el-form ref="deptForm" :model="deptForm" :rules="deptRules" label-width="92px" size="small">
      <el-form-item label="部门名称" prop="deptName">
        <el-input v-model="deptForm.deptName" maxlength="50" placeholder="如：研发中心"></el-input>
      </el-form-item>
      <el-form-item label="编码" prop="deptCode">
        <el-input v-model="deptForm.deptCode" maxlength="50" placeholder="如：RD_CENTER"></el-input>
      </el-form-item>
      <el-form-item label="上级部门">
        <el-cascader v-model="deptForm.parentId" :options="cascaderOptions" :props="cascaderProps" clearable
          placeholder="选择「根部门」表示一级部门" style="width: 100%"></el-cascader>
      </el-form-item>
      <el-form-item label="负责人">
        <el-select v-model="deptForm.leaderId" filterable remote clearable :remote-method="searchLeaders"
          :loading="leaderLoading" placeholder="输入姓名或账号搜索" style="width: 100%">
          <el-option v-for="item in leaderOptions" :key="item.value" :label="item.label" :value="item.value"></el-option>
        </el-select>
      </el-form-item>
      <el-row :gutter="16">
        <el-col :span="12">
          <el-form-item label="排序号" prop="sortNo">
            <el-input-number v-model="deptForm.sortNo" :min="0" :max="9999" :step="1" controls-position="right" style="width: 100%"></el-input-number>
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="状态">
            <el-switch v-model="deptForm.status" :active-value="1" :inactive-value="0" active-text="正常" inactive-text="停用"></el-switch>
          </el-form-item>
        </el-col>
      </el-row>
      <el-form-item label="备注">
        <el-input type="textarea" v-model="deptForm.remark" :rows="3" :maxlength="255" show-word-limit placeholder="选填"></el-input>
      </el-form-item>
    </el-form>
    <span slot="footer">
      <el-button @click="dialogVisible = false">取消</el-button>
      <el-button type="primary" :loading="saving" @click="submit">保存</el-button>
    </span>
  </el-dialog>
</div>
`
  });
})(window.APP);
