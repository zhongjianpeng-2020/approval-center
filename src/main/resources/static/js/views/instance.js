/* 审批中心 · 审批详情 #/instance/:id（FE-02）
 * 数据契约：PLAN 3.3 第 29 号接口 GET /api/v1/instances/{id}
 * 界面：基本信息卡 + 表单快照只读渲染（form_schema.fields）+ 流程轨迹时间线 + 抄送人区块（data.ccUsers，空则不渲染）+ 底部审批操作区
 * 降级：接口未就绪 / 无权限 / 不存在时展示可读错误与重试入口，不伪造数据
 */
window.APP = window.APP || {};
(function (A) {
  'use strict';

  function isBlank(value) {
    if (value === null || value === undefined || value === '') { return true; }
    if (Object.prototype.toString.call(value) === '[object Array]') { return value.length === 0; }
    return false;
  }

  function toText(value) {
    if (value === null || value === undefined) { return ''; }
    return String(value);
  }

  window.Vue.component('instance-page', {
    props: {
      params: { type: Object, default: function () { return {}; } }
    },
    /* 转办 / 加签：与待办页共用 js/components/task-actions.js 的弹窗逻辑，成功后刷新详情 */
    mixins: [A.taskActionMixin({
      onSuccess: function () { this.load(); }
    })],
    data: function () {
      return {
        loading: false,
        loadError: '',
        errorCode: 0,
        detail: null,
        dictMap: {},
        dialogVisible: false,
        dialogAction: 'approve',
        submitting: false,
        withdrawing: false,
        urging: false,
        actionForm: { opinion: '', targetNodeCode: '' },
        returnableNodes: [],
        returnableError: '',
        downloadingId: ''
      };
    },
    computed: {
      instanceId: function () {
        return (this.params && this.params.id) || '';
      },
      inst: function () {
        return (this.detail && this.detail.instance) || {};
      },
      formData: function () {
        return (this.detail && this.detail.formData) || {};
      },
      formSchemaObj: function () {
        var raw = this.detail && this.detail.formSchema;
        if (!raw) { return null; }
        if (typeof raw === 'object') { return raw; }
        var parsed = A.safeJsonParse(raw);
        return parsed.ok ? parsed.value : null;
      },
      schemaError: function () {
        var raw = this.detail && this.detail.formSchema;
        if (!raw || typeof raw === 'object') { return ''; }
        var parsed = A.safeJsonParse(raw);
        return parsed.ok ? '' : ('表单结构解析失败（formSchema 不是合法 JSON）：' + parsed.error);
      },
      schemaFields: function () {
        var schema = this.formSchemaObj;
        var fields = (schema && schema.fields) || [];
        return fields.filter(function (field) {
          return field && field.fieldKey && !field.hidden;
        });
      },
      records: function () {
        var list = (this.detail && this.detail.records) || [];
        return list.slice().sort(function (a, b) {
          var left = A.parseDateTime(a && a.createTime);
          var right = A.parseDateTime(b && b.createTime);
          if (!left || !right) { return 0; }
          return left.getTime() - right.getTime();
        });
      },
      currentTasks: function () {
        return (this.detail && this.detail.currentTasks) || [];
      },
      /* 抄送人（GET /api/v1/instances/{id} 的 data.ccUsers 新增字段，原有字段不变） */
      ccUsers: function () {
        return (this.detail && this.detail.ccUsers) || [];
      },
      ccUnreadCount: function () {
        return this.ccUsers.filter(function (user) {
          return Number(user && user.readFlag) === 0;
        }).length;
      },
      canApprove: function () {
        return !!(this.detail && this.detail.canApprove);
      },
      /* 发起人撤回入口：GET /instances/{id} 的 data.canWithdraw === true 才展示（与 canApprove 独立） */
      canWithdraw: function () {
        return !!(this.detail && this.detail.canWithdraw === true);
      },
      /* 发起人 / 管理员催办入口：GET /instances/{id} 的 data.canUrge === true 才展示（仅发起人或管理员会看到） */
      canUrge: function () {
        return !!(this.detail && this.detail.canUrge === true);
      },
      /* 操作区提示：按当前可见操作组合拼接，避免出现多余分隔符 */
      actionTip: function () {
        var parts = [];
        if (this.canApprove) { parts.push('你是该单据的当前处理人，可执行审批操作'); }
        if (this.canWithdraw) { parts.push('你是该单据的发起人，可撤回审批'); }
        if (this.canUrge) { parts.push('你是该单据的发起人或管理员，可催办当前处理人'); }
        return parts.join('；');
      },
      statusInfo: function () {
        return A.instanceStatus(this.inst.status);
      },
      assigneeNames: function () {
        var names = this.currentTasks.map(function (task) {
          return task.assigneeName || '';
        }).filter(function (name) { return name; });
        return names.length ? names.join('、') : '—';
      },
      currentTask: function () {
        var tasks = this.currentTasks || [];
        var myId = toText(A.auth && A.auth.user ? A.auth.user.userId : '');
        var pending = tasks.filter(function (task) {
          return Number(task.taskStatus) === 0;
        });
        var i;
        for (i = 0; i < pending.length; i++) {
          if (toText(pending[i].assigneeId) === myId) { return pending[i]; }
        }
        return pending.length ? pending[0] : null;
      },
      dialogTitle: function () {
        if (this.dialogAction === 'reject') { return '拒绝审批'; }
        if (this.dialogAction === 'return') { return '退回审批'; }
        return '同意审批';
      }
    },
    created: function () {
      this.load();
    },
    methods: {
      load: function () {
        var self = this;
        if (!this.instanceId) {
          this.errorCode = 40001;
          this.loadError = '地址中缺少审批单 ID';
          return;
        }
        this.loading = true;
        this.loadError = '';
        this.errorCode = 0;
        A.api.instanceDetail(this.instanceId).then(function (data) {
          self.detail = data || null;
          self.loadDicts();
        }).catch(function (err) {
          self.detail = null;
          self.errorCode = (err && typeof err.code === 'number') ? err.code : -1;
          self.loadError = (err && err.message) || '审批详情加载失败，接口暂不可用';
        }).then(function () {
          self.loading = false;
        });
      },
      loadDicts: function () {
        var self = this;
        var types = [];
        this.schemaFields.forEach(function (field) {
          if (field.dictType && types.indexOf(field.dictType) < 0) { types.push(field.dictType); }
        });
        if (!types.length) { return; }
        Promise.all(types.map(function (type) {
          return A.api.dicts(type).then(function (list) {
            var map = {};
            (list || []).forEach(function (item) {
              map[toText(item.dictCode)] = item.dictLabel;
            });
            return { type: type, map: map };
          }).catch(function () {
            return { type: type, map: {} };
          });
        })).then(function (results) {
          var next = {};
          results.forEach(function (item) { next[item.type] = item.map; });
          self.dictMap = next;
        });
      },
      optionLabel: function (field, value) {
        var dict = this.dictMap[field.dictType];
        if (dict && dict[toText(value)] !== undefined) { return dict[toText(value)]; }
        var options = field.options || [];
        var i;
        for (i = 0; i < options.length; i++) {
          if (toText(options[i].value) === toText(value)) { return options[i].label; }
        }
        return '';
      },
      valueText: function (field) {
        var value = this.formData[field.fieldKey];
        if (isBlank(value)) { return '—'; }
        var widget = field.widget || 'text';
        if (widget === 'select' || widget === 'radio' || widget === 'dept' || widget === 'user') {
          return this.optionLabel(field, value) || toText(value);
        }
        if (widget === 'checkbox') {
          var self = this;
          var list = Object.prototype.toString.call(value) === '[object Array]' ? value : [value];
          return list.map(function (item) {
            return self.optionLabel(field, item) || toText(item);
          }).join('、');
        }
        return toText(value);
      },
      isFieldEmpty: function (field) {
        return isBlank(this.formData[field.fieldKey]);
      },
      attachmentItems: function (field) {
        var raw = this.formData[field.fieldKey];
        if (isBlank(raw)) { return []; }
        var list = Object.prototype.toString.call(raw) === '[object Array]' ? raw : toText(raw).split(',');
        var out = [];
        var i;
        for (i = 0; i < list.length; i++) {
          var item = list[i];
          if (isBlank(item)) { continue; }
          if (typeof item === 'string') {
            /* 旧数据：字符串（逗号分隔文本 / http 链接）按老逻辑展示 */
            var text = toText(item).trim();
            if (!text) { continue; }
            out.push({ fileId: '', name: text, url: /^https?:\/\//i.test(text) ? text : '', size: null });
          } else {
            /* 新数据：数组 [{fileId, fileName}]，点击后走 A.api.fileDownload 取 blob 保存 */
            var rawId = item.fileId;
            if (rawId === undefined || rawId === null || rawId === '') { rawId = item.id; }
            var fileId = toText(rawId);
            var name = item.fileName || item.name || item.url || item.fileUrl || ('附件 ' + (i + 1));
            var url = item.url || item.fileUrl || '';
            if (!url && /^https?:\/\//i.test(toText(item.fileName))) { url = toText(item.fileName); }
            out.push({
              fileId: fileId,
              name: toText(name),
              url: /^https?:\/\//i.test(url) ? url : '',
              size: (item.size === undefined || item.size === null) ? null : Number(item.size)
            });
          }
        }
        return out;
      },
      attachmentSizeText: function (size) {
        var bytes = Number(size);
        if (!bytes || bytes < 0) { return ''; }
        if (bytes < 1024) { return bytes + ' B'; }
        if (bytes < 1024 * 1024) { return (bytes / 1024).toFixed(1) + ' KB'; }
        return (bytes / (1024 * 1024)).toFixed(2) + ' MB';
      },
      /* 附件下载：不能 <a href> 直开（会丢 Authorization），先用 axios 取 blob 再触发保存 */
      downloadAttachment: function (file) {
        var self = this;
        if (!file || !file.fileId) { return; }
        if (this.downloadingId === file.fileId) { return; }
        this.downloadingId = file.fileId;
        A.api.fileDownload(file.fileId).then(function (blob) {
          self.saveBlob(blob, file.name || ('附件-' + file.fileId));
          self.$message.success('已开始下载：' + (file.name || file.fileId));
        }).catch(function (err) {
          self.$message.error('附件下载失败：' + ((err && err.message) || '接口暂不可用') +
            (file.fileId ? '（fileId：' + file.fileId + '）' : ''));
        }).then(function () {
          self.downloadingId = '';
        });
      },
      saveBlob: function (blob, fileName) {
        var content = blob;
        if (!content || (typeof content.size === 'number' && content.size === 0)) {
          throw new Error('附件内容为空或已被清理');
        }
        if (typeof window.Blob === 'function' && !(content instanceof window.Blob)) {
          content = new window.Blob([content]);
        }
        var url = window.URL && window.URL.createObjectURL ? window.URL.createObjectURL(content) : '';
        if (!url) { throw new Error('当前浏览器不支持触发文件下载'); }
        var link = document.createElement('a');
        link.href = url;
        link.download = fileName || 'attachment';
        link.style.display = 'none';
        document.body.appendChild(link);
        link.click();
        window.setTimeout(function () {
          if (link.parentNode) { link.parentNode.removeChild(link); }
          if (window.URL && window.URL.revokeObjectURL) { window.URL.revokeObjectURL(url); }
        }, 500);
      },
      fieldSpan: function (field) {
        var widget = field.widget || 'text';
        if (widget === 'textarea' || widget === 'attachment' || widget === 'checkbox') { return 24; }
        var span = parseInt(field.span, 10);
        if (!span || span >= 24) { return 12; }
        return span >= 12 ? 12 : span;
      },
      actionType: function (action) {
        if (action === 'APPROVE') { return 'success'; }
        if (action === 'REJECT') { return 'danger'; }
        if (action === 'RETURN') { return 'warning'; }
        if (action === 'SUBMIT' || action === 'WITHDRAW' || action === 'TERMINATE') { return 'primary'; }
        return 'info';
      },
      actionText: function (action) {
        return A.actionText(action);
      },
      isCcUserUnread: function (user) {
        return Number(user && user.readFlag) === 0;
      },
      /* 操作区入口：任务 ID 取 currentTask.taskId */
      openTaskTransfer: function () {
        this.openTransfer(this.currentTask && this.currentTask.taskId,
          (this.inst.title || '—') + '（' + (this.inst.instanceNo || '—') + '）');
      },
      openTaskAddSign: function () {
        this.openAddSign(this.currentTask && this.currentTask.taskId,
          (this.inst.title || '—') + '（' + (this.inst.instanceNo || '—') + '）');
      },
      /* 发起人撤回：二次确认后调 POST /instances/{id}/withdraw；
       * 接口 silent，失败在这里原样展示后端 msg；成功后刷新详情并刷新待办角标。 */
      withdrawInstance: function () {
        var self = this;
        if (this.withdrawing || !this.canWithdraw) { return; }
        this.$confirm('撤回后单据将变为已撤销，不可再审批', '撤回确认', {
          type: 'warning',
          confirmButtonText: '撤回',
          cancelButtonText: '取消'
        }).then(function () {
          self.withdrawing = true;
          A.api.withdrawInstance(self.instanceId).then(function () {
            self.$message.success('已撤回');
            if (A.bus) { A.bus.$emit('todo-count:refresh'); }
            self.load();
          }).catch(function (err) {
            self.$message.error((err && err.message) ? String(err.message) : '撤回失败，请稍后重试');
          }).then(function () {
            self.withdrawing = false;
          });
        }).catch(function () { /* 取消二次确认 */ });
      },
      /* 催办：POST /instances/{id}/urge（GET 详情 data.canUrge === true 才展示）；
       * 二次确认后调用，成功提示并刷新详情（轨迹会新增一条 action=URGE 的记录）；
       * 接口 silent，失败原样展示后端 msg（如 4 小时内重复催办 40001「催办过于频繁，请稍后再试」）。 */
      urgeInstance: function () {
        var self = this;
        if (this.urging || !this.canUrge) { return; }
        this.$confirm('确定向当前处理人发送催办通知吗？', '催办确认', {
          type: 'warning',
          confirmButtonText: '发送催办',
          cancelButtonText: '取消'
        }).then(function () {
          self.urging = true;
          A.api.urgeInstance(self.instanceId).then(function () {
            self.$message.success('已发送催办');
            self.load();
          }).catch(function (err) {
            self.$message.error((err && err.message) ? String(err.message) : '催办失败，请稍后重试');
          }).then(function () {
            self.urging = false;
          });
        }).catch(function () { /* 取消二次确认 */ });
      },
      /* 任务来源标记：GET /instances/{id} 的 currentTasks 每项新增 sourceType
       * （NORMAL / ADD_SIGN / TRANSFER，兼容后端数字 1/2/3）；字段缺失时返回空串、不渲染标签。 */
      taskSourceText: function (task) {
        var type = toText(task && task.sourceType).toUpperCase();
        if (type === 'ADD_SIGN' || type === '2') { return '加签'; }
        if (type === 'TRANSFER' || type === '3') { return '转办'; }
        if (type === 'DELEGATE' || type === '4') { return '委托'; }
        return '';
      },
      taskSourceTag: function (task) {
        var type = toText(task && task.sourceType).toUpperCase();
        if (type === 'ADD_SIGN' || type === '2') { return 'warning'; }
        return 'info';
      },
      /* 超时标记：当前任务可能带 timeoutFlag（1=已超时）或已过 dueTime；
       * 字段缺失（旧接口 / 其他来源）时返回 false，模板不渲染标签、不抛异常。 */
      taskTimeoutFlag: function (task) {
        if (!task) { return false; }
        if (Number(task.timeoutFlag) === 1) { return true; }
        var due = A.parseDateTime(task.dueTime);
        return !!(due && due.getTime() <= Date.now());
      },
      hasTimeoutTask: function () {
        var tasks = this.currentTasks || [];
        for (var i = 0; i < tasks.length; i++) {
          if (this.taskTimeoutFlag(tasks[i])) { return true; }
        }
        return false;
      },
      back: function () {
        if (window.history && window.history.length > 1) {
          window.history.back();
        } else {
          A.go('/todo');
        }
      },
      openDialog: function (action) {
        if (!this.currentTask) {
          this.$message.warning('当前没有可处理的审批任务');
          return;
        }
        this.dialogAction = action;
        this.actionForm.opinion = action === 'approve' ? '同意' : '';
        this.actionForm.targetNodeCode = '';
        this.returnableNodes = [];
        this.returnableError = '';
        this.dialogVisible = true;
        if (action === 'return') { this.loadReturnableNodes(this.instanceId); }
      },
      loadReturnableNodes: function (instanceId) {
        var self = this;
        A.api.returnableNodes(instanceId).then(function (list) {
          self.returnableNodes = list || [];
          if (!self.returnableNodes.length) {
            self.returnableError = '该实例暂无可退回节点';
          }
        }).catch(function (err) {
          self.returnableNodes = [];
          self.returnableError = '可退回节点加载失败：' + ((err && err.message) || '接口暂不可用');
        });
      },
      submitAction: function () {
        var self = this;
        if (!this.currentTask) {
          this.$message.warning('当前没有可处理的审批任务');
          return;
        }
        var opinion = (this.actionForm.opinion || '').trim();
        if (!opinion) {
          this.$message.warning('请填写处理意见');
          return;
        }
        if (opinion.length > 500) {
          this.$message.warning('处理意见不能超过 500 字');
          return;
        }
        if (this.dialogAction === 'return' && !this.actionForm.targetNodeCode) {
          this.$message.warning('请选择退回目标节点');
          return;
        }
        this.submitting = true;
        var taskId = this.currentTask.taskId;
        var request = A.api.approveTask(taskId, opinion);
        var successText = '已同意';
        if (this.dialogAction === 'reject') {
          request = A.api.rejectTask(taskId, opinion);
          successText = '已拒绝';
        } else if (this.dialogAction === 'return') {
          request = A.api.returnTask(taskId, opinion, this.actionForm.targetNodeCode);
          successText = '已退回';
        }
        request.then(function () {
          self.$message.success(successText);
          self.dialogVisible = false;
          if (A.bus) { A.bus.$emit('todo-count:refresh'); }
          self.load();
        }).catch(function () {
          /* 错误提示由 js/api.js 统一处理 */
        }).then(function () {
          self.submitting = false;
        });
      }
    },
    template: `
<div class="page" v-loading="loading">
  <div class="page-toolbar toolbar-row">
    <div>
      <el-button size="small" icon="el-icon-back" @click="back">返回</el-button>
      <span class="text-muted" style="margin-left: 10px;">审批详情</span>
    </div>
    <el-button size="small" icon="el-icon-refresh" @click="load">刷新</el-button>
  </div>

  <el-alert v-if="loadError && errorCode !== 40300 && errorCode !== 40400"
    :title="loadError" type="error" show-icon :closable="false"></el-alert>

  <div v-if="errorCode === 40300" class="empty-state">
    <i class="el-icon-lock"></i>
    <p>无权查看该审批单</p>
    <p class="empty-sub">{{ loadError }}</p>
    <el-button size="small" type="primary" plain @click="back">返回列表</el-button>
  </div>

  <div v-else-if="errorCode === 40400" class="empty-state">
    <i class="el-icon-document-delete"></i>
    <p>审批单不存在或已被删除</p>
    <p class="empty-sub">{{ loadError }}</p>
    <el-button size="small" type="primary" plain @click="back">返回列表</el-button>
  </div>

  <div v-else-if="!detail && !loading" class="empty-state">
    <i class="el-icon-warning-outline"></i>
    <p>接口暂不可用</p>
    <p class="empty-sub">{{ loadError || '审批详情加载失败，请确认后端服务已启动后重试' }}</p>
    <el-button size="small" type="primary" plain @click="load">重试</el-button>
  </div>

  <template v-else-if="detail">
    <div class="page-header detail-head">
      <div class="detail-title-row">
        <h3>{{ inst.title || '—' }}</h3>
        <el-tag :type="statusInfo.tag" size="small">{{ statusInfo.text }}</el-tag>
        <span class="detail-no">单号：{{ inst.instanceNo || '—' }}</span>
      </div>
      <div class="info-grid">
        <div class="info-item">
          <span class="info-label">流程模板</span>
          <span class="info-value">{{ inst.flowName || '—' }}<span class="text-muted" v-if="inst.flowCode">（{{ inst.flowCode }}）</span></span>
        </div>
        <div class="info-item">
          <span class="info-label">发起人</span>
          <span class="info-value">{{ inst.initiatorName || '—' }}<span class="text-muted" v-if="inst.deptName"> · {{ inst.deptName }}</span></span>
        </div>
        <div class="info-item">
          <span class="info-label">发起时间</span>
          <span class="info-value">{{ inst.startTime || '—' }}</span>
        </div>
        <div class="info-item">
          <span class="info-label">当前节点</span>
          <span class="info-value">{{ inst.currentNodeName || '—' }}</span>
        </div>
        <div class="info-item">
          <span class="info-label">结束时间</span>
          <span class="info-value">{{ inst.endTime || '—' }}</span>
        </div>
        <div class="info-item">
          <span class="info-label">当前处理人</span>
          <span class="info-value">
            <template v-if="currentTasks.length">
              <span v-for="(task, index) in currentTasks" :key="task.taskId || index" style="margin-right: 8px;">
                {{ task.assigneeName || '—' }}<el-tag v-if="taskSourceText(task)" size="mini" :type="taskSourceTag(task)" style="margin-left: 4px;">{{ taskSourceText(task) }}</el-tag><el-tag v-if="taskTimeoutFlag(task)" size="mini" type="danger" style="margin-left: 4px;">超时</el-tag>
              </span>
            </template>
            <span v-else>{{ assigneeNames }}</span>
          </span>
        </div>
      </div>
    </div>

    <el-row :gutter="12" class="detail-layout">
      <el-col :span="14">
        <div class="card">
          <div class="card-title">表单信息</div>
          <el-alert v-if="schemaError" :title="schemaError" type="warning" show-icon :closable="false" style="margin-bottom: 12px;"></el-alert>
          <el-form v-if="schemaFields.length" label-width="104px" size="small" class="snapshot-form">
            <el-row :gutter="16">
              <el-col v-for="field in schemaFields" :key="field.fieldKey" :span="fieldSpan(field)">
                <el-form-item :label="field.label || field.fieldKey">
                  <template v-if="field.widget === 'attachment'">
                    <div v-if="attachmentItems(field).length">
                      <div v-for="(file, index) in attachmentItems(field)" :key="'attach-' + index" class="attach-line">
                        <i class="el-icon-paperclip"></i>
                        <a v-if="file.fileId" href="#" class="attach-link" @click.prevent="downloadAttachment(file)">
                          {{ file.name }}<i v-if="downloadingId === file.fileId" class="el-icon-loading" style="margin-left: 6px;"></i><i v-else class="el-icon-download" style="margin-left: 6px;"></i>
                        </a>
                        <a v-else-if="file.url" :href="file.url" target="_blank" rel="noopener">{{ file.name }}</a>
                        <span v-else>{{ file.name }}</span>
                        <span v-if="file.size" class="attach-size">{{ attachmentSizeText(file.size) }}</span>
                      </div>
                    </div>
                    <div v-else class="snapshot-value is-empty">—</div>
                  </template>
                  <div v-else class="snapshot-value" :class="{ 'is-empty': isFieldEmpty(field) }">{{ valueText(field) }}</div>
                </el-form-item>
              </el-col>
            </el-row>
          </el-form>
          <div v-else class="text-muted">{{ schemaError ? '表单结构异常，无法渲染快照' : '该单据没有表单字段' }}</div>
        </div>
      </el-col>
      <el-col :span="10">
        <div class="card">
          <div class="card-title">流程轨迹</div>
          <el-timeline v-if="records.length">
            <el-timeline-item v-for="(record, index) in records" :key="record.recordId || index"
              :type="actionType(record.action)" :timestamp="record.createTime" placement="top">
              <div class="trace-node">
                {{ record.nodeName || '—' }}
                <el-tag size="mini" :type="actionType(record.action)" style="margin-left: 6px;">{{ actionText(record.action) }}</el-tag>
              </div>
              <div class="trace-meta">处理人：{{ record.operatorName || '—' }}<span v-if="record.targetNodeCode"> · 退回至 {{ record.targetNodeCode }}</span></div>
              <div class="trace-opinion" v-if="record.opinion">{{ record.opinion }}</div>
            </el-timeline-item>
            <el-timeline-item v-if="Number(inst.status) === 1 && currentTasks.length" type="primary" placement="top" hide-timestamp>
              <div class="trace-node">当前节点：{{ inst.currentNodeName || '—' }}</div>
              <div class="trace-meta">待 {{ assigneeNames }} 处理
                <el-tag v-if="hasTimeoutTask()" size="mini" type="danger" style="margin-left: 6px;">已超时</el-tag>
              </div>
            </el-timeline-item>
          </el-timeline>
          <div v-else class="text-muted">暂无审批记录</div>
        </div>
      </el-col>
    </el-row>

    <div class="card" v-if="ccUsers.length">
      <div class="card-title">抄送人<span class="text-muted" style="margin-left: 8px; font-weight: normal;">共 {{ ccUsers.length }} 人，未读 {{ ccUnreadCount }} 人</span></div>
      <div class="cc-user-tags">
        <el-tag v-for="(user, index) in ccUsers" :key="user.userId || index" size="small"
          :type="isCcUserUnread(user) ? 'danger' : 'info'"
          :effect="isCcUserUnread(user) ? 'dark' : 'plain'"
          style="margin: 0 8px 8px 0;">
          {{ user.userName || '—' }}<span v-if="isCcUserUnread(user)"> · 未读</span><span v-else> · 已读</span>
        </el-tag>
      </div>
    </div>

    <div class="action-bar" v-if="canApprove || canWithdraw || canUrge">
      <div class="action-tip">{{ actionTip }}</div>
      <div class="action-buttons">
        <template v-if="canApprove">
          <el-button type="primary" size="small" :disabled="!currentTask" @click="openDialog('approve')">同意</el-button>
          <el-button type="danger" size="small" :disabled="!currentTask" @click="openDialog('reject')">拒绝</el-button>
          <el-button size="small" :disabled="!currentTask" @click="openDialog('return')">退回</el-button>
          <el-button size="small" :disabled="!currentTask" @click="openTaskTransfer">转办</el-button>
          <el-button size="small" :disabled="!currentTask" @click="openTaskAddSign">加签</el-button>
        </template>
        <el-button v-if="canWithdraw" type="warning" size="small" :loading="withdrawing" @click="withdrawInstance">撤回</el-button>
        <el-button v-if="canUrge" size="small" icon="el-icon-bell" :loading="urging" @click="urgeInstance">催办</el-button>
      </div>
    </div>
  </template>

  <el-dialog :title="dialogTitle" :visible.sync="dialogVisible" width="520px" :close-on-click-modal="false">
    <div class="dialog-row" v-if="inst.title">{{ inst.title }}（{{ inst.instanceNo || '—' }}）</div>
    <el-form label-width="90px">
      <el-form-item v-if="dialogAction === 'return'" label="退回节点" required>
        <el-select v-model="actionForm.targetNodeCode" placeholder="请选择退回目标节点" style="width: 100%" :disabled="!returnableNodes.length">
          <el-option v-for="node in returnableNodes" :key="node.nodeCode" :label="node.nodeName" :value="node.nodeCode"></el-option>
        </el-select>
        <div v-if="returnableError" class="text-danger">{{ returnableError }}</div>
      </el-form-item>
      <el-form-item label="处理意见" required>
        <el-input type="textarea" v-model="actionForm.opinion" :rows="4" maxlength="500" show-word-limit placeholder="请填写处理意见（必填，不超过 500 字）"></el-input>
      </el-form-item>
    </el-form>
    <span slot="footer">
      <el-button @click="dialogVisible = false">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="submitAction">确定</el-button>
    </span>
  </el-dialog>

` + A.TASK_ACTION_DIALOG_HTML + `
</div>
`
  });
})(window.APP);
