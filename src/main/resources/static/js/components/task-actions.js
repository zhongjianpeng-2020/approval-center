/* 审批中心 · 任务动作公共逻辑（转办 / 加签）：待办页 #/todo 与审批详情 #/instance/:id 复用
 * 后端契约（逐字，FE 与 BE 并行实现）：
 *   POST /api/v1/tasks/{id}/transfer  body {"assigneeId":"<userId字符串>","opinion":"..."}
 *     错误：61003 非当前处理人 / 61004 任务已处理 / 40001 不能转给自己或对象无效
 *   POST /api/v1/tasks/{id}/add-sign body {"assigneeIds":["<userId>",...],"signType":"AFTER","opinion":"..."}
 *     错误：61009 加签形态暂未支持 / 61010 发起时未选择审批人 / 40001 不能加签给自己、重复加签
 *   前加签 BEFORE 与后加签 AFTER 均已支持（由后端 TaskServiceImpl 处理）。
 * 用法：mixins: [A.taskActionMixin({ onSuccess: function () { this.load(); } })]
 *      模板末尾追加 A.TASK_ACTION_DIALOG_HTML（同名数据/方法均以 ta 前缀，避免与页面字段冲突）。
 * 成功：关闭弹窗 + 提示 + 触发 todo-count:refresh（角标）+ 回调刷新页面数据。
 * 失败：由 js/api.js 统一拦截器原样弹出后端 msg（61003/61004/61009/40001 不做二次包装）。
 */
window.APP = window.APP || {};
(function (A) {
  'use strict';

  var MAX_OPINION = 500;

  function toText(value) {
    return (value === null || value === undefined) ? '' : String(value);
  }

  function isArray(value) {
    return Object.prototype.toString.call(value) === '[object Array]';
  }

  /* 选人展示文案：姓名（部门） > 姓名（账号） > 用户 #id（空值全兜底，不出现 undefined） */
  function userLabel(user) {
    var id = toText(user && user.id);
    var realName = toText(user && user.realName);
    var username = toText(user && user.username);
    var deptName = toText(user && user.deptName);
    var name = realName || username || (id ? ('用户 #' + id) : '');
    var suffix = deptName || ((username && username !== name) ? username : '');
    return suffix ? (name + '（' + suffix + '）') : name;
  }

  A.taskActionMixin = function (options) {
    var onSuccess = (options && typeof options.onSuccess === 'function') ? options.onSuccess : null;

    return {
      data: function () {
        return {
          taTaskId: '',
          taTitle: '',
          taTransferVisible: false,
          taAddSignVisible: false,
          taSubmitting: false,
          taTransferForm: { assigneeId: '', opinion: '' },
          taAddSignForm: { assigneeIds: [], opinion: '', signType: 'AFTER' },
          taUsers: [],
          taUsersLoading: false,
          taUsersError: '',
          /* 选人接口不可用时置 true：选择框切手工输入用户 ID（allow-create），弹窗仍可用 */
          taUsersFallback: false,
          taSearchTimer: null
        };
      },
      computed: {
        /* 选人选项：排除自己（后端 40001「不能转给自己 / 不能加签给自己」的前端第一道拦截） */
        taUserOptions: function () {
          var myId = this.taCurrentUserId();
          return (this.taUsers || []).filter(function (user) {
            if (!user || !user.value) { return false; }
            return !myId || user.value !== myId;
          });
        }
      },
      methods: {
        taCurrentUserId: function () {
          var user = A.auth && A.auth.user;
          return toText(user && user.userId);
        },
        /* el-select remote-method：300ms 去抖，避免每次按键都打接口 */
        taSearchUsers: function (keyword) {
          var self = this;
          if (this.taSearchTimer) { window.clearTimeout(this.taSearchTimer); }
          this.taSearchTimer = window.setTimeout(function () { self.taLoadUsers(keyword); }, 300);
        },
        /* 选人数据源：GET /users/options（登录即可读，不要求 system:user:list）
         * 参数 keyword / limit；data 为数组 [{id(字符串), realName, username, deptName}]，无分页包装。
         * 降级：接口未就绪（后端未打包重启时会返回 40400 / HTTP 404）或任意失败 →
         *       行内提示「人员列表不可用」，选择框切到 allow-create 手工输入模式，
         *       可直接键入 userId 后回车兜底提交，弹窗不白屏、不阻断转办 / 加签。 */
        taLoadUsers: function (keyword) {
          var self = this;
          var params = { limit: 50 };
          var text = (keyword || '').trim();
          if (text) { params.keyword = text; }
          this.taUsersLoading = true;
          this.taUsersError = '';
          A.api.userOptions(params).then(function (data) {
            var list = isArray(data) ? data : ((data && data.list) || []);
            self.taUsers = list.map(function (user) {
              return { value: toText(user && user.id), label: userLabel(user) };
            }).filter(function (item) { return item.value; });
            self.taUsersFallback = false;
          }).catch(function () {
            /* 静默失败：不弹窗，只行内提示 + 手工输入兜底 */
            self.taUsers = [];
            self.taUsersFallback = true;
            self.taUsersError = '人员列表不可用（GET /users/options 未就绪），可直接输入用户 ID 后回车兜底';
          }).then(function () {
            self.taUsersLoading = false;
          });
        },
        /* 行内「重试」：后端打包重启后无需重开弹窗 */
        taReloadUsers: function () { this.taLoadUsers(''); },
        taPickTask: function (taskId, title) {
          var id = toText(taskId);
          if (!id) {
            this.$message.warning('当前没有可处理的审批任务');
            return false;
          }
          this.taTaskId = id;
          this.taTitle = title || '';
          return true;
        },
        openTransfer: function (taskId, title) {
          if (this.taSubmitting) { return; }
          if (!this.taPickTask(taskId, title)) { return; }
          this.taTransferForm = { assigneeId: '', opinion: '' };
          this.taUsersError = '';
          this.taTransferVisible = true;
          this.taLoadUsers('');
        },
        openAddSign: function (taskId, title) {
          if (this.taSubmitting) { return; }
          if (!this.taPickTask(taskId, title)) { return; }
          this.taAddSignForm = { assigneeIds: [], opinion: '', signType: 'AFTER' };
          this.taUsersError = '';
          this.taAddSignVisible = true;
          this.taLoadUsers('');
        },
        submitTransfer: function () {
          var self = this;
          if (this.taSubmitting) { return; }
          var myId = this.taCurrentUserId();
          var assigneeId = toText(this.taTransferForm.assigneeId);
          var opinion = (this.taTransferForm.opinion || '').trim();
          if (!assigneeId) {
            this.$message.warning('请选择转办接收人');
            return;
          }
          if (myId && assigneeId === myId) {
            this.$message.warning('不能转给自己');
            return;
          }
          if (!opinion) {
            this.$message.warning('请填写转办意见');
            return;
          }
          if (opinion.length > MAX_OPINION) {
            this.$message.warning('转办意见不能超过 500 字');
            return;
          }
          this.taSubmitting = true;
          A.api.taskTransfer(this.taTaskId, assigneeId, opinion).then(function () {
            self.taTransferVisible = false;
            self.taNotifySuccess('已转办');
          }).catch(function () {
            /* 61003 / 61004 / 40001 等：js/api.js 已原样弹出后端 msg，此处不重复提示 */
          }).then(function () {
            self.taSubmitting = false;
          });
        },
        submitAddSign: function () {
          var self = this;
          if (this.taSubmitting) { return; }
          var myId = this.taCurrentUserId();
          var ids = [];
          (this.taAddSignForm.assigneeIds || []).forEach(function (value) {
            var id = toText(value);
            if (id && ids.indexOf(id) < 0) { ids.push(id); }
          });
          var opinion = (this.taAddSignForm.opinion || '').trim();
          if (!ids.length) {
            this.$message.warning('请选择至少一位加签人');
            return;
          }
          if (myId && ids.indexOf(myId) >= 0) {
            this.$message.warning('不能加签给自己');
            return;
          }
          if (!opinion) {
            this.$message.warning('请填写加签意见');
            return;
          }
          if (opinion.length > MAX_OPINION) {
            this.$message.warning('加签意见不能超过 500 字');
            return;
          }
          this.taSubmitting = true;
          /* 前加签与后加签均已支持：按弹窗里选中的加签方式提交 */
          var signType = this.taAddSignForm.signType === 'BEFORE' ? 'BEFORE' : 'AFTER';
          A.api.taskAddSign(this.taTaskId, ids, opinion, signType).then(function () {
            self.taAddSignVisible = false;
            self.taNotifySuccess('已加签');
          }).catch(function () {
            /* 61009「前加签暂未支持」/ 40001 等：js/api.js 已原样弹出后端 msg */
          }).then(function () {
            self.taSubmitting = false;
          });
        },
        taNotifySuccess: function (message) {
          if (this.$message) { this.$message.success(message); }
          /* 转办 / 加签会改变「我的待办」，触发顶栏角标刷新总线 */
          if (A.bus) { A.bus.$emit('todo-count:refresh'); }
          if (onSuccess) { onSuccess.call(this, message); }
        }
      },
      beforeDestroy: function () {
        if (this.taSearchTimer) { window.clearTimeout(this.taSearchTimer); }
      }
    };
  };

  /* 两个弹窗的公共模板（追加在各页面根节点内） */
  A.TASK_ACTION_DIALOG_HTML = `
  <el-dialog title="转办任务" :visible.sync="taTransferVisible" width="520px" :close-on-click-modal="false" append-to-body>
    <div class="dialog-row" v-if="taTitle">{{ taTitle }}</div>
    <el-form label-width="96px" size="small">
      <el-form-item label="接收人" required>
        <el-select v-model="taTransferForm.assigneeId" filterable clearable
          :remote="!taUsersFallback" :allow-create="taUsersFallback"
          :remote-method="taSearchUsers" :loading="taUsersLoading"
          :no-data-text="taUsersFallback ? '在此键入用户 ID 后回车' : '无匹配人员'"
          placeholder="输入姓名或账号搜索" style="width: 100%;">
          <el-option v-for="user in taUserOptions" :key="user.value" :label="user.label" :value="user.value"></el-option>
        </el-select>
        <div class="text-muted">仅可选择其他有效用户，转办后原任务失效</div>
        <div v-if="taUsersError" class="text-danger">{{ taUsersError }}
          <el-button type="text" size="mini" @click="taReloadUsers">重试</el-button>
        </div>
      </el-form-item>
      <el-form-item label="转办意见" required>
        <el-input type="textarea" v-model="taTransferForm.opinion" :rows="4" maxlength="500" show-word-limit placeholder="请填写转办意见（必填，不超过 500 字）"></el-input>
      </el-form-item>
    </el-form>
    <span slot="footer">
      <el-button @click="taTransferVisible = false">取消</el-button>
      <el-button type="primary" :loading="taSubmitting" @click="submitTransfer">确定转办</el-button>
    </span>
  </el-dialog>

  <el-dialog title="加签任务" :visible.sync="taAddSignVisible" width="560px" :close-on-click-modal="false" append-to-body>
    <div class="dialog-row" v-if="taTitle">{{ taTitle }}</div>
    <el-form label-width="96px" size="small">
      <el-form-item label="加签方式" required>
        <el-radio-group v-model="taAddSignForm.signType">
          <el-radio label="BEFORE">前加签</el-radio>
          <el-radio label="AFTER">后加签</el-radio>
        </el-radio-group>
        <div class="text-muted">前加签：加签人先处理，处理完回到你这里由你终审；后加签：你先处理，再由加签人处理</div>
      </el-form-item>
      <el-form-item label="加签人" required>
        <el-select v-model="taAddSignForm.assigneeIds" multiple filterable clearable
          :remote="!taUsersFallback" :allow-create="taUsersFallback"
          :remote-method="taSearchUsers" :loading="taUsersLoading"
          :no-data-text="taUsersFallback ? '在此键入用户 ID 后回车（可多次）' : '无匹配人员'"
          placeholder="输入姓名或账号搜索，可多选" style="width: 100%;">
          <el-option v-for="user in taUserOptions" :key="user.value" :label="user.label" :value="user.value"></el-option>
        </el-select>
        <div class="text-muted">可多选，不能加签给自己，同一人不能重复加签</div>
        <div v-if="taUsersError" class="text-danger">{{ taUsersError }}
          <el-button type="text" size="mini" @click="taReloadUsers">重试</el-button>
        </div>
      </el-form-item>
      <el-form-item label="加签意见" required>
        <el-input type="textarea" v-model="taAddSignForm.opinion" :rows="4" maxlength="500" show-word-limit placeholder="请填写加签意见（必填，不超过 500 字）"></el-input>
      </el-form-item>
    </el-form>
    <span slot="footer">
      <el-button @click="taAddSignVisible = false">取消</el-button>
      <el-button type="primary" :loading="taSubmitting" @click="submitAddSign">确定加签</el-button>
    </span>
  </el-dialog>
`;
})(window.APP);
