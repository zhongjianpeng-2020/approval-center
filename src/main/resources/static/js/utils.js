/* 审批中心 · 通用工具与展示映射（PLAN 4.4 逐字实现） */
window.APP = window.APP || {};
(function (A) {
  'use strict';

  /* 实例状态：1 审批中 warning、2 已通过 success、3 已拒绝 danger、4 已撤销 info、5 已终止 info */
  A.INSTANCE_STATUS = {
    1: { text: '审批中', tag: 'warning' },
    2: { text: '已通过', tag: 'success' },
    3: { text: '已拒绝', tag: 'danger' },
    4: { text: '已撤销', tag: 'info' },
    5: { text: '已终止', tag: 'info' }
  };

  /* 任务状态：0 待处理、1 已同意、2 已拒绝、4 已退回、5 已失效 */
  A.TASK_STATUS = { 0: '待处理', 1: '已同意', 2: '已拒绝', 4: '已退回', 5: '已失效' };

  /* 动作：SUBMIT 提交、APPROVE 同意、REJECT 拒绝、RETURN 退回、WITHDRAW 撤回、TERMINATE 终止、URGE 催办 */
  A.ACTIONS = {
    SUBMIT: '提交',
    APPROVE: '同意',
    REJECT: '拒绝',
    RETURN: '退回',
    WITHDRAW: '撤回',
    TERMINATE: '终止',
    URGE: '催办'
  };

  A.instanceStatus = function (status) {
    return A.INSTANCE_STATUS[Number(status)] || { text: String(status == null ? '—' : status), tag: 'info' };
  };
  A.instanceStatusText = function (status) { return A.instanceStatus(status).text; };
  A.instanceStatusTag = function (status) { return A.instanceStatus(status).tag; };
  A.taskStatusText = function (status) {
    return A.TASK_STATUS[Number(status)] || String(status == null ? '—' : status);
  };
  A.actionText = function (action) { return A.ACTIONS[action] || String(action == null ? '—' : action); };

  /* 空值统一展示为「—」 */
  A.text = function (value) {
    if (value === null || value === undefined || value === '') { return '—'; }
    return value;
  };

  /* 后端时间格式固定为 yyyy-MM-dd HH:mm:ss */
  A.parseDateTime = function (value) {
    if (!value) { return null; }
    if (value instanceof Date) { return value; }
    var text = String(value);
    var millis = Date.parse(text.replace(/-/g, '/'));
    return isNaN(millis) ? null : new Date(millis);
  };

  A.formatDateTime = function (value) {
    var date = A.parseDateTime(value);
    if (!date) { return A.text(value); }
    function pad(n) { return n < 10 ? '0' + n : String(n); }
    return date.getFullYear() + '-' + pad(date.getMonth() + 1) + '-' + pad(date.getDate()) +
      ' ' + pad(date.getHours()) + ':' + pad(date.getMinutes()) + ':' + pad(date.getSeconds());
  };

  /* 剩余时限 / 超时文案 */
  A.dueText = function (dueTime, timeoutFlag) {
    if (Number(timeoutFlag) === 1) { return '已超时'; }
    var due = A.parseDateTime(dueTime);
    if (!due) { return '—'; }
    var diff = due.getTime() - Date.now();
    if (diff <= 0) { return '已超时'; }
    var minutes = Math.ceil(diff / 60000);
    if (minutes < 60) { return '剩余 ' + minutes + ' 分钟'; }
    var hours = Math.floor(minutes / 60);
    if (hours < 24) { return '剩余 ' + hours + ' 小时'; }
    return '剩余 ' + Math.floor(hours / 24) + ' 天';
  };

  A.safeJsonParse = function (text) {
    try { return { ok: true, value: JSON.parse(text) }; } catch (e) {
      return { ok: false, error: e.message };
    }
  };
})(window.APP);
