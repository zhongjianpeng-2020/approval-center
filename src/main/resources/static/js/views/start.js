/* 审批中心 · 发起审批 #/start（FE-03 补齐功能缺口）
 * 两级交互：第 1 步 可发起流程卡片网格；第 2 步 按 formSchema.fields 动态渲染可编辑表单
 * 接口：GET /flows/startable、GET /flows/{flowCode}/form-schema、GET /forms?keyword=、GET /forms/{id}、GET /dicts/{type}、POST /instances
 * 表单定义：优先 GET /flows/{flowCode}/form-schema（登录即可读，不要求 form:def:list）；
 *       40400 或失败时回退旧链路 /forms?keyword= → /forms/{id}（两个旧接口需 form:def:list，仅在回退链路使用）；
 *       两条都失败显示「无法获取表单定义」并可重试，此时仍可仅填标题提交，表单字段由后端按 schema 校验。
 * 选择器取数（登录即可读，普通员工不再 40300）：
 *       部门 GET /depts/options（扁平 [{id, deptName, parentId}]，前端按 parentId 拼层级，选项值仍存部门名称文本）；
 *       人员 GET /users/options?limit=100（[{id, realName, username, deptName}]，选项值仍存姓名文本）。
 * 抄送人（可选）：POST /instances 可选字段 ccUsers（userId 字符串数组，最多 20；GET /users/options 登录即可查），
 *       第 2 步表单下方单独一块多选，默认不选=不追加；提交成功后的详情页由后端 ccUsers 区块展示。
 * 降级：流程列表 / 字典 / 部门 / 人员 任一接口失败都展示可读提示并保留手工输入，绝不白屏。
 */
window.APP = window.APP || {};
(function (A) {
  'use strict';

  var CATEGORY_ICONS = {
    hr: 'el-icon-user-solid',
    finance: 'el-icon-money',
    purchase: 'el-icon-shopping-cart-full',
    admin: 'el-icon-s-management',
    '人事': 'el-icon-user-solid',
    '财务': 'el-icon-money',
    '采购': 'el-icon-shopping-cart-full',
    '行政': 'el-icon-s-management'
  };

  var WIDE_WIDGETS = { textarea: 24, attachment: 24, checkbox: 24 };

  /* 附件上传：白名单与后端 /files/upload 完全一致，单文件上限 20MB */
  var ATTACHMENT_ACCEPT = '.pdf,.jpg,.jpeg,.png,.gif,.doc,.docx,.xls,.xlsx,.ppt,.pptx,.txt,.zip';
  var ATTACHMENT_EXT = ['pdf', 'jpg', 'jpeg', 'png', 'gif', 'doc', 'docx', 'xls', 'xlsx', 'ppt', 'pptx', 'txt', 'zip'];
  var ATTACHMENT_MAX_SIZE = 20 * 1024 * 1024;

  /* 草稿（FR-APV-03）：sessionStorage 恢复键由「我的草稿」页写入；自动保存间隔 60 秒 */
  var RESUME_DRAFT_KEY = 'ac_resume_draft';
  var AUTO_SAVE_INTERVAL = 60000;

  function readResumeDraftId() {
    try { return window.sessionStorage.getItem(RESUME_DRAFT_KEY) || ''; } catch (e) { return ''; }
  }

  function clearResumeDraftId() {
    try { window.sessionStorage.removeItem(RESUME_DRAFT_KEY); } catch (e) { /* 隐私模式忽略 */ }
  }

  function sizeText(bytes) {
    var size = Number(bytes);
    if (!size || size < 0) { return ''; }
    if (size < 1024) { return size + ' B'; }
    if (size < 1024 * 1024) { return (size / 1024).toFixed(1) + ' KB'; }
    return (size / (1024 * 1024)).toFixed(2) + ' MB';
  }

  function attachmentExtOf(name) {
    var text = toText(name).trim();
    var dot = text.lastIndexOf('.');
    return dot < 0 ? '' : text.slice(dot + 1).toLowerCase();
  }

  function uploadErrorMessage(err) {
    if (errorCode(err) === 40400) {
      return '附件上传接口暂不可用（40400）：后端 /api/v1/files/upload 尚未就绪。可先用「手工填写附件链接」提交，或稍后重试。';
    }
    return '附件上传失败：' + errorText(err);
  }

  function isArrayValue(value) {
    return Object.prototype.toString.call(value) === '[object Array]';
  }

  function isBlankValue(value) {
    if (value === null || value === undefined || value === '') { return true; }
    if (isArrayValue(value)) { return value.length === 0; }
    return false;
  }

  function toText(value) {
    if (value === null || value === undefined) { return ''; }
    return String(value);
  }

  function labelOf(field) {
    return (field && (field.label || field.fieldKey)) || '字段';
  }

  /* 空值兜底：value 为 '' 时返回 0，避免 el-input-number 显示异常 */
  function numberOrNull(value) {
    if (isBlankValue(value)) { return null; }
    var num = Number(value);
    return isNaN(num) ? null : num;
  }

  function errorCode(err) {
    return (err && typeof err.code === 'number') ? err.code : -1;
  }

  function errorText(err) {
    return (err && err.message) ? err.message : '接口暂不可用';
  }

  function indent(depth) {
    var text = '';
    for (var i = 0; i < depth; i++) { text += '　'; }
    return text;
  }

  /* GET /depts/options 返回扁平列表 [{id, deptName, parentId}]（id / parentId 均为字符串）：
   * parentId 为空、为 0、或找不到对应父节点（脏数据）时作为根，其余按 parentId 拼层级；
   * 输出「缩进 + 部门名称」选项，value 存部门名称文本（保持详情页展示语义，不改成 id）；
   * 层级最多展开 20 层，脏数据成环时不会死循环（成环节点无根，自然不出现）。 */
  function buildDeptOptions(rows) {
    var byId = {};
    var nodes = [];
    (rows || []).forEach(function (row) {
      if (!row || row.id === null || row.id === undefined) { return; }
      var id = toText(row.id);
      if (!id) { return; }
      var node = {
        id: id,
        parentId: toText(row.parentId),
        name: row.deptName || row.deptCode || id,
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
    var out = [];
    (function walk(items, depth) {
      (items || []).forEach(function (item) {
        out.push({ label: indent(depth) + item.name, value: item.name });
        if (item.children.length && depth < 20) { walk(item.children, depth + 1); }
      });
    })(roots, 0);
    return out;
  }

  /* GET /users/options 返回 [{id, realName, username, deptName}]：
   * 选项文案「姓名（账号）」，value 仍存姓名文本（不改存 id，否则详情页会显示一串数字）。 */
  function buildUserOptions(rows) {
    var out = [];
    (rows || []).forEach(function (row) {
      if (!row) { return; }
      var name = row.realName || row.username || toText(row.id);
      if (!name) { return; }
      var account = (row.username && row.username !== name) ? ('（' + row.username + '）') : '';
      out.push({ label: name + account, value: name });
    });
    return out;
  }

  /* 抄送人多选（POST /instances 的 ccUsers 契约）：value 存 userId 字符串，文案「姓名（账号）」；
   * 与人员字段的 buildUserOptions 区别在于 value 是 id 而不是姓名文本。 */
  function buildCcUserOptions(rows) {
    var out = [];
    (rows || []).forEach(function (row) {
      if (!row) { return; }
      var id = toText(row.id).trim();
      if (!id) { return; }
      var name = row.realName || row.username || id;
      var account = (row.username && row.username !== name) ? toText(row.username) : id;
      out.push({ value: id, label: account ? (name + '（' + account + '）') : name });
    });
    return out;
  }

  /* formSchema / schemaJson：既可能是 JSON 字符串，也可能是已解析对象 */
  function parseSchema(raw) {
    if (raw && typeof raw === 'object') { return raw; }
    if (!raw) { return { fields: [] }; }
    var parsed = A.safeJsonParse(raw);
    if (!parsed.ok) {
      throw new Error('表单结构解析失败（formSchema 不是合法 JSON）：' + parsed.error);
    }
    return parsed.value || { fields: [] };
  }

  window.Vue.component('start-page', {
    props: {
      params: { type: Object, default: function () { return {}; } }
    },
    data: function () {
      return {
        step: 1,
        realName: (A.auth && A.auth.user && (A.auth.user.realName || A.auth.user.username)) || '申请人',
        /* 第 1 步 */
        flows: [],
        flowsLoading: false,
        flowsError: '',
        categoryMap: {},
        categoryError: '',
        /* 第 2 步 */
        selected: null,
        schema: null,
        schemaLoading: false,
        schemaError: '',
        schemaErrorCode: 0,
        schemaSeq: 0,
        fields: [],
        dictMap: {},
        dictError: '',
        deptOptions: [],
        deptError: '',
        userOptions: [],
        userError: '',
        formData: {},
        title: '',
        titleTouched: false,
        fieldErrors: {},
        submitting: false,
        submitError: '',
        /* 草稿（FR-APV-03）：draftId 为空=尚未保存；保存/自动保存成功后回填；恢复草稿时为草稿 id */
        draftId: null,
        draftSaving: false,
        autoSaveSaving: false,
        draftError: '',
        autoSaveTimer: null,
        /* 最近一次「服务端已保存」的内容签名：与当前内容不同才自动保存（等价 dirty 标记） */
        lastSavedSignature: '',
        /* 恢复草稿（sessionStorage ac_resume_draft） */
        resumingDraft: false,
        resumeError: '',
        /* 抄送人（可选，POST /instances 的 ccUsers）：value 存 userId 字符串，默认不选=不追加 */
        ccUsers: [],
        ccUserOptions: [],
        ccUserPool: {},
        ccUserLoading: false,
        ccUserError: '',
        ccUserLoaded: false,
        ccUserSeq: 0,
        ccUserTimer: null,
        /* 附件上传状态按 fieldKey 维护：上传中计数 / 行内错误 / 手工链接开关 */
        attachmentUploading: {},
        attachmentError: {},
        attachmentErrorCode: {},
        attachmentManualOpen: {},
        attachmentManualUrl: {}
      };
    },
    computed: {
      visibleFields: function () {
        return this.fields.filter(function (field) {
          return field && field.fieldKey && !field.hidden;
        });
      },
      defaultTitle: function () {
        if (!this.selected) { return ''; }
        return this.realName + '的' + (this.selected.flowName || this.selected.flowCode || '审批');
      },
      titleHint: function () {
        if (!this.selected) { return ''; }
        return '流程：' + (this.selected.flowName || this.selected.flowCode) +
          '（' + (this.selected.formName || this.selected.formCode || '未绑定表单') + '）';
      },
      /* el-upload 的 headers：真实文件上传需带 Bearer token（自定义 http-request 也显式带） */
      uploadHeaders: function () {
        var token = A.getToken ? A.getToken() : '';
        return token ? { Authorization: 'Bearer ' + token } : {};
      },
      attachmentAccept: function () { return ATTACHMENT_ACCEPT; },
      /* 抄送人已选回显姓名（pool 缓存，远程搜索换页后 tag 仍显示名称） */
      ccUserSelectedText: function () {
        var labels = [];
        for (var i = 0; i < this.ccUsers.length; i++) {
          var id = toText(this.ccUsers[i]).trim();
          if (!id) { continue; }
          labels.push(this.ccUserPool[id] ? this.ccUserPool[id].label : id);
        }
        return labels.join('、');
      }
    },
    created: function () {
      this.loadFlows();
      this.loadCategories();
      this.resumeDraftFromSession();
    },
    beforeDestroy: function () {
      this.stopAutoSave();
    },
    methods: {
      /* ---------------- 第 1 步：可发起流程 ---------------- */
      loadFlows: function () {
        var self = this;
        this.flowsLoading = true;
        this.flowsError = '';
        A.api.startableFlows().then(function (list) {
          self.flows = list || [];
        }).catch(function (err) {
          self.flows = [];
          self.flowsError = '可发起流程加载失败：' + ((err && err.message) || '接口暂不可用');
        }).then(function () {
          self.flowsLoading = false;
        });
      },
      loadCategories: function () {
        var self = this;
        A.api.dicts('flow_category').then(function (list) {
          var map = {};
          (list || []).forEach(function (item) {
            map[toText(item.dictCode)] = item.dictLabel;
          });
          self.categoryMap = map;
        }).catch(function (err) {
          self.categoryMap = {};
          self.categoryError = '流程分类字典加载失败：' + ((err && err.message) || '接口暂不可用');
        });
      },
      categoryText: function (flow) {
        if (!flow || !flow.category) { return ''; }
        return this.categoryMap[flow.category] || flow.category;
      },
      flowIcon: function (flow) {
        if (flow && CATEGORY_ICONS[flow.category]) { return CATEGORY_ICONS[flow.category]; }
        return 'el-icon-document';
      },
      chooseFlow: function (flow) {
        if (!flow) { return; }
        var sameFlow = this.selected && this.selected.flowCode === flow.flowCode;
        this.selected = flow;
        this.submitError = '';
        this.step = 2;
        if (!sameFlow) {
          this.schema = null;
          this.fields = [];
          this.formData = {};
          this.fieldErrors = {};
          this.titleTouched = false;
          this.title = this.defaultTitle;
          /* 换流程时抄送人属于上一张单的选择，必须一并清空，避免串到新流程 */
          this.ccUsers = [];
          /* 草稿归属单个流程：换流程后旧草稿 id 不能再用于更新 */
          this.draftId = null;
          this.draftError = '';
        }
        this.loadSchema(flow);
        /* 抄送人（可选）首次进入第 2 步先取一次默认列表，后续按关键字远程搜索 */
        this.loadCcUserOptions('');
        this.startAutoSave();
      },
      backToFlows: function () {
        /* 保留已填内容：不清空 formData / title / schema，再次进入同一流程可直接接着填 */
        this.stopAutoSave();
        this.step = 1;
      },
      reloadSchema: function () {
        if (!this.selected) { return; }
        /* 重新加载表单 = 重新填这张单：已选抄送人随之清空，避免残留上一次的选择 */
        this.ccUsers = [];
        this.loadSchema(this.selected);
        this.loadCcUserOptions('');
        this.startAutoSave();
      },

      /* ---------------- 草稿（FR-APV-03）：手动保存 / 每 60 秒自动保存 / 恢复 ----------------
       * 契约：POST /drafts {id?, flowCode, title, formData} -> {id}（有 id 更新，无 id 新建）。
       * formData 只放表单字段（collectFormData 的结果，不含 ccUsers）。
       * dirty 判定：当前标题 + 表单内容与服务端已保存内容（lastSavedSignature）不一致；
       * 自动保存失败静默不打扰；提交成功后停止定时器、清空 draftId 与 sessionStorage 恢复键。
       */
      draftSignature: function () {
        var titleText = (this.title || '').replace(/^\s+|\s+$/g, '');
        var data = {};
        if (this.selected && !this.schemaLoading) {
          try { data = this.collectFormData(); } catch (e) { data = {}; }
        }
        try {
          return JSON.stringify({ flowCode: this.selected ? this.selected.flowCode : '', title: titleText, formData: data });
        } catch (e) {
          return '';
        }
      },
      hasDraft: function () {
        return this.draftId !== null && this.draftId !== undefined && this.draftId !== '';
      },
      buildDraftPayload: function () {
        var payload = {
          flowCode: this.selected ? this.selected.flowCode : '',
          title: (this.title || '').replace(/^\s+|\s+$/g, ''),
          formData: this.collectFormData()
        };
        if (this.hasDraft()) { payload.id = this.draftId; }
        return payload;
      },
      /* silent=true：自动保存（失败静默）；silent=false：手动保存（原样展示后端 msg） */
      persistDraft: function (silent) {
        var self = this;
        if (!this.selected || !this.selected.flowCode) {
          if (!silent) { this.$message.warning('请先选择要发起的流程'); }
          return Promise.resolve(false);
        }
        if (silent) {
          if (this.autoSaveSaving || this.draftSaving) { return Promise.resolve(false); }
          this.autoSaveSaving = true;
        } else {
          if (this.draftSaving || this.autoSaveSaving) { return Promise.resolve(false); }
          this.draftSaving = true;
          this.draftError = '';
        }
        var payload = this.buildDraftPayload();
        var requestSig = this.draftSignature();
        var created = !(payload.id !== undefined);
        return A.api.draftCreate(payload).then(function (result) {
          var newId = (result && result.id !== undefined && result.id !== null) ? result.id : null;
          if (newId !== null) { self.draftId = newId; }
          if (created && !self.hasDraft()) { throw new Error('草稿接口未返回草稿 id'); }
          self.lastSavedSignature = requestSig;
          if (!silent) { self.$message.success('草稿已保存'); }
          return true;
        }).catch(function (err) {
          if (!silent) {
            var msg = (err && err.message) ? String(err.message) : '草稿保存失败';
            self.draftError = '草稿保存失败：' + msg;
            self.$message.error(msg);
          }
          return false;
        }).then(function (ok) {
          if (silent) { self.autoSaveSaving = false; } else { self.draftSaving = false; }
          return ok;
        });
      },
      saveDraft: function () {
        if (this.submitting) { this.$message.warning('正在提交审批，暂不能保存草稿'); return; }
        if (this.draftSaving || this.autoSaveSaving) { return; }
        if (this.schemaLoading) { this.$message.warning('表单定义仍在加载，请稍候'); return; }
        if (this.schemaError) {
          this.draftError = '表单定义加载失败，暂不能保存草稿，请先点击「重新加载表单」';
          this.$message.warning('表单定义加载失败，请先重新加载表单后再保存草稿');
          return;
        }
        if (this.hasUploadingAttachments()) { this.$message.warning('附件仍在上传，请等待上传完成后再保存草稿'); return; }
        /* 标题为空也允许保存：后端契约会把空标题归一为「未命名草稿」 */
        this.persistDraft(false);
      },
      startAutoSave: function () {
        var self = this;
        this.stopAutoSave();
        this.autoSaveTimer = window.setInterval(function () { self.autoSaveDraft(); }, AUTO_SAVE_INTERVAL);
      },
      stopAutoSave: function () {
        if (this.autoSaveTimer) {
          window.clearInterval(this.autoSaveTimer);
          this.autoSaveTimer = null;
        }
      },
      autoSaveDraft: function () {
        if (this.step !== 2 || !this.selected) { return; }
        if (this.submitting || this.schemaLoading || this.schemaError || this.resumingDraft) { return; }
        if (this.draftSaving || this.autoSaveSaving) { return; }
        if (this.hasUploadingAttachments()) { return; }
        if (!this.hasDraft() && !this.selected.flowCode) { return; }
        var currentSig = this.draftSignature();
        if (!currentSig || currentSig === this.lastSavedSignature) { return; }
        /* 编辑过表单 / 标题才保存；失败静默（persistDraft(true) 不弹任何错误） */
        this.persistDraft(true);
      },
      /* 把草稿 formData 写回当前表单：按控件类型归一化；草稿缺失的字段保留 schema 默认值 */
      applyDraftData: function (rawFormData) {
        var self = this;
        var data = (rawFormData && typeof rawFormData === 'object' && !isArrayValue(rawFormData)) ? rawFormData : {};
        var next = {};
        this.visibleFields.forEach(function (field) {
          var key = field.fieldKey;
          var widget = self.widgetOf(field);
          if (!Object.prototype.hasOwnProperty.call(data, key)) {
            next[key] = self.formData[key];
            return;
          }
          var value = data[key];
          if (widget === 'checkbox') {
            if (isArrayValue(value)) { next[key] = value.map(function (item) { return toText(item); }); }
            else if (isBlankValue(value)) { next[key] = []; }
            else { next[key] = [toText(value)]; }
          } else if (widget === 'attachment') {
            if (isArrayValue(value)) {
              next[key] = value.filter(function (item) { return !!item; }).map(function (item) {
                if (typeof item === 'string') { return { fileId: '', fileName: item, size: null }; }
                return {
                  fileId: toText(item.fileId),
                  fileName: toText(item.fileName || item.name || item.url),
                  size: (item.size === undefined ? null : item.size),
                  contentType: item.contentType || ''
                };
              }).filter(function (item) { return item.fileId || item.fileName; });
            } else if (typeof value === 'string' && value) {
              next[key] = value.split(',').map(function (item) {
                var text = toText(item).trim();
                return text ? { fileId: '', fileName: text, size: null } : null;
              }).filter(function (item) { return !!item; });
            } else { next[key] = []; }
          } else if (widget === 'number' || widget === 'amount') {
            next[key] = numberOrNull(value);
          } else if (widget === 'select' || widget === 'radio' || widget === 'date' || widget === 'datetime' || widget === 'dept' || widget === 'user') {
            next[key] = isBlankValue(value) ? '' : toText(value);
          } else {
            next[key] = isBlankValue(value) ? '' : value;
          }
        });
        this.formData = next;
        this.fieldErrors = {};
      },
      /* 恢复草稿：读取 sessionStorage ac_resume_draft → GET /drafts/{id} → 找流程（startable 或草稿信息兜底）
       * → step=2 → loadSchema 成功后回填 formData / title / draftId；失败提示可读原因并留在第 1 步。 */
      resumeDraftFromSession: function () {
        var self = this;
        var resumeId = readResumeDraftId();
        if (!resumeId) { return; }
        this.resumingDraft = true;
        this.resumeError = '';
        A.api.draftDetail(resumeId).then(function (draft) {
          if (!draft || typeof draft !== 'object') { throw new Error('草稿接口返回空数据'); }
          var flowCode = draft.flowCode ? toText(draft.flowCode) : '';
          if (!flowCode) { throw new Error('草稿数据缺少流程编码，无法恢复'); }
          var fallbackFlow = {
            flowCode: flowCode,
            flowName: draft.flowName || flowCode,
            formCode: draft.formCode || '',
            formName: ''
          };
          return A.api.startableFlows().then(function (list) {
            var flows = isArrayValue(list) ? list : [];
            for (var i = 0; i < flows.length; i++) {
              if (flows[i] && toText(flows[i].flowCode) === flowCode) { return flows[i]; }
            }
            return fallbackFlow;
          }, function () { return fallbackFlow; }).then(function (flow) {
            return { draft: draft, flow: flow };
          });
        }).then(function (ctx) {
          var draft = ctx.draft;
          var flow = ctx.flow;
          clearResumeDraftId();
          self.selected = flow;
          self.step = 2;
          self.submitError = '';
          self.draftError = '';
          self.draftId = (draft.id !== undefined && draft.id !== null) ? draft.id : resumeId;
          self.title = (draft.title !== undefined && draft.title !== null) ? toText(draft.title) : '';
          self.ccUsers = [];
          self.schema = null;
          self.fields = [];
          self.formData = {};
          self.fieldErrors = {};
          self.loadCcUserOptions('');
          self.startAutoSave();
          self.loadSchema(flow).then(function (ok) {
            if (ok) {
              self.applyDraftData(draft.formData);
              self.lastSavedSignature = self.draftSignature();
            }
            self.resumingDraft = false;
          });
        }).catch(function (err) {
          clearResumeDraftId();
          self.resumingDraft = false;
          self.step = 1;
          self.resumeError = '草稿恢复失败：' + ((err && err.message) ? String(err.message) : '未知错误') + '。已停留在第 1 步，可重新选择流程填写。';
        });
      },

      /* ---------------- 第 2 步：表单 Schema ----------------
       * 优先 GET /flows/{flowCode}/form-schema（只需登录，不要求 form:def:list）；
       * 40400 或任意失败 → 回退旧链路 GET /forms?keyword= → GET /forms/{id}；
       * 两条都失败 → 提示「无法获取表单定义」并可重试（仍可仅填标题提交，字段由后端校验）。
       */
      /* 返回 Promise<boolean>：true=表单定义加载并 applySchema 成功（草稿恢复据此回填 formData） */
      loadSchema: function (flow) {
        var self = this;
        this.schemaSeq = (this.schemaSeq || 0) + 1;
        var seq = this.schemaSeq;
        this.schemaLoading = true;
        this.schemaError = '';
        this.schemaErrorCode = 0;
        return this.fetchSchemaByFlow(flow).catch(function (primaryErr) {
          var primaryCode = errorCode(primaryErr);
          if (!flow || !flow.formCode) {
            var noFormErr = new Error(errorText(primaryErr));
            noFormErr.code = primaryCode;
            throw noFormErr;
          }
          return self.fetchSchemaLegacy(flow.formCode).catch(function (legacyErr) {
            var fallbackErr = new Error(errorText(primaryErr) + '；旧接口回退失败：' + errorText(legacyErr));
            fallbackErr.code = primaryCode;
            throw fallbackErr;
          });
        }).then(function (schema) {
          if (seq !== self.schemaSeq) { return false; }
          self.applySchema(schema);
          return true;
        }).catch(function (err) {
          if (seq !== self.schemaSeq) { return false; }
          self.schemaErrorCode = errorCode(err);
          self.schema = { fields: [] };
          self.fields = [];
          self.formData = {};
          self.fieldErrors = {};
          self.schemaError = '无法获取表单定义：' + errorText(err) +
            '。可点击「重新加载表单」重试，也可仅填写标题直接提交，表单字段由后端校验。';
          return false;
        }).then(function (ok) {
          if (seq === self.schemaSeq) { self.schemaLoading = false; }
          return ok === true;
        });
      },
      fetchSchemaByFlow: function (flow) {
        if (!flow || !flow.flowCode) { return Promise.reject(new Error('流程缺少 flowCode')); }
        return A.api.flowFormSchema(flow.flowCode).then(function (data) {
          if (!data) { throw new Error('接口返回空数据'); }
          return parseSchema(data.formSchema);
        });
      },
      fetchSchemaLegacy: function (formCode) {
        return this.findFormId(formCode).then(function (formId) {
          return A.api.formDetail(formId);
        }).then(function (detail) {
          return parseSchema(detail && detail.schemaJson);
        });
      },
      applySchema: function (schema) {
        this.schema = schema || { fields: [] };
        this.fields = (this.schema.fields || []).filter(function (field) {
          return field && field.fieldKey;
        });
        this.formData = {};
        this.fieldErrors = {};
        this.attachmentUploading = {};
        this.attachmentError = {};
        this.attachmentErrorCode = {};
        this.attachmentManualOpen = {};
        this.attachmentManualUrl = {};
        this.buildInitialData();
        /* 重置基线：表单初始值不算用户编辑，不触发自动保存；草稿恢复回填后会重新设置基线 */
        this.lastSavedSignature = this.draftSignature();
        this.loadDicts();
        this.loadOptionSources();
      },
      findFormId: function (formCode) {
        return A.api.formList({ pageNum: 1, pageSize: 100, keyword: formCode }).then(function (page) {
          var list = (page && page.list) || [];
          var i;
          for (i = 0; i < list.length; i++) {
            if (list[i] && list[i].formCode === formCode) { return list[i].id; }
          }
          for (i = 0; i < list.length; i++) {
            if (list[i] && toText(list[i].formCode).toLowerCase() === toText(formCode).toLowerCase()) { return list[i].id; }
          }
          throw new Error('未找到编码为 ' + formCode + ' 的表单定义');
        });
      },
      buildInitialData: function () {
        var self = this;
        var data = {};
        this.visibleFields.forEach(function (field) {
          var widget = self.widgetOf(field);
          var dv = field.defaultValue;
          if (widget === 'checkbox') {
            if (isArrayValue(dv)) { data[field.fieldKey] = dv.slice(); }
            else if (isBlankValue(dv)) { data[field.fieldKey] = []; }
            else { data[field.fieldKey] = [toText(dv)]; }
          } else if (widget === 'attachment') {
            /* 表单值格式：数组 [{fileId, fileName}]，不能初始化为字符串 */
            data[field.fieldKey] = [];
          } else if (widget === 'number' || widget === 'amount') {
            data[field.fieldKey] = numberOrNull(dv);
          } else {
            data[field.fieldKey] = isBlankValue(dv) ? '' : toText(dv);
          }
        });
        this.formData = data;
      },
      loadDicts: function () {
        var self = this;
        var types = [];
        this.visibleFields.forEach(function (field) {
          if (field.dictType && types.indexOf(field.dictType) < 0) { types.push(field.dictType); }
        });
        if (!types.length) { return; }
        Promise.all(types.map(function (type) {
          return A.api.dicts(type).then(function (list) {
            return { type: type, list: list || [], failed: false };
          }).catch(function () {
            return { type: type, list: [], failed: true };
          });
        })).then(function (results) {
          var map = {};
          var failed = [];
          results.forEach(function (item) {
            map[item.type] = item.list;
            if (item.failed) { failed.push(item.type); }
          });
          self.dictMap = map;
          self.dictError = failed.length ? ('字典加载失败：' + failed.join('、') + '，对应下拉可能为空') : '';
        });
      },
      loadOptionSources: function () {
        var self = this;
        var needDept = false;
        var needUser = false;
        this.visibleFields.forEach(function (field) {
          if (self.widgetOf(field) === 'dept') { needDept = true; }
          if (self.widgetOf(field) === 'user') { needUser = true; }
        });
        if (needDept) { this.loadDeptOptions(); }
        if (needUser) { this.loadUserOptions(); }
      },
      /* 部门：GET /depts/options（登录即可读，不要求 system:dept:list）。失败时保留手工输入降级。 */
      loadDeptOptions: function () {
        var self = this;
        A.api.deptOptions().then(function (list) {
          var rows = isArrayValue(list) ? list : ((list && list.list) || []);
          self.deptOptions = buildDeptOptions(rows);
          self.deptError = '';
        }).catch(function (err) {
          self.deptOptions = [];
          self.deptError = '部门下拉加载失败，部门字段已降级为手工输入部门名称：' +
            ((err && err.message) || '接口暂不可用');
        });
      },
      /* 人员：GET /users/options（登录即可读，不要求 system:user:list；limit 硬上限 100）。失败时保留手工输入降级。 */
      loadUserOptions: function () {
        var self = this;
        A.api.userOptions({ limit: 100 }).then(function (list) {
          var rows = isArrayValue(list) ? list : ((list && list.list) || []);
          self.userOptions = buildUserOptions(rows);
          self.userError = '';
        }).catch(function (err) {
          self.userOptions = [];
          self.userError = '人员下拉加载失败，人员字段已降级为手工输入人员姓名：' +
            ((err && err.message) || '接口暂不可用');
        });
      },

      /* ---------------- 抄送人（可选）：GET /users/options 远程搜索 ----------------
       * value 存 userId 字符串（后端 ccUsers 契约）；失败只影响本块，不阻断表单提交。 */
      loadCcUserOptions: function (keyword) {
        var self = this;
        this.ccUserSeq += 1;
        var seq = this.ccUserSeq;
        this.ccUserLoading = true;
        A.api.userOptions({ keyword: toText(keyword).trim(), limit: 100 }).then(function (list) {
          if (seq !== self.ccUserSeq) { return; }
          var rows = isArrayValue(list) ? list : ((list && list.list) || []);
          var options = buildCcUserOptions(rows);
          for (var i = 0; i < options.length; i++) { self.ccUserPool[options[i].value] = options[i]; }
          self.ccUserOptions = options;
          self.ccUserLoaded = true;
          self.ccUserError = '';
        }).catch(function (err) {
          if (seq !== self.ccUserSeq) { return; }
          self.ccUserOptions = [];
          self.ccUserError = '抄送人搜索不可用（GET /users/options）：' + ((err && err.message) || '接口暂不可用') + '；不选人即不追加抄送人，仍可正常提交。';
        }).then(function () {
          if (seq !== self.ccUserSeq) { return; }
          self.ccUserLoading = false;
        });
      },
      onCcUserSearch: function (keyword) {
        var self = this;
        if (this.ccUserTimer) { window.clearTimeout(this.ccUserTimer); }
        this.ccUserTimer = window.setTimeout(function () {
          self.ccUserTimer = null;
          self.loadCcUserOptions(keyword);
        }, 300);
      },
      onCcUsersChange: function (values) {
        var list = isArrayValue(values) ? values : [];
        if (list.length > 20) {
          this.ccUsers = list.slice(0, 20);
          this.$message.warning('抄送人最多 20 人，已保留前 20 个');
          return;
        }
        this.ccUsers = list;
      },

      /* ---------------- 渲染辅助 ---------------- */
      widgetOf: function (field) {
        var widget = field && field.widget ? String(field.widget) : 'text';
        if (widget === 'input') { return 'text'; }
        return widget;
      },
      fieldSpan: function (field) {
        var widget = this.widgetOf(field);
        if (WIDE_WIDGETS[widget]) { return WIDE_WIDGETS[widget]; }
        var span = parseInt(field.span, 10);
        if (!span || span >= 24) { return 24; }
        return span >= 12 ? 12 : span;
      },
      isRequired: function (field) {
        if (!field) { return false; }
        if (field.required) { return true; }
        return !!(field.rules && field.rules.required);
      },
      maxLengthOf: function (field) {
        var max = field && field.rules ? field.rules.maxLength : null;
        if (max === null || max === undefined || max === '') { return undefined; }
        var num = parseInt(max, 10);
        return isNaN(num) ? undefined : num;
      },
      numberRule: function (field, key) {
        var value = field && field.rules ? field.rules[key] : null;
        if (value === null || value === undefined || value === '') { return undefined; }
        var num = Number(value);
        return isNaN(num) ? undefined : num;
      },
      precisionOf: function (field) {
        var widget = this.widgetOf(field);
        var precision = field && field.rules ? field.rules.precision : null;
        if (precision !== null && precision !== undefined && precision !== '') {
          var num = parseInt(precision, 10);
          if (!isNaN(num)) { return num; }
        }
        return widget === 'amount' ? 2 : undefined;
      },
      stepOf: function (field) {
        return this.widgetOf(field) === 'amount' ? 0.01 : 1;
      },
      optionList: function (field) {
        var type = field && field.dictType;
        var dict = type ? this.dictMap[type] : null;
        if (dict && dict.length) {
          return dict.map(function (item) {
            return { label: item.dictLabel, value: toText(item.dictCode) };
          });
        }
        return (field.options || []).map(function (item) {
          return { label: item.label, value: toText(item.value) };
        });
      },

      /* ---------------- 校验 ---------------- */
      onTitleInput: function () {
        this.titleTouched = true;
        if (this.fieldErrors.__title) {
          var next = {};
          var self = this;
          Object.keys(this.fieldErrors).forEach(function (key) {
            if (key !== '__title') { next[key] = self.fieldErrors[key]; }
          });
          this.fieldErrors = next;
        }
      },
      checkField: function (field) {
        var value = this.formData[field.fieldKey];
        var widget = this.widgetOf(field);
        var rules = field.rules || {};
        var label = labelOf(field);
        if (isBlankValue(value)) {
          return this.isRequired(field) ? (label + '不能为空') : '';
        }
        /* 附件值是 [{fileId, fileName}] 数组，不参与 maxLength / pattern 文本校验 */
        if (widget === 'attachment') { return ''; }
        if (widget === 'number' || widget === 'amount') {
          var num = Number(value);
          if (isNaN(num)) { return label + '必须是数字'; }
          if (rules.min !== undefined && rules.min !== null && rules.min !== '' && num < Number(rules.min)) {
            return label + '不能小于 ' + rules.min;
          }
          if (rules.max !== undefined && rules.max !== null && rules.max !== '' && num > Number(rules.max)) {
            return label + '不能大于 ' + rules.max;
          }
          var precision = this.precisionOf(field);
          if (precision !== undefined && precision !== null) {
            var parts = String(num).split('.');
            if (parts[1] && parts[1].length > precision) {
              return label + '最多保留 ' + precision + ' 位小数';
            }
          }
          return '';
        }
        var text = isArrayValue(value) ? value.join(',') : toText(value);
        if (widget === 'date' && !/^\d{4}-\d{2}-\d{2}$/.test(text)) {
          return label + '格式应为 yyyy-MM-dd';
        }
        if (widget === 'datetime' && !/^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}$/.test(text)) {
          return label + '格式应为 yyyy-MM-dd HH:mm:ss';
        }
        var maxLength = this.maxLengthOf(field);
        if (maxLength !== undefined && text.length > maxLength) {
          return label + '不能超过 ' + maxLength + ' 个字符';
        }
        if (rules.pattern) {
          try {
            if (!new RegExp(rules.pattern).test(text)) { return label + '格式不正确'; }
          } catch (e) { /* 非法正则忽略，避免前端崩溃 */ }
        }
        return '';
      },
      validateAll: function () {
        var self = this;
        var errors = {};
        var count = 0;
        var titleText = (this.title || '').trim();
        if (!titleText) {
          errors.__title = '标题不能为空';
          count++;
        } else if (titleText.length > 200) {
          errors.__title = '标题不能超过 200 个字符';
          count++;
        }
        this.visibleFields.forEach(function (field) {
          var message = self.checkField(field);
          if (message) {
            errors[field.fieldKey] = message;
            count++;
          }
        });
        this.fieldErrors = errors;
        return count;
      },
      collectFormData: function () {
        var self = this;
        var data = {};
        this.visibleFields.forEach(function (field) {
          var value = self.formData[field.fieldKey];
          if (isBlankValue(value)) {
            if (self.isRequired(field)) { data[field.fieldKey] = ''; }
            return;
          }
          var widget = self.widgetOf(field);
          if (widget === 'number' || widget === 'amount') {
            data[field.fieldKey] = Number(value);
          } else if (widget === 'checkbox') {
            data[field.fieldKey] = isArrayValue(value) ? value.slice() : [value];
          } else if (widget === 'attachment') {
            data[field.fieldKey] = self.attachmentPayload(field);
          } else {
            data[field.fieldKey] = value;
          }
        });
        return data;
      },

      /* ---------------- 附件上传（el-upload + A.api.fileUpload） ---------------- */
      attachmentValue: function (field) {
        var key = field && field.fieldKey;
        var value = key ? this.formData[key] : null;
        if (isArrayValue(value)) { return value; }
        if (typeof value === 'string' && value) {
          /* 兼容旧数据（逗号分隔文本）：只读展示，不回写字符串，避免提交格式混乱 */
          return value.split(',').map(function (item) {
            var text = toText(item).trim();
            return text ? { fileId: '', fileName: text, size: null } : null;
          }).filter(function (item) { return !!item; });
        }
        return [];
      },
      attachmentSizeText: function (size) { return sizeText(size); },
      /* before-upload：类型 / 大小不合规直接返回 false，不发请求 */
      checkAttachmentFile: function (file) {
        var name = toText(file && file.name);
        if (!name) {
          this.$message.warning('所选文件缺少文件名，无法上传');
          return false;
        }
        var ext = attachmentExtOf(name);
        if (ATTACHMENT_EXT.indexOf(ext) < 0) {
          this.$message.warning('不支持的文件类型：' + name + '。仅支持 pdf / jpg / jpeg / png / gif / doc / docx / xls / xlsx / ppt / pptx / txt / zip');
          return false;
        }
        var size = (file && file.size !== undefined && file.size !== null) ? Number(file.size) : 0;
        if (size > ATTACHMENT_MAX_SIZE) {
          this.$message.warning('文件过大：' + name + '（' + sizeText(size) + '），单文件不能超过 20MB');
          return false;
        }
        return true;
      },
      attachmentBeforeUpload: function (field) {
        var self = this;
        return function (file) { return self.checkAttachmentFile(file); };
      },
      attachmentHttpRequest: function (field) {
        var self = this;
        return function (option) { self.doAttachmentUpload(field, option); };
      },
      /* 自定义 http-request：走 A.api.fileUpload（multipart，字段名 file），成功后回填数组 */
      doAttachmentUpload: function (field, option) {
        var self = this;
        var key = field && field.fieldKey;
        if (!key) { return; }
        var raw = (option && option.file) || option;
        if (!raw || !this.checkAttachmentFile(raw)) {
          if (option && typeof option.onError === 'function') { option.onError(new Error('文件校验未通过，未发送上传请求')); }
          return;
        }
        var formData = new FormData();
        formData.append('file', raw);
        this.bumpAttachmentUploading(key, 1);
        A.api.fileUpload(formData, { silent: true }).then(function (data) {
          if (!data || (!data.id && !data.fileId)) { throw new Error('附件接口返回缺少 id'); }
          self.$set(self.attachmentError, key, '');
          self.$set(self.attachmentErrorCode, key, 0);
          self.pushAttachment(field, data, raw);
          if (option && typeof option.onSuccess === 'function') { option.onSuccess({ code: 0, data: data }); }
          self.$message.success('附件已上传：' + (data.fileName || raw.name || ''));
        }).catch(function (err) {
          var msg = uploadErrorMessage(err);
          self.$set(self.attachmentError, key, msg);
          self.$set(self.attachmentErrorCode, key, errorCode(err));
          if (option && typeof option.onError === 'function') { option.onError(err); }
          self.$message.error(msg);
        }).then(function () {
          self.bumpAttachmentUploading(key, -1);
        });
      },
      bumpAttachmentUploading: function (key, delta) {
        var next = (this.attachmentUploading[key] || 0) + delta;
        this.$set(this.attachmentUploading, key, next > 0 ? next : 0);
      },
      pushAttachment: function (field, data, raw) {
        var key = field.fieldKey;
        var fileId = toText(data && data.id !== undefined && data.id !== null ? data.id : (data && data.fileId));
        var fileName = toText((data && data.fileName) || (raw && raw.name) || fileId);
        var size = (data && data.size !== undefined && data.size !== null) ? Number(data.size) : (raw && raw.size);
        var list = this.attachmentValue(field).slice();
        var exists = !!fileId && list.some(function (item) { return item && toText(item.fileId) === fileId; });
        if (exists) {
          this.$message.warning('该附件已存在：' + fileName);
          return;
        }
        list.push({
          fileId: fileId,
          fileName: fileName,
          size: size,
          contentType: (data && data.contentType) || (raw && raw.type) || ''
        });
        this.$set(this.formData, key, list);
      },
      removeAttachment: function (field, index) {
        var key = field.fieldKey;
        var list = this.attachmentValue(field).slice();
        if (index < 0 || index >= list.length) { return; }
        list.splice(index, 1);
        this.$set(this.formData, key, list);
      },
      toggleManualAttachment: function (key) {
        this.$set(this.attachmentManualOpen, key, !this.attachmentManualOpen[key]);
      },
      addManualAttachment: function (field) {
        var key = field.fieldKey;
        var url = toText(this.attachmentManualUrl[key]).trim();
        if (!url) { this.$message.warning('请填写附件链接'); return; }
        if (!/^https?:\/\/\S+$/i.test(url)) { this.$message.warning('附件链接需以 http:// 或 https:// 开头'); return; }
        var list = this.attachmentValue(field).slice();
        list.push({ fileId: '', fileName: url, url: url, size: null });
        this.$set(this.formData, key, list);
        this.$set(this.attachmentManualUrl, key, '');
      },
      /* 提交格式：数组 [{fileId, fileName}]；手工链接同样以 fileName 保存（fileId 为空） */
      attachmentPayload: function (field) {
        var list = this.attachmentValue(field);
        var out = [];
        list.forEach(function (item) {
          if (!item) { return; }
          var fileId = toText(item.fileId);
          var fileName = toText(item.fileName || item.name || item.url);
          if (!fileId && !fileName) { return; }
          out.push({ fileId: fileId, fileName: fileName });
        });
        return out;
      },
      hasUploadingAttachments: function () {
        var map = this.attachmentUploading || {};
        var keys = Object.keys(map);
        for (var i = 0; i < keys.length; i++) {
          if (Number(map[keys[i]]) > 0) { return true; }
        }
        return false;
      },

      /* ---------------- 提交 ---------------- */
      submit: function () {
        var self = this;
        if (!this.selected) {
          this.$message.warning('请先选择要发起的流程');
          this.step = 1;
          return;
        }
        if (this.schemaLoading) {
          this.$message.warning('表单定义仍在加载，请稍候');
          return;
        }
        if (this.hasUploadingAttachments()) {
          this.$message.warning('附件仍在上传，请等待上传完成后再提交');
          return;
        }
        if (this.submitting) { return; }
        if (this.autoSaveSaving || this.draftSaving) { this.$message.warning('草稿保存中，请稍候再提交'); return; }
        var errorCount = this.validateAll();
        if (errorCount > 0) {
          this.$message.warning('表单校验未通过，请修正 ' + errorCount + ' 处标红项');
          return;
        }
        var payload = {
          flowCode: this.selected.flowCode,
          title: (this.title || '').trim(),
          formData: this.collectFormData()
        };
        /* 抄送人（可选）：默认不追加；只有用户选了人才带 ccUsers（后端契约：最多 20 个 userId） */
        if (this.ccUsers.length) {
          var ccIds = [];
          for (var i = 0; i < this.ccUsers.length && ccIds.length < 20; i++) {
            var ccId = toText(this.ccUsers[i]).trim();
            if (ccId) { ccIds.push(ccId); }
          }
          if (ccIds.length) { payload.ccUsers = ccIds; }
        }
        /* 草稿提交：带上 draftId，后端提交成功后删除该草稿 */
        if (this.hasDraft()) { payload.draftId = this.draftId; }
        this.submitting = true;
        this.submitError = '';
        A.api.startInstance(payload, A.traceId()).then(function (result) {
          var instanceId = result && result.instanceId;
          var instanceNo = result && result.instanceNo ? String(result.instanceNo) : '';
          /* 提交成功：停止自动保存，清空草稿状态与 sessionStorage 恢复键 */
          self.stopAutoSave();
          self.draftId = null;
          self.lastSavedSignature = '';
          clearResumeDraftId();
          self.$message.success('发起成功' + (instanceNo ? ('，单号 ' + instanceNo) : ''));
          if (A.bus) { A.bus.$emit('todo-count:refresh'); }
          if (instanceId) {
            A.go('/instance/' + instanceId);
          } else {
            A.go('/mine');
          }
        }).catch(function (err) {
          self.submitError = '发起失败：' + ((err && err.message) || '未知错误');
          if (err && err.traceId) { self.submitError += '（traceId：' + err.traceId + '）'; }
        }).then(function () {
          self.submitting = false;
        });
      }
    },
    template: `
<div class="page">
  <template v-if="step === 1">
    <div class="page-toolbar toolbar-row">
      <div>
        <span class="step-title">第 1 步 / 共 2 步 · 选择流程</span>
        <p class="page-sub">点击下方流程卡片，进入表单填写</p>
      </div>
      <div class="toolbar-actions">
        <el-button size="small" icon="el-icon-refresh" @click="loadFlows">刷新流程</el-button>
      </div>
    </div>

    <el-alert v-if="flowsError" :title="flowsError" type="error" show-icon :closable="false" class="page-alert"></el-alert>
    <el-alert v-if="categoryError" :title="categoryError" type="warning" show-icon :closable="false" class="page-alert"></el-alert>
    <el-alert v-if="resumeError" :title="resumeError" type="error" show-icon :closable="false" class="page-alert"></el-alert>
    <el-alert v-if="resumingDraft" title="正在恢复草稿…" type="info" show-icon :closable="false" class="page-alert"></el-alert>

    <div v-loading="flowsLoading" class="flow-wrap">
      <div v-if="!flows.length && !flowsLoading" class="empty-state">
        <i class="el-icon-folder-opened"></i>
        <p>暂无可发起的流程</p>
        <p class="empty-sub">仅「已发布」状态的流程会出现在这里；请联系流程管理员在模板管理中发布流程</p>
        <el-button size="small" type="primary" plain @click="loadFlows">重试</el-button>
      </div>
      <div v-else class="flow-grid">
        <div v-for="flow in flows" :key="flow.flowCode" class="flow-card" @click="chooseFlow(flow)">
          <div class="flow-card-head">
            <i :class="flowIcon(flow)"></i>
            <div class="flow-card-titles">
              <div class="flow-card-name">{{ flow.flowName || flow.flowCode }}</div>
              <div class="flow-card-code">{{ flow.flowCode }}</div>
            </div>
            <el-tag v-if="categoryText(flow)" size="mini" type="info">{{ categoryText(flow) }}</el-tag>
          </div>
          <p class="flow-card-desc">{{ flow.remark || flow.formName || '暂无说明' }}</p>
          <div class="flow-card-foot">
            <span>表单：{{ flow.formName || flow.formCode || '未绑定' }}</span>
            <span v-if="flow.fieldCount !== null && flow.fieldCount !== undefined">字段 {{ flow.fieldCount }} 个</span>
          </div>
        </div>
      </div>
    </div>
  </template>

  <template v-else>
    <div class="page-toolbar toolbar-row">
      <div class="start-step-head">
        <el-button size="small" icon="el-icon-back" @click="backToFlows">返回上一步</el-button>
        <span class="step-title">第 2 步 / 共 2 步 · 填写表单</span>
        <span class="start-flow-name">{{ selected ? (selected.flowName || selected.flowCode) : '' }}</span>
        <el-tag v-if="selected && selected.formName" size="mini" type="success">{{ selected.formName }}</el-tag>
      </div>
      <div class="toolbar-actions">
        <el-button size="small" icon="el-icon-refresh" @click="reloadSchema">重新加载表单</el-button>
      </div>
    </div>

    <el-alert v-if="schemaError" :title="schemaError" type="warning" show-icon :closable="false" class="page-alert"></el-alert>
    <el-alert v-if="dictError" :title="dictError" type="warning" show-icon :closable="false" class="page-alert"></el-alert>
    <el-alert v-if="deptError" :title="deptError" type="warning" show-icon :closable="false" class="page-alert"></el-alert>
    <el-alert v-if="userError" :title="userError" type="warning" show-icon :closable="false" class="page-alert"></el-alert>

    <div class="card" v-loading="schemaLoading">
      <div class="card-title">表单填写</div>
      <el-form label-width="120px" size="small" :model="formData" class="start-form" @submit.native.prevent>
        <el-row :gutter="16">
          <el-col :span="24">
            <el-form-item label="标题" required :error="fieldErrors.__title">
              <el-input v-model="title" maxlength="200" show-word-limit :placeholder="defaultTitle || '请填写标题'" @input="onTitleInput"></el-input>
            </el-form-item>
          </el-col>
          <el-col v-for="field in visibleFields" :key="field.fieldKey" :span="fieldSpan(field)">
            <el-form-item :label="field.label || field.fieldKey" :required="isRequired(field)" :error="fieldErrors[field.fieldKey]">
              <el-select v-if="widgetOf(field) === 'select'" v-model="formData[field.fieldKey]" :placeholder="field.placeholder || '请选择'" :disabled="field.readonly === true" clearable filterable style="width: 100%">
                <el-option v-for="opt in optionList(field)" :key="opt.value" :label="opt.label" :value="opt.value"></el-option>
              </el-select>
              <el-radio-group v-else-if="widgetOf(field) === 'radio'" v-model="formData[field.fieldKey]" :disabled="field.readonly === true">
                <el-radio v-for="opt in optionList(field)" :key="opt.value" :label="opt.value">{{ opt.label }}</el-radio>
              </el-radio-group>
              <el-checkbox-group v-else-if="widgetOf(field) === 'checkbox'" v-model="formData[field.fieldKey]" :disabled="field.readonly === true">
                <el-checkbox v-for="opt in optionList(field)" :key="opt.value" :label="opt.value">{{ opt.label }}</el-checkbox>
              </el-checkbox-group>
              <el-input v-else-if="widgetOf(field) === 'textarea'" type="textarea" :rows="3" v-model="formData[field.fieldKey]" :placeholder="field.placeholder || '请输入'" :maxlength="maxLengthOf(field)" show-word-limit :disabled="field.readonly === true"></el-input>
              <el-input-number v-else-if="widgetOf(field) === 'number' || widgetOf(field) === 'amount'" v-model="formData[field.fieldKey]" :min="numberRule(field, 'min')" :max="numberRule(field, 'max')" :precision="precisionOf(field)" :step="stepOf(field)" :disabled="field.readonly === true" controls-position="right" style="width: 100%"></el-input-number>
              <el-date-picker v-else-if="widgetOf(field) === 'date'" v-model="formData[field.fieldKey]" type="date" value-format="yyyy-MM-dd" :placeholder="field.placeholder || '选择日期'" :disabled="field.readonly === true" style="width: 100%"></el-date-picker>
              <el-date-picker v-else-if="widgetOf(field) === 'datetime'" v-model="formData[field.fieldKey]" type="datetime" value-format="yyyy-MM-dd HH:mm:ss" :placeholder="field.placeholder || '选择日期时间'" :disabled="field.readonly === true" style="width: 100%"></el-date-picker>
              <el-select v-else-if="widgetOf(field) === 'dept' && deptOptions.length" v-model="formData[field.fieldKey]" :placeholder="field.placeholder || '请选择部门'" clearable filterable :disabled="field.readonly === true" style="width: 100%">
                <el-option v-for="opt in deptOptions" :key="opt.value" :label="opt.label" :value="opt.value"></el-option>
              </el-select>
              <el-select v-else-if="widgetOf(field) === 'user' && userOptions.length" v-model="formData[field.fieldKey]" :placeholder="field.placeholder || '请选择人员'" clearable filterable :disabled="field.readonly === true" style="width: 100%">
                <el-option v-for="opt in userOptions" :key="opt.value" :label="opt.label" :value="opt.value"></el-option>
              </el-select>
              <div v-else-if="widgetOf(field) === 'attachment'" class="attachment-field">
                <el-upload
                  action="/api/v1/files/upload"
                  :headers="uploadHeaders"
                  :http-request="attachmentHttpRequest(field)"
                  :before-upload="attachmentBeforeUpload(field)"
                  :multiple="true"
                  :show-file-list="false"
                  :accept="attachmentAccept"
                  :disabled="field.readonly === true">
                  <el-button size="mini" type="primary" icon="el-icon-upload2" :disabled="field.readonly === true">选择文件上传</el-button>
                  <span class="form-hint" style="margin-left: 8px;">支持 pdf/图片/office/zip，单文件 ≤20MB，可多选</span>
                </el-upload>
                <div v-if="attachmentUploading[field.fieldKey] > 0" class="attach-line is-uploading">
                  <i class="el-icon-loading"></i> 正在上传 {{ attachmentUploading[field.fieldKey] }} 个附件…
                </div>
                <div v-for="(item, index) in attachmentValue(field)" :key="'attach-' + field.fieldKey + '-' + index" class="attach-line">
                  <i class="el-icon-paperclip"></i>
                  <span class="attach-name">{{ item.fileName || ('附件 ' + (index + 1)) }}</span>
                  <span v-if="item.size" class="attach-size">{{ attachmentSizeText(item.size) }}</span>
                  <el-tag v-if="!item.fileId" size="mini" type="info" style="margin-left: 8px;">手工链接</el-tag>
                  <el-button type="text" size="mini" style="color: #f56c6c;" :disabled="field.readonly === true" @click="removeAttachment(field, index)">删除</el-button>
                </div>
                <div v-if="!attachmentValue(field).length && !attachmentUploading[field.fieldKey]" class="form-hint">未选择附件</div>
                <div style="margin-top: 4px;">
                  <el-button type="text" size="mini" @click="toggleManualAttachment(field.fieldKey)">
                    {{ attachmentManualOpen[field.fieldKey] ? '收起手工填写链接' : '手工填写附件链接（高级）' }}
                  </el-button>
                </div>
                <div v-if="attachmentManualOpen[field.fieldKey]" style="display: flex; gap: 8px; margin-top: 4px;">
                  <el-input v-model="attachmentManualUrl[field.fieldKey]" size="mini" placeholder="https://… 外部文件链接（不经过附件服务）" style="flex: 1;"></el-input>
                  <el-button size="mini" @click="addManualAttachment(field)">添加链接</el-button>
                </div>
              </div>
              <el-input v-else v-model="formData[field.fieldKey]" :placeholder="field.placeholder || '请输入'" :maxlength="maxLengthOf(field)" :disabled="field.readonly === true"></el-input>

              <div v-if="widgetOf(field) === 'attachment'" class="form-hint">附件随表单一起提交；上传失败时页面会显示可读错误，也可用「手工填写附件链接」作为降级方案</div>
              <div v-if="widgetOf(field) === 'dept' && !deptOptions.length" class="form-hint">{{ deptError ? '部门下拉不可用，已降级为手工输入部门名称' : '部门下拉暂无数据，可直接手工输入部门名称' }}</div>
              <div v-if="widgetOf(field) === 'user' && !userOptions.length" class="form-hint">{{ userError ? '人员下拉不可用，已降级为手工输入人员姓名' : '人员下拉暂无数据，可直接手工输入人员姓名' }}</div>
            </el-form-item>
          </el-col>
        </el-row>
      </el-form>
      <div v-if="schemaLoading" class="form-hint">正在加载表单定义…</div>
      <div v-else-if="!visibleFields.length && !schemaError" class="form-hint">该流程绑定表单没有可填写字段（fields 为空），填写标题后可直接提交。</div>
    </div>

    <div class="card start-cc-card">
      <div class="card-title">抄送人（可选）</div>
      <el-form label-width="120px" size="small">
        <el-form-item label="抄送人">
          <el-select v-model="ccUsers" multiple filterable remote :remote-method="onCcUserSearch" :loading="ccUserLoading" placeholder="搜索姓名 / 账号后选择抄送人" style="width: 100%" @change="onCcUsersChange">
            <el-option v-for="opt in ccUserOptions" :key="opt.value" :label="opt.label" :value="opt.value"></el-option>
          </el-select>
          <div class="form-hint">默认不选 = 不追加抄送人；选中的用户会收到抄送通知，最多 20 人。</div>
          <div v-if="ccUserError" class="form-hint">{{ ccUserError }}</div>
          <div v-if="ccUsers.length" class="form-hint">已选 {{ ccUsers.length }} 人：{{ ccUserSelectedText }}</div>
        </el-form-item>
      </el-form>
    </div>

    <el-alert v-if="draftError" :title="draftError" type="error" show-icon :closable="false" class="page-alert"></el-alert>
    <el-alert v-if="submitError" :title="submitError" type="error" show-icon :closable="false" class="page-alert"></el-alert>

    <div class="action-bar">
      <span class="action-tip">{{ titleHint }}<span v-if="hasDraft" style="margin-left: 8px;">· 草稿已保存，每 60 秒自动保存</span></span>
      <div class="action-buttons">
        <el-button @click="backToFlows">返回上一步</el-button>
        <el-button icon="el-icon-document" :loading="draftSaving" :disabled="autoSaveSaving || submitting" @click="saveDraft">保存草稿</el-button>
        <el-button type="primary" :loading="submitting" @click="submit">提交审批</el-button>
      </div>
    </div>
  </template>
</div>
`
  });
})(window.APP);
