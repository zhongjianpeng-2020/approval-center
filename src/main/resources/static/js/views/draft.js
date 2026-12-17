/* 审批中心 · 我的草稿 #/draft（FR-APV-03）
 * 后端契约（FE 与 BE 并行实现，逐字）：
 *   1 GET    /api/v1/drafts?pageNum&pageSize&keyword= -> {list:[{id, flowCode, flowName, formCode, title, createTime, updateTime}], total, pageNum, pageSize}
 *   2 GET    /api/v1/drafts/{id} -> {id, flowCode, flowName, formCode, title, formData(对象), createTime, updateTime}
 *   3 POST   /api/v1/drafts {id?, flowCode, title, formData} -> {id}（发起页保存/自动保存用）
 *   4 DELETE /api/v1/drafts/{id}
 * 「继续编辑」写 sessionStorage ac_resume_draft=id 后跳 #/start，由发起页读取恢复并删除该键。
 * 列表 / 删除 silent：由本页行内 el-alert / 消息提示原样展示后端 msg，不重复弹全局错误；
 * 删除二次确认；分页 10 / 20 / 50；空数据 el-empty；关键字搜索（标题 / 流程名称）。
 */
window.APP = window.APP || {};
(function (A) {
  'use strict';

  var RESUME_DRAFT_KEY = 'ac_resume_draft';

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

  window.Vue.component('draft-page', {
    props: {
      params: { type: Object, default: function () { return {}; } }
    },
    data: function () {
      return {
        loading: false,
        loadError: '',
        rows: [],
        total: 0,
        seq: 0,
        deletingId: '',
        query: { pageNum: 1, pageSize: 10, keyword: '' }
      };
    },
    created: function () {
      this.load();
    },
    methods: {
      /* ---------- 列表（关键字 + 分页） ---------- */
      load: function () {
        var self = this;
        this.seq += 1;
        var seq = this.seq;
        this.loading = true;
        this.loadError = '';
        var params = { pageNum: this.query.pageNum, pageSize: this.query.pageSize };
        var keyword = trimText(this.query.keyword);
        if (keyword) { params.keyword = keyword; }
        A.api.draftList(params).then(function (data) {
          if (seq !== self.seq) { return; }
          var list = isArray(data) ? data : ((data && data.list) || []);
          if (!isArray(list)) { list = []; }
          self.rows = list;
          self.total = (data && typeof data.total === 'number') ? data.total : list.length;
        }).catch(function (err) {
          if (seq !== self.seq) { return; }
          self.rows = [];
          self.total = 0;
          self.loadError = '草稿列表加载失败：' + ((err && err.message) || '接口暂不可用');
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
      /* ---------- 继续编辑：写恢复键 -> 发起页读取并恢复 ---------- */
      continueEdit: function (row) {
        var id = row ? row.id : null;
        if (id === null || id === undefined || id === '') {
          this.$message.warning('该草稿缺少 id，无法继续编辑');
          return;
        }
        try {
          window.sessionStorage.setItem(RESUME_DRAFT_KEY, String(id));
        } catch (e) {
          this.$message.error('当前浏览器无法写入 sessionStorage，无法恢复草稿');
          return;
        }
        A.go('/start');
      },
      /* ---------- 删除（二次确认 -> DELETE -> 刷新） ---------- */
      removeDraft: function (row) {
        var self = this;
        var id = row ? row.id : null;
        if (id === null || id === undefined || id === '') {
          this.$message.warning('该草稿缺少 id，无法删除');
          return;
        }
        if (this.deletingId) { return; }
        var titleText = trimText(row && row.title) || '（未命名草稿）';
        this.$confirm('删除后不可恢复，确定删除草稿「' + titleText + '」吗？', '删除草稿', {
          type: 'warning',
          confirmButtonText: '删除',
          cancelButtonText: '取消'
        }).then(function () {
          self.deletingId = toText(id);
          return A.api.draftRemove(id).then(function () {
            self.deletingId = '';
            self.$message.success('草稿已删除');
            /* 删除当前页最后一条时回退一页，避免停在空页 */
            if (self.rows.length <= 1 && self.query.pageNum > 1) {
              self.query.pageNum -= 1;
            }
            self.load();
          }).catch(function (err) {
            self.deletingId = '';
            self.$message.error((err && err.message) ? String(err.message) : '草稿删除失败，请稍后重试');
          });
        }).catch(function () { /* 取消二次确认 */ });
      },
      isDeleting: function (row) {
        return this.deletingId !== '' && this.deletingId === toText(row && row.id);
      },
      /* ---------- 模板展示包装 ---------- */
      fmtTime: function (value) { return fmtTime(value); },
      flowText: function (row) {
        return trimText(row && row.flowName) || trimText(row && row.flowCode) || '—';
      },
      titleText: function (row) {
        return trimText(row && row.title) || '（未命名草稿）';
      }
    },
    template: `
<div class="page draft-page">
  <div class="page-toolbar">
    <el-form :inline="true" :model="query" size="small" class="filter-form" @submit.native.prevent>
      <el-form-item label="关键字">
        <el-input v-model="query.keyword" placeholder="标题 / 流程名称" clearable style="width: 220px" @keyup.enter.native="search"></el-input>
      </el-form-item>
      <el-form-item>
        <el-button type="primary" icon="el-icon-search" @click="search">查询</el-button>
        <el-button icon="el-icon-refresh" @click="reset">重置</el-button>
      </el-form-item>
    </el-form>
  </div>

  <el-alert v-if="loadError" :title="loadError" type="error" show-icon :closable="false" class="page-alert"></el-alert>

  <div class="card">
    <div class="dl-card-head">
      <h4 class="card-title">我的草稿</h4>
      <div class="dl-card-actions">
        <el-button type="text" size="mini" icon="el-icon-refresh" @click="load">刷新</el-button>
      </div>
    </div>
    <div v-loading="loading" style="min-height: 160px;">
      <el-empty v-if="!loading && !loadError && !rows.length" description="暂无草稿"></el-empty>
      <el-table v-else-if="rows.length || loading" :data="rows" border stripe size="small" class="data-table" empty-text="暂无草稿">
        <el-table-column label="流程名称" min-width="160" show-overflow-tooltip>
          <template slot-scope="scope">{{ flowText(scope.row) }}</template>
        </el-table-column>
        <el-table-column label="标题" min-width="260" show-overflow-tooltip>
          <template slot-scope="scope">
            <span class="link" @click="continueEdit(scope.row)">{{ titleText(scope.row) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="更新时间" width="180">
          <template slot-scope="scope">{{ fmtTime(scope.row.updateTime || scope.row.createTime) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="170" fixed="right">
          <template slot-scope="scope">
            <el-button type="text" size="mini" @click="continueEdit(scope.row)">继续编辑</el-button>
            <el-button type="text" size="mini" style="color: #f56c6c;" :loading="isDeleting(scope.row)" @click="removeDraft(scope.row)">删除</el-button>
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
