/* 审批中心 · 操作日志 #/log
 * 后端契约（FE 与 BE 并行实现，逐字）：
 *   1 GET /api/v1/logs/login?username=&startTime=&endTime=&pageNum=&pageSize=
 *       返回 {list:[{id, username, userId, ip, userAgent, result(1成功/0失败), message, loginTime}], total, pageNum, pageSize}
 *   2 GET /api/v1/logs/oper?operator=&module=&keyword=&startTime=&endTime=&pageNum=&pageSize=
 *       返回 {list:[{id, module, action, method, uri, requestParams, httpStatus, costMs,
 *         operatorId, operatorName, ip, traceId, createdTime}], total, pageNum, pageSize}
 *   3 GET /api/v1/logs/login/export、/api/v1/logs/oper/export（同样筛选，text/csv 二进制，需 Authorization）
 *
 * 降级约定：
 *   - 列表接口 silent（api.js logsLogin / logsOper），结果由本页展示：
 *     40300 -> 该页签「仅管理员可见」空状态；接口失败 -> 行内 el-alert；空数据 -> el-empty；
 *   - 导出经 api.js logsLoginExport / logsOperExport 用 fileRequest 带 Authorization 取回 blob，
 *     临时 <a download> 保存为 login-logs.csv / oper-logs.csv，成功/失败均有 toast；
 *     导出接口若返回 HTTP 200 + JSON {code,msg}（被包成 Blob），api.js 会还原成带 code 的错误，
 *     40300 同样降级为「仅管理员可见」；
 *   - 菜单由后端种子菜单 42 提供（侧边栏自动出现），路由见 js/app.js 的 #/log；
 *   - 两个页签的筛选条件与分页互相独立；pageSize 支持 10 / 20 / 50；
 *   - 时间范围用 el-date-picker datetimerange，value-format=yyyy-MM-dd HH:mm:ss，按 startTime/endTime 传参。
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

  /* 登录结果：1 成功（绿）、0 失败（红）；兼容字符串数字与成功/失败别名，未知值原样展示 */
  function loginResultInfo(row) {
    var raw = row ? row.result : null;
    if (raw === true) { return { text: '成功', tag: 'success' }; }
    if (raw === false) { return { text: '失败', tag: 'danger' }; }
    var text = trimText(raw);
    if (text === '') { return { text: '—', tag: 'info' }; }
    var num = Number(text);
    if (isFinite(num)) {
      if (num === 1) { return { text: '成功', tag: 'success' }; }
      if (num === 0) { return { text: '失败', tag: 'danger' }; }
    }
    var key = text.toUpperCase();
    if (key === 'SUCCESS' || key === 'OK' || text === '成功') { return { text: '成功', tag: 'success' }; }
    if (key === 'FAIL' || key === 'FAILED' || key === 'ERROR' || text === '失败') { return { text: '失败', tag: 'danger' }; }
    return { text: text, tag: 'info' };
  }

  window.Vue.component('log-page', {
    props: {
      params: { type: Object, default: function () { return {}; } }
    },
    data: function () {
      return {
        activeTab: 'login',
        login: {
          loading: false,
          error: '',
          denied: false,
          rows: [],
          total: 0,
          exporting: false,
          seq: 0,
          query: { username: '', timeRange: null, pageNum: 1, pageSize: 10 }
        },
        oper: {
          loading: false,
          error: '',
          denied: false,
          rows: [],
          total: 0,
          exporting: false,
          seq: 0,
          query: { operator: '', module: '', keyword: '', timeRange: null, pageNum: 1, pageSize: 10 }
        }
      };
    },
    created: function () {
      this.loadLogin();
      this.loadOper();
    },
    methods: {
      /* ---------- 筛选参数：列表带分页；导出只带筛选（导出全部命中记录） ---------- */
      buildLoginParams: function (withPaging) {
        var q = this.login.query;
        var params = {};
        var username = trimText(q.username);
        if (username) { params.username = username; }
        var range = q.timeRange;
        if (isArray(range) && range.length === 2) {
          if (range[0]) { params.startTime = range[0]; }
          if (range[1]) { params.endTime = range[1]; }
        }
        if (withPaging) {
          params.pageNum = q.pageNum;
          params.pageSize = q.pageSize;
        }
        return params;
      },
      buildOperParams: function (withPaging) {
        var q = this.oper.query;
        var params = {};
        var operator = trimText(q.operator);
        if (operator) { params.operator = operator; }
        var moduleName = trimText(q.module);
        if (moduleName) { params.module = moduleName; }
        var keyword = trimText(q.keyword);
        if (keyword) { params.keyword = keyword; }
        var range = q.timeRange;
        if (isArray(range) && range.length === 2) {
          if (range[0]) { params.startTime = range[0]; }
          if (range[1]) { params.endTime = range[1]; }
        }
        if (withPaging) {
          params.pageNum = q.pageNum;
          params.pageSize = q.pageSize;
        }
        return params;
      },
      /* ---------- 登录日志：列表 / 查询 / 重置 / 分页 ---------- */
      loadLogin: function () {
        var self = this;
        var tab = this.login;
        if (tab.denied) { return; }
        var seq = tab.seq + 1;
        tab.seq = seq;
        tab.loading = true;
        tab.error = '';
        A.api.logsLogin(this.buildLoginParams(true)).then(function (data) {
          if (seq !== self.login.seq) { return; }
          var list = isArray(data) ? data : ((data && data.list) || []);
          if (!isArray(list)) { list = []; }
          self.login.rows = list;
          self.login.total = (data && typeof data.total === 'number') ? data.total : list.length;
        }).catch(function (err) {
          if (seq !== self.login.seq) { return; }
          self.login.rows = [];
          self.login.total = 0;
          if (err && Number(err.code) === 40300) {
            self.login.denied = true;
            self.login.error = '';
          } else {
            self.login.error = '登录日志加载失败：' + ((err && err.message) || '接口暂不可用');
          }
        }).then(function () {
          if (seq === self.login.seq) { self.login.loading = false; }
        });
      },
      searchLogin: function () {
        this.login.query.pageNum = 1;
        this.loadLogin();
      },
      resetLogin: function () {
        this.login.query.username = '';
        this.login.query.timeRange = null;
        this.login.query.pageNum = 1;
        this.loadLogin();
      },
      onLoginPageChange: function (page) {
        this.login.query.pageNum = page;
        this.loadLogin();
      },
      onLoginSizeChange: function (size) {
        this.login.query.pageSize = size;
        this.login.query.pageNum = 1;
        this.loadLogin();
      },
      /* ---------- 操作日志：列表 / 查询 / 重置 / 分页 ---------- */
      loadOper: function () {
        var self = this;
        var tab = this.oper;
        if (tab.denied) { return; }
        var seq = tab.seq + 1;
        tab.seq = seq;
        tab.loading = true;
        tab.error = '';
        A.api.logsOper(this.buildOperParams(true)).then(function (data) {
          if (seq !== self.oper.seq) { return; }
          var list = isArray(data) ? data : ((data && data.list) || []);
          if (!isArray(list)) { list = []; }
          self.oper.rows = list;
          self.oper.total = (data && typeof data.total === 'number') ? data.total : list.length;
        }).catch(function (err) {
          if (seq !== self.oper.seq) { return; }
          self.oper.rows = [];
          self.oper.total = 0;
          if (err && Number(err.code) === 40300) {
            self.oper.denied = true;
            self.oper.error = '';
          } else {
            self.oper.error = '操作日志加载失败：' + ((err && err.message) || '接口暂不可用');
          }
        }).then(function () {
          if (seq === self.oper.seq) { self.oper.loading = false; }
        });
      },
      searchOper: function () {
        this.oper.query.pageNum = 1;
        this.loadOper();
      },
      resetOper: function () {
        this.oper.query.operator = '';
        this.oper.query.module = '';
        this.oper.query.keyword = '';
        this.oper.query.timeRange = null;
        this.oper.query.pageNum = 1;
        this.loadOper();
      },
      onOperPageChange: function (page) {
        this.oper.query.pageNum = page;
        this.loadOper();
      },
      onOperSizeChange: function (size) {
        this.oper.query.pageSize = size;
        this.oper.query.pageNum = 1;
        this.loadOper();
      },
      /* ---------- 导出 CSV：带 Authorization 取 blob 后临时 <a download> 保存 ---------- */
      exportLogin: function () {
        var self = this;
        if (this.login.exporting || this.login.denied) { return; }
        this.login.exporting = true;
        A.api.logsLoginExport(this.buildLoginParams(false)).then(function (blob) {
          self.saveBlob(blob, 'login-logs.csv');
          self.$message.success('登录日志已导出');
        }).catch(function (err) {
          if (err && Number(err.code) === 40300) {
            self.login.denied = true;
            self.login.rows = [];
            self.login.total = 0;
            self.login.error = '';
          }
          self.$message.error((err && err.message) ? String(err.message) : '导出失败，请稍后重试');
        }).then(function () {
          self.login.exporting = false;
        });
      },
      exportOper: function () {
        var self = this;
        if (this.oper.exporting || this.oper.denied) { return; }
        this.oper.exporting = true;
        A.api.logsOperExport(this.buildOperParams(false)).then(function (blob) {
          self.saveBlob(blob, 'oper-logs.csv');
          self.$message.success('操作日志已导出');
        }).catch(function (err) {
          if (err && Number(err.code) === 40300) {
            self.oper.denied = true;
            self.oper.rows = [];
            self.oper.total = 0;
            self.oper.error = '';
          }
          self.$message.error((err && err.message) ? String(err.message) : '导出失败，请稍后重试');
        }).then(function () {
          self.oper.exporting = false;
        });
      },
      /* 浏览器下载：blob -> objectURL -> 临时 a[download] -> 点击后清理 */
      saveBlob: function (blob, fileName) {
        var content = blob;
        if (!content || (typeof content.size === 'number' && content.size === 0)) {
          throw new Error('导出内容为空，无法生成 CSV 文件');
        }
        if (typeof window.Blob === 'function' && !(content instanceof window.Blob)) {
          content = new window.Blob([content], { type: 'text/csv;charset=utf-8' });
        }
        var url = window.URL && window.URL.createObjectURL ? window.URL.createObjectURL(content) : '';
        if (!url) { throw new Error('当前浏览器不支持触发文件下载'); }
        var link = document.createElement('a');
        link.href = url;
        link.download = fileName || 'export.csv';
        link.style.display = 'none';
        document.body.appendChild(link);
        link.click();
        window.setTimeout(function () {
          if (link.parentNode) { link.parentNode.removeChild(link); }
          if (window.URL && window.URL.revokeObjectURL) { window.URL.revokeObjectURL(url); }
        }, 500);
      },
      /* ---------- 模板展示包装 ---------- */
      loginResult: function (row) { return loginResultInfo(row); },
      fmtTime: function (value) { return fmtTime(value); },
      cellText: function (value) {
        var text = trimText(value);
        return text || '—';
      },
      prettyParams: function (value) {
        if (value === null || value === undefined || value === '') { return '—'; }
        if (typeof value === 'object') {
          try {
            var objText = JSON.stringify(value, null, 2);
            return objText === undefined ? String(value) : objText;
          } catch (e) {
            return String(value);
          }
        }
        var text = String(value);
        var parsed = A.safeJsonParse ? A.safeJsonParse(text) : { ok: false };
        if (parsed.ok) {
          try {
            var pretty = JSON.stringify(parsed.value, null, 2);
            return pretty === undefined ? text : pretty;
          } catch (e) {
            return text;
          }
        }
        return text;
      }
    },
    template: `
<div class="page log-page">
  <div class="card log-card">
    <el-tabs v-model="activeTab" class="log-tabs">
      <el-tab-pane label="登录日志" name="login">
        <div v-if="login.denied" class="empty-state log-denied">
          <i class="el-icon-lock"></i>
          <p>仅管理员可见</p>
          <p class="empty-sub">登录日志仅管理员可查看，当前账号无权访问，请联系管理员。</p>
        </div>
        <div v-else>
          <div class="log-toolbar">
            <div class="log-filters">
              <el-input v-model="login.query.username" size="mini" class="log-input" clearable placeholder="账号"
                @keyup.enter.native="searchLogin" @clear="searchLogin"></el-input>
              <el-date-picker v-model="login.query.timeRange" type="datetimerange" size="mini"
                value-format="yyyy-MM-dd HH:mm:ss" range-separator="至"
                start-placeholder="开始时间" end-placeholder="结束时间" style="width: 360px;"></el-date-picker>
              <el-button type="primary" size="mini" icon="el-icon-search" @click="searchLogin">查询</el-button>
              <el-button size="mini" @click="resetLogin">重置</el-button>
            </div>
            <div class="log-actions">
              <el-button size="mini" icon="el-icon-download" :loading="login.exporting" @click="exportLogin">导出 CSV</el-button>
            </div>
          </div>
          <el-alert v-if="login.error" :title="login.error" type="error" show-icon :closable="false" class="page-alert"></el-alert>
          <div v-loading="login.loading" class="log-table-wrap">
            <el-table v-if="login.rows.length" :data="login.rows" border stripe size="small" class="data-table">
              <el-table-column label="时间" width="165">
                <template slot-scope="scope">{{ fmtTime(scope.row.loginTime) }}</template>
              </el-table-column>
              <el-table-column label="账号" width="130" show-overflow-tooltip>
                <template slot-scope="scope">{{ cellText(scope.row.username) }}</template>
              </el-table-column>
              <el-table-column label="结果" width="80" align="center">
                <template slot-scope="scope">
                  <el-tag size="mini" :type="loginResult(scope.row).tag">{{ loginResult(scope.row).text }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column label="IP" width="140">
                <template slot-scope="scope">{{ cellText(scope.row.ip) }}</template>
              </el-table-column>
              <el-table-column label="终端" min-width="220" show-overflow-tooltip>
                <template slot-scope="scope">{{ cellText(scope.row.userAgent) }}</template>
              </el-table-column>
              <el-table-column label="说明" min-width="220" show-overflow-tooltip>
                <template slot-scope="scope">{{ cellText(scope.row.message) }}</template>
              </el-table-column>
            </el-table>
            <el-empty v-else-if="!login.loading && !login.error" description="暂无登录日志"></el-empty>
          </div>
          <el-pagination v-if="login.total > 0" class="pager" background
            layout="total, sizes, prev, pager, next, jumper"
            :total="login.total" :current-page="login.query.pageNum" :page-size="login.query.pageSize"
            :page-sizes="[10, 20, 50]"
            @current-change="onLoginPageChange" @size-change="onLoginSizeChange"></el-pagination>
        </div>
      </el-tab-pane>
      <el-tab-pane label="操作日志" name="oper">
        <div v-if="oper.denied" class="empty-state log-denied">
          <i class="el-icon-lock"></i>
          <p>仅管理员可见</p>
          <p class="empty-sub">操作日志仅管理员可查看，当前账号无权访问，请联系管理员。</p>
        </div>
        <div v-else>
          <div class="log-toolbar">
            <div class="log-filters">
              <el-input v-model="oper.query.operator" size="mini" class="log-input" clearable placeholder="操作人"
                @keyup.enter.native="searchOper" @clear="searchOper"></el-input>
              <el-input v-model="oper.query.module" size="mini" class="log-input" clearable placeholder="模块"
                @keyup.enter.native="searchOper" @clear="searchOper"></el-input>
              <el-input v-model="oper.query.keyword" size="mini" class="log-input-wide" clearable placeholder="关键字"
                @keyup.enter.native="searchOper" @clear="searchOper"></el-input>
              <el-date-picker v-model="oper.query.timeRange" type="datetimerange" size="mini"
                value-format="yyyy-MM-dd HH:mm:ss" range-separator="至"
                start-placeholder="开始时间" end-placeholder="结束时间" style="width: 360px;"></el-date-picker>
              <el-button type="primary" size="mini" icon="el-icon-search" @click="searchOper">查询</el-button>
              <el-button size="mini" @click="resetOper">重置</el-button>
            </div>
            <div class="log-actions">
              <el-button size="mini" icon="el-icon-download" :loading="oper.exporting" @click="exportOper">导出 CSV</el-button>
            </div>
          </div>
          <el-alert v-if="oper.error" :title="oper.error" type="error" show-icon :closable="false" class="page-alert"></el-alert>
          <div v-loading="oper.loading" class="log-table-wrap">
            <el-table v-if="oper.rows.length" :data="oper.rows" border stripe size="small" class="data-table">
              <el-table-column type="expand" width="40">
                <template slot-scope="scope">
                  <div class="log-params-wrap">
                    <div class="log-params-label">请求参数 requestParams<span v-if="scope.row.traceId" class="log-params-trace">traceId：{{ scope.row.traceId }}</span></div>
                    <pre class="log-params">{{ prettyParams(scope.row.requestParams) }}</pre>
                  </div>
                </template>
              </el-table-column>
              <el-table-column label="时间" width="165">
                <template slot-scope="scope">{{ fmtTime(scope.row.createdTime) }}</template>
              </el-table-column>
              <el-table-column label="操作人" width="110" show-overflow-tooltip>
                <template slot-scope="scope">{{ cellText(scope.row.operatorName) }}</template>
              </el-table-column>
              <el-table-column label="模块" width="120" show-overflow-tooltip>
                <template slot-scope="scope">{{ cellText(scope.row.module) }}</template>
              </el-table-column>
              <el-table-column label="动作" width="110" show-overflow-tooltip>
                <template slot-scope="scope">{{ cellText(scope.row.action) }}</template>
              </el-table-column>
              <el-table-column label="方法" width="72" align="center">
                <template slot-scope="scope">{{ cellText(scope.row.method) }}</template>
              </el-table-column>
              <el-table-column label="接口 URI" min-width="220" show-overflow-tooltip>
                <template slot-scope="scope"><span class="log-mono">{{ cellText(scope.row.uri) }}</span></template>
              </el-table-column>
              <el-table-column label="耗时(ms)" width="90" align="right">
                <template slot-scope="scope">{{ cellText(scope.row.costMs) }}</template>
              </el-table-column>
              <el-table-column label="HTTP 状态" width="86" align="center">
                <template slot-scope="scope">{{ cellText(scope.row.httpStatus) }}</template>
              </el-table-column>
              <el-table-column label="IP" width="140">
                <template slot-scope="scope">{{ cellText(scope.row.ip) }}</template>
              </el-table-column>
            </el-table>
            <el-empty v-else-if="!oper.loading && !oper.error" description="暂无操作日志"></el-empty>
          </div>
          <el-pagination v-if="oper.total > 0" class="pager" background
            layout="total, sizes, prev, pager, next, jumper"
            :total="oper.total" :current-page="oper.query.pageNum" :page-size="oper.query.pageSize"
            :page-sizes="[10, 20, 50]"
            @current-change="onOperPageChange" @size-change="onOperSizeChange"></el-pagination>
        </div>
      </el-tab-pane>
    </el-tabs>
  </div>
</div>
`
  });
})(window.APP);
