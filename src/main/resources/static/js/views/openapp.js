/* 审批中心 · 开放应用 #/openapp
 * 后端契约（FE 与 BE 并行实现，逐字）：
 *   1 GET    /api/v1/open-apps        应用列表（数组，无分页包装）
 *       元素 {id, appKey, appName, callbackUrl, status, remark, createdTime}（不含 appSecret）
 *   2 POST   /api/v1/open-apps        body {appName, appKey, callbackUrl, remark}
 *       返回含 appSecret（**只返回一次**）；appKey 留空由后端自动生成
 *   3 PUT    /api/v1/open-apps/{id}/secret   重置并返回新 appSecret（**只返回一次**）
 *   4 POST   /api/v1/open-apps/{id}/disable  停用
 *   5 GET    /api/v1/open-apps/callback-logs?appKey&status&pageNum&pageSize
 *       回调日志 [{id, appKey, eventType, instanceNo, responseCode, retryCount, status, nextRetryTime, createdTime}]
 *   6 POST   /api/v1/open-apps/callback-logs/{id}/replay  重放
 *   7 PUT    /api/v1/open-apps/{id}          编辑 body {appName, callbackUrl, remark}（appKey 不可改）
 *   8 POST   /api/v1/open-apps/{id}/enable   启用已停用应用
 *
 * 页面结构：应用列表（名称 / AppKey / 回调地址 / 状态 / 创建时间 / 操作：编辑、重置密钥、启用 / 停用）
 *          + 回调日志（按 AppKey / 状态筛选，失败与死信可重放，重放二次确认）。
 * 密钥只显示一次：创建或重置成功后弹出不可关闭的对话框（无右上角 ×、禁用 ESC、禁用点击遮罩关闭），
 *   展示 appSecret 全文 + 复制按钮 + 「关闭后无法再次查看，请立即保存」警示；
 *   关闭后立即从组件状态清空，列表 / 日志 / 表单中都不缓存、不回显密钥。
 * 降级约定：
 *   - 编辑 / 启用接口 silent：失败时由编辑弹窗 / 页面原样展示后端 msg（如 40001 回调地址格式、40400 不存在）；
 *   - 应用列表与回调日志均 silent 加载：接口未就绪时只在对应区块行内提示，不整页白屏、不弹全局错误；
 *   - 40300（权限不足）时整页显示「仅管理员可见」灰条空状态（管理菜单权限码 system:user:list）；
 *   - status 字段后端枚举值域未写死：应用状态兼容 ACTIVE/ENABLED/1、DISABLED/STOPPED/0 等字符串与数字；
 *     回调状态兼容 SUCCESS / FAIL(ED) / DEAD(LETTER) 及中文，无法识别时原样展示，绝不把 undefined 摆到界面。
 */
window.APP = window.APP || {};
(function (A) {
  'use strict';

  var MAX_APP_NAME = 100;
  var MAX_APP_KEY = 64;
  var MAX_CALLBACK = 255;
  var MAX_REMARK = 200;
  var APP_KEY_PATTERN = /^[A-Za-z0-9_]+$/;
  var CALLBACK_PATTERN = /^https?:\/\/[^\s]+$/i;

  function toText(value) {
    return (value === null || value === undefined) ? '' : String(value);
  }

  function trimText(value) {
    return toText(value).replace(/^\s+/, '').replace(/\s+$/, '');
  }

  function isArray(value) {
    return Object.prototype.toString.call(value) === '[object Array]';
  }

  /* 创建 / 重置响应中的 appSecret：兼容 {appSecret}、{secret}、纯字符串三种返回 */
  function pickSecret(data) {
    if (!data) { return ''; }
    if (typeof data === 'string') { return data; }
    var secret = data.appSecret;
    if (secret === null || secret === undefined || secret === '') { secret = data.secret; }
    return (secret === null || secret === undefined) ? '' : String(secret);
  }

  function fmtTime(value) {
    if (!value) { return '—'; }
    return A.formatDateTime ? A.formatDateTime(value) : toText(value);
  }

  /* 应用状态（见文件头降级约定）：未知值原样展示，不臆测可用性 */
  function appStatusOf(row) {
    var raw = toText(row && row.status).trim();
    var key = raw.toUpperCase();
    if (key === 'DISABLED' || key === 'STOPPED' || key === 'OFF' ||
      raw === '停用' || raw === '已停用' || key === '0') {
      return { enabled: false, disabled: true, text: '已停用', tag: 'info' };
    }
    if (key === 'ACTIVE' || key === 'ENABLED' || key === 'ON' ||
      raw === '启用' || raw === '正常' || key === '1') {
      return { enabled: true, disabled: false, text: '启用中', tag: 'success' };
    }
    if (raw) { return { enabled: false, disabled: false, text: raw, tag: 'info' }; }
    return { enabled: false, disabled: false, text: '未知', tag: 'info' };
  }

  /* 回调日志状态：成功 / 失败 / 死信（含待重试等别名）；可重放 = 非成功 */
  function logStatusOf(row) {
    var raw = toText(row && row.status).trim();
    var key = raw.toUpperCase();
    if (key === 'SUCCESS' || key === 'SENT' || key === 'OK' || raw === '成功') {
      return { text: '成功', tag: 'success', replayable: false };
    }
    if (key === 'DEAD' || key === 'DEAD_LETTER' || key === 'DEADLETTER' ||
      key === 'EXHAUSTED' || raw === '死信') {
      return { text: '死信', tag: 'danger', replayable: true };
    }
    if (key === 'FAIL' || key === 'FAILED' || key === 'ERROR' || key === 'RETRY' || raw === '失败') {
      return { text: '失败', tag: 'danger', replayable: true };
    }
    if (key === 'PENDING' || key === 'WAITING' || raw === '待重试') {
      return { text: '待重试', tag: 'warning', replayable: true };
    }
    if (raw) { return { text: raw, tag: 'info', replayable: true }; }
    return { text: '—', tag: 'info', replayable: false };
  }

  function emptyForm() {
    return { appName: '', appKey: '', callbackUrl: '', remark: '' };
  }

  function emptyEditForm() {
    return { appName: '', callbackUrl: '', remark: '' };
  }

  /* 新建 / 编辑共用同一套字段校验（appName 必填、callbackUrl 可空但填则 http(s)://、remark 长度） */
  var APP_NAME_RULES = [
    { required: true, message: '请输入应用名称', trigger: 'blur' },
    { max: MAX_APP_NAME, message: '应用名称不超过 ' + MAX_APP_NAME + ' 个字符', trigger: 'blur' }
  ];
  var CALLBACK_URL_RULES = [{
    validator: function (rule, value, callback) {
      var text = trimText(value);
      if (!text) { callback(); return; }
      if (text.length > MAX_CALLBACK) {
        callback(new Error('回调地址不超过 ' + MAX_CALLBACK + ' 个字符'));
        return;
      }
      if (!CALLBACK_PATTERN.test(text)) {
        callback(new Error('回调地址需以 http:// 或 https:// 开头'));
        return;
      }
      callback();
    },
    trigger: 'blur'
  }];
  var REMARK_RULES = [
    { max: MAX_REMARK, message: '备注不超过 ' + MAX_REMARK + ' 字', trigger: 'blur' }
  ];

  window.Vue.component('openapp-page', {
    props: {
      params: { type: Object, default: function () { return {}; } }
    },
    data: function () {
      return {
        loading: false,
        loadError: '',
        denied: false,
        rows: [],
        logLoading: false,
        logError: '',
        logRows: [],
        logTotal: 0,
        logQuery: { appKey: '', status: '', pageNum: 1, pageSize: 10 },
        logStatusOptions: [
          { value: '', label: '全部状态' },
          { value: 'SUCCESS', label: '成功' },
          { value: 'FAIL', label: '失败' },
          { value: 'DEAD', label: '死信' }
        ],
        createVisible: false,
        submitting: false,
        createForm: emptyForm(),
        createRules: {
          appName: APP_NAME_RULES,
          appKey: [{
            validator: function (rule, value, callback) {
              var text = trimText(value);
              if (!text) { callback(); return; }
              if (text.length > MAX_APP_KEY) {
                callback(new Error('AppKey 不超过 ' + MAX_APP_KEY + ' 个字符'));
                return;
              }
              if (!APP_KEY_PATTERN.test(text)) {
                callback(new Error('AppKey 仅支持字母、数字、下划线'));
                return;
              }
              callback();
            },
            trigger: 'blur'
          }],
          callbackUrl: CALLBACK_URL_RULES,
          remark: REMARK_RULES
        },
        editVisible: false,
        editSubmitting: false,
        editId: '',
        editAppKey: '',
        editForm: emptyEditForm(),
        editRules: {
          appName: APP_NAME_RULES,
          callbackUrl: CALLBACK_URL_RULES,
          remark: REMARK_RULES
        },
        secretVisible: false,
        secretValue: '',
        secretCopied: false,
        secretAppName: '',
        secretAppKey: '',
        secretClearTimer: null
      };
    },
    computed: {
      /* 与 layout.hasPerm 同口径：未就绪 / 无权限码一律 fail-closed */
      canManage: function () {
        if (!A.auth || A.auth.ready !== true) { return false; }
        var perms = A.auth.perms || [];
        if (perms.length === 0) { return false; }
        if (perms.indexOf('*') >= 0) { return true; }
        return perms.indexOf('system:user:list') >= 0;
      },
      appOptions: function () {
        return (this.rows || []).map(function (row) {
          var key = toText(row && row.appKey);
          var name = toText(row && row.appName) || '未命名应用';
          return { value: key, label: key ? (name + '（' + key + '）') : name };
        }).filter(function (item) { return !!item.value; });
      }
    },
    created: function () {
      if (!this.canManage) {
        this.denied = true;
        return;
      }
      this.loadList();
      this.loadLogs();
    },
    beforeDestroy: function () {
      if (this.secretClearTimer) { window.clearTimeout(this.secretClearTimer); }
    },
    methods: {
      /* ---------- 应用列表 ---------- */
      loadList: function () {
        var self = this;
        if (!this.canManage) {
          this.denied = true;
          this.rows = [];
          return;
        }
        this.loading = true;
        this.loadError = '';
        A.api.openAppList().then(function (data) {
          self.denied = false;
          self.rows = isArray(data) ? data : ((data && data.list) || []);
        }).catch(function (err) {
          self.rows = [];
          if (err && Number(err.code) === 40300) {
            self.denied = true;
          } else {
            self.loadError = '应用列表加载失败：' + ((err && err.message) || '接口暂不可用');
          }
        }).then(function () {
          self.loading = false;
        });
      },
      /* ---------- 回调日志（按 AppKey / 状态分页筛选） ---------- */
      loadLogs: function () {
        var self = this;
        if (!this.canManage) {
          this.denied = true;
          this.logRows = [];
          this.logTotal = 0;
          return;
        }
        this.logLoading = true;
        this.logError = '';
        var params = { pageNum: this.logQuery.pageNum, pageSize: this.logQuery.pageSize };
        var appKey = trimText(this.logQuery.appKey);
        if (appKey) { params.appKey = appKey; }
        var status = trimText(this.logQuery.status);
        if (status) { params.status = status; }
        A.api.openCallbackLogs(params).then(function (data) {
          self.denied = false;
          var list = isArray(data) ? data : ((data && data.list) || []);
          self.logRows = list;
          self.logTotal = (data && typeof data.total === 'number') ? data.total : list.length;
        }).catch(function (err) {
          self.logRows = [];
          self.logTotal = 0;
          if (err && Number(err.code) === 40300) {
            self.denied = true;
          } else {
            self.logError = '回调日志加载失败：' + ((err && err.message) || '接口暂不可用');
          }
        }).then(function () {
          self.logLoading = false;
        });
      },
      searchLogs: function () {
        this.logQuery.pageNum = 1;
        this.loadLogs();
      },
      resetLogs: function () {
        this.logQuery.appKey = '';
        this.logQuery.status = '';
        this.logQuery.pageNum = 1;
        this.loadLogs();
      },
      onLogPageChange: function (page) {
        this.logQuery.pageNum = page;
        this.loadLogs();
      },
      onLogSizeChange: function (size) {
        this.logQuery.pageSize = size;
        this.logQuery.pageNum = 1;
        this.loadLogs();
      },
      /* ---------- 新建应用 ---------- */
      clearCreateValidate: function () {
        var self = this;
        this.$nextTick(function () {
          if (self.$refs.createForm) { self.$refs.createForm.clearValidate(); }
        });
      },
      openCreate: function () {
        this.createForm = emptyForm();
        this.createVisible = true;
        this.clearCreateValidate();
      },
      submitCreate: function () {
        var self = this;
        if (this.submitting) { return; }
        if (!this.$refs.createForm) { return; }
        this.$refs.createForm.validate(function (valid) {
          if (!valid) { return; }
          var payload = {
            appName: trimText(self.createForm.appName),
            appKey: trimText(self.createForm.appKey),
            callbackUrl: trimText(self.createForm.callbackUrl),
            remark: trimText(self.createForm.remark)
          };
          self.submitting = true;
          A.api.openAppCreate(payload).then(function (data) {
            self.createVisible = false;
            var appKey = toText(data && data.appKey) || payload.appKey;
            var appName = toText(data && data.appName) || payload.appName;
            self.loadList();
            /* 密钥只在这一刻存在于内存，弹窗关闭即清空 */
            self.showSecret(appName, appKey, pickSecret(data));
          }).catch(function (err) {
            if (err && Number(err.code) === 40300) {
              self.createVisible = false;
              self.denied = true;
            }
            /* 其他错误（重名 AppKey 等）由 api.js 原样弹出后端 msg，不重复提示 */
          }).then(function () {
            self.submitting = false;
          });
        });
      },
      /* ---------- 编辑应用（appKey 只读不可改） ---------- */
      clearEditValidate: function () {
        var self = this;
        this.$nextTick(function () {
          if (self.$refs.editForm) { self.$refs.editForm.clearValidate(); }
        });
      },
      openEdit: function (row) {
        var id = toText(row && row.id);
        if (!id) {
          this.$message.warning('该应用缺少 id，无法编辑');
          return;
        }
        this.editId = id;
        this.editAppKey = toText(row && row.appKey);
        this.editForm = {
          appName: toText(row && row.appName),
          callbackUrl: toText(row && row.callbackUrl),
          remark: toText(row && row.remark)
        };
        this.editVisible = true;
        this.clearEditValidate();
      },
      submitEdit: function () {
        var self = this;
        if (this.editSubmitting) { return; }
        if (!this.editId) {
          this.$message.warning('该应用缺少 id，无法编辑');
          return;
        }
        if (!this.$refs.editForm) { return; }
        this.$refs.editForm.validate(function (valid) {
          if (!valid) { return; }
          var payload = {
            appName: trimText(self.editForm.appName),
            callbackUrl: trimText(self.editForm.callbackUrl),
            remark: trimText(self.editForm.remark)
          };
          self.editSubmitting = true;
          A.api.openAppUpdate(self.editId, payload).then(function () {
            self.editVisible = false;
            self.$message.success('已保存');
            self.loadList();
          }).catch(function (err) {
            /* silent 接口：原样展示后端 msg（如 40001 回调地址格式、40400 不存在） */
            self.$message.error((err && err.message) || '保存失败');
            if (err && Number(err.code) === 40300) {
              self.editVisible = false;
              self.denied = true;
            }
          }).then(function () {
            self.editSubmitting = false;
          });
        });
      },
      /* ---------- 密钥只显示一次 ---------- */
      showSecret: function (appName, appKey, secret) {
        var self = this;
        if (this.secretClearTimer) {
          window.clearTimeout(this.secretClearTimer);
          this.secretClearTimer = null;
        }
        this.secretAppName = toText(appName) || '—';
        this.secretAppKey = toText(appKey);
        this.secretValue = toText(secret);
        this.secretCopied = false;
        this.secretVisible = true;
        if (!this.secretValue) {
          this.$message.warning('接口未返回 appSecret，请确认创建 / 重置接口按契约返回该字段');
        }
      },
      closeSecret: function () {
        var self = this;
        if (this.secretValue && this.secretCopied !== true) {
          /* 不阻断关闭（契约要求用户显式确认），但再提醒一次 */
          this.$message.warning('请确认已保存 AppSecret：关闭后将无法再次查看');
        }
        this.secretVisible = false;
        this.secretClearTimer = window.setTimeout(function () {
          self.secretValue = '';
          self.secretCopied = false;
          self.secretAppName = '';
          self.secretAppKey = '';
          self.secretClearTimer = null;
        }, 300);
      },
      copySecret: function () {
        var self = this;
        var text = this.secretValue;
        if (!text) { this.$message.warning('没有可复制的密钥'); return; }
        var nav = window.navigator;
        if (nav && nav.clipboard && typeof nav.clipboard.writeText === 'function') {
          nav.clipboard.writeText(text).then(function () {
            self.secretCopied = true;
            self.$message.success('密钥已复制到剪贴板');
          }, function () {
            self.copySecretFallback(text);
          });
          return;
        }
        this.copySecretFallback(text);
      },
      copySecretFallback: function (text) {
        var area = document.createElement('textarea');
        area.value = text;
        area.setAttribute('readonly', 'readonly');
        area.style.position = 'fixed';
        area.style.left = '-9999px';
        area.style.top = '0';
        document.body.appendChild(area);
        area.select();
        var ok = false;
        try { ok = document.execCommand('copy'); } catch (e) { ok = false; }
        if (area.parentNode) { area.parentNode.removeChild(area); }
        if (ok) {
          this.secretCopied = true;
          this.$message.success('密钥已复制到剪贴板');
        } else {
          this.$message.warning('自动复制失败：请单击密钥框（整段选中）后手动复制');
        }
      },
      /* ---------- 重置密钥 / 停用 ---------- */
      resetSecret: function (row) {
        var self = this;
        var name = toText(row && row.appName) || '该应用';
        var id = toText(row && row.id);
        if (!id) {
          this.$message.warning('该应用缺少 id，无法重置密钥');
          return;
        }
        this.$confirm('重置后「' + name + '」的旧 AppSecret 立即失效，第三方系统需改用新密钥。确定重置吗？', '重置密钥', {
          type: 'warning',
          confirmButtonText: '重置',
          cancelButtonText: '取消'
        }).then(function () {
          return A.api.openAppResetSecret(id);
        }).then(function (data) {
          self.loadList();
          /* 新密钥同样只显示一次，弹不可关闭的对话框 */
          self.showSecret(toText(row && row.appName), toText(data && data.appKey) || toText(row && row.appKey), pickSecret(data));
        }).catch(function (err) {
          if (err && Number(err.code) === 40300) { self.denied = true; }
          /* 取消确认框 / 接口失败（api.js 已弹错误）均不额外提示 */
        });
      },
      disable: function (row) {
        var self = this;
        var name = toText(row && row.appName) || '该应用';
        var id = toText(row && row.id);
        if (!id) {
          this.$message.warning('该应用缺少 id，无法停用');
          return;
        }
        this.$confirm('停用后「' + name + '」将不能继续接收审批事件回调，第三方系统调用也会被拒绝。确定停用吗？', '停用应用', {
          type: 'warning',
          confirmButtonText: '停用',
          cancelButtonText: '取消'
        }).then(function () {
          return A.api.openAppDisable(id);
        }).then(function () {
          self.$message.success('已停用');
          self.loadList();
        }).catch(function (err) {
          if (err && Number(err.code) === 40300) { self.denied = true; }
        });
      },
      enable: function (row) {
        var self = this;
        var name = toText(row && row.appName) || '该应用';
        var id = toText(row && row.id);
        if (!id) {
          this.$message.warning('该应用缺少 id，无法启用');
          return;
        }
        this.$confirm('启用后「' + name + '」可继续调用 OpenAPI 与接收回调，确定启用吗？', '启用应用', {
          type: 'warning',
          confirmButtonText: '启用',
          cancelButtonText: '取消'
        }).then(function () {
          return A.api.openAppEnable(id);
        }).then(function () {
          self.$message.success('已启用');
          self.loadList();
        }).catch(function (err) {
          if (err === 'cancel' || err === 'close') { return; }
          /* silent 接口：原样展示后端 msg（如 40400 不存在） */
          self.$message.error((err && err.message) || '启用失败');
          if (err && Number(err.code) === 40300) { self.denied = true; }
        });
      },
      /* ---------- 重放回调（二次确认） ---------- */
      replay: function (row) {
        var self = this;
        var id = toText(row && row.id);
        if (!id) {
          this.$message.warning('该日志缺少 id，无法重放');
          return;
        }
        var label = toText(row && row.eventType) || '该回调';
        var no = toText(row && row.instanceNo);
        this.$confirm('确定重放回调日志「' + label + (no ? ('（单号 ' + no + '）') : '') + '」吗？重放会再次向应用回调地址推送相同事件。', '重放回调', {
          type: 'warning',
          confirmButtonText: '重放',
          cancelButtonText: '取消'
        }).then(function () {
          return A.api.openCallbackReplay(id);
        }).then(function () {
          self.$message.success('已提交重放');
          self.loadLogs();
        }).catch(function (err) {
          if (err && Number(err.code) === 40300) { self.denied = true; }
        });
      },
      /* ---------- 模板展示包装 ---------- */
      appStatusOf: function (row) { return appStatusOf(row); },
      logStatusOf: function (row) { return logStatusOf(row); },
      fmtTime: function (value) { return fmtTime(value); },
      codeText: function (value) { return toText(value) || '—'; },
      cellText: function (value) { return toText(value) || '—'; }
    },
    template: `
<div class="page openapp-page">
  <div class="page-toolbar">
    <div class="toolbar-row">
      <div class="page-sub">
        开放应用供第三方系统对接审批中心：每个应用有独立 AppKey / AppSecret，配置回调地址后可接收审批事件回调。<br>
        AppSecret 仅在创建或重置成功时显示一次，关闭弹窗后无法再次查看，请立即保存。
      </div>
      <div class="toolbar-actions" v-if="!denied">
        <el-button type="primary" size="small" icon="el-icon-plus" @click="openCreate">新建应用</el-button>
      </div>
    </div>
  </div>

  <div v-if="denied" class="empty-state">
    <i class="el-icon-lock"></i>
    <p>仅管理员可见</p>
    <p class="empty-sub">开放应用管理需要 system:user:list 权限，当前账号无权查看，请联系管理员。</p>
  </div>

  <div v-else class="oa-body">
    <div class="card">
      <div class="dl-card-head">
        <h4 class="card-title">开放应用</h4>
        <div class="dl-card-actions">
          <span class="page-sub">共 {{ rows.length }} 个应用</span>
          <el-button type="text" size="mini" icon="el-icon-refresh" @click="loadList">刷新</el-button>
        </div>
      </div>
      <el-alert v-if="loadError" :title="loadError" type="error" show-icon :closable="false" class="page-alert"></el-alert>
      <el-table v-loading="loading" :data="rows" border stripe size="small" class="data-table" empty-text="暂无开放应用">
        <el-table-column label="应用名称" min-width="150" show-overflow-tooltip>
          <template slot-scope="scope">
            <span class="oa-cell-main">{{ scope.row.appName || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="AppKey" min-width="150" show-overflow-tooltip>
          <template slot-scope="scope">
            <span class="oa-mono">{{ scope.row.appKey || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="回调地址" min-width="220" show-overflow-tooltip>
          <template slot-scope="scope">
            <span class="oa-url">{{ scope.row.callbackUrl || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="92" align="center">
          <template slot-scope="scope">
            <el-tag size="mini" :type="appStatusOf(scope.row).tag">{{ appStatusOf(scope.row).text }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="创建时间" width="165">
          <template slot-scope="scope">{{ fmtTime(scope.row.createdTime) }}</template>
        </el-table-column>
        <el-table-column label="备注" min-width="150" show-overflow-tooltip>
          <template slot-scope="scope">{{ scope.row.remark || '—' }}</template>
        </el-table-column>
        <el-table-column label="操作" width="170" align="center">
          <template slot-scope="scope">
            <div class="oa-op-btns">
              <span class="oa-op-line">
                <el-button type="text" size="mini" @click="openEdit(scope.row)">编辑</el-button>
                <el-button type="text" size="mini" @click="resetSecret(scope.row)">重置密钥</el-button>
              </span>
              <span class="oa-op-line">
                <el-button v-if="appStatusOf(scope.row).enabled" type="text" size="mini" class="text-danger" @click="disable(scope.row)">停用</el-button>
                <el-button v-else-if="appStatusOf(scope.row).disabled" type="text" size="mini" @click="enable(scope.row)">启用</el-button>
              </span>
            </div>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <div class="card">
      <div class="dl-card-head">
        <h4 class="card-title">回调日志</h4>
        <div class="dl-card-actions">
          <div class="oa-log-filters">
            <el-select v-model="logQuery.appKey" size="mini" filterable clearable allow-create default-first-option
              placeholder="全部应用（按 AppKey 筛选）" @change="searchLogs">
              <el-option v-for="item in appOptions" :key="item.value" :label="item.label" :value="item.value"></el-option>
            </el-select>
            <el-select v-model="logQuery.status" size="mini" @change="searchLogs">
              <el-option v-for="item in logStatusOptions" :key="item.value" :label="item.label" :value="item.value"></el-option>
            </el-select>
            <el-button type="primary" size="mini" icon="el-icon-search" @click="searchLogs">查询</el-button>
            <el-button type="text" size="mini" icon="el-icon-refresh" @click="loadLogs">刷新</el-button>
            <el-button type="text" size="mini" @click="resetLogs">重置</el-button>
          </div>
        </div>
      </div>
      <el-alert v-if="logError" :title="logError" type="error" show-icon :closable="false" class="page-alert"></el-alert>
      <el-table v-loading="logLoading" :data="logRows" border stripe size="small" class="data-table" empty-text="暂无回调日志">
        <el-table-column label="回调时间" width="165">
          <template slot-scope="scope">{{ fmtTime(scope.row.createdTime) }}</template>
        </el-table-column>
        <el-table-column label="AppKey" min-width="140" show-overflow-tooltip>
          <template slot-scope="scope"><span class="oa-mono">{{ cellText(scope.row.appKey) }}</span></template>
        </el-table-column>
        <el-table-column label="事件类型" min-width="140" show-overflow-tooltip>
          <template slot-scope="scope">{{ cellText(scope.row.eventType) }}</template>
        </el-table-column>
        <el-table-column label="单号" min-width="150" show-overflow-tooltip>
          <template slot-scope="scope"><span class="oa-mono">{{ cellText(scope.row.instanceNo) }}</span></template>
        </el-table-column>
        <el-table-column label="响应码" width="88" align="center">
          <template slot-scope="scope">{{ codeText(scope.row.responseCode) }}</template>
        </el-table-column>
        <el-table-column label="重试次数" width="86" align="center">
          <template slot-scope="scope">{{ scope.row.retryCount === null || scope.row.retryCount === undefined ? '—' : scope.row.retryCount }}</template>
        </el-table-column>
        <el-table-column label="状态" width="92" align="center">
          <template slot-scope="scope">
            <el-tag size="mini" :type="logStatusOf(scope.row).tag">{{ logStatusOf(scope.row).text }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="下次重试" width="165">
          <template slot-scope="scope">{{ fmtTime(scope.row.nextRetryTime) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="88" align="center">
          <template slot-scope="scope">
            <el-button v-if="logStatusOf(scope.row).replayable" type="text" size="mini" @click="replay(scope.row)">重放</el-button>
            <span v-else class="page-sub">—</span>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination class="pager" background layout="total, sizes, prev, pager, next, jumper"
        :total="logTotal" :current-page="logQuery.pageNum" :page-size="logQuery.pageSize"
        :page-sizes="[10, 20, 50]"
        @current-change="onLogPageChange" @size-change="onLogSizeChange"></el-pagination>
    </div>
  </div>

  <el-dialog title="新建开放应用" :visible.sync="createVisible" width="560px" :close-on-click-modal="false">
    <el-form ref="createForm" :model="createForm" :rules="createRules" label-width="92px" size="small">
      <el-form-item label="应用名称" prop="appName">
        <el-input v-model="createForm.appName" :maxlength="100" clearable placeholder="如：OA 待办同步"></el-input>
      </el-form-item>
      <el-form-item label="AppKey" prop="appKey">
        <el-input v-model="createForm.appKey" :maxlength="64" clearable placeholder="留空自动生成；仅字母、数字、下划线"></el-input>
        <div class="form-hint">留空由服务端自动生成；自定义时仅支持字母、数字、下划线，需全局唯一</div>
      </el-form-item>
      <el-form-item label="回调地址" prop="callbackUrl">
        <el-input v-model="createForm.callbackUrl" :maxlength="255" clearable placeholder="选填，如 https://oa.example.com/api/approval/callback"></el-input>
        <div class="form-hint">留空表示暂不接收回调；填写时需以 http:// 或 https:// 开头</div>
      </el-form-item>
      <el-form-item label="备注" prop="remark">
        <el-input type="textarea" v-model="createForm.remark" :rows="3" :maxlength="200" show-word-limit placeholder="用途说明（可选，不超过 200 字）"></el-input>
      </el-form-item>
    </el-form>
    <span slot="footer">
      <el-button @click="createVisible = false">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="submitCreate">确定创建</el-button>
    </span>
  </el-dialog>

  <el-dialog title="编辑应用" :visible.sync="editVisible" width="560px" :close-on-click-modal="false">
    <el-form ref="editForm" :model="editForm" :rules="editRules" label-width="92px" size="small">
      <el-form-item label="应用名称" prop="appName">
        <el-input v-model="editForm.appName" :maxlength="100" clearable placeholder="如：OA 待办同步"></el-input>
      </el-form-item>
      <el-form-item label="AppKey">
        <span class="oa-mono oa-edit-key">{{ editAppKey || '—' }}</span>
        <div class="form-hint">AppKey 创建后不可修改</div>
      </el-form-item>
      <el-form-item label="回调地址" prop="callbackUrl">
        <el-input v-model="editForm.callbackUrl" :maxlength="255" clearable placeholder="选填，如 https://oa.example.com/api/approval/callback"></el-input>
        <div class="form-hint">留空表示暂不接收回调；填写时需以 http:// 或 https:// 开头</div>
      </el-form-item>
      <el-form-item label="备注" prop="remark">
        <el-input type="textarea" v-model="editForm.remark" :rows="3" :maxlength="200" show-word-limit placeholder="用途说明（可选，不超过 200 字）"></el-input>
      </el-form-item>
    </el-form>
    <span slot="footer">
      <el-button @click="editVisible = false">取消</el-button>
      <el-button type="primary" :loading="editSubmitting" @click="submitEdit">保存</el-button>
    </span>
  </el-dialog>

  <el-dialog title="AppSecret（仅显示一次）" :visible.sync="secretVisible" width="580px"
    :close-on-click-modal="false" :close-on-press-escape="false" :show-close="false">
    <el-alert type="error" show-icon :closable="false" title="关闭后无法再次查看，请立即保存！">
      <div class="oa-secret-warn">AppSecret 只在创建 / 重置成功的响应里返回一次，应用列表与回调日志均不会再次显示。请立即复制并保存到安全位置；如怀疑泄露，请到应用列表点击「重置密钥」。</div>
    </el-alert>
    <div class="oa-secret-meta">应用：{{ secretAppName || '—' }}<span v-if="secretAppKey" class="oa-secret-key">（AppKey：{{ secretAppKey }}）</span></div>
    <div class="oa-secret-box" :class="{ 'is-empty': !secretValue }">{{ secretValue || '（接口未返回 appSecret，请检查后端返回字段）' }}</div>
    <div class="oa-secret-actions">
      <el-button type="primary" size="small" icon="el-icon-document-copy" :disabled="!secretValue" @click="copySecret">{{ secretCopied ? '已复制' : '复制密钥' }}</el-button>
      <span class="form-hint">密钥框可单击整段选中；复制失败时请手动复制</span>
    </div>
    <span slot="footer">
      <el-button type="primary" @click="closeSecret">我已保存，关闭</el-button>
    </span>
  </el-dialog>
</div>
`
  });
})(window.APP);
