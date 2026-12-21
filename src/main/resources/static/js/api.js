/* 审批中心 · HTTP 封装（PLAN 3.6 统一响应对照）
 * - axios 实例：baseURL=/api/v1，超时 15s
 * - 请求头固定：Authorization: Bearer <token>、X-Trace-Id、Content-Type: application/json
 * - HTTP 200 且 code=0 -> resolve(data)
 * - code=40100 -> 清 token、跳 #/login（静默，不弹错误）
 * - 其他 code!=0 -> ElMessage.error(msg) 并 reject；调用方可传 { silent:true } 关闭提示
 */
window.APP = window.APP || {};
(function (A) {
  'use strict';

  var TOKEN_KEY = 'ac_token';
  var USER_KEY = 'ac_user';

  A.TOKEN_KEY = TOKEN_KEY;
  A.USER_KEY = USER_KEY;

  A.storage = {
    get: function (key) {
      try { return window.localStorage.getItem(key); } catch (e) { return null; }
    },
    set: function (key, value) {
      try { window.localStorage.setItem(key, value); } catch (e) { /* 隐私模式下忽略 */ }
    },
    remove: function (key) {
      try { window.localStorage.removeItem(key); } catch (e) { /* ignore */ }
    },
    getJson: function (key) {
      var raw = A.storage.get(key);
      if (!raw) { return null; }
      try { return JSON.parse(raw); } catch (e) { return null; }
    },
    setJson: function (key, value) {
      try { A.storage.set(key, JSON.stringify(value)); } catch (e) { /* ignore */ }
    }
  };

  A.getToken = function () { return A.storage.get(TOKEN_KEY) || ''; };

  A.setToken = function (token, user) {
    if (token) { A.storage.set(TOKEN_KEY, token); }
    if (user) { A.storage.setJson(USER_KEY, user); }
  };

  A.clearToken = function () {
    A.storage.remove(TOKEN_KEY);
    A.storage.remove(USER_KEY);
  };

  A.traceId = function () {
    return 'web-' + Date.now().toString(36) + '-' + Math.random().toString(36).slice(2, 10);
  };

  function elementMessage(type, msg, duration) {
    var message = window.ELEMENT && window.ELEMENT.Message;
    if (message && typeof message[type] === 'function') {
      message[type]({ message: String(msg), duration: duration, showClose: true });
      return true;
    }
    /* 兜底：Element UI 已安装到 Vue 原型上时使用 $message */
    var proto = window.Vue && window.Vue.prototype;
    if (proto && proto.$message && typeof proto.$message[type] === 'function') {
      proto.$message[type]({ message: String(msg), duration: duration, showClose: true });
      return true;
    }
    return false;
  }

  A.toastError = function (msg) {
    elementMessage('error', msg, 4000);
  };

  A.toastSuccess = function (msg) {
    elementMessage('success', msg, 2500);
  };

  function makeError(code, msg, traceId) {
    var err = new Error(msg);
    err.code = (typeof code === 'number') ? code : -1;
    err.traceId = traceId || null;
    return err;
  }

  /* 40100 统一处理：清 token + 跳登录（不弹错误） */
  var redirecting = false;
  function handleUnauthorized() {
    A.clearToken();
    if (typeof A.onUnauthorized === 'function') {
      A.onUnauthorized();
      return;
    }
    if (redirecting) { return; }
    redirecting = true;
    var base = window.location.pathname + window.location.search;
    if (window.location.hash !== '#/login') {
      window.location.replace(base + '#/login');
    }
    window.setTimeout(function () { redirecting = false; }, 500);
  }

  function handleFailure(body, config) {
    var code = body.code;
    var msg = body.msg || '请求失败';
    var traceId = body.traceId || null;
    if (code === 40100) {
      handleUnauthorized();
      return makeError(code, msg || '登录状态已失效，请重新登录', traceId);
    }
    if (!(config && config.silent)) { A.toastError(msg); }
    return makeError(code, msg, traceId);
  }

  A.http = window.axios.create({
    baseURL: '/api/v1',
    timeout: 15000,
    headers: { 'Content-Type': 'application/json;charset=UTF-8' }
  });

  A.http.interceptors.request.use(function (config) {
    var token = A.getToken();
    if (token) { config.headers.Authorization = 'Bearer ' + token; }
    config.headers['X-Trace-Id'] = A.traceId();
    /* 附件上传走 multipart：保留浏览器自动生成的 boundary，不能覆盖成 application/json */
    if (window.FormData && config.data instanceof window.FormData) {
      removeHeader(config.headers, 'Content-Type');
    } else {
      config.headers['Content-Type'] = 'application/json;charset=UTF-8';
    }
    return config;
  }, function (error) { return Promise.reject(error); });

  A.http.interceptors.response.use(function (response) {
    var body = response.data;
    if (!body || typeof body.code === 'undefined') {
      var msg = '响应格式异常（缺少 code 字段），请确认后端接口版本';
      if (!(response.config && response.config.silent)) { A.toastError(msg); }
      return Promise.reject(makeError(-1, msg, null));
    }
    if (body.code === 0) { return body.data; }
    return Promise.reject(handleFailure(body, response.config));
  }, function (error) {
    if (error && error.response) {
      var response = error.response;
      var body = response.data;
      if (body && typeof body.code !== 'undefined') {
        return Promise.reject(handleFailure(body, error.config));
      }
      var status = response.status;
      var msg;
      if (status === 404) {
        msg = '接口不存在（HTTP 404），请确认后端服务已启动';
      } else if (status === 401) {
        msg = '登录状态已失效，请重新登录';
      } else {
        msg = '服务异常（HTTP ' + status + '）';
      }
      if (status === 401) {
        handleUnauthorized();
      } else if (!(error.config && error.config.silent)) {
        A.toastError(msg);
      }
      return Promise.reject(makeError(-1, msg, null));
    }
    var netMsg = '网络异常，无法连接后端服务（请确认 http://127.0.0.1:8080 已启动）';
    if (!(error && error.config && error.config.silent)) { A.toastError(netMsg); }
    return Promise.reject(makeError(-1, netMsg, null));
  });

  /* ---------- 附件接口底层能力（multipart 上传 / 二进制下载） ----------
   * 上传、下载不能复用 A.http：
   *  1) A.http 请求头固定 Content-Type: application/json，会覆盖 multipart 的 boundary；
   *  2) 下载需要 responseType=blob，A.http 响应拦截器按 JSON code 解包，会把二进制误判成「响应格式异常」。
   * 这里直连 window.axios.request（baseURL 仍为 /api/v1），显式带 Authorization，响应仍按 {code,msg,data} 统一解包。
   */
  function toText(value) {
    return (value === null || value === undefined) ? '' : String(value);
  }

  function removeHeader(headers, name) {
    if (!headers) { return; }
    if (typeof headers.delete === 'function') {
      try { headers.delete(name); return; } catch (e) { /* 回退到 delete 操作符 */ }
    }
    try { delete headers[name]; } catch (e) { /* ignore */ }
  }

  function readBlobText(blob) {
    return new Promise(function (resolve) {
      if (!blob) { resolve(''); return; }
      if (typeof blob.text === 'function') {
        blob.text().then(function (text) { resolve(String(text || '')); }, function () { resolve(''); });
        return;
      }
      if (typeof window.FileReader === 'function') {
        var reader = new window.FileReader();
        reader.onload = function () { resolve(String(reader.result || '')); };
        reader.onerror = function () { resolve(''); };
        reader.readAsText(blob);
        return;
      }
      resolve('');
    });
  }

  function fileRequest(config) {
    var headers = config.headers || {};
    var token = A.getToken ? A.getToken() : '';
    if (token) { headers.Authorization = 'Bearer ' + token; }
    headers['X-Trace-Id'] = A.traceId();
    config.headers = headers;
    config.baseURL = config.baseURL || '/api/v1';
    config.timeout = config.timeout || 60000;
    return window.axios.request(config).then(function (response) {
      if (config.responseType === 'blob') { return response.data; }
      var body = response.data;
      if (!body || typeof body.code === 'undefined') {
        throw makeError(-1, '响应格式异常（缺少 code 字段），请确认后端接口版本', null);
      }
      if (body.code === 0) { return body.data; }
      throw handleFailure(body, config);
    }, function (error) {
      var response = error && error.response;
      if (!response) {
        throw makeError(-1, '网络异常，无法连接后端服务（请确认 http://127.0.0.1:8080 已启动）', null);
      }
      var status = response.status || 0;
      var body = response.data;
      if (status === 401) {
        handleUnauthorized();
        throw makeError(40100, '登录状态已失效，请重新登录', null);
      }
      if (config.responseType === 'blob' && body && typeof body.text === 'function') {
        /* 下载接口非 2xx 时后端返回 JSON 错误体（被 axios 包成 Blob），先解出 code 再走统一错误处理 */
        return readBlobText(body).then(function (text) {
          var parsed = A.safeJsonParse(text);
          if (parsed.ok && parsed.value && typeof parsed.value.code !== 'undefined') {
            throw handleFailure(parsed.value, config);
          }
          throw makeError(-1, ((config && config.downloadLabel) || '附件下载') + '失败（HTTP ' + status + '）', null);
        });
      }
      if (body && typeof body.code !== 'undefined') {
        throw handleFailure(body, config);
      }
      var msg = status === 404 ? '接口不存在（HTTP 404），请确认后端服务已启动' : ('服务异常（HTTP ' + status + '）');
      if (!config.silent) { A.toastError(msg); }
      throw makeError(-1, msg, null);
    });
  }

  /* 日志导出（CSV 二进制）：走 fileRequest 带 Authorization 取回 blob；
   * 后端错误可能以 HTTP 200 + JSON {code,msg} 返回（此时 Blob 的 type 为 application/json），
   * 这里解出 code/msg 还原成统一错误（40300 由日志页降级为「仅管理员可见」）。 */
  /* label：非 2xx 且响应体不是统一 JSON 时的错误文案前缀（日志导出缺省「导出」，审批查询导出传「审批查询导出」） */
  function logExportRequest(url, params, label) {
    return fileRequest({
      method: 'get',
      url: url,
      params: params || {},
      responseType: 'blob',
      timeout: 60000,
      silent: true,
      downloadLabel: label || '导出'
    }).then(function (data) {
      if (!data || (typeof data.size === 'number' && data.size === 0)) {
        throw makeError(-1, '导出内容为空，无法生成 CSV 文件', null);
      }
      var type = (typeof data.type === 'string') ? data.type.toLowerCase() : '';
      if (type.indexOf('json') < 0) { return data; }
      return readBlobText(data).then(function (text) {
        var parsed = A.safeJsonParse(text);
        if (parsed.ok && parsed.value && typeof parsed.value.code !== 'undefined') {
          var code = Number(parsed.value.code);
          if (isFinite(code) && code !== 0) {
            throw makeError(code, parsed.value.msg || '导出失败', parsed.value.traceId || null);
          }
        }
        throw makeError(-1, '导出失败：接口返回的不是 CSV 文件', null);
      });
    });
  }

  /* ---------- 接口清单（PLAN 3.3 编号） ---------- */
  A.api = {
    ping: function () { return A.http.get('/ping'); },

    /* 2-4 认证 */
    login: function (username, password) {
      return A.http.post('/auth/login', { username: username, password: password });
    },
    logout: function () { return A.http.post('/auth/logout', null, { silent: true }); },
    userinfo: function () { return A.http.get('/auth/userinfo', { silent: true }); },
    /* 修改密码（后端契约）：POST /auth/change-password body {oldPassword, newPassword} -> code=0；
     * 40001（原密码不正确 / 新口令复杂度不满足等）由修改密码弹窗原样展示后端 msg，故 silent。 */
    changePassword: function (oldPassword, newPassword) {
      return A.http.post('/auth/change-password', {
        oldPassword: oldPassword,
        newPassword: newPassword
      }, { silent: true });
    },

    /* 26 可发起流程 */
    startableFlows: function () { return A.http.get('/flows/startable', { silent: true }); },

    /* 26-1 发起页表单契约：登录即可读，不要求 form:def:list（data.formSchema 为 JSON 字符串） */
    flowFormSchema: function (flowCode) {
      return A.http.get('/flows/' + flowCode + '/form-schema', { silent: true });
    },

    /* 33-35 待办 / 已办 / 角标 */
    todoList: function (params) { return A.http.get('/tasks/todo', { params: params, silent: true }); },
    /* params 支持 startTime/endTime（yyyy-MM-dd，按处理时间服务端筛选） */
    doneList: function (params) { return A.http.get('/tasks/done', { params: params, silent: true }); },
    taskCount: function () { return A.http.get('/tasks/count', { silent: true }); },

    /* 36-38 审批动作 */
    approveTask: function (taskId, opinion) {
      return A.http.post('/tasks/' + taskId + '/approve', { opinion: opinion });
    },
    rejectTask: function (taskId, opinion) {
      return A.http.post('/tasks/' + taskId + '/reject', { opinion: opinion });
    },
    returnTask: function (taskId, opinion, targetNodeCode) {
      return A.http.post('/tasks/' + taskId + '/return', { opinion: opinion, targetNodeCode: targetNodeCode });
    },
    /* 42 转办：body {"assigneeId":"<userId字符串>","opinion":"..."}
     * 错误码 61003 非当前处理人 / 61004 任务已处理 / 40001 不能转给自己或对象无效，
     * 统一拦截器按后端 msg 原样弹出（silent 未开启），页面不再二次包装。 */
    taskTransfer: function (taskId, assigneeId, opinion) {
      return A.http.post('/tasks/' + taskId + '/transfer', {
        assigneeId: (assigneeId === null || assigneeId === undefined) ? '' : String(assigneeId),
        opinion: opinion || ''
      });
    },
    /* 43 加签：body {"assigneeIds":["<userId>",...],"signType":"AFTER","opinion":"..."}
     * 错误码 61009「前加签暂未支持」/ 40001 不能加签给自己、重复加签，原样展示后端 msg。
     * 本期只开放后加签，signType 缺省即 AFTER（前加签由页面置灰，V1.1 支持）。 */
    taskAddSign: function (taskId, assigneeIds, opinion, signType) {
      var ids = (assigneeIds || []).map(function (id) {
        return (id === null || id === undefined) ? '' : String(id);
      }).filter(function (id) { return id; });
      return A.http.post('/tasks/' + taskId + '/add-sign', {
        assigneeIds: ids,
        signType: signType || 'AFTER',
        opinion: opinion || ''
      });
    },

    /* 27 发起审批（PLAN 3.3 第 27 号）：silent=true 由页面展示行内错误，避免与行内提示重复弹窗 */
    startInstance: function (payload, idempotencyKey) {
      var config = { silent: true };
      if (idempotencyKey) { config.headers = { 'Idempotency-Key': idempotencyKey }; }
      return A.http.post('/instances', payload, config);
    },

    /* ---------- 草稿 #/draft 与发起页草稿（后端并行实现的契约，逐字） ----------
     * 1 POST   /drafts  body {id?, flowCode, title, formData} -> {id}（有 id 更新，无 id 新建）
     * 2 GET    /drafts?pageNum&pageSize&keyword= -> {list:[{id, flowCode, flowName, formCode, title, createTime, updateTime}], total, pageNum, pageSize}
     * 3 GET    /drafts/{id} -> {id, flowCode, flowName, formCode, title, formData(对象), createTime, updateTime}
     * 4 DELETE /drafts/{id}
     * 5 POST   /instances 可选 draftId（提交成功后后端删除草稿，见 startInstance 透传 payload）
     * 全部 silent：草稿页 / 发起页自行原样展示后端 msg（发起页自动保存失败静默），不重复弹全局错误。
     */
    draftCreate: function (payload) {
      return A.http.post('/drafts', payload || {}, { silent: true });
    },
    draftList: function (params) {
      return A.http.get('/drafts', { params: params || { pageNum: 1, pageSize: 10 }, silent: true });
    },
    draftDetail: function (id) {
      return A.http.get('/drafts/' + encodeURIComponent(toText(id)), { silent: true });
    },
    draftRemove: function (id) {
      return A.http.delete('/drafts/' + encodeURIComponent(toText(id)), { silent: true });
    },

    /* ---------- 审批查询 #/query（后端并行实现的契约，逐字） ----------
     * 1 GET /instances?pageNum&pageSize&keyword&flowCode&status&deptId&startTime&endTime
     *      -> {list:[{id, instanceNo, title, flowCode, flowName, initiatorId, initiatorName, deptId, deptName,
     *          status, currentNodeCode, currentNodeName, startTime, endTime, durationSeconds}], total, pageNum, pageSize}
     *      需要 system:user:list；普通员工 40300
     * 2 GET /instances/export?同样筛选（不含分页）-> text/csv 二进制（instances.csv，需 Authorization）
     * 列表 silent：40300 由审批查询页降级为「仅管理员可见」，其他失败行内 el-alert；
     * 导出复用 logExportRequest（fileRequest 带 Authorization 取 blob），40300 同样还原为带 code 的错误。
     */
    instanceQuery: function (params) {
      return A.http.get('/instances', { params: params || {}, silent: true });
    },
    instanceExport: function (params) {
      return logExportRequest('/instances/export', params, '审批查询导出');
    },

    /* 28-30 实例列表 / 详情 / 可退回节点 */
    mineList: function (params) { return A.http.get('/instances/mine', { params: params, silent: true }); },
    instanceDetail: function (id) { return A.http.get('/instances/' + id, { silent: true }); },
    returnableNodes: function (id) {
      return A.http.get('/instances/' + id + '/returnable-nodes', { silent: true });
    },
    /* 27-1 发起人撤回：POST /instances/{id}/withdraw -> code=0（无 data）；
     * 非发起人 / 状态非法 / 已有审批记录等错误由详情页、列表页原样展示后端 msg，故 silent。 */
    withdrawInstance: function (id) {
      return A.http.post('/instances/' + encodeURIComponent(toText(id)) + '/withdraw', null, { silent: true });
    },
    /* 催办：POST /instances/{id}/urge -> code=0；仅发起人或管理员（40300）、
     * 非审批中（40001）、4 小时内重复催办（40001「催办过于频繁，请稍后再试」）。
     * silent：失败由详情页原样展示后端 msg（与撤回一致）。 */
    urgeInstance: function (id) {
      return A.http.post('/instances/' + encodeURIComponent(toText(id)) + '/urge', null, { silent: true });
    },

    /* 39-41 抄送我的（后端同步在建）：我的抄送列表 / 未读数 / 置已读
     * - ccMy：pageNum/pageSize/keyword，返回 PageResult（list/total/pageNum/pageSize）
     * - ccRead：置已读失败不阻断详情跳转，故 silent（不弹错误）
     */
    ccMy: function (params) { return A.http.get('/cc/my', { params: params, silent: true }); },
    ccCount: function () { return A.http.get('/cc/count', { silent: true }); },
    ccRead: function (id) {
      return A.http.post('/cc/' + id + '/read', null, { silent: true });
    },

    /* ---------- 消息中心 #/message（后端并行实现的契约，逐字） ----------
     * 1 GET    /messages?pageNum&pageSize&msgType&readFlag&keyword
     *      -> {list:[{id,title,content,msgType,instanceId,instanceNo,readFlag,createTime}], total, pageNum, pageSize}
     * 2 GET    /messages/count -> {unreadCount}
     * 3 POST   /messages/{id}/read
     * 4 POST   /messages/read-all -> {updated}
     * 5 DELETE /messages/{id}
     * 全部 silent：由消息中心页行内 / 弹层原样展示后端 msg，不重复弹全局错误；置已读失败不阻断跳转详情。
     */
    messageList: function (params) {
      return A.http.get('/messages', { params: params || { pageNum: 1, pageSize: 10 }, silent: true });
    },
    messageCount: function () { return A.http.get('/messages/count', { silent: true }); },
    messageRead: function (id) {
      return A.http.post('/messages/' + encodeURIComponent(toText(id)) + '/read', null, { silent: true });
    },
    messageReadAll: function () {
      return A.http.post('/messages/read-all', null, { silent: true });
    },
    messageRemove: function (id) {
      return A.http.delete('/messages/' + encodeURIComponent(toText(id)), { silent: true });
    },

    /* 15-19 表单定义（列表 / 详情 / 新增 / 修改 / 发布） */
    formList: function (params) { return A.http.get('/forms', { params: params, silent: true }); },
    formDetail: function (id) { return A.http.get('/forms/' + id, { silent: true }); },
    formCreate: function (payload) { return A.http.post('/forms', payload); },
    formUpdate: function (id, payload) { return A.http.put('/forms/' + id, payload); },
    formPublish: function (id) { return A.http.post('/forms/' + id + '/publish', null, { silent: true }); },

    /* ---------- 表单版本管理（后端并行实现的契约，逐字） ----------
     * 5 GET  /forms/{id}/versions -> [{versionNo, formName, remark, publishedByName, publishTime, current}]
     * 6 GET  /forms/{id}/versions/{versionNo} -> {versionNo, formName, schemaJson, remark,
     *      publishedByName, publishTime}
     * 7 GET  /forms/{id}/versions/compare?from=&to= -> {fromVersion, toVersion,
     *      fieldChanges:[{changeType, fieldKey, label, fields:[{field, from, to}]}],
     *      metaChanges:[{field, from, to}]}
     * 8 POST /forms/{id}/versions/{versionNo}/rollback -> code=0；把该版本覆盖为当前草稿（status=0）
     * 全部 silent：表单管理页版本弹窗原样展示后端 msg（含 40001 / 40300），不重复弹全局错误。
     */
    formVersions: function (id) {
      return A.http.get('/forms/' + encodeURIComponent(toText(id)) + '/versions', { silent: true });
    },
    formVersionDetail: function (id, versionNo) {
      return A.http.get('/forms/' + encodeURIComponent(toText(id)) + '/versions/' +
        encodeURIComponent(toText(versionNo)), { silent: true });
    },
    formVersionCompare: function (id, fromVersion, toVersion) {
      return A.http.get('/forms/' + encodeURIComponent(toText(id)) + '/versions/compare', {
        params: { from: fromVersion, to: toVersion },
        silent: true
      });
    },
    formRollback: function (id, versionNo) {
      return A.http.post('/forms/' + encodeURIComponent(toText(id)) + '/versions/' +
        encodeURIComponent(toText(versionNo)) + '/rollback', null, { silent: true });
    },

    /* 20-25 流程模型 */
    flowList: function (params) { return A.http.get('/flows', { params: params, silent: true }); },
    flowDetail: function (id) { return A.http.get('/flows/' + id, { silent: true }); },
    flowCreate: function (payload) { return A.http.post('/flows', payload); },
    flowUpdate: function (id, payload) { return A.http.put('/flows/' + id, payload); },
    flowPublish: function (id) { return A.http.post('/flows/' + id + '/publish', null, { silent: true }); },
    flowDisable: function (id) { return A.http.post('/flows/' + id + '/disable', null, { silent: true }); },

    /* ---------- 流程版本管理（后端并行实现的契约，逐字） ----------
     * 1 GET  /flows/{id}/versions -> [{versionNo, flowName, formCode, remark, publishedBy,
     *      publishedByName, publishTime, current}]（versionNo 数字；current 布尔）
     * 2 GET  /flows/{id}/versions/{versionNo} -> {versionNo, flowName, category, formCode,
     *      nodeJson, remark, publishedBy, publishedByName, publishTime}
     * 3 GET  /flows/{id}/versions/compare?from=&to= -> {fromVersion, toVersion,
     *      nodeChanges:[{changeType:"ADDED"|"REMOVED"|"CHANGED", nodeCode, nodeName,
     *        fields:[{field, from, to}]}],
     *      edgeChanges:[{changeType, from, to, edgeType, fromEdgeType, toEdgeType,
     *        fields:[{field, from, to}]}],
     *      otherChanges:[{field, from, to}]}
     * 4 POST /flows/{id}/versions/{versionNo}/rollback -> code=0；把该版本覆盖为当前草稿
     *      （status=0），之后需要再点发布才生效
     * 全部 silent：模板管理页版本弹窗原样展示后端 msg（含 40001 当前版本不可回滚、40300 无权限），
     * 不弹全局错误，避免与弹窗内提示重复。
     */
    flowVersions: function (id) {
      return A.http.get('/flows/' + encodeURIComponent(toText(id)) + '/versions', { silent: true });
    },
    flowVersionDetail: function (id, versionNo) {
      return A.http.get('/flows/' + encodeURIComponent(toText(id)) + '/versions/' +
        encodeURIComponent(toText(versionNo)), { silent: true });
    },
    flowVersionCompare: function (id, fromVersion, toVersion) {
      return A.http.get('/flows/' + encodeURIComponent(toText(id)) + '/versions/compare', {
        params: { from: fromVersion, to: toVersion },
        silent: true
      });
    },
    flowRollback: function (id, versionNo) {
      return A.http.post('/flows/' + encodeURIComponent(toText(id)) + '/versions/' +
        encodeURIComponent(toText(versionNo)) + '/rollback', null, { silent: true });
    },

    /* 5-10 用户管理 */
    userList: function (params) { return A.http.get('/users', { params: params, silent: true }); },
    /* 5-1 选人下拉（转办 / 加签用）：GET /users/options 登录即可读，不要求 system:user:list
     * 参数 keyword / limit；data 为数组 [{id(字符串), realName, username, deptName}]，不是分页对象。
     * silent：接口未就绪时由调用页自己行内提示并降级，避免整页弹错误。 */
    userOptions: function (params) { return A.http.get('/users/options', { params: params, silent: true }); },
    userCreate: function (payload) { return A.http.post('/users', payload); },
    userUpdate: function (id, payload) { return A.http.put('/users/' + id, payload); },
    userRemove: function (id) { return A.http.delete('/users/' + id); },
    resetPassword: function (id, newPassword) {
      return A.http.post('/users/' + id + '/reset-password', { newPassword: newPassword });
    },

    /* 11-13 部门树 / 角色 */
    deptTree: function (params) { return A.http.get('/depts/tree', { params: params, silent: true }); },
    /* 12-13 部门维护（#/dept，后端并行实现的契约，逐字）：
     *   POST   /depts       body {deptName, deptCode, parentId, leaderId, sortNo, status, remark} -> {id}
     *   PUT    /depts/{id}  body 同上
     *   DELETE /depts/{id}  有子部门或在职用户返回 40900（后端 msg 原样展示，前端不另编文案）
     * 新增 / 保存 / 删除都是管理员主动动作，与 /users 保持一致（非 silent，走统一错误提示）。 */
    deptCreate: function (payload) { return A.http.post('/depts', payload || {}); },
    deptUpdate: function (id, payload) {
      return A.http.put('/depts/' + encodeURIComponent(toText(id)), payload || {});
    },
    deptRemove: function (id) {
      return A.http.delete('/depts/' + encodeURIComponent(toText(id)));
    },
    /* 11-1 部门选择（发起页「部门」控件）：GET /depts/options 登录即可读，不要求 system:dept:list
     * data 为扁平数组 [{id, deptName, parentId}]（id / parentId 为字符串），前端按 parentId 自行拼层级。
     * silent：接口未就绪时由调用页行内提示并降级为手工输入，不弹全局错误。 */
    deptOptions: function () { return A.http.get('/depts/options', { silent: true }); },
    roleList: function (params) { return A.http.get('/roles', { params: params, silent: true }); },
    /* 11-2 角色下拉（流程设计器「审批人规则=指定角色 ROLE」的规则值控件）：
     * GET /roles/options 登录即可读，不要求 system:role:list；data 为数组 [{id, roleCode, roleName}]。
     * 规则值必须用 roleCode（如 EMPLOYEE）而不是角色 id —— 后端 ApproverResolver 按 roleCode 解析审批人。
     * silent：接口未就绪时由调用页自己行内提示并降级为手工输入，不弹全局错误。 */
    roleOptions: function () { return A.http.get('/roles/options', { silent: true }); },

    /* ---------- 角色管理 #/role（后端并行实现的契约，逐字） ----------
     * 1 GET    /roles?status=        角色列表（需要 system:role:list），复用上方 roleList
     *   元素 {id, roleCode, roleName, dataScope, sortNo, status, remark, createdTime}
     * 2 GET    /roles/{id}           角色详情 + menuIds: ["<menuId>", ...] + deptIds: ["<deptId>", ...]
     * 3 POST   /roles                body {roleCode, roleName, dataScope, sortNo, status, remark, menuIds?, deptIds?} -> {id}
     * 4 PUT    /roles/{id}           body 同上
     * 5 DELETE /roles/{id}           内置角色 / 有用户 40900（后端 msg 原样展示）
     * 6 PUT    /roles/{id}/menus     body {menuIds: ["<menuId>", ...]}
     * 7 自定义数据权限（dataScope=5）的部门候选：GET /depts/options 复用上方 deptOptions（登录即可，
     *   扁平 [{id, deptName, parentId}]，角色页按 parentId 拼层级缩进展示，提交部门 id 字符串数组）。
     *   deptIds 仅 dataScope=5 时有效；dataScope!=5 时角色页提交 []（后端忽略并清空）。
     * dataScope：1 全部数据 / 2 本部门 / 3 本部门及以下 / 4 仅本人 / 5 自定义
     * 全部 silent：由角色页行内展示后端 msg（含 40900 原文），不重复弹全局错误。
     */
    roleDetail: function (id) {
      return A.http.get('/roles/' + encodeURIComponent(toText(id)), { silent: true });
    },
    roleCreate: function (payload) {
      return A.http.post('/roles', payload || {}, { silent: true });
    },
    roleUpdate: function (id, payload) {
      return A.http.put('/roles/' + encodeURIComponent(toText(id)), payload || {}, { silent: true });
    },
    roleRemove: function (id) {
      return A.http.delete('/roles/' + encodeURIComponent(toText(id)), { silent: true });
    },
    roleSetMenus: function (id, menuIds) {
      return A.http.put('/roles/' + encodeURIComponent(toText(id)) + '/menus',
        { menuIds: menuIds || [] }, { silent: true });
    },

    /* ---------- 菜单管理 #/menu（后端并行实现的契约，逐字） ----------
     * 1 GET    /menus/tree  树形 [{id, parentId, menuName, menuType(M/C/F), path, perm, icon, sortNo, visible, status, children}]
     *      （需要 system:menu:list）
     * 2 POST   /menus       body {parentId, menuName, menuType, path, perm, icon, sortNo, visible, status} -> {id}
     * 3 PUT    /menus/{id}  body 同上
     * 4 DELETE /menus/{id}  有子菜单 40900（后端 msg 原样展示）
     * 全部 silent：由菜单页行内展示后端 msg，不重复弹全局错误。
     */
    /* 1-0 布局菜单路由树：GET /menus/routers（仅需登录），返回当前用户被授权的菜单树
     * （只含目录 M 与菜单 C，已按 sortNo 排序；结构 [{id, parentId, menuName, menuType, path, perm, icon, sortNo, visible, status, children}]）。
     * silent：布局 fail-closed 自行展示「菜单加载失败，点击重试」，不弹全局错误。 */
    routers: function () { return A.http.get('/menus/routers', { silent: true }); },
    menuTree: function () { return A.http.get('/menus/tree', { silent: true }); },
    menuCreate: function (payload) {
      return A.http.post('/menus', payload || {}, { silent: true });
    },
    menuUpdate: function (id, payload) {
      return A.http.put('/menus/' + encodeURIComponent(toText(id)), payload || {}, { silent: true });
    },
    menuRemove: function (id) {
      return A.http.delete('/menus/' + encodeURIComponent(toText(id)), { silent: true });
    },

    /* 14 字典 */
    /* 按类型取字典项（登录即可）：GET /dicts/{dictType}，字典管理页右侧与业务下拉共用。
     * 后端默认只返回启用项（发起页 / 详情页 / 模板页取选项的既有语义）；字典管理页传 { all: true }
     * 以回显全部未删除项（含停用），兼容既有调用方。 */
    dicts: function (dictType, params) {
      return A.http.get('/dicts/' + encodeURIComponent(toText(dictType)), { params: params || {}, silent: true });
    },
    /* ---------- 字典管理 #/dict（后端并行实现的契约，逐字） ----------
     * 1 GET    /dicts/types       [{dictType, count}]（需要 system:dict:list）
     * 2 GET    /dicts/{dictType}  [{id, dictType, dictCode, dictLabel, sortNo, tagType, status}]（登录即可，复用上方 dicts）
     * 3 POST   /dicts             body {dictType, dictCode, dictLabel, sortNo, tagType, status} -> {id}
     * 4 PUT    /dicts/{id}        body {dictLabel, sortNo, tagType, status}
     * 5 DELETE /dicts/{id}
     * 全部 silent：由字典页行内展示后端 msg（含 40900 原文），不重复弹全局错误。
     */
    dictTypes: function () { return A.http.get('/dicts/types', { silent: true }); },
    dictCreate: function (payload) {
      return A.http.post('/dicts', payload || {}, { silent: true });
    },
    dictUpdate: function (id, payload) {
      return A.http.put('/dicts/' + encodeURIComponent(toText(id)), payload || {}, { silent: true });
    },
    dictRemove: function (id) {
      return A.http.delete('/dicts/' + encodeURIComponent(toText(id)), { silent: true });
    },

    /* 附件（与后端并行实现的契约）：
     * - fileUpload：POST /files/upload，multipart 字段名 file，登录即可，单文件 ≤20MB；
     *   交给浏览器自动带 multipart boundary，禁止覆盖成 application/json；返回 {id, fileName, size, contentType}
     * - fileDownload：GET /files/{id}，需登录；必须 axios 取 blob，不能 <a href> 直接打开（会丢 Authorization）
     * - fileMeta：GET /files/{id}/meta，返回 {id, fileName, size, contentType, uploaderName, createdTime}
     */
    fileUpload: function (formData, options) {
      var config = {
        method: 'post',
        url: '/files/upload',
        data: formData,
        timeout: 60000,
        silent: !!(options && options.silent)
      };
      if (options && typeof options.onUploadProgress === 'function') {
        config.onUploadProgress = options.onUploadProgress;
      }
      return fileRequest(config);
    },
    fileDownload: function (id) {
      return fileRequest({
        method: 'get',
        url: '/files/' + encodeURIComponent(toText(id)),
        responseType: 'blob',
        timeout: 60000
      }).then(function (data) {
        if (!data || (typeof data.size === 'number' && data.size === 0)) {
          throw makeError(-1, '附件内容为空或已被清理，无法下载', null);
        }
        return data;
      });
    },
    fileMeta: function (id) {
      return A.http.get('/files/' + encodeURIComponent(toText(id)) + '/meta', { silent: true });
    },

    /* ---------- 统计报表 #/report（后端并行实现的契约，参数 startDate/endDate = yyyy-MM-dd） ----------
     * 1 overview  今日概览：{todayStart, todoCount, doneToday, passRate, avgDurationSeconds, timeoutCount}（无参数）
     * 2 trend     按天趋势：[{date, startCount, finishCount, avgDurationSeconds}]
     * 3 by-flow   流程维度：[{flowCode, flowName, startCount, passRate, avgDurationSeconds}]
     * 4 by-dept   部门维度：[{deptId, deptName, startCount, avgDurationSeconds, timeoutRate}]
     * 5 by-user   用户维度：[{userId, userName, doneCount, avgHandleSeconds, timeoutCount}]（需要 system:user:list，普通员工 40300）
     * 6 node-cost 节点耗时：[{nodeCode, nodeName, handleCount, avgHours}]
     * 全部 silent：报表页按区块自行降级（by-user 40300 显示「仅管理员可见」灰条），不弹全局错误。
     */
    reportOverview: function () { return A.http.get('/reports/overview', { silent: true }); },
    reportTrend: function (params) { return A.http.get('/reports/trend', { params: params, silent: true }); },
    reportByFlow: function (params) { return A.http.get('/reports/by-flow', { params: params, silent: true }); },
    reportByDept: function (params) { return A.http.get('/reports/by-dept', { params: params, silent: true }); },
    reportByUser: function (params) { return A.http.get('/reports/by-user', { params: params, silent: true }); },
    reportNodeCost: function (params) { return A.http.get('/reports/node-cost', { params: params, silent: true }); },

    /* ---------- 委托 #/delegate（后端并行实现的契约，逐字） ----------
     * 1 GET    /delegates        我作为委托人的委托列表（数组，无分页包装）
     *   元素 {id, delegatorId, delegatorName, delegateId, delegateName, flowScope, startTime, endTime, status, remark}
     * 2 POST   /delegates        body {delegateId, flowScope, startTime, endTime, remark}
     *   约束：不能委托给自己、endTime 必须晚于 startTime（前端同样校验一次）
     * 3 DELETE /delegates/{id}   删除（停用）委托
     * 4 GET    /delegates/mine   我作为受托人的生效中委托
     * 列表 / 我的委托均 silent：接口未就绪时由委托页行内降级，不弹全局错误；
     * 新建 / 删除是用户主动提交的动作，保留统一错误弹窗（后端 msg 原样展示）。
     */
    delegateList: function () { return A.http.get('/delegates', { silent: true }); },
    delegateCreate: function (payload) { return A.http.post('/delegates', payload || {}); },
    delegateRemove: function (id) {
      return A.http.delete('/delegates/' + encodeURIComponent(toText(id)));
    },
    delegateMine: function () { return A.http.get('/delegates/mine', { silent: true }); },

    /* ---------- 开放应用 #/openapp（后端并行实现的契约，逐字） ----------
     * 1 GET  /open-apps                       应用列表（数组，无分页包装）
     *   元素 {id, appKey, appName, callbackUrl, status, remark, createdTime}（不含 appSecret）
     * 2 POST /open-apps       body {appName, appKey, callbackUrl, remark}
     *   返回含 appSecret（**只返回一次**）；appKey 留空由后端自动生成
     * 3 PUT  /open-apps/{id}/secret            重置并返回新 appSecret（**只返回一次**）
     * 4 POST /open-apps/{id}/disable           停用
     * 4-1 PUT   /open-apps/{id}                编辑 body {appName, callbackUrl, remark}（appKey 不可改）-> data:null
     * 4-2 POST  /open-apps/{id}/enable         启用已停用应用 -> data:null
     * 5 GET  /open-apps/callback-logs?appKey&status&pageNum&pageSize
     *   回调日志 [{id, appKey, eventType, instanceNo, responseCode, retryCount, status, nextRetryTime, createdTime}]
     * 6 POST /open-apps/callback-logs/{id}/replay  重放
     * 列表 / 日志用 silent：接口未就绪或 40300 时由开放应用页行内降级为「仅管理员可见」，不弹全局错误；
     * 新建 / 重置 / 停用 / 重放是用户主动动作，保留统一错误提示（后端 msg 原样展示）。
     * 编辑 / 启用为 silent：由开放应用页弹窗 / 页面原样展示后端 msg（如 40001 回调地址格式、40400 不存在）。
     */
    openAppList: function () { return A.http.get('/open-apps', { silent: true }); },
    openAppCreate: function (payload) { return A.http.post('/open-apps', payload || {}); },
    /* 编辑应用：PUT /open-apps/{id}，body {appName, callbackUrl, remark}，appKey 不可改。
     * silent：失败时由编辑弹窗原样展示后端 msg（40001 回调地址格式 / 40400 不存在）。 */
    openAppUpdate: function (id, payload) {
      return A.http.put('/open-apps/' + encodeURIComponent(toText(id)), payload || {}, { silent: true });
    },
    /* 启用已停用应用：POST /open-apps/{id}/enable -> data:null。
     * silent：失败时由开放应用页原样展示后端 msg（40400 不存在等）。 */
    openAppEnable: function (id) {
      return A.http.post('/open-apps/' + encodeURIComponent(toText(id)) + '/enable', null, { silent: true });
    },
    openAppResetSecret: function (id) {
      return A.http.put('/open-apps/' + encodeURIComponent(toText(id)) + '/secret');
    },
    openAppDisable: function (id) {
      return A.http.post('/open-apps/' + encodeURIComponent(toText(id)) + '/disable');
    },
    openCallbackLogs: function (params) {
      return A.http.get('/open-apps/callback-logs', { params: params || {}, silent: true });
    },
    openCallbackReplay: function (id) {
      return A.http.post('/open-apps/callback-logs/' + encodeURIComponent(toText(id)) + '/replay');
    },

    /* ---------- 回调日志 #/callback-log（后端并行实现的契约，逐字） ----------
     * 1 GET  /callbacks?instanceNo&status&pageNum&pageSize
     *   返回 {list:[{id, instanceId, instanceNo, flowCode, nodeCode, nodeName, url, method,
     *     status(0 待发/待重试 1 成功 2 失败), responseCode, responseBody, error, retryCount,
     *     nextRetryTime, createTime}], total, pageNum, pageSize}（需要 system:user:list；普通员工 40300）
     * 2 POST /callbacks/{id}/replay  重新发送该回调
     * 列表与重放均 silent：40300 / 接口未就绪 / 重放失败由回调日志页自行展示结果（仅管理员可见 / 行内错误 / 消息提示），
     * 不弹全局错误；后端 msg 原样展示。
     */
    callbackLogs: function (params) {
      return A.http.get('/callbacks', { params: params || {}, silent: true });
    },
    callbackReplay: function (id) {
      return A.http.post('/callbacks/' + encodeURIComponent(toText(id)) + '/replay', null, { silent: true });
    },

    /* ---------- 操作日志 #/log（后端并行实现的契约，逐字） ----------
     * 1 GET /logs/login?username&startTime&endTime&pageNum&pageSize
     *   -> {list:[{id, username, userId, ip, userAgent, result(1成功/0失败), message, loginTime}], total, pageNum, pageSize}
     * 2 GET /logs/oper?operator&module&keyword&startTime&endTime&pageNum&pageSize
     *   -> {list:[{id, module, action, method, uri, requestParams, httpStatus, costMs,
     *        operatorId, operatorName, ip, traceId, createdTime}], total, pageNum, pageSize}
     * 3 GET /logs/login/export、/logs/oper/export  同样筛选，返回 text/csv 二进制（需 Authorization）
     * 列表 silent：40300 / 接口失败由日志页行内降级为「仅管理员可见」或 el-alert；
     * 导出用 fileRequest 取 blob（logExportRequest），40300 同样还原为带 code 的错误。
     */
    logsLogin: function (params) {
      return A.http.get('/logs/login', { params: params || {}, silent: true });
    },
    logsOper: function (params) {
      return A.http.get('/logs/oper', { params: params || {}, silent: true });
    },
    logsLoginExport: function (params) {
      return logExportRequest('/logs/login/export', params);
    },
    logsOperExport: function (params) {
      return logExportRequest('/logs/oper/export', params);
    },

    /* ---------- 超时待办（契约逐字） ----------
     * GET  /tasks/timeout?pageNum&pageSize  我名下已超时的待办（PageResult：list/total/pageNum/pageSize）
     * POST /tasks/timeout/scan              管理员触发一次超时扫描
     * 列表 silent：待办页只用 total 做顶部「超时待办 N」入口，失败静默降级；
     * 扫描是管理员主动动作，保留统一错误提示（错误码由后端定义）。
     */
    taskTimeout: function (params) {
      return A.http.get('/tasks/timeout', { params: params || { pageNum: 1, pageSize: 10 }, silent: true });
    },
    timeoutScan: function () { return A.http.post('/tasks/timeout/scan'); }
  };
})(window.APP);
