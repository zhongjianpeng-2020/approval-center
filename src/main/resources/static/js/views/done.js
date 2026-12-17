/* 审批中心 · 已办 #/done（FE-03 补齐功能缺口）
 * 接口：GET /api/v1/tasks/done（pageNum/pageSize/flowCode/keyword/startTime/endTime，PLAN 3.3 第 34 号）
 * 表格列：单号 / 标题 / 流程 / 节点 / 结果 / 意见 / 处理时间；点击行进入详情。
 * 时间筛选：服务端参数 startTime/endTime（yyyy-MM-dd，按处理时间），与分页、关键字、流程一起生效。
 */
window.APP = window.APP || {};
(function (A) {
  'use strict';

  var RESULTS = {
    1: { text: '已同意', tag: 'success' },
    2: { text: '已拒绝', tag: 'danger' },
    4: { text: '已退回', tag: 'warning' },
    5: { text: '已失效', tag: 'info' }
  };

  function toText(value) {
    if (value === null || value === undefined) { return ''; }
    return String(value);
  }

  window.Vue.component('done-page', {
    props: {
      params: { type: Object, default: function () { return {}; } }
    },
    data: function () {
      return {
        loading: false,
        loadError: '',
        rows: [],
        total: 0,
        flows: [],
        timeRange: [],
        query: { pageNum: 1, pageSize: 10, flowCode: '', keyword: '' }
      };
    },
    computed: {
      timeFilterActive: function () {
        return !!(this.timeRange && this.timeRange.length === 2 && this.timeRange[0] && this.timeRange[1]);
      },
      filteredHint: function () {
        var total = this.total || 0;
        if (!this.timeFilterActive) { return '共 ' + total + ' 条已办任务'; }
        return '共 ' + total + ' 条已办任务（按处理时间 ' + toText(this.timeRange[0]) +
          ' 至 ' + toText(this.timeRange[1]) + ' 筛选）';
      }
    },
    created: function () {
      this.loadFlows();
      this.load();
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
        var params = { pageNum: this.query.pageNum, pageSize: this.query.pageSize };
        if (this.query.flowCode) { params.flowCode = this.query.flowCode; }
        if (this.query.keyword && this.query.keyword.trim()) { params.keyword = this.query.keyword.trim(); }
        if (this.timeFilterActive) {
          params.startTime = toText(this.timeRange[0]);
          params.endTime = toText(this.timeRange[1]);
        }
        A.api.doneList(params).then(function (page) {
          self.rows = (page && page.list) || [];
          self.total = (page && page.total) || 0;
        }).catch(function (err) {
          self.rows = [];
          self.total = 0;
          self.loadError = '已办列表加载失败：' + ((err && err.message) || '接口暂不可用');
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
        this.timeRange = [];
        this.load();
      },
      onTimeChange: function () {
        /* 时间筛选为服务端参数：变更后回到第 1 页重新查询，分页与总数均由服务端给出 */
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
      openDetail: function (row) {
        if (!row || !row.instanceId) {
          this.$message.warning('该已办任务缺少审批单 ID，无法跳转详情');
          return;
        }
        A.go('/instance/' + row.instanceId);
      },
      resultText: function (taskStatus) {
        var item = RESULTS[Number(taskStatus)];
        return item ? item.text : A.taskStatusText(taskStatus);
      },
      resultTag: function (taskStatus) {
        var item = RESULTS[Number(taskStatus)];
        return item ? item.tag : 'info';
      },
      opinionText: function (row) {
        var text = toText(row && row.opinion);
        return text || '—';
      },
      handleTimeText: function (row) {
        var text = toText(row && row.handleTime);
        return text || '—';
      }
    },
    template: `
<div class="page">
  <div class="page-toolbar">
    <el-form :inline="true" :model="query" size="small" class="filter-form" @submit.native.prevent>
      <el-form-item label="关键字">
        <el-input v-model="query.keyword" placeholder="标题 / 单号" clearable style="width: 200px" @keyup.enter.native="search"></el-input>
      </el-form-item>
      <el-form-item label="流程">
        <el-select v-model="query.flowCode" placeholder="全部流程" clearable style="width: 170px">
          <el-option v-for="flow in flows" :key="flow.flowCode" :label="flow.flowName" :value="flow.flowCode"></el-option>
        </el-select>
      </el-form-item>
      <el-form-item label="处理时间">
        <el-date-picker v-model="timeRange" type="daterange" value-format="yyyy-MM-dd" range-separator="至" start-placeholder="开始日期" end-placeholder="结束日期" style="width: 250px" @change="onTimeChange"></el-date-picker>
      </el-form-item>
      <el-form-item>
        <el-button type="primary" icon="el-icon-search" @click="search">查询</el-button>
        <el-button icon="el-icon-refresh" @click="reset">重置</el-button>
      </el-form-item>
    </el-form>
  </div>

  <el-alert v-if="loadError" :title="loadError" type="error" show-icon :closable="false" class="page-alert"></el-alert>
  <div v-if="!loadError" class="filter-hint">{{ filteredHint }}</div>

  <el-table v-loading="loading" :data="rows" border stripe class="data-table clickable-table"
    :empty-text="timeFilterActive ? '该时间范围内没有已办任务' : '暂无已办任务'"
    @row-click="openDetail">
    <el-table-column prop="instanceNo" label="单号" width="170"></el-table-column>
    <el-table-column prop="title" label="标题" min-width="220" show-overflow-tooltip>
      <template slot-scope="scope">
        <span class="link">{{ scope.row.title || '—' }}</span>
      </template>
    </el-table-column>
    <el-table-column prop="flowName" label="流程" width="130" show-overflow-tooltip></el-table-column>
    <el-table-column prop="nodeName" label="节点" width="150" show-overflow-tooltip></el-table-column>
    <el-table-column label="结果" width="100">
      <template slot-scope="scope">
        <el-tag :type="resultTag(scope.row.taskStatus)" size="mini">{{ resultText(scope.row.taskStatus) }}</el-tag>
      </template>
    </el-table-column>
    <el-table-column label="意见" min-width="190" show-overflow-tooltip>
      <template slot-scope="scope">{{ opinionText(scope.row) }}</template>
    </el-table-column>
    <el-table-column label="处理时间" width="170">
      <template slot-scope="scope">{{ handleTimeText(scope.row) }}</template>
    </el-table-column>
    <el-table-column label="操作" width="100" fixed="right">
      <template slot-scope="scope">
        <el-button type="text" size="mini" @click.stop="openDetail(scope.row)">查看详情</el-button>
      </template>
    </el-table-column>
  </el-table>

  <el-pagination class="pager" background layout="total, sizes, prev, pager, next, jumper"
    :total="total" :current-page="query.pageNum" :page-size="query.pageSize"
    :page-sizes="[10, 20, 50]"
    @current-change="onPageChange" @size-change="onSizeChange"></el-pagination>
</div>
`
  });
})(window.APP);
