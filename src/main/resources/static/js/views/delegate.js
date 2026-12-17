/* 审批中心 · 我的委托 #/delegate
 * 后端契约（FE 与 BE 并行实现，逐字）：
 *   GET    /api/v1/delegates        我作为委托人的委托列表（数组，无分页包装）
 *          元素 {id, delegatorId, delegatorName, delegateId, delegateName, flowScope, startTime, endTime, status, remark}
 *   POST   /api/v1/delegates        body {delegateId, flowScope, startTime, endTime, remark}
 *          约束：不能委托给自己、endTime 必须晚于 startTime（前端提交前同样校验）
 *   DELETE /api/v1/delegates/{id}   删除（停用）委托
 *   GET    /api/v1/delegates/mine   我作为受托人的生效中委托
 *
 * 页面结构：顶部两块 —— 「我委托给别人」（可新建 / 可删除）、「别人委托给我」（只读）。
 * 约定：
 *  - flowScope 留空 = 全部流程；有值时按逗号（中英文均可）拆分展示，提交时统一成英文逗号。
 *  - status 字段后端枚举值域未写死：兼容 ACTIVE/ENABLED、EXPIRED、DISABLED/STOPPED 等字符串与 1/2/0/3 数字，
 *    无法识别时按 endTime 与当前时间兜底，绝不把 undefined / 原始数字直接摆到界面上。
 *  - 两个列表接口均 silent 降级：接口未就绪或报错时只在该区块行内提示，不整页白屏、不弹全局错误。
 */
window.APP = window.APP || {};
(function (A) {
  'use strict';

  var MAX_FLOW_SCOPE = 200;
  var MAX_REMARK = 200;

  function toText(value) {
    return (value === null || value === undefined) ? '' : String(value);
  }

  function isArray(value) {
    return Object.prototype.toString.call(value) === '[object Array]';
  }

  function parseTime(value) {
    if (!value) { return null; }
    return A.parseDateTime ? A.parseDateTime(value) : null;
  }

  function fmtTime(value) {
    var date = parseTime(value);
    if (!date) { return toText(value) || '—'; }
    return A.formatDateTime ? A.formatDateTime(date) : toText(value);
  }

  /* flowScope -> flowCode 数组：空串 / 纯空白 = 全部流程 */
  function scopeCodes(flowScope) {
    var raw = toText(flowScope).trim();
    if (!raw) { return []; }
    return raw.split(/[,，;；\s]+/).map(function (code) {
      return code.trim();
    }).filter(function (code) { return !!code; });
  }

  /* 选人展示文案：姓名（部门） > 姓名（账号） > 用户 #id，空值全部兜底，不出现 undefined */
  function userLabel(user) {
    var id = toText(user && user.id);
    var realName = toText(user && user.realName);
    var username = toText(user && user.username);
    var deptName = toText(user && user.deptName);
    var name = realName || username || (id ? ('用户 #' + id) : '');
    var suffix = deptName || ((username && username !== name) ? username : '');
    return suffix ? (name + '（' + suffix + '）') : name;
  }

  /* 委托状态文案（见文件头约定） */
  function statusOf(row) {
    var raw = toText(row && row.status).trim();
    var key = raw.toUpperCase();
    if (key === 'DISABLED' || key === 'STOPPED' || key === 'CANCELLED' || key === 'DELETED' ||
      raw === '已停用' || raw === '已删除' || key === '3') {
      return { text: '已停用', tag: 'info' };
    }
    if (key === 'EXPIRED' || raw === '已过期' || key === '2') {
      return { text: '已过期', tag: 'info' };
    }
    if (key === 'ACTIVE' || key === 'ENABLED' || raw === '生效中' || key === '1') {
      var activeEnd = parseTime(row && row.endTime);
      if (activeEnd && activeEnd.getTime() <= Date.now()) { return { text: '已过期', tag: 'info' }; }
      return { text: '生效中', tag: 'success' };
    }
    if (key === '0') { return { text: '已停用', tag: 'info' }; }
    var end = parseTime(row && row.endTime);
    if (end && end.getTime() <= Date.now()) { return { text: '已过期', tag: 'info' }; }
    if (raw) { return { text: raw, tag: 'info' }; }
    return { text: '生效中', tag: 'success' };
  }

  window.Vue.component('delegate-page', {
    props: {
      params: { type: Object, default: function () { return {}; } }
    },
    data: function () {
      return {
        loading: false,
        loadError: '',
        rows: [],
        mineLoading: false,
        mineError: '',
        mineRows: [],
        dialogVisible: false,
        submitting: false,
        form: { delegateId: '', flowScope: '', remark: '' },
        timeRange: [],
        defaultTime: ['00:00:00', '23:59:59'],
        users: [],
        usersLoading: false,
        usersError: '',
        usersFallback: false,
        searchTimer: null
      };
    },
    computed: {
      /* 当前登录用户 id（字符串）：用于排除自己 + 提交前拦截「不能委托给自己」 */
      myUserId: function () {
        var user = A.auth && A.auth.user;
        return toText(user && user.userId);
      },
      userOptions: function () {
        var myId = this.myUserId;
        return (this.users || []).filter(function (user) {
          if (!user || !user.value) { return false; }
          return !myId || user.value !== myId;
        });
      }
    },
    created: function () {
      this.loadList();
      this.loadMine();
    },
    beforeDestroy: function () {
      if (this.searchTimer) { window.clearTimeout(this.searchTimer); }
    },
    methods: {
      loadList: function () {
        var self = this;
        this.loading = true;
        this.loadError = '';
        A.api.delegateList().then(function (data) {
          var list = isArray(data) ? data : ((data && data.list) || []);
          self.rows = list;
        }).catch(function (err) {
          self.rows = [];
          self.loadError = '我委托给别人的列表加载失败：' + ((err && err.message) || '接口暂不可用');
        }).then(function () {
          self.loading = false;
        });
      },
      loadMine: function () {
        var self = this;
        this.mineLoading = true;
        this.mineError = '';
        A.api.delegateMine().then(function (data) {
          var list = isArray(data) ? data : ((data && data.list) || []);
          self.mineRows = list;
        }).catch(function (err) {
          self.mineRows = [];
          self.mineError = '别人委托给我的列表加载失败：' + ((err && err.message) || '接口暂不可用');
        }).then(function () {
          self.mineLoading = false;
        });
      },
      /* 选人：GET /users/options，300ms 去抖；失败切 allow-create 手工输入用户 ID 兜底 */
      searchUsers: function (keyword) {
        var self = this;
        if (this.searchTimer) { window.clearTimeout(this.searchTimer); }
        this.searchTimer = window.setTimeout(function () { self.loadUsers(keyword); }, 300);
      },
      loadUsers: function (keyword) {
        var self = this;
        var params = { limit: 50 };
        var text = toText(keyword).trim();
        if (text) { params.keyword = text; }
        this.usersLoading = true;
        this.usersError = '';
        A.api.userOptions(params).then(function (data) {
          var list = isArray(data) ? data : ((data && data.list) || []);
          self.users = list.map(function (user) {
            return { value: toText(user && user.id), label: userLabel(user) };
          }).filter(function (item) { return item.value; });
          self.usersFallback = false;
        }).catch(function () {
          /* 静默失败：行内提示 + 手工输入用户 ID 兜底，弹窗不白屏 */
          self.users = [];
          self.usersFallback = true;
          self.usersError = '人员列表不可用（GET /users/options 未就绪），可直接输入用户 ID 后回车兜底';
        }).then(function () {
          self.usersLoading = false;
        });
      },
      reloadUsers: function () { this.loadUsers(''); },
      openCreate: function () {
        this.form = { delegateId: '', flowScope: '', remark: '' };
        this.timeRange = [];
        this.usersError = '';
        this.dialogVisible = true;
        this.loadUsers('');
      },
      submitCreate: function () {
        var self = this;
        if (this.submitting) { return; }
        var delegateId = toText(this.form.delegateId).trim();
        if (!delegateId) {
          this.$message.warning('请选择被委托人');
          return;
        }
        if (this.myUserId && delegateId === this.myUserId) {
          this.$message.warning('不能委托给自己');
          return;
        }
        var range = this.timeRange || [];
        if (range.length !== 2 || !range[0] || !range[1]) {
          this.$message.warning('请选择完整的生效时间（开始时间与结束时间）');
          return;
        }
        var start = parseTime(range[0]);
        var end = parseTime(range[1]);
        if (!start || !end) {
          this.$message.warning('生效时间格式无效，请重新选择');
          return;
        }
        if (end.getTime() <= start.getTime()) {
          this.$message.warning('结束时间必须晚于开始时间');
          return;
        }
        var codes = scopeCodes(this.form.flowScope);
        var badCode = null;
        codes.forEach(function (code) {
          if (!/^[A-Za-z0-9_.\-]+$/.test(code) && !badCode) { badCode = code; }
        });
        if (badCode) {
          this.$message.warning('流程编码「' + badCode + '」格式不正确（仅支持字母、数字、下划线、短横线）');
          return;
        }
        if (toText(this.form.flowScope).length > MAX_FLOW_SCOPE) {
          this.$message.warning('适用范围不能超过 ' + MAX_FLOW_SCOPE + ' 个字符');
          return;
        }
        var remark = toText(this.form.remark).trim();
        if (remark.length > MAX_REMARK) {
          this.$message.warning('备注不能超过 ' + MAX_REMARK + ' 字');
          return;
        }
        var payload = {
          delegateId: delegateId,
          flowScope: codes.join(','),
          startTime: toText(range[0]),
          endTime: toText(range[1]),
          remark: remark
        };
        this.submitting = true;
        A.api.delegateCreate(payload).then(function () {
          self.dialogVisible = false;
          self.$message.success('委托已创建');
          self.loadList();
          self.loadMine();
        }).catch(function () {
          /* 40001 不能委托给自己 / 生效时间非法等：api.js 已原样弹出后端 msg，不重复提示 */
        }).then(function () {
          self.submitting = false;
        });
      },
      remove: function (row) {
        var self = this;
        var id = toText(row && row.id);
        if (!id) {
          this.$message.warning('该委托缺少 id，无法删除');
          return;
        }
        var name = toText(row && row.delegateName) || '该被委托人';
        this.$confirm('确定删除「' + name + '」的委托吗？删除后该委托立即失效，不可恢复。', '删除委托', {
          type: 'warning',
          confirmButtonText: '删除',
          cancelButtonText: '取消'
        }).then(function () {
          return A.api.delegateRemove(id);
        }).then(function () {
          self.$message.success('已删除委托');
          self.loadList();
          self.loadMine();
        }).catch(function () {
          /* 取消确认框 或 删除接口失败（api.js 已弹错误）：均不额外提示 */
        });
      },
      statusOf: function (row) { return statusOf(row); },
      scopeText: function (row) {
        var codes = scopeCodes(row && row.flowScope);
        return codes.length ? codes.join('、') : '全部流程';
      },
      timeText: function (row) {
        return fmtTime(row && row.startTime) + ' 至 ' + fmtTime(row && row.endTime);
      },
      personText: function (name, id) {
        return toText(name) || (id ? ('用户 #' + toText(id)) : '—');
      }
    },
    template: `
<div class="page delegate-page">
  <div class="page-toolbar">
    <div class="toolbar-row">
      <div class="page-sub">
        委托生效期间，被委托人会在自己的待办中看到受委托的任务；适用范围留空表示你名下全部流程。
      </div>
      <div class="toolbar-actions">
        <el-button type="primary" size="small" icon="el-icon-plus" @click="openCreate">新建委托</el-button>
      </div>
    </div>
  </div>

  <div class="card">
    <div class="dl-card-head">
      <h4 class="card-title">我委托给别人</h4>
      <div class="dl-card-actions">
        <span class="page-sub">共 {{ rows.length }} 条</span>
        <el-button type="text" size="mini" icon="el-icon-refresh" @click="loadList">刷新</el-button>
      </div>
    </div>
    <el-alert v-if="loadError" :title="loadError" type="error" show-icon :closable="false" class="page-alert"></el-alert>
    <el-table v-loading="loading" :data="rows" border stripe size="small" class="data-table" empty-text="暂无委托记录">
      <el-table-column label="委托人" min-width="130">
        <template slot-scope="scope">
          <div class="dl-name">{{ personText(scope.row.delegatorName, scope.row.delegatorId) }}</div>
        </template>
      </el-table-column>
      <el-table-column label="被委托人" min-width="150">
        <template slot-scope="scope">
          <div class="dl-name">{{ personText(scope.row.delegateName, scope.row.delegateId) }}</div>
          <div class="dl-name-sub" v-if="scope.row.delegateId">ID：{{ scope.row.delegateId }}</div>
        </template>
      </el-table-column>
      <el-table-column label="适用范围" min-width="170">
        <template slot-scope="scope">
          <div class="dl-scope">{{ scopeText(scope.row) }}</div>
        </template>
      </el-table-column>
      <el-table-column label="有效期" min-width="240">
        <template slot-scope="scope">
          <div class="dl-time">{{ timeText(scope.row) }}</div>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="96" align="center">
        <template slot-scope="scope">
          <el-tag size="mini" :type="statusOf(scope.row).tag">{{ statusOf(scope.row).text }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="备注" min-width="160" show-overflow-tooltip>
        <template slot-scope="scope">
          <span class="dl-remark">{{ scope.row.remark || '—' }}</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="82" align="center">
        <template slot-scope="scope">
          <el-button type="text" size="mini" class="text-danger" @click="remove(scope.row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>
  </div>

  <div class="card">
    <div class="dl-card-head">
      <h4 class="card-title">别人委托给我</h4>
      <div class="dl-card-actions">
        <span class="page-sub">仅显示生效中的委托</span>
        <el-button type="text" size="mini" icon="el-icon-refresh" @click="loadMine">刷新</el-button>
      </div>
    </div>
    <el-alert v-if="mineError" :title="mineError" type="error" show-icon :closable="false" class="page-alert"></el-alert>
    <el-table v-loading="mineLoading" :data="mineRows" border stripe size="small" class="data-table" empty-text="暂无他人委托">
      <el-table-column label="委托人" min-width="150">
        <template slot-scope="scope">
          <div class="dl-name">{{ personText(scope.row.delegatorName, scope.row.delegatorId) }}</div>
          <div class="dl-name-sub" v-if="scope.row.delegatorId">ID：{{ scope.row.delegatorId }}</div>
        </template>
      </el-table-column>
      <el-table-column label="适用范围" min-width="170">
        <template slot-scope="scope">
          <div class="dl-scope">{{ scopeText(scope.row) }}</div>
        </template>
      </el-table-column>
      <el-table-column label="有效期" min-width="240">
        <template slot-scope="scope">
          <div class="dl-time">{{ timeText(scope.row) }}</div>
        </template>
      </el-table-column>
      <el-table-column label="备注" min-width="180" show-overflow-tooltip>
        <template slot-scope="scope">
          <span class="dl-remark">{{ scope.row.remark || '—' }}</span>
        </template>
      </el-table-column>
    </el-table>
  </div>

  <el-dialog title="新建委托" :visible.sync="dialogVisible" width="560px" :close-on-click-modal="false">
    <el-form label-width="96px" size="small">
      <el-form-item label="被委托人" required>
        <el-select v-model="form.delegateId" filterable clearable
          :remote="!usersFallback" :allow-create="usersFallback"
          :remote-method="searchUsers" :loading="usersLoading"
          :no-data-text="usersFallback ? '在此键入用户 ID 后回车' : '无匹配人员'"
          placeholder="输入姓名或账号搜索" style="width: 100%;">
          <el-option v-for="user in userOptions" :key="user.value" :label="user.label" :value="user.value"></el-option>
        </el-select>
        <div class="form-hint">仅可选择其他有效用户，不能委托给自己</div>
        <div v-if="usersError" class="text-danger">{{ usersError }}
          <el-button type="text" size="mini" @click="reloadUsers">重试</el-button>
        </div>
      </el-form-item>
      <el-form-item label="适用范围">
        <el-input v-model="form.flowScope" :maxlength="200" clearable
          placeholder="留空=全部流程；多个流程编码用英文逗号分隔，如 LEAVE,EXPENSE"></el-input>
        <div class="form-hint">留空表示你名下全部流程的待办都由被委托人处理</div>
      </el-form-item>
      <el-form-item label="生效时间" required>
        <el-date-picker v-model="timeRange" type="datetimerange" value-format="yyyy-MM-dd HH:mm:ss"
          range-separator="至" start-placeholder="开始时间" end-placeholder="结束时间"
          :default-time="defaultTime" style="width: 100%;"></el-date-picker>
      </el-form-item>
      <el-form-item label="备注">
        <el-input type="textarea" v-model="form.remark" :rows="3" :maxlength="200" show-word-limit
          placeholder="委托原因 / 说明（可选，不超过 200 字）"></el-input>
      </el-form-item>
    </el-form>
    <span slot="footer">
      <el-button @click="dialogVisible = false">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="submitCreate">确定</el-button>
    </span>
  </el-dialog>
</div>
`
  });
})(window.APP);
