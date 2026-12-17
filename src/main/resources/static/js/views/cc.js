/* 审批中心 · 抄送我的 #/cc（fe-cc 新增）
 * 接口契约（后端同步在建，页面数据全部来自下列接口，不内置任何示例数据）：
 *   GET  /api/v1/cc/my?pageNum=&pageSize=&keyword=  -> data:{list:[{id,instanceId,instanceNo,title,flowName,
 *        nodeName,initiatorName,readFlag(0|1),createTime}],total,pageNum,pageSize}
 *   GET  /api/v1/cc/count   -> data:{unreadCount}
 *   POST /api/v1/cc/{id}/read  置已读
 * 表格列：单号 / 标题 / 流程 / 节点 / 发起人 / 抄送时间 / 状态（未读=红点标签、已读）；支持关键字搜索与分页。
 * 交互：点击行或「查看」——先调 ccRead 置已读（失败不阻断），再跳 #/instance/{instanceId}。
 * 权限：登录即可查看自己的抄送；接口未就绪时展示可读错误与重试入口，不伪造数据。
 */
window.APP = window.APP || {};
(function (A) {
  'use strict';

  function toText(value) {
    if (value === null || value === undefined) { return ''; }
    return String(value);
  }

  window.Vue.component('cc-page', {
    props: {
      params: { type: Object, default: function () { return {}; } }
    },
    data: function () {
      return {
        loading: false,
        loadError: '',
        rows: [],
        total: 0,
        unreadCount: 0,
        query: { pageNum: 1, pageSize: 10, keyword: '' }
      };
    },
    computed: {
      unreadHint: function () {
        if (this.unreadCount > 0) { return '你有 ' + this.unreadCount + ' 条未读抄送'; }
        return '暂无未读抄送';
      },
      listHint: function () {
        return '共 ' + (this.total || 0) + ' 条抄送';
      }
    },
    created: function () {
      this.loadCount();
      this.load();
    },
    methods: {
      isUnread: function (row) {
        return Number(row && row.readFlag) === 0;
      },
      load: function () {
        var self = this;
        this.loading = true;
        this.loadError = '';
        var params = { pageNum: this.query.pageNum, pageSize: this.query.pageSize };
        if (this.query.keyword && this.query.keyword.trim()) {
          params.keyword = this.query.keyword.trim();
        }
        A.api.ccMy(params).then(function (page) {
          self.rows = (page && page.list) || [];
          self.total = (page && page.total) || 0;
        }).catch(function (err) {
          self.rows = [];
          self.total = 0;
          self.loadError = '抄送列表加载失败：' + ((err && err.message) || '接口暂不可用');
        }).then(function () {
          self.loading = false;
        });
      },
      loadCount: function () {
        var self = this;
        A.api.ccCount().then(function (data) {
          self.unreadCount = (data && data.unreadCount) || 0;
        }).catch(function () {
          self.unreadCount = 0;
        });
      },
      search: function () {
        this.query.pageNum = 1;
        this.load();
      },
      reset: function () {
        this.query.pageNum = 1;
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
      markReadLocally: function (id) {
        var rowId = toText(id);
        var list = this.rows || [];
        var changed = false;
        var i;
        for (i = 0; i < list.length; i++) {
          if (toText(list[i].id) === rowId && Number(list[i].readFlag) === 0) {
            this.$set(list[i], 'readFlag', 1);
            changed = true;
          }
        }
        if (changed && this.unreadCount > 0) {
          this.unreadCount = this.unreadCount - 1;
          if (A.bus) { A.bus.$emit('cc-count:refresh'); }
        }
      },
      openDetail: function (row) {
        if (!row || !row.instanceId) {
          this.$message.warning('该抄送记录缺少审批单 ID，无法跳转详情');
          return;
        }
        var self = this;
        var goDetail = function () { A.go('/instance/' + row.instanceId); };
        /* 契约要求：先置已读，再跳详情；置已读失败（接口未就绪等）也不阻断跳转 */
        A.api.ccRead(row.id).then(function () {
          self.markReadLocally(row.id);
        }).catch(function () {
          /* 置已读失败不阻断跳转 */
        }).then(goDetail);
      }
    },
    template: `
<div class="page" v-loading="loading">
  <div class="page-toolbar">
    <el-form :inline="true" :model="query" size="small" class="filter-form" @submit.native.prevent>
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

  <div v-if="!loadError" class="filter-hint">
    <span :class="unreadCount > 0 ? 'text-danger' : 'text-muted'">
      <i class="el-icon-bell"></i> {{ unreadHint }}
    </span>
    <span class="text-muted" style="margin-left: 12px;">{{ listHint }}</span>
  </div>

  <el-table v-loading="loading" :data="rows" border stripe class="data-table clickable-table"
    empty-text="暂无抄送我的记录" @row-click="openDetail">
    <el-table-column prop="instanceNo" label="单号" width="170"></el-table-column>
    <el-table-column prop="title" label="标题" min-width="220" show-overflow-tooltip>
      <template slot-scope="scope">
        <span class="link">{{ scope.row.title || '—' }}</span>
      </template>
    </el-table-column>
    <el-table-column prop="flowName" label="流程" width="140" show-overflow-tooltip></el-table-column>
    <el-table-column prop="nodeName" label="节点" width="140" show-overflow-tooltip></el-table-column>
    <el-table-column prop="initiatorName" label="发起人" width="110" show-overflow-tooltip></el-table-column>
    <el-table-column label="抄送时间" width="170">
      <template slot-scope="scope">{{ scope.row.createTime || '—' }}</template>
    </el-table-column>
    <el-table-column label="状态" width="100">
      <template slot-scope="scope">
        <span v-if="isUnread(scope.row)">
          <i style="display: inline-block; width: 6px; height: 6px; border-radius: 50%; background: #f56c6c; margin-right: 6px; vertical-align: middle;"></i>
          <el-tag type="danger" size="mini">未读</el-tag>
        </span>
        <el-tag v-else type="info" size="mini">已读</el-tag>
      </template>
    </el-table-column>
    <el-table-column label="操作" width="90" fixed="right">
      <template slot-scope="scope">
        <el-button type="text" size="mini" @click.stop="openDetail(scope.row)">查看</el-button>
      </template>
    </el-table-column>
  </el-table>

  <el-pagination class="pager" background layout="total, sizes, prev, pager, next, jumper"
    :total="total" :current-page="query.pageNum" :page-size="query.pageSize" :page-sizes="[10, 20, 50]"
    @current-change="onPageChange" @size-change="onSizeChange"></el-pagination>
</div>
`
  });
})(window.APP);
