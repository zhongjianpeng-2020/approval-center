/* 审批中心 · 字典管理 #/dict
 * 后端契约（FE 与 BE 并行实现，逐字）：
 *   1 GET    /api/v1/dicts/types       [{dictType, count}]（需要 system:dict:list）
 *   2 GET    /api/v1/dicts/{dictType}  [{id, dictType, dictCode, dictLabel, sortNo, tagType, status}]（登录即可，复用 api.dicts）
 *        后端默认只返回启用项；管理页请求 ?all=true 回显全部未删除项（含停用），避免停用项在管理页消失。
 *   3 POST   /api/v1/dicts             body {dictType, dictCode, dictLabel, sortNo, tagType, status} -> {id}
 *   4 PUT    /api/v1/dicts/{id}        body {dictLabel, sortNo, tagType, status}
 *   5 DELETE /api/v1/dicts/{id}
 *
 * 页面：
 *   - 左右布局：左侧字典类型列表（类型编码 + 条目数，可选中）；右侧选中类型的字典项表格
 *     （字典值、显示名、排序号、标签颜色 tagType、状态、操作）。
 *   - 顶部「新增字典项」：无选中类型时提示先选类型；弹窗里 dictType 预填当前选中类型且允许输入新类型编码
 *     以创建新分组；字典值 dictCode 创建后只读，编辑仅可改 dictLabel / sortNo / tagType / status。
 *   - 删除二次确认；40900 原样展示后端 msg。
 *   - 降级：/dicts/types 40300 / 无权限码显示「仅管理员可见」；40400 / 网络失败行内可读报错，不白屏、不伪造数据。
 */
window.APP = window.APP || {};
(function (A) {
  'use strict';

  var PERM = 'system:dict:list';
  var TAG_OPTIONS = [
    { value: '', label: '默认（蓝色）' },
    { value: 'success', label: '成功 success' },
    { value: 'warning', label: '警告 warning' },
    { value: 'danger', label: '危险 danger' },
    { value: 'info', label: '信息 info' }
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

  function errorMessage(err, fallback) {
    if (err && err.message) { return String(err.message); }
    return fallback || '接口暂不可用';
  }

  function normalizeItem(row) {
    return {
      id: toStr(row && row.id),
      dictType: toStr(row && row.dictType),
      dictCode: toStr(row && row.dictCode),
      dictLabel: toStr(row && row.dictLabel),
      sortNo: (row && row.sortNo !== null && row.sortNo !== undefined && row.sortNo !== '') ? Number(row.sortNo) : 0,
      tagType: toStr(row && row.tagType),
      status: Number(row && row.status) === 0 ? 0 : 1
    };
  }

  function EMPTY_ITEM_FORM(dictType) {
    return {
      dictType: dictType || '',
      dictCode: '',
      dictLabel: '',
      sortNo: 0,
      tagType: '',
      status: 1
    };
  }

  window.Vue.component('dict-page', {
    props: {
      params: { type: Object, default: function () { return {}; } }
    },
    data: function () {
      return {
        denied: false,
        typesLoading: false,
        typesError: '',
        typeRows: [],
        selectedType: '',
        itemsLoading: false,
        itemError: '',
        items: [],
        itemsSeq: 0,
        actionError: '',
        itemDialogVisible: false,
        itemDialogMode: 'create',
        currentItemId: '',
        saving: false,
        itemFormError: '',
        itemForm: EMPTY_ITEM_FORM(''),
        itemRules: {
          dictType: [
            {
              validator: function (rule, value, callback) {
                var text = trim(value);
                if (!text) { callback(new Error('请输入字典类型编码')); return; }
                if (text.length > 50) { callback(new Error('字典类型编码不超过 50 字')); return; }
                callback();
              },
              trigger: 'blur'
            }
          ],
          dictCode: [
            {
              validator: function (rule, value, callback) {
                var text = trim(value);
                if (!text) { callback(new Error('请输入字典值')); return; }
                if (text.length > 50) { callback(new Error('字典值不超过 50 字')); return; }
                callback();
              },
              trigger: 'blur'
            }
          ],
          dictLabel: [
            {
              validator: function (rule, value, callback) {
                var text = trim(value);
                if (!text) { callback(new Error('请输入显示名')); return; }
                if (text.length > 100) { callback(new Error('显示名不超过 100 字')); return; }
                callback();
              },
              trigger: 'blur'
            }
          ],
          sortNo: [
            { type: 'number', min: 0, max: 9999, message: '排序号需为 0-9999 的整数', trigger: 'change' }
          ]
        },
        tagOptions: TAG_OPTIONS
      };
    },
    computed: {
      canManage: function () {
        var auth = A.auth || {};
        if (auth.ready !== true) { return false; }
        var perms = auth.perms || [];
        if (perms.length === 0) { return false; }
        if (perms.indexOf('*') >= 0) { return true; }
        return perms.indexOf(PERM) >= 0;
      },
      itemDialogTitle: function () {
        return this.itemDialogMode === 'edit' ? '编辑字典项' : '新增字典项';
      },
      missingIdNotice: function () {
        if (!this.items || !this.items.length) { return ''; }
        for (var i = 0; i < this.items.length; i++) {
          if (!this.items[i].id) {
            return '当前接口返回的字典项缺少 id，编辑 / 删除按钮已禁用；请确认后端 GET /dicts/{dictType} 已按契约返回 id、dictType、status 等字段。';
          }
        }
        return '';
      }
    },
    created: function () {
      if (!this.canManage) {
        this.denied = true;
        return;
      }
      this.loadTypes();
    },
    methods: {
      /* ---------- 展示包装 ---------- */
      statusText: function (status) {
        return Number(status) === 0 ? '停用' : '正常';
      },
      statusTag: function (status) {
        return Number(status) === 0 ? 'info' : 'success';
      },
      tagTypeOf: function (value) {
        var text = toStr(value);
        if (text === 'success' || text === 'warning' || text === 'danger' || text === 'info') { return text; }
        return '';
      },
      tagTypeLabel: function (value) {
        return toStr(value) || '默认';
      },
      sortText: function (value) {
        return (value === null || value === undefined || value === '') ? '0' : String(value);
      },
      emptyText: function (value) {
        return (value === null || value === undefined || value === '') ? '—' : String(value);
      },
      /* ---------- 左侧：字典类型 ---------- */
      loadTypes: function () {
        var self = this;
        if (!this.canManage) {
          this.denied = true;
          this.typeRows = [];
          return Promise.resolve(false);
        }
        this.typesLoading = true;
        this.typesError = '';
        return A.api.dictTypes().then(function (data) {
          var list = isArray(data) ? data : ((data && data.list) || []);
          var rows = [];
          (list || []).forEach(function (row) {
            var dictType = toStr(row && row.dictType);
            if (!dictType) { return; }
            var count = (row && row.count !== null && row.count !== undefined) ? Number(row.count) : 0;
            if (isNaN(count)) { count = 0; }
            rows.push({ dictType: dictType, count: count });
          });
          self.typeRows = rows;
          self.denied = false;
          if (self.selectedType) {
            var exists = false;
            for (var i = 0; i < rows.length; i++) {
              if (rows[i].dictType === self.selectedType) { exists = true; break; }
            }
            if (!exists) {
              self.selectedType = '';
              self.itemsSeq += 1;
              self.items = [];
              self.itemsLoading = false;
              self.itemError = '';
            }
          }
          return true;
        }).catch(function (err) {
          self.typeRows = [];
          if (err && Number(err.code) === 40300) {
            self.denied = true;
            self.selectedType = '';
            self.itemsSeq += 1;
            self.items = [];
            self.itemsLoading = false;
          } else if (err && Number(err.code) === 40400) {
            self.typesError = '字典类型接口尚未就绪（40400）：' + errorMessage(err);
          } else {
            self.typesError = '字典类型加载失败：' + errorMessage(err);
          }
          return false;
        }).then(function (ok) {
          self.typesLoading = false;
          return ok;
        });
      },
      refreshTypes: function () {
        var self = this;
        this.loadTypes().then(function () {
          if (self.selectedType) { self.loadItems(); }
        });
      },
      selectType: function (item) {
        if (!item) { return; }
        var dictType = toStr(item.dictType);
        if (!dictType || dictType === this.selectedType) { return; }
        this.selectedType = dictType;
        this.actionError = '';
        this.itemError = '';
        this.items = [];
        this.loadItems();
      },
      /* ---------- 右侧：字典项 ---------- */
      loadItems: function () {
        var self = this;
        var type = this.selectedType;
        if (!type) {
          this.items = [];
          this.itemsLoading = false;
          return;
        }
        this.itemsSeq += 1;
        var seq = this.itemsSeq;
        this.itemsLoading = true;
        this.itemError = '';
        /* all=true：管理页需要看到停用项，后端默认只返回启用项 */
        A.api.dicts(type, { all: true }).then(function (data) {
          if (self.itemsSeq !== seq || self.selectedType !== type) { return; }
          var list = isArray(data) ? data : ((data && data.list) || []);
          self.items = list.map(normalizeItem);
        }).catch(function (err) {
          if (self.itemsSeq !== seq || self.selectedType !== type) { return; }
          self.items = [];
          if (err && Number(err.code) === 40300) {
            self.denied = true;
          } else if (err && Number(err.code) === 40400) {
            self.itemError = '字典项接口尚未就绪（40400）：' + errorMessage(err);
          } else {
            self.itemError = '字典项加载失败：' + errorMessage(err);
          }
        }).then(function () {
          if (self.itemsSeq === seq) { self.itemsLoading = false; }
        });
      },
      /* ---------- 弹窗：新增 / 编辑 ---------- */
      clearItemValidate: function () {
        var self = this;
        this.$nextTick(function () {
          if (self.$refs.itemForm) { self.$refs.itemForm.clearValidate(); }
        });
      },
      openCreateItem: function () {
        /* 已有类型但未选中：按要求提示先选类型；列表为空（尚无任何类型）时允许直接输入新类型创建首个分组 */
        if (!this.selectedType && this.typeRows.length > 0) {
          this.$message.warning('请先选择左侧字典类型');
          return;
        }
        this.itemDialogMode = 'create';
        this.currentItemId = '';
        this.itemFormError = '';
        this.itemForm = EMPTY_ITEM_FORM(this.selectedType);
        this.itemDialogVisible = true;
        this.clearItemValidate();
      },
      openEditItem: function (row) {
        if (!row) { return; }
        var id = toStr(row.id);
        if (!id) {
          this.$message.warning('该字典项缺少 id，无法编辑');
          return;
        }
        this.itemDialogMode = 'edit';
        this.currentItemId = id;
        this.itemFormError = '';
        this.itemForm = {
          dictType: toStr(row.dictType) || this.selectedType,
          dictCode: toStr(row.dictCode),
          dictLabel: toStr(row.dictLabel),
          sortNo: Number(row.sortNo) || 0,
          tagType: toStr(row.tagType),
          status: Number(row.status) === 0 ? 0 : 1
        };
        this.itemDialogVisible = true;
        this.clearItemValidate();
      },
      buildItemPayload: function () {
        var form = this.itemForm;
        var payload = {
          dictLabel: trim(form.dictLabel),
          sortNo: Number(form.sortNo) || 0,
          tagType: trim(form.tagType),
          status: Number(form.status) === 0 ? 0 : 1
        };
        if (this.itemDialogMode === 'edit') { return payload; }
        payload.dictType = trim(form.dictType);
        payload.dictCode = trim(form.dictCode);
        return payload;
      },
      submitItem: function () {
        var self = this;
        if (this.saving) { return; }
        if (!this.$refs.itemForm) { return; }
        this.$refs.itemForm.validate(function (valid) {
          if (!valid) { return; }
          var isEdit = self.itemDialogMode === 'edit';
          var payload = self.buildItemPayload();
          var request = isEdit
            ? A.api.dictUpdate(self.currentItemId, payload)
            : A.api.dictCreate(payload);
          self.saving = true;
          self.itemFormError = '';
          request.then(function () {
            self.$message.success(isEdit ? '保存成功' : '新增成功');
            self.itemDialogVisible = false;
            if (isEdit) {
              self.loadTypes();
              self.loadItems();
              return;
            }
            /* 新增：dictType 可能改成了新类型，自动在左侧选中并刷新类型列表与右侧字典项 */
            var targetType = payload.dictType;
            self.selectedType = targetType || '';
            return self.loadTypes().then(function () {
              if (targetType && self.selectedType !== targetType) { self.selectedType = targetType; }
              self.loadItems();
            });
          }).catch(function (err) {
            if (err && Number(err.code) === 40300) {
              self.denied = true;
              self.itemDialogVisible = false;
              return;
            }
            /* 40900（同类型下字典值重复等）等业务错误：原样展示后端 msg */
            self.itemFormError = errorMessage(err, '保存失败，请稍后重试');
          }).then(function () {
            self.saving = false;
          });
        });
      },
      /* ---------- 删除（二次确认） ---------- */
      removeItem: function (row) {
        var self = this;
        if (!row) { return; }
        var id = toStr(row.id);
        if (!id) {
          this.$message.warning('该字典项缺少 id，无法删除');
          return;
        }
        var label = toStr(row.dictLabel) || toStr(row.dictCode) || id;
        this.actionError = '';
        this.$confirm('确定删除字典项「' + label + '」吗？删除后不可恢复。', '删除字典项', {
          type: 'warning',
          confirmButtonText: '删除',
          cancelButtonText: '取消'
        }).then(function () {
          return A.api.dictRemove(id);
        }).then(function () {
          self.$message.success('已删除');
          self.loadTypes().then(function () {
            if (self.selectedType) {
              self.loadItems();
            } else {
              self.itemsSeq += 1;
              self.items = [];
              self.itemsLoading = false;
            }
          });
        }).catch(function (err) {
          if (!err) { return; }
          if (typeof err === 'string') { return; } /* 取消确认框 */
          if (err && Number(err.code) === 40300) {
            self.denied = true;
            return;
          }
          /* 40900（字典项被引用 / 同类型字典值冲突等）：后端 msg 原样透出，不另编文案 */
          self.actionError = errorMessage(err, '删除失败，请稍后重试');
        });
      }
    },
    template: `
<div class="page dict-page">
  <div class="page-toolbar">
    <div class="toolbar-row">
      <div class="page-sub">
        维护数据字典：左侧选择字典类型，右侧维护该类型下的字典项；新增字典项时可在弹窗中修改字典类型编码以创建新分组。<br>
        字典值创建后不可修改；删除失败（40900）时页面原样展示后端返回的原因。
      </div>
      <div class="toolbar-actions" v-if="!denied">
        <el-button type="primary" size="small" icon="el-icon-plus" @click="openCreateItem">新增字典项</el-button>
      </div>
    </div>
  </div>

  <div v-if="denied" class="empty-state">
    <i class="el-icon-lock"></i>
    <p>仅管理员可见</p>
    <p class="empty-sub">字典管理需要 system:dict:list 权限，当前账号无权查看，请联系管理员。</p>
  </div>

  <div v-else class="dict-layout">
    <div class="card dict-type-panel">
      <div class="dl-card-head">
        <h4 class="card-title">字典类型</h4>
        <div class="dl-card-actions">
          <el-button type="text" size="mini" icon="el-icon-refresh" @click="refreshTypes">刷新</el-button>
        </div>
      </div>
      <el-alert v-if="typesError" :title="typesError" type="error" show-icon :closable="false" class="page-alert"></el-alert>
      <div v-loading="typesLoading" class="dict-type-list">
        <div v-for="item in typeRows" :key="item.dictType" class="dict-type-item"
          :class="{ 'is-active': item.dictType === selectedType }" tabindex="0"
          @click="selectType(item)" @keyup.enter="selectType(item)">
          <span class="dict-type-code">{{ item.dictType }}</span>
          <span class="dict-type-count">{{ item.count }} 项</span>
        </div>
        <div v-if="!typesLoading && !typeRows.length && !typesError" class="dict-type-empty">暂无字典类型</div>
      </div>
      <div class="form-hint">共 {{ typeRows.length }} 个类型；点击类型查看右侧字典项</div>
    </div>

    <div class="card dict-item-panel">
      <div class="dl-card-head">
        <h4 class="card-title">
          <template v-if="selectedType">字典项 · <span class="dict-selected-type">{{ selectedType }}</span></template>
          <template v-else>字典项</template>
        </h4>
        <div class="dl-card-actions">
          <span class="page-sub" v-if="selectedType">共 {{ items.length }} 项</span>
          <el-button type="text" size="mini" icon="el-icon-refresh" :disabled="!selectedType" @click="loadItems">刷新</el-button>
        </div>
      </div>

      <el-alert v-if="actionError" :title="actionError" type="error" show-icon class="page-alert" @close="actionError = ''"></el-alert>

      <div v-if="!selectedType" class="dict-placeholder">
        <i class="el-icon-mouse"></i>
        <p>请先在左侧选择字典类型</p>
        <p class="empty-sub">选中后右侧展示该类型下的字典项；新增字典项时可在弹窗中输入新类型编码创建新分组</p>
      </div>

      <template v-else>
        <el-alert v-if="itemError" :title="itemError" type="error" show-icon :closable="false" class="page-alert"></el-alert>
        <el-alert v-if="missingIdNotice" :title="missingIdNotice" type="warning" show-icon :closable="false" class="page-alert"></el-alert>
        <el-table v-loading="itemsLoading" :data="items" border stripe size="small" class="data-table">
          <el-table-column label="字典值" min-width="130" show-overflow-tooltip>
            <template slot-scope="scope"><span class="dict-code-text">{{ emptyText(scope.row.dictCode) }}</span></template>
          </el-table-column>
          <el-table-column label="显示名" min-width="140" show-overflow-tooltip>
            <template slot-scope="scope">{{ emptyText(scope.row.dictLabel) }}</template>
          </el-table-column>
          <el-table-column label="排序号" width="80" align="center">
            <template slot-scope="scope">{{ sortText(scope.row.sortNo) }}</template>
          </el-table-column>
          <el-table-column label="标签颜色" width="120" align="center">
            <template slot-scope="scope">
              <el-tag size="mini" :type="tagTypeOf(scope.row.tagType)">{{ tagTypeLabel(scope.row.tagType) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="80" align="center">
            <template slot-scope="scope">
              <el-tag size="mini" :type="statusTag(scope.row.status)">{{ statusText(scope.row.status) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="130" fixed="right">
            <template slot-scope="scope">
              <el-button type="text" size="mini" :disabled="!scope.row.id" @click="openEditItem(scope.row)">编辑</el-button>
              <el-button type="text" size="mini" class="text-danger" :disabled="!scope.row.id" @click="removeItem(scope.row)">删除</el-button>
            </template>
          </el-table-column>
          <template slot="empty">
            <el-empty :image-size="70" description="该字典类型下暂无字典项，点击右上角「新增字典项」添加"></el-empty>
          </template>
        </el-table>
      </template>
    </div>
  </div>

  <el-dialog :title="itemDialogTitle" :visible.sync="itemDialogVisible" width="580px" :close-on-click-modal="false">
    <el-alert v-if="itemFormError" :title="itemFormError" type="error" show-icon :closable="false" class="page-alert"></el-alert>
    <el-form ref="itemForm" :model="itemForm" :rules="itemRules" label-width="92px" size="small">
      <el-form-item label="字典类型" prop="dictType">
        <el-input v-model="itemForm.dictType" :disabled="itemDialogMode === 'edit'" maxlength="50"
          placeholder="如：leave_type；输入新类型编码可创建新分组"></el-input>
        <div class="form-hint" v-if="itemDialogMode === 'create'">已预填当前选中的类型编码；可直接改成新的类型编码以创建新分组</div>
        <div class="form-hint" v-else>字典类型创建后不可修改</div>
      </el-form-item>
      <el-form-item label="字典值" prop="dictCode">
        <el-input v-model="itemForm.dictCode" :disabled="itemDialogMode === 'edit'" maxlength="50" placeholder="如：annual"></el-input>
        <div class="form-hint" v-if="itemDialogMode === 'edit'">字典值创建后只读，不可修改</div>
      </el-form-item>
      <el-form-item label="显示名" prop="dictLabel">
        <el-input v-model="itemForm.dictLabel" maxlength="100" placeholder="如：年假"></el-input>
      </el-form-item>
      <el-row :gutter="16">
        <el-col :span="12">
          <el-form-item label="排序号" prop="sortNo">
            <el-input-number v-model="itemForm.sortNo" :min="0" :max="9999" :step="1" controls-position="right" style="width: 100%"></el-input-number>
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="状态">
            <el-switch v-model="itemForm.status" :active-value="1" :inactive-value="0" active-text="正常" inactive-text="停用"></el-switch>
          </el-form-item>
        </el-col>
      </el-row>
      <el-form-item label="标签颜色" prop="tagType">
        <el-select v-model="itemForm.tagType" style="width: 100%" placeholder="选择标签颜色">
          <el-option v-for="item in tagOptions" :key="item.value" :label="item.label" :value="item.value"></el-option>
        </el-select>
        <div class="form-hint">仅影响前端 el-tag 展示颜色，可留默认</div>
      </el-form-item>
    </el-form>
    <span slot="footer">
      <el-button @click="itemDialogVisible = false">取消</el-button>
      <el-button type="primary" :loading="saving" @click="submitItem">保存</el-button>
    </span>
  </el-dialog>
</div>
`
  });
})(window.APP);
