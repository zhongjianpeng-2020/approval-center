/* 审批中心 · 我发起的 #/mine（状态/流程/关键字筛选 + 分页） */
window.APP = window.APP || {};
(function (A) {
  'use strict';

  function toText(value) {
    if (value === null || value === undefined) { return ''; }
    return String(value);
  }

  var STATUS_OPTIONS = [
    { value: '', label: '全部' },
    { value: '1', label: '审批中' },
    { value: '2', label: '已通过' },
    { value: '3', label: '已拒绝' },
    { value: '4', label: '已撤销' },
    { value: '5', label: '已终止' }
  ];

  window.Vue.component('mine-page', {
    props: {
      params: { type: Object, default: function () { return {}; } }
    },
    data: function () {
      return {
        statusOptions: STATUS_OPTIONS,
        loading: false,
        loadError: '',
        rows: [],
        total: 0,
        withdrawingId: '',
        flows: [],
        query: { pageNum: 1, pageSize: 10, status: '', flowCode: '', keyword: '' }
      };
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
        if (this.query.status) { params.status = this.query.status; }
        if (this.query.flowCode) { params.flowCode = this.query.flowCode; }
        if (this.query.keyword && this.query.keyword.trim()) { params.keyword = this.query.keyword.trim(); }
        A.api.mineList(params).then(function (page) {
          self.rows = (page && page.list) || [];
          self.total = (page && page.total) || 0;
        }).catch(function (err) {
          self.rows = [];
          self.total = 0;
          self.loadError = '我发起的列表加载失败：' + ((err && err.message) || '未知错误');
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
        this.query.status = '';
        this.query.flowCode = '';
        this.query.keyword = '';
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
        A.go('/instance/' + row.id);
      },
      /* 列表 VO 可能不含 canWithdraw 字段：缺失（undefined）时一律不显示撤回入口 */
      canWithdrawRow: function (row) {
        return !!row && Number(row.status) === 1 && row.canWithdraw === true;
      },
      isWithdrawing: function (row) {
        return this.withdrawingId !== '' && this.withdrawingId === toText(row && row.id);
      },
      withdrawRow: function (row) {
        var self = this;
        if (!this.canWithdrawRow(row) || this.withdrawingId) { return; }
        this.$confirm('撤回后单据将变为已撤销，不可再审批', '撤回确认', {
          type: 'warning',
          confirmButtonText: '撤回',
          cancelButtonText: '取消'
        }).then(function () {
          self.doWithdraw(row);
        }).catch(function () { /* 取消二次确认 */ });
      },
      doWithdraw: function (row) {
        var self = this;
        this.withdrawingId = toText(row.id);
        A.api.withdrawInstance(row.id).then(function () {
          self.$message.success('已撤回');
          if (A.bus) { A.bus.$emit('todo-count:refresh'); }
          self.load();
        }).catch(function (err) {
          /* 接口 silent：原样展示后端 msg */
          self.$message.error((err && err.message) ? String(err.message) : '撤回失败，请稍后重试');
        }).then(function () {
          self.withdrawingId = '';
        });
      },
      statusText: function (status) {
        return A.instanceStatusText(status);
      },
      statusTag: function (status) {
        return A.instanceStatusTag(status);
      }
    },
    template: `
<div class="page">
  <div class="page-toolbar">
    <el-form :inline="true" :model="query" size="small" class="filter-form" @submit.native.prevent>
      <el-form-item label="状态">
        <el-select v-model="query.status" style="width: 140px">
          <el-option v-for="item in statusOptions" :key="item.value" :label="item.label" :value="item.value"></el-option>
        </el-select>
      </el-form-item>
      <el-form-item label="流程">
        <el-select v-model="query.flowCode" placeholder="全部流程" clearable style="width: 180px">
          <el-option v-for="flow in flows" :key="flow.flowCode" :label="flow.flowName" :value="flow.flowCode"></el-option>
        </el-select>
      </el-form-item>
      <el-form-item label="关键字">
        <el-input v-model="query.keyword" placeholder="标题 / 单号" clearable style="width: 200px" @keyup.enter.native="search"></el-input>
      </el-form-item>
      <el-form-item>
        <el-button type="primary" icon="el-icon-search" @click="search">查询</el-button>
        <el-button icon="el-icon-refresh" @click="reset">重置</el-button>
      </el-form-item>
    </el-form>
  </div>

  <el-alert v-if="loadError" :title="loadError" type="error" show-icon :closable="false" class="page-alert"></el-alert>

  <el-table v-loading="loading" :data="rows" border stripe class="data-table" empty-text="暂无发起的审批">
    <el-table-column prop="title" label="标题" min-width="240" show-overflow-tooltip>
      <template slot-scope="scope">
        <span class="link" @click="openDetail(scope.row)">{{ scope.row.title }}</span>
      </template>
    </el-table-column>
    <el-table-column prop="instanceNo" label="单号" width="165"></el-table-column>
    <el-table-column prop="flowName" label="流程" width="130"></el-table-column>
    <el-table-column prop="currentNodeName" label="当前节点" width="150"></el-table-column>
    <el-table-column label="状态" width="100">
      <template slot-scope="scope">
        <el-tag :type="statusTag(scope.row.status)" size="mini">{{ statusText(scope.row.status) }}</el-tag>
      </template>
    </el-table-column>
    <el-table-column prop="startTime" label="发起时间" width="165"></el-table-column>
    <el-table-column prop="endTime" label="结束时间" width="165"></el-table-column>
    <el-table-column label="操作" width="170" fixed="right">
      <template slot-scope="scope">
        <el-button type="text" size="mini" @click="openDetail(scope.row)">查看详情</el-button>
        <el-button v-if="canWithdrawRow(scope.row)" type="text" size="mini" :loading="isWithdrawing(scope.row)" @click="withdrawRow(scope.row)">撤回</el-button>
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
