/* 审批中心 · 模板管理 #/template（FE-02）
 * 流程模型列表 + 新建/编辑/发布/停用；流程定义先用 JSON 文本域（PLAN 5.2 DSL），提交前 JSON.parse 预校验。
 * 接口：GET/POST/PUT /api/v1/flows、POST /api/v1/flows/{id}/publish|disable、GET /api/v1/forms、GET /api/v1/dicts/flow_category
 *       版本管理：GET /api/v1/flows/{id}/versions、GET .../versions/{versionNo}、
 *       GET .../versions/compare?from=&to=、POST .../versions/{versionNo}/rollback
 */
window.APP = window.APP || {};
(function (A) {
  'use strict';

  var STATUS = {
    0: { text: '草稿', tag: 'info' },
    1: { text: '已发布', tag: 'success' },
    2: { text: '已停用', tag: 'danger' }
  };

  /* JSON 预校验：返回空串表示合法，否则返回带行号的可读错误 */
  function jsonErrorText(text, label) {
    var name = label || 'JSON';
    var raw = (text === null || text === undefined) ? '' : String(text);
    if (!raw.trim()) { return name + '不能为空'; }
    try {
      JSON.parse(raw);
      return '';
    } catch (e) {
      var message = (e && e.message) ? e.message : '解析失败';
      var match = /position\s+(\d+)/i.exec(message);
      if (!match) { match = /at\s+(\d+)/i.exec(message); }
      if (!match) { return name + ' 格式错误：' + message; }
      var position = parseInt(match[1], 10);
      if (isNaN(position) || position < 0) { return name + ' 格式错误：' + message; }
      var before = raw.slice(0, position);
      var line = before.split('\n').length;
      var column = before.length - before.lastIndexOf('\n');
      return name + ' 格式错误：' + message + '（约第 ' + line + ' 行第 ' + column + ' 列）';
    }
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

  window.Vue.component('template-page', {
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
        query: { pageNum: 1, pageSize: 10, keyword: '', status: '' },
        statusOptions: [
          { value: '', label: '全部状态' },
          { value: '0', label: '草稿' },
          { value: '1', label: '已发布' },
          { value: '2', label: '已停用' }
        ],
        formOptions: [],
        formOptionError: '',
        categoryOptions: [],
        dialogVisible: false,
        dialogMode: 'create',
        /* 画布视图 / JSON 视图（需求 7）：默认画布，保存时序列化回 nodeJson */
        editorTab: 'canvas',
        backendError: '',
        saving: false,
        currentId: '',
        jsonError: '',
        flowForm: {
          flowCode: '',
          flowName: '',
          category: '',
          formCode: '',
          allowWithdraw: true,
          remark: '',
          nodeJson: ''
        },
        rules: {
          flowCode: [
            { required: true, message: '请输入流程编码', trigger: 'blur' },
            { pattern: /^[A-Za-z][A-Za-z0-9_]{1,49}$/, message: '字母开头，2-50 位字母/数字/下划线', trigger: 'blur' }
          ],
          flowName: [
            { required: true, message: '请输入流程名称', trigger: 'blur' },
            { max: 100, message: '流程名称不超过 100 字', trigger: 'blur' }
          ],
          formCode: [{ required: true, message: '请选择绑定表单', trigger: 'change' }],
          nodeJson: [{ required: true, message: '请填写流程定义 JSON', trigger: 'blur' }]
        },
        /* ---------- 版本管理（FR-FLOW-05）：版本列表 / 查看 / 对比 / 回滚 ---------- */
        versionVisible: false,
        versionLoading: false,
        versionError: '',
        versionActionError: '',
        versionRows: [],
        versionFlowId: '',
        versionFlowName: '',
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
        return this.dialogMode === 'edit' ? '编辑流程模型' : '新建流程模型';
      },
      dialogWidth: function () {
        return this.editorTab === 'canvas' ? '92%' : '760px';
      },
      versionDialogTitle: function () {
        return '版本管理' + (this.versionFlowName ? ' · ' + this.versionFlowName : '');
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
        return '版本差异对比' + (this.versionFlowName ? ' · ' + this.versionFlowName : '');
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
        return data.nodeChanges.length === 0 && data.edgeChanges.length === 0 && data.otherChanges.length === 0;
      },
      compareCount: function () {
        var data = this.compareData;
        if (!data) { return 0; }
        return data.nodeChanges.length + data.edgeChanges.length + data.otherChanges.length;
      }
    },
    created: function () {
      this.load();
      this.loadFormOptions();
      this.loadCategories();
    },
    methods: {
      statusText: function (status) {
        return (STATUS[Number(status)] || STATUS[0]).text;
      },
      statusTag: function (status) {
        return (STATUS[Number(status)] || STATUS[0]).tag;
      },
      load: function () {
        var self = this;
        this.loading = true;
        this.loadError = '';
        var params = { pageNum: this.query.pageNum, pageSize: this.query.pageSize };
        if (this.query.keyword && this.query.keyword.trim()) { params.keyword = this.query.keyword.trim(); }
        if (this.query.status !== '') { params.status = this.query.status; }
        A.api.flowList(params).then(function (page) {
          self.rows = (page && page.list) || [];
          self.total = (page && page.total) || 0;
        }).catch(function (err) {
          self.rows = [];
          self.total = 0;
          self.loadError = '流程模型加载失败：' + ((err && err.message) || '接口暂不可用（后端 BE-06 未就绪）');
        }).then(function () {
          self.loading = false;
        });
      },
      loadFormOptions: function () {
        var self = this;
        this.formOptionError = '';
        A.api.formList({ pageNum: 1, pageSize: 100 }).then(function (page) {
          var list = (page && page.list) || [];
          self.formOptions = list.filter(function (form) { return Number(form.status) === 1; });
          if (!self.formOptions.length) {
            self.formOptionError = '暂无可绑定的已发布表单：请点「+ 新建表单」创建并发布后，回来点「刷新」再选择';
          }
        }).catch(function (err) {
          self.formOptions = [];
          self.formOptionError = '已发布表单加载失败：' + ((err && err.message) || '接口暂不可用');
        });
      },
      /* 走查修复：绑定表单下拉为空或想新建表单时，新标签打开 #/form（保留当前弹窗已填内容） */
      openFormPage: function () {
        var url = window.location.pathname + window.location.search + '#/form';
        var win = window.open(url, '_blank');
        if (!win) {
          this.$message.warning('浏览器拦截了新标签页，请手动打开 #/form');
          return;
        }
        this.$message.info('已在新标签打开「表单管理」：请先创建并发布表单，再回来点「刷新」绑定');
      },
      loadCategories: function () {
        var self = this;
        A.api.dicts('flow_category').then(function (list) {
          self.categoryOptions = (list || []).map(function (item) {
            return { value: item.dictCode, label: item.dictLabel };
          });
        }).catch(function () {
          self.categoryOptions = [];
        });
      },
      search: function () {
        this.query.pageNum = 1;
        this.load();
      },
      reset: function () {
        this.query.pageNum = 1;
        this.query.keyword = '';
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
          if (self.$refs.flowForm) { self.$refs.flowForm.clearValidate(); }
        });
      },
      /* ---------- 画布视图 / JSON 视图切换（需求 7） ---------- */
      tabClass: function (tab) {
        return this.editorTab === tab ? 'fd-tab is-active' : 'fd-tab';
      },
      switchTab: function (tab) {
        if (tab === this.editorTab) { return; }
        if (tab === 'json') {
          this.pullFromDesigner();
        } else {
          var error = this.checkJsonText();
          if (error && (this.flowForm.nodeJson || '').trim()) {
            this.jsonError = error + '（请先在 JSON 视图修正后再切到画布）';
            this.$message.warning('流程定义 JSON 不合法，未切换到画布视图');
            return;
          }
          this.jsonError = '';
        }
        this.editorTab = tab;
      },
      pullFromDesigner: function () {
        var designer = this.$refs.designer;
        if (designer && designer.getJson) {
          this.flowForm.nodeJson = JSON.stringify(designer.getJson(), null, 2);
        }
      },
      canvasErrors: function () {
        var designer = this.$refs.designer;
        if (!designer || !designer.validate) { return []; }
        var result = designer.validate();
        return (result && result.errors) ? result.errors : [];
      },
      openCreate: function () {
        this.dialogMode = 'create';
        this.currentId = '';
        this.jsonError = '';
        this.actionError = '';
        this.backendError = '';
        this.editorTab = 'canvas';
        this.flowForm = {
          flowCode: '',
          flowName: '',
          category: '',
          formCode: '',
          allowWithdraw: true,
          remark: '',
          nodeJson: ''
        };
        this.dialogVisible = true;
        this.clearValidate();
      },
      openEdit: function (row) {
        var self = this;
        this.dialogMode = 'edit';
        this.currentId = row.id;
        this.jsonError = '';
        this.actionError = '';
        this.backendError = '';
        this.editorTab = 'canvas';
        A.api.flowDetail(row.id).then(function (data) {
          var detail = data || {};
          var allow = detail.allowWithdraw === undefined ? row.allowWithdraw : detail.allowWithdraw;
          self.flowForm = {
            flowCode: detail.flowCode || row.flowCode || '',
            flowName: detail.flowName || row.flowName || '',
            category: detail.category || '',
            formCode: detail.formCode || row.formCode || '',
            allowWithdraw: Number(allow) !== 0,
            remark: detail.remark || '',
            nodeJson: detail.nodeJson || ''
          };
          self.dialogVisible = true;
          self.clearValidate();
        }).catch(function (err) {
          self.actionError = '流程详情加载失败：' + ((err && err.message) || '接口暂不可用');
        });
      },
      checkJsonText: function () {
        return jsonErrorText(this.flowForm.nodeJson, '流程定义 JSON');
      },
      checkJson: function () {
        if (this.editorTab === 'canvas') {
          var errors = this.canvasErrors();
          if (errors.length) {
            this.jsonError = '画布校验未通过：' + errors[0].text;
            this.$message.error('画布校验未通过：' + errors[0].text);
            return;
          }
          this.jsonError = '';
          this.$message.success('画布基本校验通过（发布期仍以 61008 为准）');
          return;
        }
        this.jsonError = this.checkJsonText();
        if (!this.jsonError) { this.$message.success('JSON 格式正确'); }
      },
      formatJson: function () {
        if (this.editorTab === 'canvas') {
          this.pullFromDesigner();
          this.jsonError = '';
          this.$message.success('已把画布序列化为 node_json（PLAN 5.2）');
          return;
        }
        var error = this.checkJsonText();
        if (error) {
          this.jsonError = error;
          return;
        }
        try {
          this.flowForm.nodeJson = JSON.stringify(JSON.parse(this.flowForm.nodeJson), null, 2);
          this.jsonError = '';
        } catch (e) {
          this.jsonError = '格式化失败：' + ((e && e.message) || e);
        }
      },
      submit: function () {
        var self = this;
        if (!this.$refs.flowForm) { return; }
        this.$refs.flowForm.validate(function (valid) {
          if (!valid) { return; }
          /* 需求 6：画布视图先做前端基本检查（唯一 start / 至少一个 end / 无孤立节点 / condition 必须有默认边），
           * 不通过则阻止提交并高亮问题节点；最终以后端 61008 为准。 */
          if (self.editorTab === 'canvas') {
            self.pullFromDesigner();
            var canvasErrors = self.canvasErrors();
            if (canvasErrors.length) {
              self.jsonError = '画布校验未通过：' + canvasErrors[0].text +
                (canvasErrors.length > 1 ? '（共 ' + canvasErrors.length + ' 项，问题节点已高亮）' : '（问题节点已高亮）');
              self.$message.warning('流程画布校验未通过，未提交请求');
              return;
            }
          }
          var jsonError = self.checkJsonText();
          if (jsonError) {
            self.jsonError = jsonError;
            self.$message.warning('流程定义 JSON 不合法，未提交请求');
            return;
          }
          var payload = {
            flowName: (self.flowForm.flowName || '').trim(),
            category: (self.flowForm.category || '').trim(),
            formCode: self.flowForm.formCode,
            nodeJson: self.flowForm.nodeJson,
            allowWithdraw: self.flowForm.allowWithdraw ? 1 : 0,
            remark: (self.flowForm.remark || '').trim()
          };
          var request;
          if (self.dialogMode === 'edit') {
            request = A.api.flowUpdate(self.currentId, payload);
          } else {
            payload.flowCode = (self.flowForm.flowCode || '').trim();
            request = A.api.flowCreate(payload);
          }
          self.saving = true;
          request.then(function () {
            self.$message.success(self.dialogMode === 'edit' ? '保存成功' : '新建成功');
            self.dialogVisible = false;
            self.load();
          }).catch(function (err) {
            /* 错误提示由 js/api.js 统一处理（含 40900 编码重复）；此处保留后端原始 msg */
            self.backendError = (err && err.message) ? err.message : '保存失败';
          }).then(function () {
            self.saving = false;
          });
        });
      },
      publish: function (row) {
        var self = this;
        this.actionError = '';
        this.$confirm('发布后该流程将出现在「可发起流程」中，确定发布「' + (row.flowName || row.flowCode) + '」吗？', '发布流程', {
          type: 'warning',
          confirmButtonText: '发布',
          cancelButtonText: '取消'
        }).then(function () {
          return A.api.flowPublish(row.id);
        }).then(function () {
          self.$message.success('发布成功');
          self.load();
        }).catch(function (err) {
          if (err && err.message) {
            /* 需求 6：以发布期 61008 为准，把后端返回的 msg 原样展示 */
            self.backendError = err.message;
            self.$message.error({ message: err.message, duration: 6000, showClose: true });
          }
        });
      },
      disable: function (row) {
        var self = this;
        this.actionError = '';
        this.$confirm('停用后该流程将不再出现在「可发起流程」中，已发起的实例不受影响，确定停用吗？', '停用流程', {
          type: 'warning',
          confirmButtonText: '停用',
          cancelButtonText: '取消'
        }).then(function () {
          return A.api.flowDisable(row.id);
        }).then(function () {
          self.$message.success('已停用');
          self.load();
        }).catch(function (err) {
          if (err && err.message) {
            self.backendError = err.message;
            self.actionError = '流程停用失败：' + err.message;
            self.$message.error({ message: err.message, duration: 6000, showClose: true });
          }
        });
      },
      /* ---------- 版本管理（FR-FLOW-05）：版本列表 / 查看定义 / 差异对比 / 回滚为草稿 ---------- */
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
      edgeTitle: function (item) {
        var data = item || {};
        return (trimText(data.from) || '—') + ' → ' + (trimText(data.to) || '—');
      },
      edgeTypeText: function (item) {
        var data = item || {};
        var fromType = trimText(data.fromEdgeType);
        var toType = trimText(data.toEdgeType);
        if (fromType || toType) { return '类型 ' + (fromType || '—') + ' → ' + (toType || '—'); }
        var type = trimText(data.edgeType);
        return type ? ('类型 ' + type) : '';
      },
      isRollingBack: function (row) {
        return !!this.rollbackingVersion && this.rollbackingVersion === toText(row && row.versionNo);
      },
      openVersions: function (row) {
        this.versionFlowId = (row && row.id !== undefined && row.id !== null) ? row.id : '';
        this.versionFlowName = trimText(row && row.flowName) || trimText(row && row.flowCode);
        this.versionRows = [];
        this.versionError = '';
        this.versionActionError = '';
        this.rollbackingVersion = '';
        this.versionVisible = true;
        this.loadVersions();
      },
      loadVersions: function () {
        var self = this;
        var flowId = this.versionFlowId;
        var seq = ++this.versionSeq;
        this.versionError = '';
        if (flowId === '' || flowId === null) {
          this.versionRows = [];
          this.versionError = '缺少流程 id，无法加载版本记录';
          return;
        }
        this.versionLoading = true;
        A.api.flowVersions(flowId).then(function (list) {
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
            this.versionFlowId === '' || this.versionFlowId === null) {
          this.versionDetailError = '缺少流程 id 或版本号，无法查看版本定义';
          this.versionDetailLoading = false;
          return;
        }
        A.api.flowVersionDetail(this.versionFlowId, versionNo).then(function (detail) {
          var data = detail || {};
          self.versionDetail = data;
          var raw = data.nodeJson;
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
              /* nodeJson 非法 JSON 时保留原始文本，仍可只读查看 */
            }
          } else {
            text = '（该版本没有 nodeJson 内容）';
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
        if (this.versionFlowId === '' || this.versionFlowId === null) {
          this.compareError = '缺少流程 id，无法对比版本';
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
        if (this.versionFlowId === '' || this.versionFlowId === null) {
          this.compareError = '缺少流程 id，无法对比版本';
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
        A.api.flowVersionCompare(this.versionFlowId, this.compareFrom, this.compareTo).then(function (data) {
          if (seq !== self.compareSeq) { return; }
          var result = data || {};
          self.compareData = {
            fromVersion: result.fromVersion,
            toVersion: result.toVersion,
            nodeChanges: isArray(result.nodeChanges) ? result.nodeChanges : [],
            edgeChanges: isArray(result.edgeChanges) ? result.edgeChanges : [],
            otherChanges: isArray(result.otherChanges) ? result.otherChanges : []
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
          return A.api.flowRollback(self.versionFlowId, versionNo);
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
        <el-input v-model="query.keyword" placeholder="流程名称 / 编码" clearable style="width: 220px" @keyup.enter.native="search"></el-input>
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
      <el-button type="primary" size="small" icon="el-icon-plus" @click="openCreate">新建流程模型</el-button>
    </div>
  </div>

  <el-alert v-if="backendError" :title="backendError" type="error" show-icon @close="backendError = ''"></el-alert>
  <el-alert v-if="actionError" :title="actionError" type="error" show-icon @close="actionError = ''"></el-alert>
  <el-alert v-if="loadError" :title="loadError" type="error" show-icon :closable="false"></el-alert>

  <div class="table-card">
    <el-table v-loading="loading" :data="rows" border stripe class="data-table" empty-text="暂无流程模型">
      <el-table-column prop="flowName" label="流程名称" min-width="170" show-overflow-tooltip></el-table-column>
      <el-table-column prop="flowCode" label="流程编码" width="150" show-overflow-tooltip></el-table-column>
      <el-table-column prop="category" label="分类" width="100">
        <template slot-scope="scope">{{ scope.row.category || '—' }}</template>
      </el-table-column>
      <el-table-column label="绑定表单" min-width="180" show-overflow-tooltip>
        <template slot-scope="scope">
          <span>{{ scope.row.formName || '—' }}</span>
          <span class="text-muted" v-if="scope.row.formCode">（{{ scope.row.formCode }}）</span>
        </template>
      </el-table-column>
      <el-table-column label="版本" width="80" align="center">
        <template slot-scope="scope">v{{ scope.row.versionNo || 1 }}</template>
      </el-table-column>
      <el-table-column label="状态" width="100">
        <template slot-scope="scope">
          <el-tag :type="statusTag(scope.row.status)" size="mini">{{ statusText(scope.row.status) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="updatedTime" label="更新时间" width="165"></el-table-column>
      <el-table-column label="操作" width="180" fixed="right">
        <template slot-scope="scope">
          <el-button type="text" size="mini" @click="openEdit(scope.row)">编辑</el-button>
          <el-button type="text" size="mini" @click="openVersions(scope.row)">版本</el-button>
          <el-button v-if="Number(scope.row.status) !== 1" type="text" size="mini" @click="publish(scope.row)">发布</el-button>
          <el-button v-else type="text" size="mini" class="text-danger" @click="disable(scope.row)">停用</el-button>
        </template>
      </el-table-column>
    </el-table>
    <el-pagination class="pager" background layout="total, sizes, prev, pager, next, jumper"
      :total="total" :current-page="query.pageNum" :page-size="query.pageSize"
      :page-sizes="[10, 20, 50]"
      @current-change="onPageChange" @size-change="onSizeChange"></el-pagination>
  </div>

  <el-dialog :title="dialogTitle" :visible.sync="dialogVisible" :width="dialogWidth" :close-on-click-modal="false">
    <el-form ref="flowForm" :model="flowForm" :rules="rules" label-width="100px" size="small">
      <el-row :gutter="16">
        <el-col :span="12">
          <el-form-item label="流程编码" prop="flowCode">
            <el-input v-model="flowForm.flowCode" :disabled="dialogMode === 'edit'" placeholder="如 leave_flow"></el-input>
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="流程名称" prop="flowName">
            <el-input v-model="flowForm.flowName" placeholder="如 请假审批"></el-input>
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="分类">
            <el-select v-model="flowForm.category" filterable allow-create default-first-option clearable placeholder="如 人事" style="width: 100%">
              <el-option v-for="item in categoryOptions" :key="item.value" :label="item.label" :value="item.value"></el-option>
            </el-select>
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="绑定表单" prop="formCode">
            <div style="display: flex; gap: 8px; align-items: center;">
              <el-select v-model="flowForm.formCode" filterable placeholder="选择已发布表单" style="flex: 1;">
                <el-option v-for="form in formOptions" :key="form.formCode" :label="form.formName + '（' + form.formCode + '）'" :value="form.formCode"></el-option>
              </el-select>
              <el-button size="mini" icon="el-icon-refresh" @click="loadFormOptions">刷新</el-button>
              <el-button size="mini" type="text" @click="openFormPage">+ 新建表单</el-button>
            </div>
            <div class="dialog-tip">没有合适的表单？点「+ 新建表单」去「表单管理」创建并发布，再回来绑定（可点「刷新」重新加载下拉）。</div>
            <div v-if="formOptionError" class="json-error">{{ formOptionError }}</div>
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="允许撤回">
            <el-switch v-model="flowForm.allowWithdraw"></el-switch>
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="备注">
            <el-input v-model="flowForm.remark" maxlength="255" placeholder="选填"></el-input>
          </el-form-item>
        </el-col>
        <el-col :span="24">
          <el-form-item label="流程定义" prop="nodeJson">
            <div class="fd-tabs">
              <span :class="tabClass('canvas')" @click="switchTab('canvas')">画布视图</span>
              <span :class="tabClass('json')" @click="switchTab('json')">JSON 视图</span>
              <span class="dialog-tip">节点 DSL（PLAN §5.2 startNode / nodes / edges）；画布编辑实时序列化回 nodeJson；回调节点：步骤完成后自动发起 HTTP 请求，不阻塞流程</span>
            </div>
            <flow-designer v-if="editorTab === 'canvas'" ref="designer" v-model="flowForm.nodeJson"
              :flow-code="flowForm.flowCode" :form-code="flowForm.formCode"></flow-designer>
            <div v-else>
              <div class="json-toolbar">
                <span class="dialog-tip">JSON 文本编辑；提交前先做 JSON.parse 预校验，非法时不发请求</span>
                <span>
                  <el-button size="mini" @click="formatJson">格式化</el-button>
                  <el-button size="mini" @click="checkJson">校验 JSON</el-button>
                </span>
              </div>
              <el-input type="textarea" v-model="flowForm.nodeJson" :rows="16" class="json-textarea"
                placeholder='{"flowCode":"leave_flow","startNode":"n_start","nodes":[],"edges":[]}'
                @input="jsonError = ''"></el-input>
            </div>
            <div v-if="jsonError" class="json-error">{{ jsonError }}</div>
          </el-form-item>
        </el-col>
      </el-row>
    </el-form>
    <span slot="footer">
      <el-button @click="dialogVisible = false">取消</el-button>
      <el-button type="primary" :loading="saving" @click="submit">保存</el-button>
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
      <el-empty v-if="!versionLoading && !versionRows.length" description="暂无版本记录，发布流程后会自动生成版本快照"></el-empty>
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
          <div class="version-meta-item"><span class="version-meta-label">流程名称</span><span class="version-meta-value">{{ versionDetail.flowName || '—' }}</span></div>
          <div class="version-meta-item"><span class="version-meta-label">分类</span><span class="version-meta-value">{{ versionDetail.category || '—' }}</span></div>
          <div class="version-meta-item"><span class="version-meta-label">绑定表单</span><span class="version-meta-value">{{ versionDetail.formCode || '—' }}</span></div>
          <div class="version-meta-item"><span class="version-meta-label">发布人</span><span class="version-meta-value">{{ publisherText(versionDetail) }}</span></div>
          <div class="version-meta-item"><span class="version-meta-label">发布时间</span><span class="version-meta-value">{{ fmtTime(versionDetail.publishTime) }}</span></div>
          <div class="version-meta-item version-meta-wide"><span class="version-meta-label">备注</span><span class="version-meta-value">{{ remarkText(versionDetail) }}</span></div>
        </div>
        <div class="dialog-tip version-json-tip">历史版本只读快照（nodeJson 已格式化，可滚动查看，不可编辑）。</div>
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
          <p class="page-sub">{{ compareVersionText }} 的节点、连线与其它属性均无差异</p>
        </div>
        <template v-else>
          <div class="version-compare-summary">
            <span class="version-compare-range">{{ compareVersionText }}</span>
            <span>共 {{ compareCount }} 项差异：节点 {{ compareData.nodeChanges.length }}、连线 {{ compareData.edgeChanges.length }}、其它属性 {{ compareData.otherChanges.length }}</span>
          </div>
          <div class="version-diff-section">
            <h4 class="version-diff-title">节点变化（{{ compareData.nodeChanges.length }}）</h4>
            <div v-if="!compareData.nodeChanges.length" class="dialog-tip">无节点变化</div>
            <div v-for="(item, index) in compareData.nodeChanges" :key="'node-' + index" class="version-diff-item">
              <div class="version-diff-head">
                <el-tag size="mini" :type="changeTag(item.changeType)">{{ changeText(item.changeType) }}</el-tag>
                <span class="version-diff-name">{{ item.nodeName || '（未命名节点）' }}</span>
                <span class="version-diff-code">{{ item.nodeCode || '—' }}</span>
              </div>
              <div v-if="item.fields && item.fields.length" class="version-diff-fields">
                <div v-for="(field, fieldIndex) in item.fields" :key="'node-field-' + fieldIndex" class="version-diff-row">
                  <span class="version-diff-field">{{ fieldLabel(field) }}</span>
                  <span class="version-diff-from">{{ diffValue(field.from) }}</span>
                  <span class="version-diff-arrow">→</span>
                  <span class="version-diff-to">{{ diffValue(field.to) }}</span>
                </div>
              </div>
              <div v-else class="dialog-tip">无字段变化</div>
            </div>
          </div>
          <div class="version-diff-section">
            <h4 class="version-diff-title">连线变化（{{ compareData.edgeChanges.length }}）</h4>
            <div v-if="!compareData.edgeChanges.length" class="dialog-tip">无连线变化</div>
            <div v-for="(item, index) in compareData.edgeChanges" :key="'edge-' + index" class="version-diff-item">
              <div class="version-diff-head">
                <el-tag size="mini" :type="changeTag(item.changeType)">{{ changeText(item.changeType) }}</el-tag>
                <span class="version-diff-name">{{ edgeTitle(item) }}</span>
                <span class="version-diff-code">{{ edgeTypeText(item) }}</span>
              </div>
              <div v-if="item.fields && item.fields.length" class="version-diff-fields">
                <div v-for="(field, fieldIndex) in item.fields" :key="'edge-field-' + fieldIndex" class="version-diff-row">
                  <span class="version-diff-field">{{ fieldLabel(field) }}</span>
                  <span class="version-diff-from">{{ diffValue(field.from) }}</span>
                  <span class="version-diff-arrow">→</span>
                  <span class="version-diff-to">{{ diffValue(field.to) }}</span>
                </div>
              </div>
              <div v-else class="dialog-tip">无字段变化</div>
            </div>
          </div>
          <div class="version-diff-section">
            <h4 class="version-diff-title">其它属性变化（{{ compareData.otherChanges.length }}）</h4>
            <div v-if="!compareData.otherChanges.length" class="dialog-tip">无其它属性变化</div>
            <div v-else class="version-diff-item">
              <div v-for="(item, index) in compareData.otherChanges" :key="'other-' + index" class="version-diff-row version-diff-row-other">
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
