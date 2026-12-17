/* 审批中心 · 消息中心 #/message（FE-20）
 * 接口契约（后端并行实现，逐字）：
 *   GET    /api/v1/messages?pageNum&pageSize&msgType&readFlag&keyword
 *          -> {list:[{id,title,content,msgType,instanceId,instanceNo,readFlag,createTime}], total, pageNum, pageSize}
 *   GET    /api/v1/messages/count -> {unreadCount}
 *   POST   /api/v1/messages/{id}/read
 *   POST   /api/v1/messages/read-all -> {updated}
 *   DELETE /api/v1/messages/{id}
 * msgType：TODO 待办提醒 / RESULT 审批结果 / CC 抄送知会 / URGE 催办/超时 / SYSTEM 系统公告。
 * 交互：点击标题或行——有 instanceId 先调 messageRead（失败不阻断）再跳 #/instance/{instanceId}；
 *       无 instanceId 只置已读；置已读后 emit 'message-count:refresh' 刷新顶栏/侧边未读角标。
 * 接口失败：顶部行内 el-alert 可读提示 + 重试，不白屏；操作失败在弹层原样展示后端 msg。
 */
window.APP = window.APP || {};
(function (A) {
  'use strict';

  function toText(value) {
    if (value === null || value === undefined) { return ''; }
    return String(value);
  }

  var MSG_TYPE = {
    TODO: { text: '待办提醒', tag: 'primary' },
    RESULT: { text: '审批结果', tag: 'success' },
    CC: { text: '抄送知会', tag: 'info' },
    URGE: { text: '催办/超时', tag: 'warning' },
    SYSTEM: { text: '系统公告', tag: 'danger' }
  };

  var TYPE_OPTIONS = [
    { value: '', label: '全部类型' },
    { value: 'TODO', label: '待办提醒' },
    { value: 'RESULT', label: '审批结果' },
    { value: 'CC', label: '抄送知会' },
    { value: 'URGE', label: '催办/超时' },
    { value: 'SYSTEM', label: '系统公告' }
  ];

  function typeInfo(msgType) {
    var key = toText(msgType).toUpperCase();
    return MSG_TYPE[key] || { text: key || '其他', tag: 'info' };
  }

  window.Vue.component('message-page', {
    props: {
      params: { type: Object, default: function () { return {}; } }
    },
    data: function () {
      return {
        typeOptions: TYPE_OPTIONS,
        loading: false,
        loadError: '',
        rows: [],
        total: 0,
        unreadCount: 0,
        onlyUnread: false,
        readingId: '',
        openingId: '',
        deletingId: '',
        markingAll: false,
        query: { pageNum: 1, pageSize: 10, msgType: '', keyword: '' }
      };
    },
    computed: {
      unreadHint: function () {
        if (this.unreadCount > 0) { return '你有 ' + this.unreadCount + ' 条未读消息'; }
        return '暂无未读消息';
      },
      listHint: function () {
        return '共 ' + (this.total || 0) + ' 条消息';
      },
      anyUnreadOnPage: function () {
        var list = this.rows || [];
        for (var i = 0; i < list.length; i++) {
          if (Number(list[i] && list[i].readFlag) === 0) { return true; }
        }
        return false;
      }
    },
    created: function () {
      this.loadCount();
      this.load();
    },
    methods: {
      typeText: function (msgType) {
        return typeInfo(msgType).text;
      },
      typeTag: function (msgType) {
        return typeInfo(msgType).tag;
      },
      rowId: function (row) {
        return toText(row && row.id);
      },
      isUnread: function (row) {
        return Number(row && row.readFlag) === 0;
      },
      isReading: function (row) {
        return this.readingId !== '' && this.readingId === this.rowId(row);
      },
      isDeleting: function (row) {
        return this.deletingId !== '' && this.deletingId === this.rowId(row);
      },
      /* 列表：pageNum/pageSize/msgType/readFlag/keyword；仅看未读时传 readFlag=0 */
      load: function () {
        var self = this;
        this.loading = true;
        this.loadError = '';
        var params = { pageNum: this.query.pageNum, pageSize: this.query.pageSize };
        if (this.query.msgType) { params.msgType = this.query.msgType; }
        if (this.onlyUnread) { params.readFlag = 0; }
        if (this.query.keyword && this.query.keyword.trim()) { params.keyword = this.query.keyword.trim(); }
        A.api.messageList(params).then(function (page) {
          self.rows = (page && page.list) || [];
          self.total = (page && page.total) || 0;
        }).catch(function (err) {
          self.rows = [];
          self.total = 0;
          self.loadError = '消息列表加载失败：' + ((err && err.message) || '接口暂不可用');
        }).then(function () {
          self.loading = false;
        });
      },
      /* 未读数：失败静默（顶栏角标同源），页面其余功能不受影响 */
      loadCount: function () {
        var self = this;
        A.api.messageCount().then(function (data) {
          self.unreadCount = (data && data.unreadCount) || 0;
        }).catch(function () { /* 未读数失败静默 */ });
      },
      search: function () {
        this.query.pageNum = 1;
        this.load();
      },
      reset: function () {
        this.query.pageNum = 1;
        this.query.msgType = '';
        this.query.keyword = '';
        this.onlyUnread = false;
        this.load();
      },
      onOnlyUnreadChange: function () {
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
      /* 本地置已读 + 未读数 -1 + 通知布局刷新角标；返回是否有状态变化 */
      markReadLocally: function (id) {
        var rowId = toText(id);
        var list = this.rows || [];
        var changed = false;
        var i;
        for (i = 0; i < list.length; i++) {
          if (toText(list[i].id) === rowId && Number(list[i].readFlag) === 0) {
            this.$set(list[i], 'readFlag', 1);
            changed = true;
            break;
          }
        }
        if (changed) {
          this.unreadCount = Math.max(0, (this.unreadCount || 0) - 1);
          if (A.bus) { A.bus.$emit('message-count:refresh'); }
        }
        return changed;
      },
      /* 行内「标为已读」/ 无 instanceId 的点击：只置已读 */
      markRead: function (row) {
        var self = this;
        if (!row || !this.isUnread(row) || this.readingId) { return; }
        this.readingId = toText(row.id);
        A.api.messageRead(row.id).then(function () {
          self.markReadLocally(row.id);
          if (self.onlyUnread) { self.load(); }
        }).catch(function (err) {
          self.$message.error((err && err.message) ? String(err.message) : '标记已读失败，请稍后重试');
        }).then(function () {
          self.readingId = '';
        });
      },
      /* 点击标题或行：有 instanceId 先置已读（失败不阻断）再跳详情；否则只置已读 */
      openMessage: function (row) {
        var self = this;
        if (!row) { return; }
        var target = toText(row.instanceId);
        if (target) {
          if (this.openingId) { return; }
          if (!this.isUnread(row)) {
            A.go('/instance/' + encodeURIComponent(target));
            return;
          }
          this.openingId = toText(row.id);
          A.api.messageRead(row.id).then(function () {
            self.markReadLocally(row.id);
          }).catch(function () {
            /* 置已读失败不阻断跳转 */
          }).then(function () {
            self.openingId = '';
            A.go('/instance/' + encodeURIComponent(target));
          });
          return;
        }
        this.markRead(row);
      },
      readAll: function () {
        var self = this;
        if (this.markingAll || (!this.unreadCount && !this.anyUnreadOnPage)) { return; }
        this.markingAll = true;
        A.api.messageReadAll().then(function (data) {
          self.unreadCount = 0;
          if (A.bus) { A.bus.$emit('message-count:refresh'); }
          var updated = (data && typeof data.updated === 'number') ? data.updated : 0;
          self.$message.success(updated > 0 ? ('已将 ' + updated + ' 条消息标为已读') : '已全部标为已读');
          self.load();
        }).catch(function (err) {
          self.$message.error((err && err.message) ? String(err.message) : '全部已读操作失败，请稍后重试');
        }).then(function () {
          self.markingAll = false;
        });
      },
      /* 删除二次确认；成功后按需回退页码并刷新列表与未读数 */
      remove: function (row) {
        var self = this;
        if (!row || this.deletingId) { return; }
        this.$confirm('删除后将无法恢复，确定删除这条消息吗？', '删除确认', {
          type: 'warning',
          confirmButtonText: '删除',
          cancelButtonText: '取消'
        }).then(function () {
          self.doRemove(row);
        }).catch(function () { /* 取消删除 */ });
      },
      doRemove: function (row) {
        var self = this;
        var wasUnread = this.isUnread(row);
        this.deletingId = toText(row.id);
        A.api.messageRemove(row.id).then(function () {
          self.$message.success('已删除');
          if (wasUnread) {
            self.unreadCount = Math.max(0, (self.unreadCount || 0) - 1);
            if (A.bus) { A.bus.$emit('message-count:refresh'); }
          }
          if ((self.rows || []).length <= 1 && (self.query.pageNum || 1) > 1) {
            self.query.pageNum = self.query.pageNum - 1;
          }
          self.load();
          if (wasUnread) { self.loadCount(); }
        }).catch(function (err) {
          self.$message.error((err && err.message) ? String(err.message) : '删除失败，请稍后重试');
        }).then(function () {
          self.deletingId = '';
        });
      }
    },
    template: `
<div class="page">
  <div class="page-toolbar">
    <el-form :inline="true" :model="query" size="small" class="filter-form" @submit.native.prevent>
      <el-form-item label="类型">
        <el-select v-model="query.msgType" style="width: 140px" @change="search">
          <el-option v-for="item in typeOptions" :key="item.value" :label="item.label" :value="item.value"></el-option>
        </el-select>
      </el-form-item>
      <el-form-item label="仅看未读">
        <el-switch v-model="onlyUnread" @change="onOnlyUnreadChange"></el-switch>
      </el-form-item>
      <el-form-item label="关键字">
        <el-input v-model="query.keyword" placeholder="标题 / 内容" clearable style="width: 200px" @keyup.enter.native="search"></el-input>
      </el-form-item>
      <el-form-item>
        <el-button type="primary" icon="el-icon-search" @click="search">查询</el-button>
        <el-button icon="el-icon-refresh" @click="reset">重置</el-button>
        <el-button type="warning" plain icon="el-icon-check" :loading="markingAll"
          :disabled="markingAll || (!unreadCount && !anyUnreadOnPage)" @click="readAll">全部已读</el-button>
      </el-form-item>
    </el-form>
  </div>

  <div v-if="loadError">
    <el-alert :title="loadError" type="error" show-icon :closable="false" class="page-alert"></el-alert>
    <el-button size="small" icon="el-icon-refresh" style="margin-top: 8px;" @click="load">重试</el-button>
  </div>

  <div v-else class="filter-hint">
    <span :class="unreadCount > 0 ? 'text-danger' : 'text-muted'">
      <i class="el-icon-bell"></i> {{ unreadHint }}
    </span>
    <span class="text-muted" style="margin-left: 12px;">{{ listHint }}</span>
  </div>

  <el-table v-if="!loadError" v-loading="loading" :data="rows" border stripe class="data-table clickable-table"
    @row-click="openMessage">
    <el-table-column label="类型" width="110">
      <template slot-scope="scope">
        <el-tag :type="typeTag(scope.row.msgType)" size="mini" effect="plain">{{ typeText(scope.row.msgType) }}</el-tag>
      </template>
    </el-table-column>
    <el-table-column label="标题" min-width="200" show-overflow-tooltip>
      <template slot-scope="scope">
        <span class="link" @click.stop="openMessage(scope.row)">{{ scope.row.title || '—' }}</span>
      </template>
    </el-table-column>
    <el-table-column label="内容" min-width="280">
      <template slot-scope="scope">
        <el-tooltip :content="scope.row.content || ''" placement="top" :disabled="!scope.row.content" :open-delay="300">
          <span class="message-content">{{ scope.row.content || '—' }}</span>
        </el-tooltip>
      </template>
    </el-table-column>
    <el-table-column label="时间" width="170">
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
    <el-table-column label="操作" width="160" fixed="right">
      <template slot-scope="scope">
        <el-button v-if="isUnread(scope.row)" type="text" size="mini" :loading="isReading(scope.row)" @click.stop="markRead(scope.row)">标为已读</el-button>
        <el-button type="text" size="mini" :loading="isDeleting(scope.row)" @click.stop="remove(scope.row)">删除</el-button>
      </template>
    </el-table-column>
    <template slot="empty">
      <el-empty description="暂无消息" :image-size="80"></el-empty>
    </template>
  </el-table>

  <el-pagination v-if="!loadError" class="pager" background layout="total, sizes, prev, pager, next, jumper"
    :total="total" :current-page="query.pageNum" :page-size="query.pageSize"
    :page-sizes="[10, 20, 50]"
    @current-change="onPageChange" @size-change="onSizeChange"></el-pagination>
</div>
`
  });
})(window.APP);
