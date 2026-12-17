/* 审批中心 · 待办页 #/todo（表格 + 分页 + 同意/拒绝/退回弹窗） */
window.APP = window.APP || {};
(function (A) {
  'use strict';

  window.Vue.component('todo-page', {
    props: {
      params: { type: Object, default: function () { return {}; } }
    },
    /* 转办 / 加签：公共弹窗逻辑（js/components/task-actions.js），成功后刷新列表并触发待办角标刷新 */
    mixins: [A.taskActionMixin({
      onSuccess: function () { this.load(); }
    })],
    data: function () {
      return {
        loading: false,
        loadError: '',
        rows: [],
        total: 0,
        flows: [],
        query: { pageNum: 1, pageSize: 10, flowCode: '', keyword: '', timeoutOnly: false },
        /* 顶部「超时待办 N」入口：GET /tasks/timeout 只取 total，失败静默降级（入口隐藏） */
        timeoutCount: 0,
        timeoutLoaded: false,
        dialogVisible: false,
        dialogAction: 'approve',
        submitting: false,
        current: null,
        form: { opinion: '', targetNodeCode: '' },
        returnableNodes: [],
        returnableError: ''
      };
    },
    computed: {
      dialogTitle: function () {
        if (this.dialogAction === 'reject') { return '拒绝审批'; }
        if (this.dialogAction === 'return') { return '退回审批'; }
        return '同意审批';
      }
    },
    created: function () {
      this.loadFlows();
      this.load();
      this.loadTimeoutCount();
    },
    methods: {
      loadFlows: function () {
        var self = this;
        A.api.startableFlows().then(function (list) {
          self.flows = list || [];
        }).catch(function () {
          self.flows = [];
        });
      },
      load: function () {
        var self = this;
        this.loading = true;
        this.loadError = '';
        var params = {
          pageNum: this.query.pageNum,
          pageSize: this.query.pageSize,
          timeoutOnly: this.query.timeoutOnly ? 1 : 0
        };
        if (this.query.flowCode) { params.flowCode = this.query.flowCode; }
        if (this.query.keyword && this.query.keyword.trim()) { params.keyword = this.query.keyword.trim(); }
        A.api.todoList(params).then(function (page) {
          self.rows = (page && page.list) || [];
          self.total = (page && page.total) || 0;
        }).catch(function (err) {
          self.rows = [];
          self.total = 0;
          self.loadError = '待办加载失败：' + ((err && err.message) || '未知错误');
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
        this.query.flowCode = '';
        this.query.keyword = '';
        this.query.timeoutOnly = false;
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
      openDetail: function (row) {
        A.go('/instance/' + row.instanceId);
      },
      openDialog: function (row, action) {
        this.current = row;
        this.dialogAction = action;
        this.form.opinion = action === 'approve' ? '同意' : '';
        this.form.targetNodeCode = '';
        this.returnableNodes = [];
        this.returnableError = '';
        this.dialogVisible = true;
        if (action === 'return') { this.loadReturnableNodes(row.instanceId); }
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
          self.returnableError = '可退回节点加载失败：' + ((err && err.message) || '未知错误');
        });
      },
      submitDialog: function () {
        var self = this;
        if (!this.current) { return; }
        var opinion = (this.form.opinion || '').trim();
        if (!opinion) {
          this.$message.warning('请填写处理意见');
          return;
        }
        if (opinion.length > 500) {
          this.$message.warning('处理意见不能超过 500 字');
          return;
        }
        if (this.dialogAction === 'return' && !this.form.targetNodeCode) {
          this.$message.warning('请选择退回目标节点');
          return;
        }
        this.submitting = true;
        var task = A.api.approveTask(this.current.taskId, opinion);
        var successText = '已同意';
        if (this.dialogAction === 'reject') {
          task = A.api.rejectTask(this.current.taskId, opinion);
          successText = '已拒绝';
        } else if (this.dialogAction === 'return') {
          task = A.api.returnTask(this.current.taskId, opinion, this.form.targetNodeCode);
          successText = '已退回';
        }
        task.then(function () {
          self.$message.success(successText);
          self.dialogVisible = false;
          if (A.bus) { A.bus.$emit('todo-count:refresh'); }
          self.load();
          self.loadTimeoutCount();
        }).catch(function () {
          /* 错误提示由 api.js 统一处理 */
        }).then(function () {
          self.submitting = false;
        });
      },
      /* 行入口：转办 / 加签（任务 ID 来自待办行 taskId，统一交给公共 mixin） */
      openRowTransfer: function (row) {
        var target = row || {};
        this.openTransfer(target.taskId, (target.title || '—') + '（' + (target.instanceNo || '—') + '）');
      },
      openRowAddSign: function (row) {
        var target = row || {};
        this.openAddSign(target.taskId, (target.title || '—') + '（' + (target.instanceNo || '—') + '）');
      },
      /* 超时待办入口：只取 total（pageSize=1）；接口未就绪 / 任意失败时静默降级，不弹错误、不影响待办主体 */
      loadTimeoutCount: function () {
        var self = this;
        A.api.taskTimeout({ pageNum: 1, pageSize: 1 }).then(function (page) {
          self.timeoutLoaded = true;
          self.timeoutCount = (page && Number(page.total)) || 0;
        }).catch(function () {
          self.timeoutLoaded = false;
          self.timeoutCount = 0;
        });
      },
      filterTimeoutOnly: function () {
        this.query.timeoutOnly = true;
        this.query.pageNum = 1;
        this.load();
      },
      /* 委托来源标记：sourceType=DELEGATE（兼容后端数字 4）或 delegatedFrom 有值即视为受委托任务。
       * 两个字段都可能缺失（旧版本接口 / 其他来源），缺失时一律返回 false，模板不渲染标签、不抛异常。 */
      isDelegateRow: function (row) {
        if (!row) { return false; }
        var type = (row.sourceType === null || row.sourceType === undefined) ? '' : String(row.sourceType).toUpperCase();
        if (type === 'DELEGATE' || type === '4') { return true; }
        var from = row.delegatedFrom;
        if (from === null || from === undefined) { return false; }
        var text = String(from).trim();
        return text !== '' && text !== '0';
      },
      delegateFromText: function (row) {
        var name = (row && row.delegatedFromName) ? String(row.delegatedFromName) : '';
        var from = row ? row.delegatedFrom : null;
        var id = (from === null || from === undefined) ? '' : String(from).trim();
        if (name) { return '委托人：' + name; }
        if (id && id !== '0') { return '委托人 ID：' + id; }
        return '受委托任务';
      },
      dueText: function (row) {
        return A.dueText(row.dueTime, row.timeoutFlag);
      }
    },
    template: `
<div class="page">
  <div class="page-toolbar">
    <div class="todo-timeout-entry" v-if="timeoutLoaded">
      <el-button size="small" plain :type="timeoutCount > 0 ? 'danger' : 'info'"
        icon="el-icon-warning-outline" @click="filterTimeoutOnly">超时待办 {{ timeoutCount }}</el-button>
      <span class="text-muted">点击只看超时待办</span>
    </div>
    <el-form :inline="true" :model="query" size="small" class="filter-form" @submit.native.prevent>
      <el-form-item label="流程">
        <el-select v-model="query.flowCode" placeholder="全部流程" clearable style="width: 180px">
          <el-option v-for="flow in flows" :key="flow.flowCode" :label="flow.flowName" :value="flow.flowCode"></el-option>
        </el-select>
      </el-form-item>
      <el-form-item label="关键字">
        <el-input v-model="query.keyword" placeholder="标题 / 单号" clearable style="width: 200px" @keyup.enter.native="search"></el-input>
      </el-form-item>
      <el-form-item label="仅超时">
        <el-switch v-model="query.timeoutOnly"></el-switch>
      </el-form-item>
      <el-form-item>
        <el-button type="primary" icon="el-icon-search" @click="search">查询</el-button>
        <el-button icon="el-icon-refresh" @click="reset">重置</el-button>
      </el-form-item>
    </el-form>
  </div>

  <el-alert v-if="loadError" :title="loadError" type="error" show-icon :closable="false" class="page-alert"></el-alert>

  <el-table v-loading="loading" :data="rows" border stripe class="data-table" empty-text="暂无待办">
    <el-table-column prop="title" label="标题" min-width="240" show-overflow-tooltip>
      <template slot-scope="scope">
        <span class="link" @click="openDetail(scope.row)">{{ scope.row.title }}</span>
        <el-tag v-if="isDelegateRow(scope.row)" size="mini" type="info" class="todo-delegate-tag"
          :title="delegateFromText(scope.row)">委托</el-tag>
      </template>
    </el-table-column>
    <el-table-column prop="instanceNo" label="单号" width="165"></el-table-column>
    <el-table-column prop="flowName" label="流程" width="130"></el-table-column>
    <el-table-column prop="initiatorName" label="发起人" width="100"></el-table-column>
    <el-table-column prop="nodeName" label="当前节点" width="140"></el-table-column>
    <el-table-column prop="startTime" label="发起时间" width="165"></el-table-column>
    <el-table-column label="剩余时限" width="120">
      <template slot-scope="scope">
        <span :class="{ 'text-danger': Number(scope.row.timeoutFlag) === 1 }">{{ dueText(scope.row) }}</span>
      </template>
    </el-table-column>
    <el-table-column label="状态" width="105">
      <template slot-scope="scope">
        <el-tag v-if="Number(scope.row.timeoutFlag) === 1" type="danger" size="mini">超时</el-tag>
        <el-tag v-else type="warning" size="mini">待处理</el-tag>
      </template>
    </el-table-column>
    <el-table-column label="操作" width="320" fixed="right">
      <template slot-scope="scope">
        <el-button type="text" size="mini" @click="openDetail(scope.row)">查看</el-button>
        <el-button type="text" size="mini" @click="openDialog(scope.row, 'approve')">同意</el-button>
        <el-button type="text" size="mini" class="text-danger" @click="openDialog(scope.row, 'reject')">拒绝</el-button>
        <el-button type="text" size="mini" @click="openDialog(scope.row, 'return')">退回</el-button>
        <el-button type="text" size="mini" @click="openRowTransfer(scope.row)">转办</el-button>
        <el-button type="text" size="mini" @click="openRowAddSign(scope.row)">加签</el-button>
      </template>
    </el-table-column>
  </el-table>

  <el-pagination class="pager" background layout="total, sizes, prev, pager, next, jumper"
    :total="total" :current-page="query.pageNum" :page-size="query.pageSize"
    :page-sizes="[10, 20, 50]"
    @current-change="onPageChange" @size-change="onSizeChange"></el-pagination>

  <el-dialog :title="dialogTitle" :visible.sync="dialogVisible" width="520px" :close-on-click-modal="false">
    <div class="dialog-row" v-if="current">{{ current.title }}（{{ current.instanceNo }}）</div>
    <el-form label-width="90px">
      <el-form-item v-if="dialogAction === 'return'" label="退回节点" required>
        <el-select v-model="form.targetNodeCode" placeholder="请选择退回目标节点" style="width: 100%" :disabled="!returnableNodes.length">
          <el-option v-for="node in returnableNodes" :key="node.nodeCode" :label="node.nodeName" :value="node.nodeCode"></el-option>
        </el-select>
        <div v-if="returnableError" class="text-danger">{{ returnableError }}</div>
      </el-form-item>
      <el-form-item label="处理意见" required>
        <el-input type="textarea" v-model="form.opinion" :rows="4" maxlength="500" show-word-limit placeholder="请填写处理意见（必填，不超过 500 字）"></el-input>
      </el-form-item>
    </el-form>
    <span slot="footer">
      <el-button @click="dialogVisible = false">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="submitDialog">确定</el-button>
    </span>
  </el-dialog>

` + A.TASK_ACTION_DIALOG_HTML + `
</div>
`
  });
})(window.APP);
