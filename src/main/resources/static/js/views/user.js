/* 审批中心 · 用户管理 #/user（FE-02）
 * 列表（关键字 / 部门 / 状态筛选 + 分页）+ 新增 / 编辑 / 停用 / 重置口令。
 * 接口：GET/POST/PUT/DELETE /api/v1/users、POST /api/v1/users/{id}/reset-password、
 *       GET /api/v1/depts/tree（部门树）、GET /api/v1/roles（角色）、GET /api/v1/users（上级下拉）
 */
window.APP = window.APP || {};
(function (A) {
  'use strict';

  function toStr(value) {
    return (value === null || value === undefined) ? '' : String(value);
  }

  function indent(depth) {
    var text = '';
    for (var i = 0; i < depth; i++) { text += '　'; }
    return text;
  }

  /* 部门树：统一 id 为字符串（后端 Long 序列化为字符串，PLAN 附录 A R5），label 取 deptName */
  function normalizeDepts(nodes) {
    var out = [];
    (nodes || []).forEach(function (node) {
      if (!node || node.id === null || node.id === undefined) { return; }
      var item = {
        id: toStr(node.id),
        label: node.deptName || node.deptCode || toStr(node.id),
        children: normalizeDepts(node.children)
      };
      if (!item.children.length) { delete item.children; }
      out.push(item);
    });
    return out;
  }

  function flattenDepts(nodes, depth, out) {
    (nodes || []).forEach(function (node) {
      out.push({ value: node.id, label: indent(depth) + node.label });
      if (node.children && node.children.length) { flattenDepts(node.children, depth + 1, out); }
    });
    return out;
  }

  var EMPTY_FORM = function () {
    return {
      username: '',
      password: '',
      realName: '',
      userNo: '',
      deptId: null,
      phone: '',
      email: '',
      leaderId: null,
      status: 1,
      roleIds: [],
      remark: ''
    };
  };

  window.Vue.component('user-page', {
    props: {
      params: { type: Object, default: function () { return {}; } }
    },
    data: function () {
      return {
        loading: false,
        loadError: '',
        actionError: '',
        rows: [],
        total: 0,
        query: { pageNum: 1, pageSize: 10, keyword: '', deptId: '', status: '' },
        statusOptions: [
          { value: '', label: '全部状态' },
          { value: '1', label: '正常' },
          { value: '0', label: '停用' }
        ],
        deptTree: [],
        deptOptions: [],
        deptError: '',
        deptCascaderProps: {
          value: 'id',
          label: 'label',
          children: 'children',
          checkStrictly: true,
          emitPath: false
        },
        roles: [],
        roleOptions: [],
        leaderOptions: [],
        dialogVisible: false,
        dialogMode: 'create',
        saving: false,
        currentId: '',
        userForm: EMPTY_FORM(),
        createRules: {
          username: [
            { required: true, message: '请输入登录账号', trigger: 'blur' },
            { pattern: /^[A-Za-z][A-Za-z0-9._-]{2,49}$/, message: '字母开头，3-50 位字母/数字/._-', trigger: 'blur' }
          ],
          password: [
            { required: true, message: '请输入初始口令', trigger: 'blur' },
            { min: 6, max: 32, message: '口令长度 6-32 位', trigger: 'blur' }
          ],
          realName: [
            { required: true, message: '请输入姓名', trigger: 'blur' },
            { max: 50, message: '姓名不超过 50 字', trigger: 'blur' }
          ]
        },
        editRules: {
          realName: [
            { required: true, message: '请输入姓名', trigger: 'blur' },
            { max: 50, message: '姓名不超过 50 字', trigger: 'blur' }
          ]
        },
        resetVisible: false,
        resetSubmitting: false,
        resetUser: null,
        resetForm: { newPassword: '', confirmPassword: '' },
        resetRules: {
          newPassword: [
            { required: true, message: '请输入新口令', trigger: 'blur' },
            { min: 6, max: 32, message: '口令长度 6-32 位', trigger: 'blur' }
          ],
          confirmPassword: [{ required: true, message: '请再次输入新口令', trigger: 'blur' }]
        }
      };
    },
    computed: {
      dialogTitle: function () {
        return this.dialogMode === 'edit' ? '编辑用户' : '新增用户';
      },
      activeRules: function () {
        return this.dialogMode === 'edit' ? this.editRules : this.createRules;
      }
    },
    created: function () {
      this.load();
      this.loadDepts();
      this.loadRoles();
      this.loadLeaders();
    },
    methods: {
      statusText: function (status) {
        return Number(status) === 1 ? '正常' : '停用';
      },
      statusTag: function (status) {
        return Number(status) === 1 ? 'success' : 'info';
      },
      rolesText: function (row) {
        var names = row.roleNames || [];
        if (!names.length && row.roleIds && row.roleIds.length) {
          names = row.roleIds.map(function (id) { return toStr(id); });
        }
        return names.length ? names.join('、') : '—';
      },
      load: function () {
        var self = this;
        this.loading = true;
        this.loadError = '';
        var params = { pageNum: this.query.pageNum, pageSize: this.query.pageSize };
        if (this.query.keyword && this.query.keyword.trim()) { params.keyword = this.query.keyword.trim(); }
        if (this.query.deptId) { params.deptId = this.query.deptId; }
        if (this.query.status !== '') { params.status = this.query.status; }
        A.api.userList(params).then(function (page) {
          self.rows = (page && page.list) || [];
          self.total = (page && page.total) || 0;
        }).catch(function (err) {
          self.rows = [];
          self.total = 0;
          self.loadError = '用户列表加载失败：' + ((err && err.message) || '接口暂不可用（后端 BE-04 未就绪）');
        }).then(function () {
          self.loading = false;
        });
      },
      loadDepts: function () {
        var self = this;
        this.deptError = '';
        A.api.deptTree({ status: 1 }).then(function (tree) {
          self.deptTree = normalizeDepts(tree);
          self.deptOptions = flattenDepts(self.deptTree, 0, []);
        }).catch(function (err) {
          self.deptTree = [];
          self.deptOptions = [];
          self.deptError = '部门树加载失败：' + ((err && err.message) || '接口暂不可用');
        });
      },
      loadRoles: function () {
        var self = this;
        A.api.roleList({ status: 1 }).then(function (list) {
          self.roles = list || [];
          self.roleOptions = self.roles.map(function (role) {
            return { value: toStr(role.id), label: role.roleName || role.roleCode };
          });
        }).catch(function () {
          self.roles = [];
          self.roleOptions = [];
        });
      },
      loadLeaders: function () {
        var self = this;
        A.api.userList({ pageNum: 1, pageSize: 100 }).then(function (page) {
          var list = (page && page.list) || [];
          self.leaderOptions = list.map(function (user) {
            return {
              value: toStr(user.id),
              label: (user.realName || user.username) + '（' + (user.username || '—') + '）'
            };
          });
        }).catch(function () {
          self.leaderOptions = [];
        });
      },
      search: function () {
        this.query.pageNum = 1;
        this.load();
      },
      reset: function () {
        this.query.pageNum = 1;
        this.query.keyword = '';
        this.query.deptId = '';
        this.query.status = '';
        this.load();
      },
      onPageChange: function (page) {
        this.query.pageNum = page;
        this.load();
      },
      onSizeChange: function (size) {
        this.query.pageSize = size;
        this.query.pageNum = 1;
        this.load();
      },
      clearValidate: function () {
        var self = this;
        this.$nextTick(function () {
          if (self.$refs.userForm) { self.$refs.userForm.clearValidate(); }
        });
      },
      openCreate: function () {
        this.dialogMode = 'create';
        this.currentId = '';
        this.actionError = '';
        this.userForm = EMPTY_FORM();
        this.dialogVisible = true;
        this.clearValidate();
      },
      openEdit: function (row) {
        this.dialogMode = 'edit';
        this.currentId = row.id;
        this.actionError = '';
        this.userForm = {
          username: row.username || '',
          password: '',
          realName: row.realName || '',
          userNo: row.userNo || '',
          deptId: row.deptId ? toStr(row.deptId) : null,
          phone: row.phone || '',
          email: row.email || '',
          leaderId: row.leaderId ? toStr(row.leaderId) : null,
          status: Number(row.status) === 0 ? 0 : 1,
          roleIds: (row.roleIds || []).map(toStr),
          remark: row.remark || ''
        };
        this.dialogVisible = true;
        this.clearValidate();
      },
      buildPayload: function () {
        var form = this.userForm;
        return {
          username: (form.username || '').trim(),
          password: form.password || '',
          realName: (form.realName || '').trim(),
          userNo: (form.userNo || '').trim(),
          deptId: form.deptId || null,
          phone: (form.phone || '').trim(),
          email: (form.email || '').trim(),
          leaderId: form.leaderId || null,
          status: Number(form.status) === 0 ? 0 : 1,
          roleIds: (form.roleIds || []).slice(),
          remark: (form.remark || '').trim()
        };
      },
      submit: function () {
        var self = this;
        if (!this.$refs.userForm) { return; }
        this.$refs.userForm.validate(function (valid) {
          if (!valid) { return; }
          var payload = self.buildPayload();
          var request;
          if (self.dialogMode === 'edit') {
            delete payload.username;
            delete payload.password;
            request = A.api.userUpdate(self.currentId, payload);
          } else {
            request = A.api.userCreate(payload);
          }
          self.saving = true;
          request.then(function () {
            self.$message.success(self.dialogMode === 'edit' ? '保存成功' : '新增成功');
            self.dialogVisible = false;
            self.load();
          }).catch(function () {
            /* 错误提示由 js/api.js 统一处理（含 40900 账号重复） */
          }).then(function () {
            self.saving = false;
          });
        });
      },
      disable: function (row) {
        var self = this;
        this.actionError = '';
        this.$confirm('停用后账号「' + (row.username || '') + '」将无法登录，确定停用吗？', '停用账号', {
          type: 'warning',
          confirmButtonText: '停用',
          cancelButtonText: '取消'
        }).then(function () {
          return A.api.userRemove(row.id);
        }).then(function () {
          self.$message.success('已停用');
          self.load();
        }).catch(function (err) {
          if (err && err.message) {
            self.actionError = '停用账号失败：' + err.message;
            self.$message.error({ message: err.message, duration: 6000, showClose: true });
          }
        });
      },
      openReset: function (row) {
        this.resetUser = row;
        this.resetForm = { newPassword: '', confirmPassword: '' };
        this.resetVisible = true;
        var self = this;
        this.$nextTick(function () {
          if (self.$refs.resetForm) { self.$refs.resetForm.clearValidate(); }
        });
      },
      submitReset: function () {
        var self = this;
        if (!this.resetUser || !this.$refs.resetForm) { return; }
        this.$refs.resetForm.validate(function (valid) {
          if (!valid) { return; }
          if (self.resetForm.newPassword !== self.resetForm.confirmPassword) {
            self.$message.warning('两次输入的口令不一致');
            return;
          }
          self.resetSubmitting = true;
          A.api.resetPassword(self.resetUser.id, self.resetForm.newPassword).then(function () {
            self.$message.success('口令已重置');
            self.resetVisible = false;
          }).catch(function () {
            /* 错误提示由 js/api.js 统一处理 */
          }).then(function () {
            self.resetSubmitting = false;
          });
        });
      }
    },
    template: `
<div class="page">
  <div class="page-toolbar toolbar-row">
    <el-form :inline="true" :model="query" size="small" class="filter-form" @submit.native.prevent>
      <el-form-item label="关键字">
        <el-input v-model="query.keyword" placeholder="账号 / 姓名 / 工号" clearable style="width: 200px" @keyup.enter.native="search"></el-input>
      </el-form-item>
      <el-form-item label="部门">
        <el-select v-model="query.deptId" clearable placeholder="全部部门" style="width: 200px">
          <el-option v-for="dept in deptOptions" :key="dept.value" :label="dept.label" :value="dept.value"></el-option>
        </el-select>
      </el-form-item>
      <el-form-item label="状态">
        <el-select v-model="query.status" style="width: 130px">
          <el-option v-for="item in statusOptions" :key="item.value" :label="item.label" :value="item.value"></el-option>
        </el-select>
      </el-form-item>
      <el-form-item>
        <el-button type="primary" icon="el-icon-search" @click="search">查询</el-button>
        <el-button icon="el-icon-refresh" @click="reset">重置</el-button>
      </el-form-item>
    </el-form>
    <div class="toolbar-actions">
      <el-button type="primary" size="small" icon="el-icon-plus" @click="openCreate">新增用户</el-button>
    </div>
  </div>

  <el-alert v-if="actionError" :title="actionError" type="error" show-icon @close="actionError = ''"></el-alert>
  <el-alert v-if="loadError" :title="loadError" type="error" show-icon :closable="false"></el-alert>
  <el-alert v-if="deptError" :title="deptError" type="warning" show-icon :closable="false"></el-alert>

  <div class="table-card">
    <el-table v-loading="loading" :data="rows" border stripe class="data-table" empty-text="暂无用户">
      <el-table-column prop="username" label="账号" width="130" show-overflow-tooltip></el-table-column>
      <el-table-column prop="realName" label="姓名" width="110" show-overflow-tooltip></el-table-column>
      <el-table-column label="部门" width="130" show-overflow-tooltip>
        <template slot-scope="scope">{{ scope.row.deptName || '—' }}</template>
      </el-table-column>
      <el-table-column label="手机" width="130">
        <template slot-scope="scope">{{ scope.row.phone || '—' }}</template>
      </el-table-column>
      <el-table-column label="角色" min-width="180">
        <template slot-scope="scope">{{ rolesText(scope.row) }}</template>
      </el-table-column>
      <el-table-column label="状态" width="90">
        <template slot-scope="scope">
          <el-tag :type="statusTag(scope.row.status)" size="mini">{{ statusText(scope.row.status) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="createdTime" label="创建时间" width="165"></el-table-column>
      <el-table-column label="操作" width="210" fixed="right">
        <template slot-scope="scope">
          <el-button type="text" size="mini" @click="openEdit(scope.row)">编辑</el-button>
          <el-button type="text" size="mini" @click="openReset(scope.row)">重置口令</el-button>
          <el-button v-if="Number(scope.row.status) === 1" type="text" size="mini" class="text-danger" @click="disable(scope.row)">停用</el-button>
        </template>
      </el-table-column>
    </el-table>
    <el-pagination class="pager" background layout="total, sizes, prev, pager, next, jumper"
      :total="total" :current-page="query.pageNum" :page-size="query.pageSize"
      :page-sizes="[10, 20, 50]"
      @current-change="onPageChange" @size-change="onSizeChange"></el-pagination>
  </div>

  <el-dialog :title="dialogTitle" :visible.sync="dialogVisible" width="680px" :close-on-click-modal="false">
    <el-form ref="userForm" :model="userForm" :rules="activeRules" label-width="100px" size="small">
      <el-row :gutter="16">
        <el-col :span="12">
          <el-form-item label="登录账号" prop="username">
            <el-input v-model="userForm.username" :disabled="dialogMode === 'edit'" placeholder="字母开头，如 test01"></el-input>
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="姓名" prop="realName">
            <el-input v-model="userForm.realName" placeholder="如 张三"></el-input>
          </el-form-item>
        </el-col>
        <el-col :span="12" v-if="dialogMode === 'create'">
          <el-form-item label="初始口令" prop="password">
            <el-input v-model="userForm.password" type="password" show-password placeholder="6-32 位"></el-input>
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="工号">
            <el-input v-model="userForm.userNo" maxlength="50" placeholder="选填"></el-input>
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="部门">
            <el-cascader v-model="userForm.deptId" :options="deptTree" :props="deptCascaderProps"
              placeholder="请选择部门" clearable style="width: 100%"></el-cascader>
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="角色">
            <el-select v-model="userForm.roleIds" multiple filterable placeholder="可多选" style="width: 100%">
              <el-option v-for="role in roleOptions" :key="role.value" :label="role.label" :value="role.value"></el-option>
            </el-select>
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="手机">
            <el-input v-model="userForm.phone" maxlength="20" placeholder="选填"></el-input>
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="邮箱">
            <el-input v-model="userForm.email" maxlength="100" placeholder="选填"></el-input>
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="直属上级">
            <el-select v-model="userForm.leaderId" filterable clearable placeholder="选填" style="width: 100%">
              <el-option v-for="leader in leaderOptions" :key="leader.value" :label="leader.label" :value="leader.value"></el-option>
            </el-select>
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="状态">
            <el-switch v-model="userForm.status" :active-value="1" :inactive-value="0"
              active-text="正常" inactive-text="停用"></el-switch>
          </el-form-item>
        </el-col>
        <el-col :span="24">
          <el-form-item label="备注">
            <el-input v-model="userForm.remark" maxlength="255" placeholder="选填"></el-input>
          </el-form-item>
        </el-col>
      </el-row>
    </el-form>
    <span slot="footer">
      <el-button @click="dialogVisible = false">取消</el-button>
      <el-button type="primary" :loading="saving" @click="submit">保存</el-button>
    </span>
  </el-dialog>

  <el-dialog title="重置口令" :visible.sync="resetVisible" width="460px" :close-on-click-modal="false">
    <div class="dialog-row" v-if="resetUser">账号：{{ resetUser.username }}（{{ resetUser.realName || '—' }}）</div>
    <el-form ref="resetForm" :model="resetForm" :rules="resetRules" label-width="100px" size="small">
      <el-form-item label="新口令" prop="newPassword">
        <el-input v-model="resetForm.newPassword" type="password" show-password placeholder="6-32 位"></el-input>
      </el-form-item>
      <el-form-item label="确认口令" prop="confirmPassword">
        <el-input v-model="resetForm.confirmPassword" type="password" show-password placeholder="再次输入新口令"></el-input>
      </el-form-item>
    </el-form>
    <span slot="footer">
      <el-button @click="resetVisible = false">取消</el-button>
      <el-button type="primary" :loading="resetSubmitting" @click="submitReset">确定</el-button>
    </span>
  </el-dialog>
</div>
`
  });
})(window.APP);
