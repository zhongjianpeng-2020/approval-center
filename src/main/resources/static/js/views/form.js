/* 审批中心 · 表单管理 #/form（前端专家团补口）
 * 列表 + 表单设计器（结构化字段编辑 + Element UI 真实渲染的实时预览）+ 发布
 * 接口：GET /api/v1/forms、GET /api/v1/forms/{id}、POST /api/v1/forms、
 *       PUT /api/v1/forms/{id}、POST /api/v1/forms/{id}/publish
 *       版本管理：GET /api/v1/forms/{id}/versions、GET .../versions/{versionNo}、
 *       GET .../versions/compare?from=&to=、POST .../versions/{versionNo}/rollback
 * schema 结构（PLAN 3.5）：{version, cols, fields:[{fieldKey,label,widget,required,placeholder,span,dictType,options,rules}]}
 * widget 枚举：text/textarea/number/amount/date/datetime/select/radio/checkbox/dept/user/attachment
 * span 说明：设计器按「占宽 1-cols」表达，保存时折算为运行期使用的 24 栅格（cols=2 半行=12、整行=24，
 *   与种子 leave_form 一致）；预览与 start.js 的渲染规则保持一致（span>=12 按半行、>=24 按整行）。
 * 零构建、纯选项式 API，依赖 vendor 中的 Vue / Element UI / axios。
 */
window.APP = window.APP || {};
(function (A) {
  'use strict';

  var STATUS = {
    0: { text: '草稿', tag: 'info' },
    1: { text: '已发布', tag: 'success' }
  };
  var WIDGETS = ['text', 'textarea', 'number', 'amount', 'date', 'datetime', 'select', 'radio', 'checkbox', 'dept', 'user', 'attachment'];
  var WIDGET_LABELS = {
    text: '单行文本',
    textarea: '多行文本',
    number: '数字',
    amount: '金额',
    date: '日期',
    datetime: '日期时间',
    select: '下拉选择',
    radio: '单选',
    checkbox: '多选',
    dept: '部门',
    user: '人员',
    attachment: '附件'
  };
  var CHOICE = { select: 1, radio: 1, checkbox: 1 };
  var NUMERIC = { number: 1, amount: 1 };
  var TEXTUAL = { text: 1, textarea: 1 };
  /* 与 start.js 的 WIDE_WIDGETS 对齐：多行文本与附件总是整行 */
  var WIDE = { textarea: 24, attachment: 24 };
  var FIELD_KEY_RE = /^[A-Za-z0-9_]+$/;
  var FORM_CODE_RE = /^[A-Za-z][A-Za-z0-9_]{0,49}$/;

  var fieldSeq = 0;

  function trim(value) {
    if (value === null || value === undefined) { return ''; }
    return String(value).trim();
  }

  function isChoiceWidget(widget) { return CHOICE[widget] === 1; }
  function isNumericWidget(widget) { return NUMERIC[widget] === 1; }
  function isTextualWidget(widget) { return TEXTUAL[widget] === 1; }
  function widgetLabel(widget) { return WIDGET_LABELS[widget] || widget || '单行文本'; }
  function statusInfo(status) { return STATUS[Number(status)] || STATUS[0]; }
  function clone(value) {
    if (value === null || value === undefined) { return null; }
    try { return JSON.parse(JSON.stringify(value)); } catch (e) { return null; }
  }

  function toText(value) {
    return (value === null || value === undefined) ? '' : String(value);
  }

  function trimText(value) {
    return toText(value).replace(/^\s+/, '').replace(/\s+$/, '');
  }

  function isArray(value) {
    return Object.prototype.toString.call(value) === '[object Array]';
  }

  function fmtTime(value) {
    if (!value) { return '—'; }
    return A.formatDateTime ? A.formatDateTime(value) : toText(value);
  }

  /* 版本差异 changeType 仅 ADDED / REMOVED / CHANGED；未知值原样展示 */
  var CHANGE_TEXT = { ADDED: '新增', REMOVED: '删除', CHANGED: '修改' };
  var CHANGE_TAG = { ADDED: 'success', REMOVED: 'danger', CHANGED: 'warning' };
  function changeText(type) {
    var key = trimText(type).toUpperCase();
    if (!key) { return '变更'; }
    return CHANGE_TEXT[key] || key;
  }
  function changeTag(type) {
    return CHANGE_TAG[trimText(type).toUpperCase()] || 'info';
  }

  /* ---- 占宽：设计器单位 1..cols 与运行期 24 栅格互转 ---- */
  function clampInt(value, min, max) {
    var num = parseInt(value, 10);
    if (isNaN(num)) { num = min; }
    if (num < min) { num = min; }
    if (num > max) { num = max; }
    return num;
  }
  function spanFromUnit(unit, cols) {
    var u = clampInt(unit, 1, cols);
    var raw = Math.round(24 * u / cols);
    if (raw >= cols * 24) { return 24; }
    if (raw >= 24) { return 24; }
    /* start.js 渲染规则：12..23 一律按半行（12）展示，这里提前归一，保证预览与运行一致 */
    if (raw >= 12) { return 12; }
    if (raw < 1) { return 1; }
    return raw;
  }
  function unitFromSpan(span, cols) {
    var num = parseInt(span, 10);
    if (!num || num < 1) { return cols; }
    var unit = Math.round(num * cols / 24);
    if (unit < 1) { unit = 1; }
    if (unit > cols) { unit = cols; }
    return unit;
  }

  function emptyField() {
    fieldSeq = fieldSeq + 1;
    return {
      _id: 'field-' + fieldSeq,
      fieldKey: '',
      label: '',
      widget: 'text',
      required: false,
      placeholder: '',
      spanUnit: 1,
      dictType: '',
      options: [],
      min: '',
      max: '',
      precision: '',
      maxLength: '',
      pattern: '',
      _extra: null
    };
  }

  function normalizeField(raw, cols) {
    var source = raw || {};
    var widget = String(source.widget || 'text');
    if (WIDGETS.indexOf(widget) < 0) { widget = 'text'; }
    var rules = (source.rules && typeof source.rules === 'object') ? source.rules : {};
    var options = [];
    if (source.options && source.options.length) {
      source.options.forEach(function (item) {
        if (!item) { return; }
        options.push({
          value: String(item.value === null || item.value === undefined ? '' : item.value),
          label: String(item.label === null || item.label === undefined ? '' : item.label)
        });
      });
    }
    fieldSeq = fieldSeq + 1;
    return {
      _id: 'field-' + fieldSeq,
      fieldKey: String(source.fieldKey || ''),
      label: String(source.label || ''),
      widget: widget,
      required: !!(source.required || rules.required),
      placeholder: String(source.placeholder || ''),
      spanUnit: unitFromSpan(source.span, cols),
      dictType: String(source.dictType || ''),
      options: options,
      min: rules.min === null || rules.min === undefined ? '' : String(rules.min),
      max: rules.max === null || rules.max === undefined ? '' : String(rules.max),
      precision: rules.precision === null || rules.precision === undefined ? '' : String(rules.precision),
      maxLength: rules.maxLength === null || rules.maxLength === undefined ? '' : String(rules.maxLength),
      pattern: String(rules.pattern || ''),
      _extra: clone(source)
    };
  }

  /* ============================================================
   * 预览组件：用 Element UI 真实渲染 schema，只读展示「员工填写时是什么样」
   * ============================================================ */
  window.Vue.component('form-preview', {
    props: {
      schema: { type: Object, default: function () { return { cols: 2, fields: [] }; } }
    },
    data: function () {
      return {
        formData: {},
        dictCache: {},
        dictLoading: {}
      };
    },
    computed: {
      previewFields: function () {
        var schema = this.schema || {};
        var fields = schema.fields || [];
        return fields.filter(function (field) {
          return !!field && !!field.fieldKey && field.hidden !== true;
        });
      },
      cols: function () {
        var cols = parseInt((this.schema || {}).cols, 10);
        if (!cols || cols < 1 || cols > 4) { return 2; }
        return cols;
      }
    },
    watch: {
      schema: {
        handler: function () { this.refresh(); },
        immediate: true,
        deep: true
      }
    },
    methods: {
      refresh: function () {
        this.resetData();
        this.loadDicts();
      },
      resetData: function () {
        var next = {};
        var self = this;
        this.previewFields.forEach(function (field) {
          var widget = self.widgetOf(field);
          if (widget === 'checkbox') { next[field.fieldKey] = []; }
          else if (widget === 'number' || widget === 'amount') { next[field.fieldKey] = undefined; }
          else { next[field.fieldKey] = ''; }
        });
        this.formData = next;
      },
      loadDicts: function () {
        var self = this;
        var types = [];
        this.previewFields.forEach(function (field) {
          var type = trim(field.dictType);
          if (type && isChoiceWidget(self.widgetOf(field)) && types.indexOf(type) < 0) { types.push(type); }
        });
        types.forEach(function (type) {
          if (self.dictCache[type] || self.dictLoading[type]) { return; }
          self.dictLoading[type] = true;
          A.api.dicts(type).then(function (list) {
            self.$set(self.dictCache, type, (list || []).map(function (item) {
              return { value: String(item.dictCode), label: String(item.dictLabel) };
            }));
          }).catch(function () {
            self.$set(self.dictCache, type, []);
          }).then(function () {
            self.dictLoading[type] = false;
          });
        });
      },
      widgetOf: function (field) {
        var widget = field && field.widget ? String(field.widget) : 'text';
        if (widget === 'input') { return 'text'; }
        return WIDGETS.indexOf(widget) >= 0 ? widget : 'text';
      },
      labelOf: function (field) {
        return (field && (field.label || field.fieldKey)) || '字段';
      },
      placeholderOf: function (field) {
        if (field && field.placeholder) { return field.placeholder; }
        var widget = this.widgetOf(field);
        if (widget === 'date' || widget === 'datetime' || widget === 'select' ||
            widget === 'radio' || widget === 'checkbox' || widget === 'dept' || widget === 'user' ||
            widget === 'attachment') {
          return '请选择';
        }
        return '请输入';
      },
      spanOf: function (field) {
        var widget = this.widgetOf(field);
        if (WIDE[widget]) { return WIDE[widget]; }
        var span = parseInt(field && field.span, 10);
        if (!span || span >= 24) { return 24; }
        return span >= 12 ? 12 : span;
      },
      maxLengthOf: function (field) {
        var rules = (field && field.rules) || {};
        if (rules.maxLength === null || rules.maxLength === undefined || rules.maxLength === '') { return undefined; }
        var num = parseInt(rules.maxLength, 10);
        return isNaN(num) ? undefined : num;
      },
      numberRule: function (field, key) {
        var rules = (field && field.rules) || {};
        var value = rules[key];
        if (value === null || value === undefined || value === '') { return undefined; }
        var num = Number(value);
        return isNaN(num) ? undefined : num;
      },
      precisionOf: function (field) {
        var rules = (field && field.rules) || {};
        if (rules.precision !== null && rules.precision !== undefined && rules.precision !== '') {
          var num = parseInt(rules.precision, 10);
          if (!isNaN(num)) { return num; }
        }
        return this.widgetOf(field) === 'amount' ? 2 : undefined;
      },
      stepOf: function (field) {
        return this.widgetOf(field) === 'amount' ? 0.01 : 1;
      },
      optionsOf: function (field) {
        var type = trim(field && field.dictType);
        var dict = type ? this.dictCache[type] : null;
        if (dict && dict.length) { return dict; }
        var options = (field && field.options) || [];
        return options.map(function (item) {
          return { value: String(item.value === null || item.value === undefined ? '' : item.value), label: String(item.label || item.value || '') };
        });
      }
    },
    template: `
<div class="preview-form-root">
  <el-form v-if="previewFields.length" label-position="top" size="small">
    <el-row :gutter="16">
      <el-col v-for="(field, index) in previewFields" :key="(field.fieldKey || 'field') + index" :span="spanOf(field)">
        <el-form-item :required="field.required === true">
          <template slot="label">
            <span>{{ labelOf(field) }}</span>
            <span style="margin-left: 6px; color: #c0c4cc; font-size: 11px;">{{ field.fieldKey }}</span>
          </template>
          <el-select v-if="widgetOf(field) === 'select'" :value="formData[field.fieldKey]" :placeholder="placeholderOf(field)" :disabled="true" style="width: 100%">
            <el-option v-for="opt in optionsOf(field)" :key="opt.value" :label="opt.label" :value="opt.value"></el-option>
          </el-select>
          <el-radio-group v-else-if="widgetOf(field) === 'radio'" :value="formData[field.fieldKey]" :disabled="true">
            <el-radio v-for="opt in optionsOf(field)" :key="opt.value" :label="opt.value">{{ opt.label }}</el-radio>
          </el-radio-group>
          <el-checkbox-group v-else-if="widgetOf(field) === 'checkbox'" :value="formData[field.fieldKey]" :disabled="true">
            <el-checkbox v-for="opt in optionsOf(field)" :key="opt.value" :label="opt.value">{{ opt.label }}</el-checkbox>
          </el-checkbox-group>
          <el-input v-else-if="widgetOf(field) === 'textarea'" type="textarea" :rows="3" :value="formData[field.fieldKey]" :placeholder="placeholderOf(field)" :maxlength="maxLengthOf(field)" show-word-limit :disabled="true"></el-input>
          <el-input-number v-else-if="widgetOf(field) === 'number' || widgetOf(field) === 'amount'" :value="formData[field.fieldKey]" :min="numberRule(field, 'min')" :max="numberRule(field, 'max')" :precision="precisionOf(field)" :step="stepOf(field)" :disabled="true" controls-position="right" style="width: 100%"></el-input-number>
          <el-date-picker v-else-if="widgetOf(field) === 'date'" :value="formData[field.fieldKey]" type="date" value-format="yyyy-MM-dd" :placeholder="placeholderOf(field)" :disabled="true" style="width: 100%"></el-date-picker>
          <el-date-picker v-else-if="widgetOf(field) === 'datetime'" :value="formData[field.fieldKey]" type="datetime" value-format="yyyy-MM-dd HH:mm:ss" :placeholder="placeholderOf(field)" :disabled="true" style="width: 100%"></el-date-picker>
          <el-select v-else-if="widgetOf(field) === 'dept' && optionsOf(field).length" :value="formData[field.fieldKey]" :placeholder="placeholderOf(field)" :disabled="true" style="width: 100%">
            <el-option v-for="opt in optionsOf(field)" :key="opt.value" :label="opt.label" :value="opt.value"></el-option>
          </el-select>
          <el-select v-else-if="widgetOf(field) === 'user' && optionsOf(field).length" :value="formData[field.fieldKey]" :placeholder="placeholderOf(field)" :disabled="true" style="width: 100%">
            <el-option v-for="opt in optionsOf(field)" :key="opt.value" :label="opt.label" :value="opt.value"></el-option>
          </el-select>
          <div v-else-if="widgetOf(field) === 'attachment'" style="display: flex; align-items: center; gap: 8px;">
            <el-button size="mini" icon="el-icon-upload2" disabled>选择文件上传</el-button>
            <span style="color: #909399; font-size: 12px;">支持上传 pdf/图片/office/zip，单文件 ≤20MB</span>
          </div>
          <el-input v-else :value="formData[field.fieldKey]" :placeholder="placeholderOf(field)" :disabled="true"></el-input>
          <div v-if="widgetOf(field) === 'dept' && !optionsOf(field).length" style="margin-top: 4px; color: #909399; font-size: 12px;">部门下拉不可用，运行时降级为手工输入部门名称</div>
          <div v-if="widgetOf(field) === 'user' && !optionsOf(field).length" style="margin-top: 4px; color: #909399; font-size: 12px;">人员下拉不可用，运行时降级为手工输入人员姓名</div>
          <div v-if="(widgetOf(field) === 'select' || widgetOf(field) === 'radio' || widgetOf(field) === 'checkbox') && !optionsOf(field).length" style="margin-top: 4px; color: #f56c6c; font-size: 12px;">选项为空：字典「{{ field.dictType || '未填写' }}」未返回数据，请补充 dictType 或手工选项</div>
          <div v-if="widgetOf(field) === 'attachment'" style="margin-top: 4px; color: #909399; font-size: 12px;">支持上传 pdf/图片/office/zip，单文件 ≤20MB（运行时为真实文件上传）</div>
        </el-form-item>
      </el-col>
    </el-row>
  </el-form>
  <div v-else style="padding: 28px 12px; text-align: center; color: #c0c4cc; font-size: 13px;">暂无字段，添加字段后这里会实时显示员工填写表单的效果</div>
</div>
`
  });

  /* ============================================================
   * 表单管理页（列表 + 设计器）
   * ============================================================ */
  window.Vue.component('form-page', {
    props: {
      params: { type: Object, default: function () { return {}; } }
    },
    data: function () {
      return {
        loading: false,
        loadError: '',
        rows: [],
        total: 0,
        query: { pageNum: 1, pageSize: 10, keyword: '' },
        /* 设计器 */
        dialogVisible: false,
        dialogMode: 'create',
        currentId: '',
        saving: false,
        backendError: '',
        fieldErrors: [],
        base: { formCode: '', formName: '', remark: '', cols: 2 },
        fields: [],
        /* 字段拖动排序：dragFieldIndex 为被拖字段下标，dragOverIndex 为当前悬停目标下标 */
        dragFieldIndex: -1,
        dragOverIndex: -1,
        colOptions: [1, 2, 3, 4],
        widgetOptions: WIDGETS,
        baseRules: {
          formCode: [
            { required: true, message: '请输入表单编码', trigger: 'blur' },
            { pattern: FORM_CODE_RE, message: '字母开头，最多 50 位字母/数字/下划线', trigger: 'blur' }
          ],
          formName: [
            { required: true, message: '请输入表单名称', trigger: 'blur' },
            { max: 100, message: '表单名称不超过 100 字', trigger: 'blur' }
          ]
        },
        /* 列表预览 */
        previewVisible: false,
        previewTitle: '',
        previewMeta: '',
        previewSchema: { cols: 2, fields: [] },
        /* ---------- 版本管理：版本列表 / 查看 / 对比 / 回滚 ---------- */
        versionVisible: false,
        versionLoading: false,
        versionError: '',
        versionActionError: '',
        versionRows: [],
        versionFormId: '',
        versionFormName: '',
        rollbackingVersion: '',
        versionSeq: 0,
        versionDetailVisible: false,
        versionDetailLoading: false,
        versionDetailError: '',
        versionDetailTitle: '',
        versionDetail: {},
        versionDetailJson: '',
        compareVisible: false,
        compareLoading: false,
        compareError: '',
        compareFrom: '',
        compareTo: '',
        compareData: null,
        compareSeq: 0
      };
    },
    computed: {
      dialogTitle: function () {
        return this.dialogMode === 'edit' ? '编辑表单' : '新建表单';
      },
      liveSchema: function () {
        return this.buildSchema(true);
      },
      spanOptions: function () {
        var cols = Number(this.base.cols) || 2;
        var options = [];
        for (var i = 1; i <= cols; i++) {
          options.push({
            value: i,
            label: i >= cols ? '整行（' + i + '/' + cols + '）' : i + '/' + cols + '（' + spanFromUnit(i, cols) + '/24）'
          });
        }
        return options;
      },
      versionDialogTitle: function () {
        return '版本管理' + (this.versionFormName ? ' · ' + this.versionFormName : '');
      },
      versionOptions: function () {
        var self = this;
        return this.versionRows.map(function (row) {
          var no = toText(row && row.versionNo);
          return {
            value: no,
            label: 'v' + no + (self.isCurrentVersion(row) ? '（当前版本）' : '')
          };
        });
      },
      compareDialogTitle: function () {
        return '版本差异对比' + (this.versionFormName ? ' · ' + this.versionFormName : '');
      },
      compareVersionText: function () {
        var data = this.compareData || {};
        var from = (data.fromVersion !== undefined && data.fromVersion !== null) ? data.fromVersion : this.compareFrom;
        var to = (data.toVersion !== undefined && data.toVersion !== null) ? data.toVersion : this.compareTo;
        return 'v' + toText(from) + ' → v' + toText(to);
      },
      compareEmpty: function () {
        var data = this.compareData;
        if (!data) { return false; }
        return data.fieldChanges.length === 0 && data.metaChanges.length === 0;
      },
      compareCount: function () {
        var data = this.compareData;
        if (!data) { return 0; }
        return data.fieldChanges.length + data.metaChanges.length;
      }
    },
    created: function () {
      this.load();
    },
    methods: {
      statusText: function (status) { return statusInfo(status).text; },
      statusTag: function (status) { return statusInfo(status).tag; },
      timeText: function (value) { return A.formatDateTime(value); },
      widgetLabel: function (widget) { return widgetLabel(widget); },
      isChoiceWidget: function (widget) { return isChoiceWidget(widget); },
      isNumericWidget: function (widget) { return isNumericWidget(widget); },
      isTextualWidget: function (widget) { return isTextualWidget(widget); },

      /* ---------------- 列表 ---------------- */
      load: function () {
        var self = this;
        this.loading = true;
        this.loadError = '';
        var params = { pageNum: this.query.pageNum, pageSize: this.query.pageSize };
        var keyword = trim(this.query.keyword);
        if (keyword) { params.keyword = keyword; }
        A.api.formList(params).then(function (page) {
          self.rows = (page && page.list) || [];
          self.total = (page && page.total) || 0;
        }).catch(function (err) {
          self.rows = [];
          self.total = 0;
          self.loadError = '表单列表加载失败：' + ((err && err.message) || '接口暂不可用');
        }).then(function () {
          self.loading = false;
        });
      },
      search: function () {
        this.query.pageNum = 1;
        this.load();
      },
      reset: function () {
        this.query.pageNum = 1;
        this.query.keyword = '';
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

      /* ---------------- 设计器 ---------------- */
      clearValidate: function () {
        var self = this;
        this.$nextTick(function () {
          if (self.$refs.baseForm) { self.$refs.baseForm.clearValidate(); }
        });
      },
      openCreate: function () {
        this.dialogMode = 'create';
        this.currentId = '';
        this.backendError = '';
        this.fieldErrors = [];
        this.base = { formCode: '', formName: '', remark: '', cols: 2 };
        this.fields = [];
        this.dialogVisible = true;
        this.clearValidate();
      },
      openEdit: function (row) {
        var self = this;
        this.backendError = '';
        this.fieldErrors = [];
        A.api.formDetail(row.id).then(function (detail) {
          var data = detail || {};
          var parsed = A.safeJsonParse(data.schemaJson || '');
          if (!parsed.ok) {
            self.loadError = '表单 schema 解析失败，无法编辑：' + parsed.error;
            return;
          }
          var schema = parsed.value || {};
          var cols = clampInt(schema.cols || 2, 1, 4);
          self.dialogMode = 'edit';
          self.currentId = data.id || row.id;
          self.base = {
            formCode: data.formCode || row.formCode || '',
            formName: data.formName || row.formName || '',
            remark: data.remark || '',
            cols: cols
          };
          self.fields = (schema.fields || []).map(function (field) {
            return normalizeField(field, cols);
          });
          self.dialogVisible = true;
          self.clearValidate();
        }).catch(function (err) {
          self.loadError = '表单详情加载失败：' + ((err && err.message) || '接口暂不可用');
        });
      },
      addField: function () {
        var field = emptyField();
        field.spanUnit = 1;
        this.fields.push(field);
        this.fieldErrors = [];
        this.$nextTick(function () { /* 等 DOM 更新后用户即可编辑 */ });
      },
      removeField: function (index) {
        this.fields.splice(index, 1);
        this.fieldErrors = [];
      },
      moveField: function (index, delta) {
        var target = index + delta;
        if (target < 0 || target >= this.fields.length) { return; }
        var moved = this.fields.splice(index, 1)[0];
        this.fields.splice(target, 0, moved);
      },
      /* ---------- 字段拖动排序（HTML5 drag & drop，拖手柄） ---------- */
      onFieldDragStart: function (index, event) {
        this.dragFieldIndex = index;
        this.dragOverIndex = index;
        if (event && event.dataTransfer) {
          try {
            event.dataTransfer.effectAllowed = 'move';
            event.dataTransfer.setData('text/plain', String(index));
          } catch (e) { /* 个别浏览器禁止 setData 时忽略 */ }
        }
      },
      onFieldDragOver: function (index, event) {
        if (this.dragFieldIndex < 0) { return; }
        this.dragOverIndex = index;
        if (event && event.dataTransfer) {
          try { event.dataTransfer.dropEffect = 'move'; } catch (e) { /* ignore */ }
        }
      },
      onFieldDrop: function (index, event) {
        if (this.dragFieldIndex < 0) { return; }
        var from = this.dragFieldIndex;
        this.dragFieldIndex = -1;
        this.dragOverIndex = -1;
        if (from === index || from < 0 || from >= this.fields.length) { return; }
        var moved = this.fields.splice(from, 1)[0];
        this.fields.splice(index, 0, moved);
        this.fieldErrors = [];
      },
      onFieldDragEnd: function () {
        this.dragFieldIndex = -1;
        this.dragOverIndex = -1;
      },
      addOption: function (field) {
        field.options.push({ value: '', label: '' });
      },
      removeOption: function (field, index) {
        field.options.splice(index, 1);
      },
      onWidgetChange: function (field) {
        if (!trim(field.placeholder)) {
          var widget = field.widget;
          field.placeholder = (widget === 'date' || widget === 'datetime' || widget === 'select' ||
            widget === 'radio' || widget === 'checkbox' || widget === 'dept' || widget === 'user') ? '请选择' : '请输入';
        }
      },
      onColsChange: function (cols) {
        var limit = clampInt(cols, 1, 4);
        this.fields.forEach(function (field) {
          if (Number(field.spanUnit) > limit) { field.spanUnit = limit; }
        });
      },

      /* schema 序列化：true = 预览用（容忍未填 fieldKey），false = 提交用 */
      buildSchema: function (forPreview) {
        var cols = clampInt(this.base.cols, 1, 4);
        var fields = [];
        this.fields.forEach(function (field, index) {
          var key = trim(field.fieldKey);
          var label = trim(field.label) || key || ('字段 ' + (index + 1));
          var widget = WIDGETS.indexOf(field.widget) >= 0 ? field.widget : 'text';
          var extra = field._extra ? clone(field._extra) : {};
          if (!extra || typeof extra !== 'object') { extra = {}; }
          delete extra.fieldKey;
          delete extra.label;
          delete extra.widget;
          delete extra.required;
          delete extra.placeholder;
          delete extra.span;
          delete extra.dictType;
          delete extra.options;
          delete extra.rules;
          var out = extra;
          out.fieldKey = (forPreview && !key) ? ('preview_' + (index + 1)) : key;
          out.label = label;
          out.widget = widget;
          out.required = !!field.required;
          if (trim(field.placeholder)) { out.placeholder = trim(field.placeholder); } else { delete out.placeholder; }
          out.span = spanFromUnit(field.spanUnit, cols);
          if (isChoiceWidget(widget)) {
            if (trim(field.dictType)) { out.dictType = trim(field.dictType); } else { delete out.dictType; }
            var options = [];
            (field.options || []).forEach(function (option) {
              if (trim(option.value) && trim(option.label)) {
                options.push({ value: trim(option.value), label: trim(option.label) });
              }
            });
            out.options = options;
          } else {
            delete out.dictType;
            delete out.options;
          }
          var rules = (out.rules && typeof out.rules === 'object') ? clone(out.rules) : {};
          if (isNumericWidget(widget)) {
            if (trim(field.min) !== '') { rules.min = Number(field.min); } else { delete rules.min; }
            if (trim(field.max) !== '') { rules.max = Number(field.max); } else { delete rules.max; }
            if (trim(field.precision) !== '') { rules.precision = parseInt(field.precision, 10); } else { delete rules.precision; }
          } else {
            delete rules.min;
            delete rules.max;
            delete rules.precision;
          }
          if (isTextualWidget(widget)) {
            if (trim(field.maxLength) !== '') { rules.maxLength = parseInt(field.maxLength, 10); } else { delete rules.maxLength; }
            if (trim(field.pattern) !== '') { rules.pattern = trim(field.pattern); } else { delete rules.pattern; }
          }
          out.rules = rules;
          fields.push(out);
        });
        return { version: 1, cols: cols, fields: fields };
      },

      /* 设计器校验：fieldKey 必填/格式/唯一；选择类必须有字典或选项；数值与文本规则合法；至少 1 个字段 */
      validateFields: function () {
        var errors = [];
        var cols = clampInt(this.base.cols, 1, 4);
        if (!this.fields.length) { return ['至少需要添加 1 个字段']; }
        var keys = {};
        var self = this;
        this.fields.forEach(function (field, index) {
          var no = index + 1;
          var key = trim(field.fieldKey);
          var label = trim(field.label) || key || ('第 ' + no + ' 个字段');
          if (!key) {
            errors.push('第 ' + no + ' 个字段缺少 fieldKey');
          } else if (!FIELD_KEY_RE.test(key)) {
            errors.push('字段 ' + key + ' 的 fieldKey 只能包含字母、数字、下划线');
          } else if (keys[key]) {
            errors.push('fieldKey 重复：' + key);
          } else {
            keys[key] = true;
          }
          var unit = Number(field.spanUnit);
          if (!unit || unit < 1 || unit > cols) {
            errors.push('字段 ' + label + ' 的占宽必须在 1-' + cols + ' 之间');
          }
          if (isChoiceWidget(field.widget)) {
            var hasOptions = (field.options || []).some(function (option) {
              return !!trim(option.value) && !!trim(option.label);
            });
            if (!trim(field.dictType) && !hasOptions) {
              errors.push('字段 ' + label + ' 为' + widgetLabel(field.widget) + '，必须填写字典类型 dictType 或至少一个手工选项');
            }
            (field.options || []).forEach(function (option, optionIndex) {
              var hasValue = !!trim(option.value);
              var hasLabel = !!trim(option.label);
              if ((hasValue || hasLabel) && !(hasValue && hasLabel)) {
                errors.push('字段 ' + label + ' 的第 ' + (optionIndex + 1) + ' 个选项需要同时填写值和显示名');
              }
            });
          }
          if (isNumericWidget(field.widget)) {
            if (trim(field.min) !== '' && isNaN(Number(field.min))) { errors.push('字段 ' + label + ' 的 min 必须是数字'); }
            if (trim(field.max) !== '' && isNaN(Number(field.max))) { errors.push('字段 ' + label + ' 的 max 必须是数字'); }
            if (trim(field.min) !== '' && trim(field.max) !== '' && !isNaN(Number(field.min)) && !isNaN(Number(field.max)) &&
                Number(field.min) > Number(field.max)) {
              errors.push('字段 ' + label + ' 的 min 不能大于 max');
            }
            if (trim(field.precision) !== '') {
              var precision = parseInt(field.precision, 10);
              if (isNaN(precision) || precision < 0 || precision > 6 || String(precision) !== trim(field.precision)) {
                errors.push('字段 ' + label + ' 的 precision 必须是 0-6 的整数');
              }
            }
          }
          if (isTextualWidget(field.widget)) {
            if (trim(field.maxLength) !== '') {
              var maxLength = parseInt(field.maxLength, 10);
              if (isNaN(maxLength) || maxLength < 1 || String(maxLength) !== trim(field.maxLength)) {
                errors.push('字段 ' + label + ' 的 maxLength 必须是正整数');
              }
            }
            if (trim(field.pattern) !== '') {
              try {
                new RegExp(trim(field.pattern));
              } catch (e) {
                errors.push('字段 ' + label + ' 的正则表达式不合法：' + ((e && e.message) || ''));
              }
            }
          }
          if (self === null) { /* 占位，避免未使用变量告警 */ }
        });
        return errors;
      },

      submit: function () {
        var self = this;
        var errors = this.validateFields();
        this.fieldErrors = errors.slice(0, 6);
        if (errors.length) {
          this.$message.warning('表单设计校验未通过，未提交请求');
          return;
        }
        if (!this.$refs.baseForm) { return; }
        this.$refs.baseForm.validate(function (valid) {
          if (!valid) { return; }
          self.doSave();
        });
      },
      doSave: function () {
        var self = this;
        this.backendError = '';
        var payload = {
          formCode: trim(this.base.formCode),
          formName: trim(this.base.formName),
          remark: trim(this.base.remark),
          schemaJson: JSON.stringify(this.buildSchema(false), null, 2)
        };
        var request = this.dialogMode === 'edit'
          ? A.api.formUpdate(this.currentId, payload)
          : A.api.formCreate(payload);
        this.saving = true;
        request.then(function () {
          self.$message.success(self.dialogMode === 'edit' ? '表单已保存' : '表单已创建');
          self.dialogVisible = false;
          self.load();
          if (A.bus) { A.bus.$emit('forms:changed'); }
        }).catch(function (err) {
          self.backendError = '保存失败：' + ((err && err.message) || '接口暂不可用');
        }).then(function () {
          self.saving = false;
        });
      },

      publish: function (row) {
        var self = this;
        this.backendError = '';
        this.$confirm('发布后该表单版本号 +1 并标记为「已发布」，流程模型即可绑定。确定发布「' +
          (row.formName || row.formCode) + '」吗？', '发布表单', {
          type: 'warning',
          confirmButtonText: '发布',
          cancelButtonText: '取消'
        }).then(function () {
          return A.api.formPublish(row.id);
        }).then(function () {
          self.$message.success('发布成功');
          self.load();
          if (A.bus) { A.bus.$emit('forms:changed'); }
        }).catch(function (err) {
          if (err && err.message) {
            self.$message.error({ message: err.message, duration: 6000, showClose: true });
          }
        });
      },
      openPreview: function (row) {
        var self = this;
        A.api.formDetail(row.id).then(function (detail) {
          var data = detail || {};
          var parsed = A.safeJsonParse(data.schemaJson || '');
          if (!parsed.ok) {
            self.$message.error('schemaJson 解析失败：' + parsed.error);
            return;
          }
          self.previewTitle = (data.formName || row.formName || '') + '（' + (data.formCode || row.formCode || '') + '）';
          self.previewMeta = '版本 v' + (data.versionNo || row.versionNo || 1) + ' · ' +
            statusInfo(data.status === undefined ? row.status : data.status).text + ' · ' +
            ((data.schemaJson ? ((parsed.value && parsed.value.fields) || []).length : row.fieldCount) || 0) + ' 个字段';
          self.previewSchema = parsed.value || { cols: 2, fields: [] };
          self.previewVisible = true;
        }).catch(function (err) {
          self.$message.error('表单详情加载失败：' + ((err && err.message) || '接口暂不可用'));
        });
      },
      /* ---------- 版本管理：版本列表 / 查看 schema / 字段与元数据对比 / 回滚为草稿 ---------- */
      fmtTime: function (value) { return fmtTime(value); },
      changeText: function (type) { return changeText(type); },
      changeTag: function (type) { return changeTag(type); },
      isCurrentVersion: function (row) {
        if (!row) { return false; }
        return row.current === true || row.current === 1 || row.current === '1' || row.current === 'true';
      },
      versionNoText: function (row) {
        var no = row && row.versionNo;
        return 'v' + ((no === null || no === undefined || no === '') ? '—' : no);
      },
      publisherText: function (row) {
        var name = trimText(row && row.publishedByName);
        if (name) { return name; }
        var by = trimText(row && row.publishedBy);
        return by || '—';
      },
      remarkText: function (row) {
        var remark = trimText(row && row.remark);
        return remark || '—';
      },
      fieldLabel: function (item) {
        var field = trimText(item && item.field);
        return field || '—';
      },
      diffValue: function (value) {
        if (value === null || value === undefined || value === '') { return '（空）'; }
        if (typeof value === 'object') {
          try { return JSON.stringify(value); } catch (e) { return String(value); }
        }
        return String(value);
      },
      isRollingBack: function (row) {
        return !!this.rollbackingVersion && this.rollbackingVersion === toText(row && row.versionNo);
      },
      openVersions: function (row) {
        this.versionFormId = (row && row.id !== undefined && row.id !== null) ? row.id : '';
        this.versionFormName = trimText(row && row.formName) || trimText(row && row.formCode);
        this.versionRows = [];
        this.versionError = '';
        this.versionActionError = '';
        this.rollbackingVersion = '';
        this.versionVisible = true;
        this.loadVersions();
      },
      loadVersions: function () {
        var self = this;
        var formId = this.versionFormId;
        var seq = ++this.versionSeq;
        this.versionError = '';
        if (formId === '' || formId === null) {
          this.versionRows = [];
          this.versionError = '缺少表单 id，无法加载版本记录';
          return;
        }
        this.versionLoading = true;
        A.api.formVersions(formId).then(function (list) {
          if (seq !== self.versionSeq) { return; }
          var rows = isArray(list) ? list.slice() : ((list && list.list) || []);
          if (!isArray(rows)) { rows = []; }
          rows.sort(function (a, b) {
            return Number(b && b.versionNo) - Number(a && a.versionNo);
          });
          self.versionRows = rows;
        }).catch(function (err) {
          if (seq !== self.versionSeq) { return; }
          self.versionRows = [];
          self.versionError = (err && err.message) || '版本记录加载失败';
        }).then(function () {
          if (seq === self.versionSeq) { self.versionLoading = false; }
        });
      },
      viewVersion: function (row) {
        var self = this;
        var versionNo = row && row.versionNo;
        this.versionDetailVisible = true;
        this.versionDetailLoading = true;
        this.versionDetailError = '';
        this.versionDetail = {};
        this.versionDetailJson = '';
        this.versionDetailTitle = '版本定义 · ' + this.versionNoText(row);
        if (versionNo === undefined || versionNo === null || versionNo === '' ||
            this.versionFormId === '' || this.versionFormId === null) {
          this.versionDetailError = '缺少表单 id 或版本号，无法查看版本定义';
          this.versionDetailLoading = false;
          return;
        }
        A.api.formVersionDetail(this.versionFormId, versionNo).then(function (detail) {
          var data = detail || {};
          self.versionDetail = data;
          var raw = data.schemaJson;
          var text;
          if (raw === null || raw === undefined) {
            text = '';
          } else if (typeof raw === 'string') {
            text = raw;
          } else {
            try { text = JSON.stringify(raw, null, 2); } catch (e) { text = String(raw); }
          }
          if (trimText(text)) {
            try {
              text = JSON.stringify(JSON.parse(text), null, 2);
            } catch (e) {
              /* schemaJson 非法 JSON 时保留原始文本，仍可只读查看 */
            }
          } else {
            text = '（该版本没有 schemaJson 内容）';
          }
          self.versionDetailJson = text;
        }).catch(function (err) {
          self.versionDetailError = (err && err.message) || '版本定义加载失败';
        }).then(function () {
          self.versionDetailLoading = false;
        });
      },
      currentVersionNo: function () {
        var i;
        for (i = 0; i < this.versionRows.length; i++) {
          if (this.isCurrentVersion(this.versionRows[i])) { return this.versionRows[i].versionNo; }
        }
        return this.versionRows.length ? this.versionRows[0].versionNo : '';
      },
      openCompare: function (row) {
        var currentNo = this.currentVersionNo();
        var clickedNo = (row && row.versionNo !== undefined && row.versionNo !== null) ? row.versionNo : currentNo;
        var fromNo = clickedNo;
        var toNo = currentNo;
        var clickedIsCurrent = toText(clickedNo) !== '' && toText(clickedNo) === toText(currentNo);
        if (clickedIsCurrent) {
          /* 点「当前版本」行：默认拿版本号最接近的另一个历史版本与当前版本对比 */
          var bestNo = '';
          var bestDelta = null;
          var i;
          for (i = 0; i < this.versionRows.length; i++) {
            var other = this.versionRows[i];
            var otherNo = other && other.versionNo;
            if (toText(otherNo) === toText(currentNo)) { continue; }
            var delta = Math.abs(Number(otherNo) - Number(currentNo));
            if (isNaN(delta)) { continue; }
            if (bestDelta === null || delta < bestDelta) {
              bestDelta = delta;
              bestNo = otherNo;
            }
          }
          if (toText(bestNo) !== '') { fromNo = bestNo; toNo = currentNo; }
        }
        /* 统一按「旧 → 新」展示：版本号小的是 from，大的是 to（下拉框仍可任意切换） */
        if (Number(fromNo) > Number(toNo)) {
          var swap = fromNo;
          fromNo = toNo;
          toNo = swap;
        }
        this.compareFrom = toText(fromNo);
        this.compareTo = toText(toNo);
        this.compareData = null;
        this.compareError = '';
        this.compareVisible = true;
        if (this.versionFormId === '' || this.versionFormId === null) {
          this.compareError = '缺少表单 id，无法对比版本';
          return;
        }
        if (this.compareFrom === '' || this.compareTo === '') {
          this.compareError = '暂无可用版本，无法对比';
          return;
        }
        this.runCompare();
      },
      runCompare: function () {
        var self = this;
        var seq = ++this.compareSeq;
        if (this.versionFormId === '' || this.versionFormId === null) {
          this.compareError = '缺少表单 id，无法对比版本';
          this.compareData = null;
          this.compareLoading = false;
          return;
        }
        if (toText(this.compareFrom) === '' || toText(this.compareTo) === '') {
          this.compareError = '请选择 from 与 to 两个版本';
          this.compareData = null;
          this.compareLoading = false;
          return;
        }
        this.compareLoading = true;
        this.compareError = '';
        A.api.formVersionCompare(this.versionFormId, this.compareFrom, this.compareTo).then(function (data) {
          if (seq !== self.compareSeq) { return; }
          var result = data || {};
          self.compareData = {
            fromVersion: result.fromVersion,
            toVersion: result.toVersion,
            fieldChanges: isArray(result.fieldChanges) ? result.fieldChanges : [],
            metaChanges: isArray(result.metaChanges) ? result.metaChanges : []
          };
        }).catch(function (err) {
          if (seq !== self.compareSeq) { return; }
          self.compareData = null;
          self.compareError = (err && err.message) || '版本对比失败';
        }).then(function () {
          if (seq === self.compareSeq) { self.compareLoading = false; }
        });
      },
      resetCompare: function () {
        this.compareSeq = this.compareSeq + 1;
        this.compareLoading = false;
      },
      rollbackVersion: function (row) {
        var self = this;
        if (!row) { return; }
        if (this.isCurrentVersion(row)) {
          this.$message.warning('当前版本无需回滚');
          return;
        }
        if (this.rollbackingVersion) { return; }
        var versionNo = row.versionNo;
        var label = this.versionNoText(row);
        this.versionActionError = '';
        this.$confirm('将把该版本内容覆盖为当前草稿，需重新发布才生效，是否继续？', '回滚版本 ' + label, {
          type: 'warning',
          confirmButtonText: '回滚',
          cancelButtonText: '取消'
        }).then(function () {
          self.rollbackingVersion = toText(versionNo);
          return A.api.formRollback(self.versionFormId, versionNo);
        }).then(function () {
          self.rollbackingVersion = '';
          self.$message.success('已回滚为草稿（' + label + '），请重新发布后生效');
          self.load();
          self.loadVersions();
        }).catch(function (err) {
          self.rollbackingVersion = '';
          /* 取消确认时 err 为 'cancel' / 'close' 字符串；接口失败是带 code/message 的 Error，原样展示后端 msg */
          if (!err || typeof err !== 'object') { return; }
          var message = err.message || '回滚失败';
          self.versionActionError = message;
          self.$message.error({ message: message, duration: 6000, showClose: true });
        });
      }
    },
    template: `
<div class="page">
  <div class="page-toolbar toolbar-row">
    <el-form :inline="true" :model="query" size="small" class="filter-form" @submit.native.prevent>
      <el-form-item label="关键字">
        <el-input v-model="query.keyword" placeholder="表单名称 / 编码" clearable style="width: 220px" @keyup.enter.native="search"></el-input>
      </el-form-item>
      <el-form-item>
        <el-button type="primary" icon="el-icon-search" @click="search">查询</el-button>
        <el-button icon="el-icon-refresh" @click="reset">重置</el-button>
      </el-form-item>
    </el-form>
    <div class="toolbar-actions">
      <el-button type="primary" size="small" icon="el-icon-plus" @click="openCreate">新建表单</el-button>
    </div>
  </div>

  <el-alert v-if="loadError" :title="loadError" type="error" show-icon :closable="false"></el-alert>

  <div class="table-card">
    <el-table v-loading="loading" :data="rows" border stripe class="data-table" empty-text="暂无表单，点击右上角「新建表单」开始设计">
      <el-table-column prop="formName" label="表单名称" min-width="170" show-overflow-tooltip></el-table-column>
      <el-table-column prop="formCode" label="表单编码" width="170" show-overflow-tooltip></el-table-column>
      <el-table-column label="字段数" width="90" align="center">
        <template slot-scope="scope">{{ scope.row.fieldCount === null || scope.row.fieldCount === undefined ? '—' : scope.row.fieldCount }}</template>
      </el-table-column>
      <el-table-column label="版本" width="80" align="center">
        <template slot-scope="scope">v{{ scope.row.versionNo || 1 }}</template>
      </el-table-column>
      <el-table-column label="状态" width="100">
        <template slot-scope="scope">
          <el-tag :type="statusTag(scope.row.status)" size="mini">{{ statusText(scope.row.status) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="更新时间" width="165">
        <template slot-scope="scope">{{ timeText(scope.row.updatedTime) }}</template>
      </el-table-column>
      <el-table-column label="操作" width="190" fixed="right">
        <template slot-scope="scope">
          <el-button type="text" size="mini" @click="openEdit(scope.row)">编辑</el-button>
          <el-button type="text" size="mini" @click="openVersions(scope.row)">版本</el-button>
          <el-button type="text" size="mini" @click="publish(scope.row)">发布</el-button>
          <el-button type="text" size="mini" @click="openPreview(scope.row)">预览</el-button>
        </template>
      </el-table-column>
    </el-table>
    <el-pagination class="pager" background layout="total, sizes, prev, pager, next, jumper"
      :total="total" :current-page="query.pageNum" :page-size="query.pageSize"
      :page-sizes="[10, 20, 50]"
      @current-change="onPageChange" @size-change="onSizeChange"></el-pagination>
  </div>

  <el-dialog :title="dialogTitle" :visible.sync="dialogVisible" width="94%" top="4vh" :close-on-click-modal="false">
    <el-form ref="baseForm" :model="base" :rules="baseRules" label-width="96px" size="small">
      <el-row :gutter="16">
        <el-col :span="6">
          <el-form-item label="表单编码" prop="formCode">
            <el-input v-model="base.formCode" :disabled="dialogMode === 'edit'" placeholder="如 equip_apply"></el-input>
          </el-form-item>
        </el-col>
        <el-col :span="6">
          <el-form-item label="表单名称" prop="formName">
            <el-input v-model="base.formName" maxlength="100" placeholder="如 设备领用申请"></el-input>
          </el-form-item>
        </el-col>
        <el-col :span="6">
          <el-form-item label="栏数 cols">
            <el-select v-model="base.cols" style="width: 100%" @change="onColsChange">
              <el-option v-for="n in colOptions" :key="n" :label="n + ' 栏'" :value="n"></el-option>
            </el-select>
          </el-form-item>
        </el-col>
        <el-col :span="6">
          <el-form-item label="备注">
            <el-input v-model="base.remark" maxlength="255" placeholder="选填"></el-input>
          </el-form-item>
        </el-col>
      </el-row>
    </el-form>

    <div style="display: flex; align-items: center; gap: 8px; margin: 4px 0 8px;">
      <span style="font-weight: 600;">字段列表（{{ fields.length }} 个）</span>
      <span class="dialog-tip" style="flex: 1;">按住字段左侧 <i class="el-icon-rank"></i> 手柄拖动可调整顺序（也可用上移/下移按钮）；fieldKey 必填且唯一；下拉/单选/多选必须有 dictType 或手工选项；占宽按 cols 折算为 24 栅格</span>
      <el-button size="mini" type="primary" icon="el-icon-plus" @click="addField">添加字段</el-button>
    </div>

    <div v-if="fieldErrors.length" style="margin: 0 0 8px; padding: 8px 12px; background: #fef0f0; color: #f56c6c; border-radius: 4px; font-size: 12px; line-height: 1.8;">
      <div v-for="(msg, index) in fieldErrors" :key="index">{{ msg }}</div>
    </div>
    <el-alert v-if="backendError" :title="backendError" type="error" show-icon @close="backendError = ''"></el-alert>

    <el-row :gutter="16">
      <el-col :span="15">
        <div style="max-height: 58vh; overflow: auto; padding-right: 4px;">
          <div v-for="(field, index) in fields" :key="field._id" class="field-card" :class="{ 'field-card--dragging': dragFieldIndex === index, 'field-card--drag-over': dragOverIndex === index && dragFieldIndex !== index && dragFieldIndex >= 0 }" @dragover.prevent="onFieldDragOver(index, $event)" @drop.prevent="onFieldDrop(index, $event)">
            <div style="display: flex; align-items: center; gap: 8px; margin-bottom: 8px;">
              <span class="field-drag-handle" draggable="true" title="按住拖动调整字段顺序" @dragstart="onFieldDragStart(index, $event)" @dragend="onFieldDragEnd"><i class="el-icon-rank"></i></span>
              <span style="font-weight: 600;">#{{ index + 1 }}</span>
              <el-tag size="mini" type="info">{{ widgetLabel(field.widget) }}</el-tag>
              <span class="dialog-tip" style="flex: 1;">{{ field.fieldKey || '未命名字段' }}</span>
              <el-button size="mini" icon="el-icon-top" :disabled="index === 0" @click="moveField(index, -1)"></el-button>
              <el-button size="mini" icon="el-icon-bottom" :disabled="index === fields.length - 1" @click="moveField(index, 1)"></el-button>
              <el-button size="mini" type="danger" icon="el-icon-delete" @click="removeField(index)"></el-button>
            </div>
            <div style="display: flex; flex-wrap: wrap; gap: 8px 12px;">
              <div style="width: 150px;">
                <div class="dialog-tip">fieldKey *</div>
                <el-input v-model="field.fieldKey" size="mini" placeholder="如 leaveType"></el-input>
              </div>
              <div style="width: 170px;">
                <div class="dialog-tip">显示名称 label</div>
                <el-input v-model="field.label" size="mini" placeholder="如 请假类型"></el-input>
              </div>
              <div style="width: 140px;">
                <div class="dialog-tip">控件 widget</div>
                <el-select v-model="field.widget" size="mini" style="width: 100%" @change="onWidgetChange(field)">
                  <el-option v-for="w in widgetOptions" :key="w" :label="widgetLabel(w)" :value="w"></el-option>
                </el-select>
              </div>
              <div style="width: 170px;">
                <div class="dialog-tip">占宽 span（1-{{ base.cols }}）</div>
                <el-select v-model="field.spanUnit" size="mini" style="width: 100%">
                  <el-option v-for="opt in spanOptions" :key="opt.value" :label="opt.label" :value="opt.value"></el-option>
                </el-select>
              </div>
              <div style="width: 170px;">
                <div class="dialog-tip">占位提示 placeholder</div>
                <el-input v-model="field.placeholder" size="mini" placeholder="选填"></el-input>
              </div>
              <div style="width: 90px;">
                <div class="dialog-tip">必填 required</div>
                <el-switch v-model="field.required"></el-switch>
              </div>
            </div>
            <div v-if="isChoiceWidget(field.widget)" style="margin-top: 8px; padding-top: 8px; border-top: 1px dashed #e4e7ed;">
              <div style="display: flex; gap: 12px; align-items: flex-start; flex-wrap: wrap;">
                <div style="width: 190px;">
                  <div class="dialog-tip">字典类型 dictType（优先）</div>
                  <el-input v-model="field.dictType" size="mini" placeholder="如 leave_type"></el-input>
                </div>
                <div style="flex: 1; min-width: 260px;">
                  <div class="dialog-tip">手工选项 options（无字典时使用）</div>
                  <div v-for="(option, optionIndex) in field.options" :key="optionIndex" style="display: flex; gap: 6px; margin-bottom: 4px;">
                    <el-input v-model="option.value" size="mini" placeholder="值" style="width: 120px;"></el-input>
                    <el-input v-model="option.label" size="mini" placeholder="显示名" style="width: 140px;"></el-input>
                    <el-button size="mini" type="text" style="color: #f56c6c;" @click="removeOption(field, optionIndex)">删除</el-button>
                  </div>
                  <el-button size="mini" icon="el-icon-plus" @click="addOption(field)">添加选项</el-button>
                </div>
              </div>
              <div class="dialog-tip" style="margin-top: 4px;">字典与选项至少填一项，否则保存校验不通过；运行时字典优先于手工选项。</div>
            </div>
            <div v-if="isNumericWidget(field.widget)" style="display: flex; gap: 12px; margin-top: 8px; flex-wrap: wrap;">
              <div style="width: 120px;">
                <div class="dialog-tip">最小值 min</div>
                <el-input v-model="field.min" size="mini" placeholder="选填"></el-input>
              </div>
              <div style="width: 120px;">
                <div class="dialog-tip">最大值 max</div>
                <el-input v-model="field.max" size="mini" placeholder="选填"></el-input>
              </div>
              <div style="width: 140px;">
                <div class="dialog-tip">小数位 precision</div>
                <el-input v-model="field.precision" size="mini" placeholder="如 1"></el-input>
              </div>
            </div>
            <div v-if="isTextualWidget(field.widget)" style="display: flex; gap: 12px; margin-top: 8px; flex-wrap: wrap;">
              <div style="width: 150px;">
                <div class="dialog-tip">最大长度 maxLength</div>
                <el-input v-model="field.maxLength" size="mini" placeholder="选填"></el-input>
              </div>
              <div style="width: 260px;">
                <div class="dialog-tip">正则 pattern</div>
                <el-input v-model="field.pattern" size="mini" placeholder="选填，如 ^[A-Za-z]+"></el-input>
              </div>
            </div>
          </div>
          <div v-if="!fields.length" style="padding: 28px; text-align: center; color: #909399; border: 1px dashed #dcdfe6; border-radius: 4px;">
            还没有字段，点击右上角「添加字段」开始设计
          </div>
        </div>
      </el-col>
      <el-col :span="9">
        <div style="border: 1px solid #ebeef5; border-radius: 4px; padding: 12px; background: #fff; max-height: 58vh; overflow: auto;">
          <div style="display: flex; align-items: center; margin-bottom: 8px;">
            <b>员工填写预览（只读）</b>
            <span class="dialog-tip" style="margin-left: 8px;">cols {{ base.cols }} · {{ fields.length }} 个字段</span>
          </div>
          <form-preview :schema="liveSchema"></form-preview>
          <div class="dialog-tip" style="margin-top: 8px;">预览为真实 Element UI 渲染，用于核对控件与布局；字段值不可编辑。</div>
        </div>
      </el-col>
    </el-row>

    <span slot="footer">
      <el-button @click="dialogVisible = false">取消</el-button>
      <el-button type="primary" :loading="saving" @click="submit">保存</el-button>
    </span>
  </el-dialog>

  <el-dialog :title="'表单预览 · ' + previewTitle" :visible.sync="previewVisible" width="760px" top="6vh">
    <div class="dialog-tip" style="margin-bottom: 10px;">{{ previewMeta }}</div>
    <form-preview :schema="previewSchema"></form-preview>
    <span slot="footer">
      <el-button type="primary" @click="previewVisible = false">关闭</el-button>
    </span>
  </el-dialog>

  <el-dialog :title="versionDialogTitle" :visible.sync="versionVisible" width="960px" top="6vh"
    :close-on-click-modal="false" append-to-body>
    <div class="dialog-tip" style="margin-bottom: 10px;">
      每次发布生成一个不可修改的版本快照；回滚会把所选版本内容覆盖为当前草稿（需重新发布才生效），当前版本无需回滚。
    </div>
    <el-alert v-if="versionActionError" :title="versionActionError" type="error" show-icon
      @close="versionActionError = ''" class="page-alert"></el-alert>
    <el-alert v-if="versionError" :title="versionError" type="error" show-icon :closable="false" class="page-alert"></el-alert>
    <div v-loading="versionLoading" class="version-table-wrap">
      <el-empty v-if="!versionLoading && !versionRows.length" description="暂无版本记录，发布表单后会自动生成版本快照"></el-empty>
      <el-table v-else :data="versionRows" border stripe size="small" class="data-table" empty-text="暂无版本记录">
        <el-table-column label="版本号" width="90" align="center">
          <template slot-scope="scope"><span class="version-no">{{ versionNoText(scope.row) }}</span></template>
        </el-table-column>
        <el-table-column label="发布时间" width="170">
          <template slot-scope="scope">{{ fmtTime(scope.row.publishTime) }}</template>
        </el-table-column>
        <el-table-column label="发布人" width="130" show-overflow-tooltip>
          <template slot-scope="scope">{{ publisherText(scope.row) }}</template>
        </el-table-column>
        <el-table-column label="备注" min-width="180" show-overflow-tooltip>
          <template slot-scope="scope">{{ remarkText(scope.row) }}</template>
        </el-table-column>
        <el-table-column label="状态" width="100" align="center">
          <template slot-scope="scope">
            <el-tag v-if="isCurrentVersion(scope.row)" type="success" size="mini">当前版本</el-tag>
            <el-tag v-else type="info" size="mini">历史</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="200" align="center">
          <template slot-scope="scope">
            <el-button type="text" size="mini" @click="viewVersion(scope.row)">查看</el-button>
            <el-button type="text" size="mini" @click="openCompare(scope.row)">对比</el-button>
            <el-button type="text" size="mini" :loading="isRollingBack(scope.row)"
              :disabled="isCurrentVersion(scope.row) || (!!rollbackingVersion && !isRollingBack(scope.row))"
              :title="isCurrentVersion(scope.row) ? '当前版本无需回滚' : '把该版本内容覆盖为当前草稿'"
              @click="rollbackVersion(scope.row)">回滚</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>
    <span slot="footer">
      <el-button icon="el-icon-refresh" @click="loadVersions">刷新</el-button>
      <el-button type="primary" @click="versionVisible = false">关闭</el-button>
    </span>
  </el-dialog>

  <el-dialog :title="versionDetailTitle" :visible.sync="versionDetailVisible" width="760px" top="6vh"
    :close-on-click-modal="false" append-to-body>
    <div v-loading="versionDetailLoading" class="version-detail-wrap">
      <el-alert v-if="versionDetailError" :title="versionDetailError" type="error" show-icon :closable="false" class="page-alert"></el-alert>
      <template v-if="versionDetail && versionDetail.versionNo !== undefined && versionDetail.versionNo !== null">
        <div class="version-meta">
          <div class="version-meta-item"><span class="version-meta-label">版本号</span><span class="version-meta-value">{{ versionNoText(versionDetail) }}</span></div>
          <div class="version-meta-item"><span class="version-meta-label">表单名称</span><span class="version-meta-value">{{ versionDetail.formName || '—' }}</span></div>
          <div class="version-meta-item"><span class="version-meta-label">发布人</span><span class="version-meta-value">{{ publisherText(versionDetail) }}</span></div>
          <div class="version-meta-item"><span class="version-meta-label">发布时间</span><span class="version-meta-value">{{ fmtTime(versionDetail.publishTime) }}</span></div>
          <div class="version-meta-item version-meta-wide"><span class="version-meta-label">备注</span><span class="version-meta-value">{{ remarkText(versionDetail) }}</span></div>
        </div>
        <div class="dialog-tip version-json-tip">历史版本只读快照（schemaJson 已格式化，可滚动查看，不可编辑）。</div>
        <pre class="version-json-pre">{{ versionDetailJson }}</pre>
      </template>
      <el-empty v-else-if="!versionDetailLoading && !versionDetailError" description="暂无版本定义"></el-empty>
    </div>
    <span slot="footer"><el-button type="primary" @click="versionDetailVisible = false">关闭</el-button></span>
  </el-dialog>

  <el-dialog :title="compareDialogTitle" :visible.sync="compareVisible" width="880px" top="5vh"
    :close-on-click-modal="false" append-to-body @closed="resetCompare">
    <div class="version-compare-bar">
      <span class="version-compare-label">起始版本 from</span>
      <el-select v-model="compareFrom" size="small" class="version-compare-select" @change="runCompare">
        <el-option v-for="item in versionOptions" :key="'from-' + item.value" :label="item.label" :value="item.value"></el-option>
      </el-select>
      <span class="version-compare-arrow">→</span>
      <span class="version-compare-label">目标版本 to</span>
      <el-select v-model="compareTo" size="small" class="version-compare-select" @change="runCompare">
        <el-option v-for="item in versionOptions" :key="'to-' + item.value" :label="item.label" :value="item.value"></el-option>
      </el-select>
      <el-button size="mini" icon="el-icon-refresh" :loading="compareLoading" @click="runCompare">重新对比</el-button>
    </div>
    <div class="dialog-tip" style="margin-bottom: 8px;">变更 = 从起始版本（from）到目标版本（to）发生的变化；默认对比当前版本，可分别切换 from / to。</div>
    <el-alert v-if="compareError" :title="compareError" type="error" show-icon :closable="false" class="page-alert"></el-alert>
    <div v-loading="compareLoading" class="version-compare-wrap">
      <template v-if="compareData">
        <div v-if="compareEmpty" class="version-compare-empty">
          <i class="el-icon-circle-check"></i>
          <p class="version-compare-empty-title">两个版本定义完全一致</p>
          <p class="page-sub">{{ compareVersionText }} 的字段与元数据均无差异</p>
        </div>
        <template v-else>
          <div class="version-compare-summary">
            <span class="version-compare-range">{{ compareVersionText }}</span>
            <span>共 {{ compareCount }} 项差异：字段 {{ compareData.fieldChanges.length }}、元数据 {{ compareData.metaChanges.length }}</span>
          </div>
          <div class="version-diff-section">
            <h4 class="version-diff-title">字段变化（{{ compareData.fieldChanges.length }}）</h4>
            <div v-if="!compareData.fieldChanges.length" class="dialog-tip">无字段变化</div>
            <div v-for="(item, index) in compareData.fieldChanges" :key="'field-' + index" class="version-diff-item">
              <div class="version-diff-head">
                <el-tag size="mini" :type="changeTag(item.changeType)">{{ changeText(item.changeType) }}</el-tag>
                <span class="version-diff-name">{{ item.label || '（未命名字段）' }}</span>
                <span class="version-diff-code">{{ item.fieldKey || '—' }}</span>
              </div>
              <div v-if="item.fields && item.fields.length" class="version-diff-fields">
                <div v-for="(field, fieldIndex) in item.fields" :key="'field-change-' + fieldIndex" class="version-diff-row">
                  <span class="version-diff-field">{{ fieldLabel(field) }}</span>
                  <span class="version-diff-from">{{ diffValue(field.from) }}</span>
                  <span class="version-diff-arrow">→</span>
                  <span class="version-diff-to">{{ diffValue(field.to) }}</span>
                </div>
              </div>
              <div v-else class="dialog-tip">无字段属性变化</div>
            </div>
          </div>
          <div class="version-diff-section">
            <h4 class="version-diff-title">元数据变化（{{ compareData.metaChanges.length }}）</h4>
            <div v-if="!compareData.metaChanges.length" class="dialog-tip">无元数据变化</div>
            <div v-else class="version-diff-item">
              <div v-for="(item, index) in compareData.metaChanges" :key="'meta-' + index" class="version-diff-row version-diff-row-other">
                <span class="version-diff-field">{{ fieldLabel(item) }}</span>
                <span class="version-diff-from">{{ diffValue(item.from) }}</span>
                <span class="version-diff-arrow">→</span>
                <span class="version-diff-to">{{ diffValue(item.to) }}</span>
              </div>
            </div>
          </div>
        </template>
      </template>
      <el-empty v-else-if="!compareLoading && !compareError" description="请选择 from 与 to 版本进行对比"></el-empty>
    </div>
    <span slot="footer"><el-button type="primary" @click="compareVisible = false">关闭</el-button></span>
  </el-dialog>
</div>
`
  });
})(window.APP);
