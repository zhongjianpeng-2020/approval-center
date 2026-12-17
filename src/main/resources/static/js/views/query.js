/* 审批中心 · 审批查询 #/query
 * 后端契约（FE 与 BE 并行实现，逐字）：
 *   1 GET /api/v1/instances?pageNum&pageSize&keyword&flowCode&status&deptId&startTime&endTime
 *       -> {list:[{id, instanceNo, title, flowCode, flowName, initiatorId, initiatorName, deptId, deptName,
 *           status, currentNodeCode, currentNodeName, startTime, endTime, durationSeconds}], total, pageNum, pageSize}
 *       需要 system:user:list；普通员工 40300 -> 整页「仅管理员可见」空状态
 *   2 GET /api/v1/instances/export?同样筛选（不含分页）-> text/csv 二进制（instances.csv，需 Authorization）
 * 降级约定：
 *   - 列表 silent：40300 ->「仅管理员可见」；其他失败 -> 行内 el-alert；空数据 -> el-empty；
 *   - 流程下拉来自 GET /flows?pageNum=1&pageSize=100，加载失败降级为手工输入流程编码并提示；
 *   - 部门下拉来自 GET /depts/options（label=部门名、value=部门 id），失败只提示不阻断；
 *   - 导出复用 api.js instanceExport（fileRequest 带 Authorization 取 blob），成功后临时 <a download>
 *     保存为 instances.csv，成功/失败均有 toast；导出接口返回 40300 时同样降级为「仅管理员可见」；
 *   - 发起时间范围用 el-date-picker daterange，value-format=yyyy-MM-dd，传 startTime/endTime；
 *   - 菜单由后端种子菜单 44 提供（侧边栏自动出现），路由见 js/app.js 的 #/query；
 *   - 行点击或「查看」进入 #/instance/{id}；pageSize 支持 10 / 20 / 50。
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

  window.Vue.component('query-page', {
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
        seq: 0,
        exporting: false,
        flowOptions: [],
        flowOptionLoading: false,
        flowOptionFailed: false,
        flowOptionError: '',
        deptOptions: [],
        deptOptionError: '',
        query: {
          keyword: '',
          flowCode: '',
          status: '',
          deptId: '',
          timeRange: null,
          pageNum: 1,
          pageSize: 10
        },
        statusOptions: [
          { value: '', label: '全部' },
          { value: '1', label: '审批中' },
          { value: '2', label: '已通过' },
          { value: '3', label: '已拒绝' },
          { value: '4', label: '已撤销' },
          { value: '5', label: '已终止' }
        ]
      };
    },
    created: function () {
      this.loadFlowOptions();
      this.loadDeptOptions();
      this.load();
    },
    methods: {
      /* ---------- 筛选参数：列表带分页；导出只带筛选 ---------- */
      buildParams: function (withPaging) {
        var q = this.query;
        var params = {};
        var keyword = trimText(q.keyword);
        if (keyword) { params.keyword = keyword; }
        var flowCode = trimText(q.flowCode);
        if (flowCode) { params.flowCode = flowCode; }
        var status = trimText(q.status);
        if (status !== '') { params.status = status; }
        var deptId = trimText(q.deptId);
        if (deptId) { params.deptId = deptId; }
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
      /* ---------- 流程下拉：GET /flows?pageNum=1&pageSize=100；失败降级为手工输入流程编码 ---------- */
      loadFlowOptions: function () {
        var self = this;
        this.flowOptionLoading = true;
        this.flowOptionError = '';
        A.api.flowList({ pageNum: 1, pageSize: 100 }).then(function (page) {
          var list = isArray(page) ? page : ((page && page.list) || []);
          if (!isArray(list)) { list = []; }
          var options = [];
          list.forEach(function (flow) {
            if (!flow || flow.flowCode === null || flow.flowCode === undefined) { return; }
            options.push({
              value: toText(flow.flowCode),
              label: trimText(flow.flowName) || toText(flow.flowCode)
            });
          });
          self.flowOptions = options;
          self.flowOptionFailed = false;
        }).catch(function (err) {
          self.flowOptions = [];
          self.flowOptionFailed = true;
          self.flowOptionError = '流程下拉加载失败：' + ((err && err.message) || '接口暂不可用') + '，已降级为手工输入流程编码';
        }).then(function () {
          self.flowOptionLoading = false;
        });
      },
      /* ---------- 部门下拉：GET /depts/options -> [{id, deptName, parentId}]；label=部门名，value=id ---------- */
      loadDeptOptions: function () {
        var self = this;
        A.api.deptOptions().then(function (list) {
          var rows = isArray(list) ? list : ((list && list.list) || []);
          if (!isArray(rows)) { rows = []; }
          var options = [];
          rows.forEach(function (dept) {
            if (!dept || dept.id === null || dept.id === undefined) { return; }
            options.push({
              value: toText(dept.id),
              label: trimText(dept.deptName) || trimText(dept.deptCode) || toText(dept.id)
            });
          });
          self.deptOptions = options;
          self.deptOptionError = '';
        }).catch(function (err) {
          self.deptOptions = [];
          self.deptOptionError = '部门下拉加载失败：' + ((err && err.message) || '接口暂不可用') + '，部门筛选暂不可用';
        });
      },
      /* ---------- 列表：40300 -> 仅管理员可见；其他失败 -> 行内 el-alert ---------- */
      load: function () {
        var self = this;
        if (this.denied) { return; }
        this.seq += 1;
        var seq = this.seq;
        this.loading = true;
        this.loadError = '';
        A.api.instanceQuery(this.buildParams(true)).then(function (data) {
          if (seq !== self.seq) { return; }
          var list = isArray(data) ? data : ((data && data.list) || []);
          if (!isArray(list)) { list = []; }
          self.rows = list;
          self.total = (data && typeof data.total === 'number') ? data.total : list.length;
        }).catch(function (err) {
          if (seq !== self.seq) { return; }
          self.rows = [];
          self.total = 0;
          if (err && Number(err.code) === 40300) {
            self.denied = true;
            self.loadError = '';
          } else {
            self.loadError = '审批查询加载失败：' + ((err && err.message) || '接口暂不可用');
          }
        }).then(function () {
          if (seq === self.seq) { self.loading = false; }
        });
      },
      search: function () {
        this.query.pageNum = 1;
        this.load();
      },
      reset: function () {
        this.query.keyword = '';
        this.query.flowCode = '';
        this.query.status = '';
        this.query.deptId = '';
        this.query.timeRange = null;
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
      /* ---------- 导出 CSV：当前筛选（不含分页） -> blob -> instances.csv ---------- */
      exportCsv: function () {
        var self = this;
        if (this.exporting || this.denied) { return; }
        this.exporting = true;
        A.api.instanceExport(this.buildParams(false)).then(function (blob) {
          self.saveBlob(blob, 'instances.csv');
          self.$message.success('审批查询结果已导出：instances.csv');
        }).catch(function (err) {
          if (err && Number(err.code) === 40300) {
            self.denied = true;
            self.rows = [];
            self.total = 0;
            self.loadError = '';
          }
          self.$message.error((err && err.message) ? String(err.message) : '导出失败，请稍后重试');
        }).then(function () {
          self.exporting = false;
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
        link.download = fileName || 'instances.csv';
        link.style.display = 'none';
        document.body.appendChild(link);
        link.click();
        window.setTimeout(function () {
          if (link.parentNode) { link.parentNode.removeChild(link); }
          if (window.URL && window.URL.revokeObjectURL) { window.URL.revokeObjectURL(url); }
        }, 500);
      },
      /* ---------- 行点击 / 查看 -> 审批详情 ---------- */
      onRowClick: function (row) {
        this.openDetail(row);
      },
      openDetail: function (row) {
        var id = row ? row.id : null;
        if (id === null || id === undefined || id === '') {
          this.$message.warning('该记录缺少实例 id，无法查看详情');
          return;
        }
        A.go('/instance/' + toText(id));
      },
      /* ---------- 模板展示包装 ---------- */
      statusText: function (status) { return A.instanceStatusText(status); },
      statusTag: function (status) { return A.instanceStatusTag(status); },
      fmtTime: function (value) { return fmtTime(value); },
      cellText: function (value) {
        var text = trimText(value);
        return text || '—';
      },
      flowText: function (row) {
        return trimText(row && row.flowName) || trimText(row && row.flowCode) || '—';
      },
      initiatorText: function (row) {
        return trimText(row && row.initiatorName) || trimText(row && row.initiatorId) || '—';
      },
      deptText: function (row) {
        return trimText(row && row.deptName) || trimText(row && row.deptId) || '—';
      },
      nodeText: function (row) {
        return trimText(row && row.currentNodeName) || trimText(row && row.currentNodeCode) || '—';
      }
    },
    template: `
<div class="page query-page">
  <div class="page-toolbar">
    <el-form :inline="true" :model="query" size="small" class="filter-form" @submit.native.prevent>
      <el-form-item label="关键字">
        <el-input v-model="query.keyword" placeholder="单号 / 标题" clearable style="width: 200px" @keyup.enter.native="search"></el-input>
      </el-form-item>
      <el-form-item label="流程">
        <el-select v-if="!flowOptionFailed" v-model="query.flowCode" placeholder="全部流程" clearable filterable :loading="flowOptionLoading" style="width: 200px">
          <el-option v-for="opt in flowOptions" :key="opt.value" :label="opt.label" :value="opt.value"></el-option>
        </el-select>
        <el-input v-else v-model="query.flowCode" placeholder="流程编码（手工输入）" clearable style="width: 200px" @keyup.enter.native="search"></el-input>
      </el-form-item>
      <el-form-item label="状态">
        <el-select v-model="query.status" style="width: 130px">
          <el-option v-for="item in statusOptions" :key="item.label" :label="item.label" :value="item.value"></el-option>
        </el-select>
      </el-form-item>
      <el-form-item label="部门">
        <el-select v-model="query.deptId" placeholder="全部部门" clearable filterable style="width: 180px">
          <el-option v-for="opt in deptOptions" :key="opt.value" :label="opt.label" :value="opt.value"></el-option>
        </el-select>
      </el-form-item>
      <el-form-item label="发起时间">
        <el-date-picker v-model="query.timeRange" type="daterange" value-format="yyyy-MM-dd" range-separator="至"
          start-placeholder="开始日期" end-placeholder="结束日期" style="width: 260px;"></el-date-picker>
      </el-form-item>
      <el-form-item>
        <el-button type="primary" icon="el-icon-search" @click="search">查询</el-button>
        <el-button icon="el-icon-refresh" @click="reset">重置</el-button>
        <el-button icon="el-icon-download" :loading="exporting" @click="exportCsv">导出 CSV</el-button>
      </el-form-item>
    </el-form>
  </div>

  <el-alert v-if="flowOptionError && !denied" :title="flowOptionError" type="warning" show-icon :closable="false" class="page-alert"></el-alert>
  <el-alert v-if="deptOptionError && !denied" :title="deptOptionError" type="warning" show-icon :closable="false" class="page-alert"></el-alert>

  <div v-if="denied" class="empty-state">
    <i class="el-icon-lock"></i>
    <p>仅管理员可见</p>
    <p class="empty-sub">审批查询需要 system:user:list 权限，当前账号无权查看，请联系管理员。</p>
  </div>

  <div v-else class="card">
    <div class="dl-card-head">
      <h4 class="card-title">审批查询</h4>
      <div class="dl-card-actions">
        <span class="page-sub">共 {{ total }} 条</span>
        <el-button type="text" size="mini" icon="el-icon-refresh" @click="load">刷新</el-button>
      </div>
    </div>
    <el-alert v-if="loadError" :title="loadError" type="error" show-icon :closable="false" class="page-alert"></el-alert>
    <div v-loading="loading" style="min-height: 160px;">
      <el-empty v-if="!loading && !loadError && !rows.length" description="暂无审批数据"></el-empty>
      <el-table v-else-if="rows.length || loading" :data="rows" border stripe size="small" class="data-table clickable-table" empty-text="暂无审批数据" @row-click="onRowClick">
        <el-table-column label="单号" width="165" show-overflow-tooltip>
          <template slot-scope="scope"><span class="cb-mono">{{ cellText(scope.row.instanceNo) }}</span></template>
        </el-table-column>
        <el-table-column label="标题" min-width="200" show-overflow-tooltip>
          <template slot-scope="scope">{{ cellText(scope.row.title) }}</template>
        </el-table-column>
        <el-table-column label="流程" width="130" show-overflow-tooltip>
          <template slot-scope="scope">{{ flowText(scope.row) }}</template>
        </el-table-column>
        <el-table-column label="发起人" width="100" show-overflow-tooltip>
          <template slot-scope="scope">{{ initiatorText(scope.row) }}</template>
        </el-table-column>
        <el-table-column label="部门" width="130" show-overflow-tooltip>
          <template slot-scope="scope">{{ deptText(scope.row) }}</template>
        </el-table-column>
        <el-table-column label="状态" width="90" align="center">
          <template slot-scope="scope">
            <el-tag :type="statusTag(scope.row.status)" size="mini">{{ statusText(scope.row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="当前节点" width="140" show-overflow-tooltip>
          <template slot-scope="scope">{{ nodeText(scope.row) }}</template>
        </el-table-column>
        <el-table-column label="发起时间" width="165">
          <template slot-scope="scope">{{ fmtTime(scope.row.startTime) }}</template>
        </el-table-column>
        <el-table-column label="结束时间" width="165">
          <template slot-scope="scope">{{ fmtTime(scope.row.endTime) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="80" align="center" fixed="right">
          <template slot-scope="scope">
            <el-button type="text" size="mini" @click.stop="openDetail(scope.row)">查看</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>
    <el-pagination v-if="total > 0" class="pager" background layout="total, sizes, prev, pager, next, jumper"
      :total="total" :current-page="query.pageNum" :page-size="query.pageSize"
      :page-sizes="[10, 20, 50]"
      @current-change="onPageChange" @size-change="onSizeChange"></el-pagination>
  </div>
</div>
`
  });
})(window.APP);
