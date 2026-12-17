/* 审批中心 · 回调日志 #/callback-log
 * 后端契约（FE 与 BE 并行实现，逐字）：
 *   1 GET  /api/v1/callbacks?instanceNo=&status=&pageNum=&pageSize=
 *       返回 {list:[{id, instanceId, instanceNo, flowCode, nodeCode, nodeName, url, method,
 *         status(0 待发/待重试 1 成功 2 失败), responseCode, responseBody, error, retryCount,
 *         nextRetryTime, createTime}], total, pageNum, pageSize}
 *       需要 system:user:list；普通员工 40300 -> 页面显示「仅管理员可见」
 *   2 POST /api/v1/callbacks/{id}/replay  重新发送该回调
 *
 * 降级约定：
 *   - 列表与重放接口均 silent（api.js callbackLogs / callbackReplay），结果由本页展示：
 *     列表失败行内 el-alert；40300 整页「仅管理员可见」；重放成功刷新列表并提示，失败消息提示后端 msg；
 *   - 菜单由后端种子菜单 41 提供（侧边栏自动出现），路由见 js/app.js 的 #/callback-log；
 *   - status 契约值为 0/1/2：0 待发（黄）/ 1 成功（绿）/ 2 失败（红）；兼容字符串数字与成功/失败/待发别名；
 *   - 操作列「重放」仅非成功记录可点（成功 → 显示「—」），点击后二次确认。
 */
window.APP = window.APP || {};
(function (A) {
  'use strict';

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

  /* 回调状态：0 待发/待重试、1 成功、2 失败；成功不可重放，其余可重放；未知值原样展示 */
  function statusOf(row) {
    var text = trimText(row && row.status);
    var num = Number(text);
    if (text !== '' && isFinite(num)) {
      if (num === 1) { return { text: '成功', tag: 'success', replayable: false }; }
      if (num === 2) { return { text: '失败', tag: 'danger', replayable: true }; }
      if (num === 0) { return { text: '待发', tag: 'warning', replayable: true }; }
    }
    var key = text.toUpperCase();
    if (key === 'SUCCESS' || key === 'SENT' || key === 'OK' || text === '成功') {
      return { text: '成功', tag: 'success', replayable: false };
    }
    if (key === 'FAIL' || key === 'FAILED' || key === 'ERROR' || text === '失败') {
      return { text: '失败', tag: 'danger', replayable: true };
    }
    if (key === 'PENDING' || key === 'WAIT' || key === 'WAITING' || key === 'RETRY' || text === '待发' || text === '待重试') {
      return { text: '待发', tag: 'warning', replayable: true };
    }
    if (text) { return { text: text, tag: 'info', replayable: true }; }
    return { text: '—', tag: 'info', replayable: false };
  }

  window.Vue.component('callback-page', {
    props: {
      params: { type: Object, default: function () { return {}; } }
    },
    data: function () {
      return {
        loading: false,
        loadError: '',
        denied: false,
        rows: [],
        total: 0,
        query: { instanceNo: '', status: '', pageNum: 1, pageSize: 10 },
        statusOptions: [
          { value: '', label: '全部状态' },
          { value: '1', label: '成功' },
          { value: '2', label: '失败' },
          { value: '0', label: '待发' }
        ],
        replayingId: ''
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
      }
    },
    created: function () {
      if (!this.canManage) {
        this.denied = true;
        return;
      }
      this.load();
    },
    methods: {
      /* ---------- 列表（单号关键字 / 状态筛选 + 分页） ---------- */
      load: function () {
        var self = this;
        if (!this.canManage) {
          this.denied = true;
          this.rows = [];
          this.total = 0;
          return;
        }
        this.loading = true;
        this.loadError = '';
        var params = { pageNum: this.query.pageNum, pageSize: this.query.pageSize };
        var keyword = trimText(this.query.instanceNo);
        if (keyword) { params.instanceNo = keyword; }
        var status = trimText(this.query.status);
        if (status !== '') { params.status = status; }
        A.api.callbackLogs(params).then(function (data) {
          self.denied = false;
          var list = isArray(data) ? data : ((data && data.list) || []);
          if (!isArray(list)) { list = []; }
          self.rows = list;
          self.total = (data && typeof data.total === 'number') ? data.total : list.length;
        }).catch(function (err) {
          self.rows = [];
          self.total = 0;
          if (err && Number(err.code) === 40300) {
            self.denied = true;
          } else {
            self.loadError = '回调日志加载失败：' + ((err && err.message) || '接口暂不可用');
          }
        }).then(function () {
          self.loading = false;
        });
      },
      search: function () {
        this.query.pageNum = 1;
        this.load();
      },
      reset: function () {
        this.query.instanceNo = '';
        this.query.status = '';
        this.query.pageNum = 1;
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
      /* ---------- 重放（仅非成功记录可点，二次确认） ---------- */
      replay: function (row) {
        var self = this;
        var id = toText(row && row.id);
        if (!id) {
          this.$message.warning('该日志缺少 id，无法重放');
          return;
        }
        if (this.replayingId) { return; }
        var label = this.nodeText(row);
        var no = toText(row && row.instanceNo);
        this.$confirm('确定重放回调「' + label + (no ? ('（单号 ' + no + '）') : '') + '」吗？重放会立即重新向回调地址发送 HTTP 请求。', '重放回调', {
          type: 'warning',
          confirmButtonText: '重放',
          cancelButtonText: '取消'
        }).then(function () {
          self.replayingId = id;
          return A.api.callbackReplay(id);
        }).then(function () {
          self.replayingId = '';
          self.$message.success('重放成功，列表已刷新');
          self.load();
        }).catch(function (err) {
          self.replayingId = '';
          if (!err || typeof err !== 'object') { return; }
          if (Number(err.code) === 40300) { self.denied = true; return; }
          self.$message.error('重放失败：' + (err.message || '接口暂不可用'));
        });
      },
      /* ---------- 模板展示包装 ---------- */
      statusOf: function (row) { return statusOf(row); },
      fmtTime: function (value) { return fmtTime(value); },
      cellText: function (value) {
        var text = trimText(value);
        return text || '—';
      },
      codeText: function (value) {
        var text = trimText(value);
        return text || '—';
      },
      retryText: function (row) {
        if (!row || row.retryCount === null || row.retryCount === undefined || row.retryCount === '') { return '—'; }
        return row.retryCount;
      },
      nodeText: function (row) {
        var name = trimText(row && row.nodeName);
        var code = trimText(row && row.nodeCode);
        if (name && code) { return name + '（' + code + '）'; }
        return name || code || '—';
      },
      summaryText: function (row) {
        var error = trimText(row && row.error);
        var body = trimText(row && row.responseBody);
        var parts = [];
        if (error) { parts.push('错误：' + error); }
        if (body) { parts.push('响应：' + body); }
        return parts.length ? parts.join('；') : '—';
      },
      isReplaying: function (row) {
        return !!this.replayingId && this.replayingId === toText(row && row.id);
      }
    },
    template: `
<div class="page callback-log-page">
  <div class="page-toolbar">
    <div class="toolbar-row">
      <div class="page-sub">
        展示流程回调节点的 HTTP 请求记录：回调节点在步骤完成后自动发起请求、不阻塞流程。<br>
        失败与待发记录可重放；回调日志需要 system:user:list 权限。
      </div>
      <div class="toolbar-actions" v-if="!denied">
        <el-button type="text" size="mini" icon="el-icon-refresh" @click="load">刷新</el-button>
      </div>
    </div>
  </div>

  <div v-if="denied" class="empty-state">
    <i class="el-icon-lock"></i>
    <p>仅管理员可见</p>
    <p class="empty-sub">回调日志需要 system:user:list 权限，当前账号无权查看，请联系管理员。</p>
  </div>

  <div v-else class="card">
    <div class="dl-card-head">
      <h4 class="card-title">回调日志</h4>
      <div class="dl-card-actions cb-filters">
        <el-input v-model="query.instanceNo" size="mini" class="cb-keyword" clearable placeholder="单号关键字"
          @keyup.enter.native="search" @clear="search"></el-input>
        <el-select v-model="query.status" size="mini" class="cb-status" @change="search">
          <el-option v-for="item in statusOptions" :key="item.label" :label="item.label" :value="item.value"></el-option>
        </el-select>
        <el-button type="primary" size="mini" icon="el-icon-search" @click="search">查询</el-button>
        <el-button type="text" size="mini" @click="reset">重置</el-button>
      </div>
    </div>
    <el-alert v-if="loadError" :title="loadError" type="error" show-icon :closable="false" class="page-alert"></el-alert>
    <div v-loading="loading" class="cb-table-wrap">
      <el-empty v-if="!loading && !rows.length" description="暂无回调日志"></el-empty>
      <el-table v-else :data="rows" border stripe size="small" class="data-table" empty-text="暂无回调日志">
        <el-table-column label="时间" width="165">
          <template slot-scope="scope">{{ fmtTime(scope.row.createTime) }}</template>
        </el-table-column>
        <el-table-column label="单号" min-width="150" show-overflow-tooltip>
          <template slot-scope="scope"><span class="cb-mono">{{ cellText(scope.row.instanceNo) }}</span></template>
        </el-table-column>
        <el-table-column label="流程节点" min-width="160" show-overflow-tooltip>
          <template slot-scope="scope">{{ nodeText(scope.row) }}</template>
        </el-table-column>
        <el-table-column label="URL" min-width="220" show-overflow-tooltip>
          <template slot-scope="scope"><span class="cb-url">{{ cellText(scope.row.url) }}</span></template>
        </el-table-column>
        <el-table-column label="方法" width="72" align="center">
          <template slot-scope="scope">{{ cellText(scope.row.method) }}</template>
        </el-table-column>
        <el-table-column label="状态" width="84" align="center">
          <template slot-scope="scope">
            <el-tag size="mini" :type="statusOf(scope.row).tag">{{ statusOf(scope.row).text }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="响应码" width="84" align="center">
          <template slot-scope="scope">{{ codeText(scope.row.responseCode) }}</template>
        </el-table-column>
        <el-table-column label="重试次数" width="86" align="center">
          <template slot-scope="scope">{{ retryText(scope.row) }}</template>
        </el-table-column>
        <el-table-column label="错误/响应摘要" min-width="220" show-overflow-tooltip>
          <template slot-scope="scope">{{ summaryText(scope.row) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="84" align="center">
          <template slot-scope="scope">
            <el-button v-if="statusOf(scope.row).replayable" type="text" size="mini"
              :loading="isReplaying(scope.row)" @click="replay(scope.row)">重放</el-button>
            <span v-else class="page-sub">—</span>
          </template>
        </el-table-column>
      </el-table>
    </div>
    <el-pagination class="pager" background layout="total, sizes, prev, pager, next, jumper"
      :total="total" :current-page="query.pageNum" :page-size="query.pageSize"
      :page-sizes="[10, 20, 50]"
      @current-change="onPageChange" @size-change="onSizeChange"></el-pagination>
  </div>
</div>
`
  });
})(window.APP);
