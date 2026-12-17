/* 审批中心 · 菜单管理 #/menu
 * 后端契约（FE 与 BE 并行实现，逐字）：
 *   1 GET    /api/v1/menus/tree  树形 [{id, parentId, menuName, menuType(M/C/F), path, perm, icon, sortNo, visible, status, children}]
 *       需要 system:menu:list
 *   2 POST   /api/v1/menus       body {parentId, menuName, menuType, path, perm, icon, sortNo, visible, status} -> {id}
 *   3 PUT    /api/v1/menus/{id}  body 同上
 *   4 DELETE /api/v1/menus/{id}  有子菜单 40900
 *
 * 页面：
 *   - 树形表格：el-table row-key=id + tree-props children + default-expand-all；
 *     列：菜单名称 / 类型（M 目录 / C 菜单 / F 按钮 tag）/ 路由路径 / 权限标识 / 图标 / 排序号 /
 *     可见 / 状态 / 操作（新增子菜单、编辑、删除）；顶部「新增菜单」。
 *   - 新增 / 编辑弹窗：上级菜单（el-cascader，可选根）、菜单名称、类型 M/C/F、
 *     路由路径（C 必填提示）、权限标识（F 必填提示）、图标、排序号、可见开关、状态开关。
 *   - 删除二次确认；40900 原样展示后端 msg。
 *   - 降级：40300 / 无权限码显示「仅管理员可见」；40400 / 网络失败行内可读报错，不白屏、不伪造数据。
 */
window.APP = window.APP || {};
(function (A) {
  'use strict';

  var PERM = 'system:menu:list';
  /* el-cascader 的「根菜单」哨兵值：选中表示 parentId=0（顶级菜单），提交前映射回 0（与种子数据一致） */
  var ROOT_ID = '__root__';
  var ROOT_OPTION = { id: ROOT_ID, label: '根菜单（顶级菜单）' };
  var MENU_TYPE_OPTIONS = [
    { value: 'M', label: '目录 M' },
    { value: 'C', label: '菜单 C' },
    { value: 'F', label: '按钮 F' }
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

  /* 菜单树归一化：id / parentId 统一为字符串（后端 Long 序列化为字符串）；
   * parentId=0 / null 归一为 ''；children 为空时删除该键，避免树形表格出现空展开箭头。 */
  function normalizeTree(nodes) {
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
      var item = {
        id: node.id,
        label: (node.menuName || node.id) + (node.menuType === 'F' ? '（按钮）' : '')
      };
      var children = labelTree(node.children, excludeId);
      if (children.length) { item.children = children; }
      out.push(item);
    });
    return out;
  }

  function EMPTY_FORM(parentId) {
    return {
      parentId: parentId || ROOT_ID,
      menuName: '',
      menuType: 'C',
      path: '',
      perm: '',
      icon: '',
      sortNo: 0,
      visible: 1,
      status: 1
    };
  }

  window.Vue.component('menu-page', {
    props: {
      params: { type: Object, default: function () { return {}; } }
    },
    data: function () {
      var self = this;
      return {
        loading: false,
        denied: false,
        loadError: '',
        actionError: '',
        tree: [],
        tableKey: 0,
        dialogVisible: false,
        dialogMode: 'create',
        currentId: '',
        saving: false,
        formError: '',
        menuForm: EMPTY_FORM(),
        menuRules: {
          menuName: [
            {
              validator: function (rule, value, callback) {
                if (!trim(value)) { callback(new Error('请输入菜单名称')); return; }
                callback();
              },
              trigger: 'blur'
            },
            { max: 50, message: '菜单名称不超过 50 字', trigger: 'blur' }
          ],
          menuType: [
            { required: true, message: '请选择菜单类型', trigger: 'change' }
          ],
          path: [
            {
              validator: function (rule, value, callback) {
                if (self.menuForm.menuType === 'C' && !trim(value)) {
                  callback(new Error('菜单类型为「菜单 C」时，路由路径必填'));
                  return;
                }
                callback();
              },
              trigger: 'blur'
            },
            { max: 200, message: '路由路径不超过 200 字', trigger: 'blur' }
          ],
          perm: [
            {
              validator: function (rule, value, callback) {
                if (self.menuForm.menuType === 'F' && !trim(value)) {
                  callback(new Error('菜单类型为「按钮 F」时，权限标识必填'));
                  return;
                }
                callback();
              },
              trigger: 'blur'
            },
            { max: 100, message: '权限标识不超过 100 字', trigger: 'blur' }
          ],
          icon: [
            { max: 50, message: '图标不超过 50 字', trigger: 'blur' }
          ],
          sortNo: [
            { type: 'number', min: 0, max: 9999, message: '排序号需为 0-9999 的整数', trigger: 'change' }
          ]
        },
        menuTypeOptions: MENU_TYPE_OPTIONS,
        /* 弹窗每次打开 / 菜单树加载失败后递增，强制重建 el-cascader，避免旧 activePath 引用已不存在的父节点 */
        cascaderKey: 0,
        cascaderProps: {
          value: 'id',
          label: 'label',
          children: 'children',
          checkStrictly: true,
          emitPath: false
        }
      };
    },
    computed: {
      dialogTitle: function () {
        return this.dialogMode === 'edit' ? '编辑菜单' : '新增菜单';
      },
      canManage: function () {
        var auth = A.auth || {};
        if (auth.ready !== true) { return false; }
        var perms = auth.perms || [];
        if (perms.length === 0) { return false; }
        if (perms.indexOf('*') >= 0) { return true; }
        return perms.indexOf(PERM) >= 0;
      },
      cascaderOptions: function () {
        var excludeId = this.dialogMode === 'edit' ? this.currentId : '';
        return [ROOT_OPTION].concat(labelTree(this.tree, excludeId));
      }
    },
    created: function () {
      if (!this.canManage) {
        this.denied = true;
        return;
      }
      this.loadTree();
    },
    methods: {
      /* ---------- 展示包装 ---------- */
      typeText: function (type) {
        var text = toStr(type).toUpperCase();
        if (text === 'M') { return '目录'; }
        if (text === 'C') { return '菜单'; }
        if (text === 'F') { return '按钮'; }
        return text || '—';
      },
      typeTag: function (type) {
        var text = toStr(type).toUpperCase();
        if (text === 'C') { return 'success'; }
        if (text === 'F') { return 'warning'; }
        return '';
      },
      visibleText: function (visible) {
        return Number(visible) === 0 ? '隐藏' : '显示';
      },
      visibleTag: function (visible) {
        return Number(visible) === 0 ? 'info' : 'success';
      },
      statusText: function (status) {
        return Number(status) === 0 ? '停用' : '正常';
      },
      statusTag: function (status) {
        return Number(status) === 0 ? 'info' : 'success';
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
      /* ---------- 列表（树形） ---------- */
      loadTree: function () {
        var self = this;
        if (!this.canManage) {
          this.denied = true;
          this.tree = [];
          return;
        }
        this.loading = true;
        this.loadError = '';
        A.api.menuTree().then(function (data) {
          self.tree = normalizeTree(isArray(data) ? data : ((data && data.list) || []));
          self.denied = false;
          /* default-expand-all 仅创建时生效：重建表格以恢复全展开 */
          self.tableKey += 1;
        }).catch(function (err) {
          self.tree = [];
          /* 菜单树加载失败后选项清空：收起并重置弹窗表单 + 重建 cascader，
           * 避免 el-cascader 的 activePath 仍引用已不存在的父节点（Element UI 会报 reading 'level'） */
          self.menuForm = EMPTY_FORM(ROOT_ID);
          self.currentId = '';
          self.dialogVisible = false;
          self.cascaderKey += 1;
          if (err && Number(err.code) === 40300) {
            self.denied = true;
          } else if (err && Number(err.code) === 40400) {
            self.loadError = '菜单树接口尚未就绪（40400）：' + errorMessage(err);
          } else {
            self.loadError = '菜单树加载失败：' + errorMessage(err);
          }
        }).then(function () {
          self.loading = false;
        });
      },
      /* ---------- 弹窗：新增 / 编辑共用 ---------- */
      clearValidate: function () {
        var self = this;
        this.$nextTick(function () {
          if (self.$refs.menuForm) { self.$refs.menuForm.clearValidate(); }
        });
      },
      openCreateRoot: function () {
        this.dialogMode = 'create';
        this.currentId = '';
        this.formError = '';
        this.menuForm = EMPTY_FORM(ROOT_ID);
        this.cascaderKey += 1;
        this.dialogVisible = true;
        this.clearValidate();
      },
      openCreateChild: function (row) {
        if (!row) { return; }
        if (toStr(row.menuType).toUpperCase() === 'F') {
          this.$message.warning('按钮类型不能再添加子菜单');
          return;
        }
        this.dialogMode = 'create';
        this.currentId = '';
        this.formError = '';
        this.menuForm = EMPTY_FORM(toStr(row.id));
        this.cascaderKey += 1;
        this.dialogVisible = true;
        this.clearValidate();
      },
      openEdit: function (row) {
        if (!row) { return; }
        this.dialogMode = 'edit';
        this.currentId = toStr(row.id);
        this.formError = '';
        this.menuForm = {
          parentId: row.parentId ? toStr(row.parentId) : ROOT_ID,
          menuName: toStr(row.menuName),
          menuType: toStr(row.menuType).toUpperCase() || 'C',
          path: toStr(row.path),
          perm: toStr(row.perm),
          icon: toStr(row.icon),
          sortNo: Number(row.sortNo) || 0,
          visible: Number(row.visible) === 0 ? 0 : 1,
          status: Number(row.status) === 0 ? 0 : 1
        };
        this.cascaderKey += 1;
        this.dialogVisible = true;
        this.clearValidate();
      },
      onMenuTypeChange: function () {
        var self = this;
        /* 类型切换后，路由路径 / 权限标识的必填规则随之变化，先清掉旧校验结果 */
        this.$nextTick(function () {
          if (self.$refs.menuForm) { self.$refs.menuForm.clearValidate(['path', 'perm']); }
        });
      },
      buildPayload: function () {
        var form = this.menuForm;
        var parentId = toStr(form.parentId);
        return {
          /* 与种子数据保持一致：顶级菜单 parentId=0；非根节点保持字符串 id（避免 Long 精度丢失） */
          parentId: (parentId === ROOT_ID || !parentId) ? 0 : parentId,
          menuName: trim(form.menuName),
          menuType: toStr(form.menuType).toUpperCase() || 'C',
          path: trim(form.path),
          perm: trim(form.perm),
          icon: trim(form.icon),
          sortNo: Number(form.sortNo) || 0,
          visible: Number(form.visible) === 0 ? 0 : 1,
          status: Number(form.status) === 0 ? 0 : 1
        };
      },
      submit: function () {
        var self = this;
        if (this.saving) { return; }
        if (!this.$refs.menuForm) { return; }
        this.$refs.menuForm.validate(function (valid) {
          if (!valid) { return; }
          var payload = self.buildPayload();
          var isEdit = self.dialogMode === 'edit';
          var request = isEdit
            ? A.api.menuUpdate(self.currentId, payload)
            : A.api.menuCreate(payload);
          self.saving = true;
          self.formError = '';
          request.then(function () {
            self.$message.success(isEdit ? '保存成功' : '新增成功');
            self.dialogVisible = false;
            self.loadTree();
          }).catch(function (err) {
            if (err && Number(err.code) === 40300) {
              self.denied = true;
              self.dialogVisible = false;
              return;
            }
            /* 40900 等业务错误：原样展示后端 msg */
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
        var name = toStr(row.menuName) || toStr(row.id);
        this.actionError = '';
        this.$confirm('确定删除菜单「' + name + '」吗？删除后不可恢复；存在子菜单时后端会拒绝删除。', '删除菜单', {
          type: 'warning',
          confirmButtonText: '删除',
          cancelButtonText: '取消'
        }).then(function () {
          return A.api.menuRemove(row.id);
        }).then(function () {
          self.$message.success('已删除');
          self.loadTree();
        }).catch(function (err) {
          if (!err) { return; }
          if (typeof err === 'string') { return; } /* 取消确认框 */
          if (err && Number(err.code) === 40300) {
            self.denied = true;
            return;
          }
          /* 40900（存在子菜单等）：后端 msg 原样透出，不另编文案 */
          self.actionError = errorMessage(err, '删除失败，请稍后重试');
        });
      }
    },
    template: `
<div class="page menu-page">
  <div class="page-toolbar">
    <div class="toolbar-row">
      <div class="page-sub">
        维护菜单与按钮权限：树形展示目录（M）/ 菜单（C）/ 按钮（F），支持新增、编辑与删除。<br>
        存在子菜单时后端会拒绝删除（40900），页面原样展示后端返回的原因。
      </div>
      <div class="toolbar-actions" v-if="!denied">
        <el-button type="primary" size="small" icon="el-icon-plus" @click="openCreateRoot">新增菜单</el-button>
      </div>
    </div>
    <el-form :inline="true" size="small" class="filter-form" v-if="!denied" @submit.native.prevent>
      <el-form-item>
        <el-button type="text" icon="el-icon-refresh-right" @click="loadTree">刷新</el-button>
      </el-form-item>
    </el-form>
  </div>

  <div v-if="denied" class="empty-state">
    <i class="el-icon-lock"></i>
    <p>仅管理员可见</p>
    <p class="empty-sub">菜单管理需要 system:menu:list 权限，当前账号无权查看，请联系管理员。</p>
  </div>

  <div v-else class="table-card">
    <el-alert v-if="loadError" :title="loadError" type="error" show-icon :closable="false" class="page-alert"></el-alert>
    <el-alert v-if="actionError" :title="actionError" type="error" show-icon class="page-alert" @close="actionError = ''"></el-alert>
    <el-table :key="tableKey" v-loading="loading" :data="tree" row-key="id" border stripe size="small"
      :default-expand-all="true" :tree-props="{ children: 'children' }" class="data-table">
      <el-table-column label="菜单名称" min-width="180" show-overflow-tooltip>
        <template slot-scope="scope">{{ scope.row.menuName || '—' }}</template>
      </el-table-column>
      <el-table-column label="类型" width="84" align="center">
        <template slot-scope="scope">
          <el-tag size="mini" :type="typeTag(scope.row.menuType)">{{ typeText(scope.row.menuType) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="路由路径" min-width="130" show-overflow-tooltip>
        <template slot-scope="scope">
          <span v-if="scope.row.path" class="menu-path-text">{{ scope.row.path }}</span>
          <span v-else>—</span>
        </template>
      </el-table-column>
      <el-table-column label="权限标识" min-width="165" show-overflow-tooltip>
        <template slot-scope="scope">
          <span v-if="scope.row.perm" class="menu-perm-text">{{ scope.row.perm }}</span>
          <span v-else>—</span>
        </template>
      </el-table-column>
      <el-table-column label="图标" min-width="150" show-overflow-tooltip>
        <template slot-scope="scope">
          <span v-if="scope.row.icon">
            <i :class="scope.row.icon" class="menu-icon-preview"></i>
            <span class="menu-icon-text">{{ scope.row.icon }}</span>
          </span>
          <span v-else>—</span>
        </template>
      </el-table-column>
      <el-table-column label="排序号" width="78" align="center">
        <template slot-scope="scope">{{ sortText(scope.row.sortNo) }}</template>
      </el-table-column>
      <el-table-column label="可见" width="78" align="center">
        <template slot-scope="scope">
          <el-tag size="mini" :type="visibleTag(scope.row.visible)">{{ visibleText(scope.row.visible) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="78" align="center">
        <template slot-scope="scope">
          <el-tag size="mini" :type="statusTag(scope.row.status)">{{ statusText(scope.row.status) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="200" fixed="right">
        <template slot-scope="scope">
          <el-button v-if="scope.row.menuType !== 'F'" type="text" size="mini" @click="openCreateChild(scope.row)">新增子菜单</el-button>
          <el-button type="text" size="mini" @click="openEdit(scope.row)">编辑</el-button>
          <el-button type="text" size="mini" class="text-danger" @click="removeRow(scope.row)">删除</el-button>
        </template>
      </el-table-column>
      <template slot="empty">
        <el-empty :image-size="80" description="暂无菜单数据，点击右上角「新增菜单」开始维护"></el-empty>
      </template>
    </el-table>
  </div>

  <el-dialog :title="dialogTitle" :visible.sync="dialogVisible" width="640px" :close-on-click-modal="false">
    <el-alert v-if="formError" :title="formError" type="error" show-icon :closable="false" class="page-alert"></el-alert>
    <el-form ref="menuForm" :model="menuForm" :rules="menuRules" label-width="92px" size="small">
      <el-form-item label="上级菜单">
        <el-cascader :key="cascaderKey" v-model="menuForm.parentId" :options="cascaderOptions" :props="cascaderProps" clearable
          placeholder="选择「根菜单」表示顶级菜单" style="width: 100%"></el-cascader>
      </el-form-item>
      <el-row :gutter="16">
        <el-col :span="12">
          <el-form-item label="菜单名称" prop="menuName">
            <el-input v-model="menuForm.menuName" maxlength="50" placeholder="如：角色管理"></el-input>
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="菜单类型" prop="menuType">
            <el-select v-model="menuForm.menuType" style="width: 100%" @change="onMenuTypeChange">
              <el-option v-for="item in menuTypeOptions" :key="item.value" :label="item.label" :value="item.value"></el-option>
            </el-select>
          </el-form-item>
        </el-col>
      </el-row>
      <el-form-item label="路由路径" prop="path">
        <el-input v-model="menuForm.path" maxlength="200" :placeholder="menuForm.menuType === 'C' ? '必填，如：/role' : '选填，如：/admin'"></el-input>
        <div class="form-hint" v-if="menuForm.menuType === 'C'">菜单类型为「菜单 C」时路由路径必填（前缀 #，如 /role）</div>
        <div class="form-hint" v-else>目录可填分组路径（如 /admin），按钮无需路由路径</div>
      </el-form-item>
      <el-form-item label="权限标识" prop="perm">
        <el-input v-model="menuForm.perm" maxlength="100" :placeholder="menuForm.menuType === 'F' ? '必填，如：system:role:add' : '选填，如：system:role:list'"></el-input>
        <div class="form-hint" v-if="menuForm.menuType === 'F'">按钮类型为「按钮 F」时权限标识必填，如 system:role:list</div>
        <div class="form-hint" v-else>菜单可填写所需权限标识（如 system:role:list），目录一般留空</div>
      </el-form-item>
      <el-row :gutter="16">
        <el-col :span="12">
          <el-form-item label="图标" prop="icon">
            <el-input v-model="menuForm.icon" maxlength="50" placeholder="如：el-icon-user"></el-input>
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="排序号" prop="sortNo">
            <el-input-number v-model="menuForm.sortNo" :min="0" :max="9999" :step="1" controls-position="right" style="width: 100%"></el-input-number>
          </el-form-item>
        </el-col>
      </el-row>
      <el-row :gutter="16">
        <el-col :span="12">
          <el-form-item label="可见">
            <el-switch v-model="menuForm.visible" :active-value="1" :inactive-value="0" active-text="显示" inactive-text="隐藏"></el-switch>
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="状态">
            <el-switch v-model="menuForm.status" :active-value="1" :inactive-value="0" active-text="正常" inactive-text="停用"></el-switch>
          </el-form-item>
        </el-col>
      </el-row>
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
