/* 审批中心 · 可视化流程设计器（模板管理 #/template 的「画布视图」）
 * 原生 SVG + Vue 2 手写，零外部库、零 CDN（PLAN 0.3 C3 无外网硬约束）。
 * 数据契约：PLAN 5.2 节点 DSL，node_json = { flowCode, startNode, nodes[], edges[] }，字段名逐字一致。
 * 画布坐标不入库：载入既有 DSL 时按图做 BFS 列布局；保存只写 PLAN 5.2 字段。
 * 前端只做需求规定的「基本检查」（唯一 start / 至少一个 end / 无孤立节点 / condition 必须有默认边），
 * 其余以后端发布期 FlowDslValidator 的 61008 为准，后端 msg 原样展示。
 * 抄送节点（nodeType=cc）approverRule 与审批节点同结构 { ruleType, values[] }：后端 cc 走
 * ApproverResolver.resolveCc，故属性面板对 approval / cc 都展示「规则 + 规则值」，只是标签不同。
 */
window.APP = window.APP || {};
(function (A) {
  'use strict';

  var LINE = String.fromCharCode(10);
  var GRID = 20;
  var MIN_SCALE = 0.3;
  var MAX_SCALE = 2.5;

  /* 画布坐标不入库，但同一页面会话内保留手工摆放结果（切页签/重挂载后不跳动） */
  var layoutCache = {};

  var NODE_META = {
    start: { label: '开始', w: 120, h: 48, rx: 24, shape: 'round' },
    end: { label: '结束', w: 120, h: 48, rx: 24, shape: 'round' },
    approval: { label: '审批', w: 168, h: 64, rx: 6, shape: 'rect' },
    cc: { label: '抄送', w: 168, h: 64, rx: 6, shape: 'rect' },
    /* 回调节点：自动通过节点，步骤完成后自动发起 HTTP 请求（不阻塞流程），无审批人规则 / 签核模式 */
    callback: { label: '回调', w: 168, h: 64, rx: 6, shape: 'rect' },
    condition: { label: '条件', w: 168, h: 88, rx: 0, shape: 'diamond' }
  };
  var NODE_TYPES = ['start', 'approval', 'callback', 'condition', 'cc', 'end'];
  var EDGE_TYPES = ['normal', 'condition', 'default'];

  var SPEC = {
    start: { code: 'n_start' },
    approval: { code: 'n_approve' },
    condition: { code: 'n_cond' },
    cc: { code: 'n_cc' },
    callback: { code: 'n_cb' },
    end: { code: 'n_end' }
  };

  var PALETTE = [
    { type: 'start', label: '开始' },
    { type: 'approval', label: '审批' },
    { type: 'condition', label: '条件' },
    { type: 'cc', label: '抄送' },
    { type: 'callback', label: '回调', icon: 'el-icon-s-promotion' },
    { type: 'end', label: '结束' }
  ];

  /* 审批人规则（后端白名单已放开 TEAM 新增的 4 种）：
   * - DEPT_LEADER / INITIATOR：无需规则值，执行期按发起人上下文解析；
   * - 其余 6 种规则值一律写入 approverRule.values（字符串数组）：
   *   USER=用户 id、ROLE=角色编码 roleCode、LEADER_LEVEL=单个数字 1..5、
   *   DEPT_MEMBER=部门 id（可多选）、FORM_FIELD=表单人员字段 fieldKey（单选）、
   *   SELF_SELECT=候选用户 id（可多选；留空表示全部用户可选）。 */
  var RULE_OPTIONS = [
    { value: 'DEPT_LEADER', label: '直属主管 DEPT_LEADER' },
    { value: 'INITIATOR', label: '发起人 INITIATOR' },
    { value: 'USER', label: '指定用户 USER（值为用户 id）' },
    { value: 'ROLE', label: '指定角色 ROLE（值为角色编码）' },
    { value: 'LEADER_LEVEL', label: '向上第 N 级主管 LEADER_LEVEL（值为 1-5）' },
    { value: 'DEPT_MEMBER', label: '指定部门全员 DEPT_MEMBER（值为部门 id，可多选）' },
    { value: 'FORM_FIELD', label: '表单人员字段 FORM_FIELD（值为字段标识，如 owner）' },
    { value: 'SELF_SELECT', label: '发起时由发起人选择 SELF_SELECT（值为候选用户 id，可留空）' }
  ];

  /* LEADER_LEVEL 规则值：单个数字 1..5（单选下拉，不接受自由输入） */
  var LEADER_LEVEL_OPTIONS = [
    { value: '1', label: '向上第 1 级（直属上级）' },
    { value: '2', label: '向上第 2 级（上级的上级）' },
    { value: '3', label: '向上第 3 级' },
    { value: '4', label: '向上第 4 级' },
    { value: '5', label: '向上第 5 级' }
  ];
  var LEADER_LEVEL_POOL = {};
  (function () {
    for (var levelIndex = 0; levelIndex < LEADER_LEVEL_OPTIONS.length; levelIndex++) {
      LEADER_LEVEL_POOL[LEADER_LEVEL_OPTIONS[levelIndex].value] = LEADER_LEVEL_OPTIONS[levelIndex];
    }
  })();

  /* 规则类型 -> 规则值控件数据源；不在表内 = 无需填写规则值 */
  var VALUE_SOURCES = {
    USER: 'USER',
    ROLE: 'ROLE',
    LEADER_LEVEL: 'LEVEL',
    DEPT_MEMBER: 'DEPT',
    FORM_FIELD: 'FORM',
    SELF_SELECT: 'SELF'
  };
  /* 多选的值源：USER / ROLE / DEPT / SELF；单选：LEVEL / FORM */
  var MULTI_VALUE_SOURCES = ['USER', 'ROLE', 'DEPT', 'SELF'];

  var SIGN_MODE_OPTIONS = [
    { value: 'ANY', label: '或签 ANY（任一人同意即通过）' },
    { value: 'ALL', label: '会签 ALL（全部同意才通过）' }
  ];

  var EDGE_TYPE_OPTIONS = [
    { value: 'normal', label: '普通连线 normal' },
    { value: 'condition', label: '条件连线 condition' },
    { value: 'default', label: '默认连线 default' }
  ];

  var LOGIC_OPTIONS = [
    { value: 'AND', label: 'AND 全部满足' },
    { value: 'OR', label: 'OR 任一满足' }
  ];

  var OPERATOR_OPTIONS = [
    { value: 'EQ', label: 'EQ 等于' },
    { value: 'NE', label: 'NE 不等于' },
    { value: 'GT', label: 'GT 大于' },
    { value: 'GE', label: 'GE 大于等于' },
    { value: 'LT', label: 'LT 小于' },
    { value: 'LE', label: 'LE 小于等于' },
    { value: 'IN', label: 'IN 属于（值用逗号分隔）' },
    { value: 'CONTAINS', label: 'CONTAINS 包含' },
    { value: 'NOT_CONTAINS', label: 'NOT_CONTAINS 不包含' },
    { value: 'IS_EMPTY', label: 'IS_EMPTY 为空' },
    { value: 'NOT_EMPTY', label: 'NOT_EMPTY 不为空' }
  ];

  var OPERATOR_SYMBOLS = {
    EQ: '=', NE: '!=', GT: '>', GE: '>=', LT: '<', LE: '<=', IN: 'IN',
    CONTAINS: '包含', NOT_CONTAINS: '不包含', IS_EMPTY: '为空', NOT_EMPTY: '不为空'
  };

  var uidSeed = 0;
  function uid(prefix) {
    uidSeed += 1;
    return (prefix || 'i') + '_' + uidSeed;
  }

  function nodeMeta(type) {
    return NODE_META[type] || NODE_META.approval;
  }

  function snapValue(value) {
    var num = Number(value);
    if (!isFinite(num)) { return 0; }
    return Math.round(num / GRID) * GRID;
  }

  function textOf(value) {
    return value === null || value === undefined ? '' : String(value);
  }

  function toScalar(text) {
    var raw = textOf(text).trim();
    if (raw === '') { return ''; }
    var num = Number(raw);
    if (isFinite(num) && raw === String(num)) { return num; }
    return raw;
  }

  function splitList(text) {
    var parts = textOf(text).split(',');
    var out = [];
    for (var i = 0; i < parts.length; i++) {
      var item = parts[i].trim();
      if (item) { out.push(item); }
    }
    return out;
  }

  function isArrayLike(value) {
    return Object.prototype.toString.call(value) === '[object Array]';
  }

  /* ---------------- 图模型基础操作 ---------------- */

  function findNode(model, nodeUid) {
    if (!model || !model.nodes) { return null; }
    for (var i = 0; i < model.nodes.length; i++) {
      if (model.nodes[i].uid === nodeUid) { return model.nodes[i]; }
    }
    return null;
  }

  function findStart(model) {
    if (!model || !model.nodes) { return null; }
    for (var i = 0; i < model.nodes.length; i++) {
      if (model.nodes[i].nodeType === 'start') { return model.nodes[i]; }
    }
    return null;
  }

  function outEdgesOf(model, nodeUid) {
    var list = [];
    if (!model || !model.edges) { return list; }
    for (var i = 0; i < model.edges.length; i++) {
      if (model.edges[i].from === nodeUid) { list.push(model.edges[i]); }
    }
    return list;
  }

  function uniqueCode(model, type) {
    var base = (SPEC[type] || SPEC.approval).code;
    var used = {};
    var i;
    for (i = 0; i < model.nodes.length; i++) { used[model.nodes[i].nodeCode] = true; }
    if (!used[base]) { return base; }
    var idx = 2;
    while (used[base + '_' + idx]) { idx += 1; }
    return base + '_' + idx;
  }

  function newNode(type, cx, cy) {
    var node = {
      uid: uid('n'),
      nodeCode: '',
      nodeType: type,
      nodeName: nodeMeta(type).label,
      x: snapValue(cx),
      y: snapValue(cy),
      approverRule: null,
      signMode: 'ANY',
      allowReturn: true,
      dueHours: 24
    };
    if (type === 'start') { node.nodeName = '开始'; }
    if (type === 'end') { node.nodeName = '结束'; }
    if (type === 'condition') { node.nodeName = '条件分支'; }
    /* 审批 / 抄送共用 approverRule 结构（后端 cc 节点走同一套 ApproverResolver.resolveCc）；
     * 抄送默认 ruleType 留空表示「未配置」，属性面板与前端校验都会提示 61008 风险 */
    if (type === 'approval' || type === 'cc') {
      node.nodeName = type === 'cc' ? '抄送节点' : '审批节点';
      node.approverRule = { ruleType: type === 'cc' ? '' : 'DEPT_LEADER', valuesText: '' };
    }
    /* 回调节点：默认 POST / 空请求头 / 空请求体 / 5 秒超时；自动通过，不需要 approverRule / signMode */
    if (type === 'callback') {
      node.nodeName = '回调节点';
      node.callbackUrl = '';
      node.callbackMethod = 'POST';
      node.callbackHeaders = '';
      node.callbackBody = '';
      node.callbackTimeoutSeconds = 5;
    }
    return node;
  }

  function addNode(model, type, cx, cy) {
    var node = newNode(type, cx, cy);
    node.nodeCode = uniqueCode(model, type);
    model.nodes.push(node);
    return node;
  }

  function addEdge(model, fromUid, toUid, edgeType) {
    var from = findNode(model, fromUid);
    if (!from) { return null; }
    var type = edgeType;
    if (!type) {
      if (from.nodeType === 'condition') {
        var outs = outEdgesOf(model, fromUid);
        var hasDefault = false;
        var hasCondition = false;
        for (var i = 0; i < outs.length; i++) {
          if (outs[i].edgeType === 'default') { hasDefault = true; }
          if (outs[i].edgeType === 'condition') { hasCondition = true; }
        }
        type = (!hasDefault && hasCondition) ? 'default' : 'condition';
      } else {
        type = 'normal';
      }
    }
    var edge = {
      uid: uid('e'),
      edgeType: type,
      from: fromUid,
      to: toUid,
      priority: type === 'default' ? 99 : 1,
      logic: 'AND',
      expressions: []
    };
    if (type === 'condition') {
      edge.expressions.push({ field: '', operator: 'EQ', valueText: '' });
    }
    model.edges.push(edge);
    return edge;
  }

  /* ---------------- 位置自动布局（坐标不入库） ---------------- */

  function autoLayout(model) {
    var i;
    var depthMap = {};
    var start = findStart(model);
    var queue = [];
    var guard = 0;
    if (start) {
      depthMap[start.uid] = 0;
      queue.push(start.uid);
    }
    while (queue.length && guard < 2000) {
      guard += 1;
      var current = queue.shift();
      var outs = outEdgesOf(model, current);
      for (i = 0; i < outs.length; i++) {
        var next = (depthMap[current] === undefined ? 0 : depthMap[current]) + 1;
        var target = outs[i].to;
        var known = findNode(model, target);
        if (!known) { continue; }
        if (depthMap[target] === undefined || depthMap[target] < next) {
          depthMap[target] = next;
          queue.push(target);
        }
      }
    }
    var maxDepth = 0;
    for (i = 0; i < model.nodes.length; i++) {
      var depthValue = depthMap[model.nodes[i].uid];
      if (depthValue !== undefined && depthValue > maxDepth) { maxDepth = depthValue; }
    }
    var columns = [];
    for (i = 0; i < model.nodes.length; i++) {
      var node = model.nodes[i];
      var col = depthMap[node.uid];
      if (col === undefined) { col = maxDepth + 1; }
      if (!columns[col]) { columns[col] = []; }
      columns[col].push(node);
    }
    for (var key in columns) {
      if (!Object.prototype.hasOwnProperty.call(columns, key)) { continue; }
      var list = columns[key];
      var colIndex = Number(key);
      for (var j = 0; j < list.length; j++) {
        var cached = layoutCache[list[j].nodeCode];
        list[j].x = cached ? snapValue(cached.x) : snapValue(110 + colIndex * 270);
        list[j].y = cached ? snapValue(cached.y) : snapValue(130 + j * 150);
      }
    }
    rememberPositions(model);
  }

  function rememberPositions(model) {
    if (!model || !model.nodes) { return; }
    for (var i = 0; i < model.nodes.length; i++) {
      var node = model.nodes[i];
      if (!node.nodeCode) { continue; }
      layoutCache[node.nodeCode] = { x: node.x, y: node.y };
    }
  }

  /* ---------------- DSL <-> 画布模型 ---------------- */

  function nodeToDsl(node) {
    var item = {
      nodeCode: node.nodeCode,
      nodeType: node.nodeType,
      nodeName: node.nodeName
    };
    /* 审批 / 抄送共用 approverRule:{ruleType, values:[...]}（后端 cc 走 ApproverResolver.resolveCc）；
     * 抄送未配置 ruleType 时不写 approverRule，避免把空规则写进 DSL（前端校验会提示 61008 风险） */
    if (node.nodeType === 'approval' || node.nodeType === 'cc') {
      var rule = node.approverRule || { ruleType: '', valuesText: '' };
      var rawRuleType = textOf(rule.ruleType).trim().toUpperCase();
      var ruleType = rawRuleType || (node.nodeType === 'approval' ? 'DEPT_LEADER' : '');
      var values = [];
      /* 除 DEPT_LEADER / INITIATOR 外的规则一律序列化为字符串数组（PLAN 5.2 approverRule.values） */
      if (typeof VALUE_SOURCES[ruleType] === 'string') {
        values = splitList(rule.valuesText);
      }
      if (node.nodeType === 'approval' || ruleType) {
        item.approverRule = { ruleType: ruleType, values: values };
      }
      if (node.nodeType === 'approval') {
        item.signMode = node.signMode === 'ALL' ? 'ALL' : 'ANY';
        item.allowReturn = node.allowReturn !== false;
        var due = Number(node.dueHours);
        item.dueHours = (isFinite(due) && due > 0) ? due : 24;
      }
    }
    /* 回调节点（nodeType=callback）：字段逐字对应后端 DSL，始终输出 callbackUrl / callbackMethod /
     * callbackHeaders / callbackBody / callbackTimeoutSeconds（缺失用默认值 POST / '' / '' / 5） */
    if (node.nodeType === 'callback') {
      var cbTimeout = Number(node.callbackTimeoutSeconds);
      item.callbackUrl = textOf(node.callbackUrl).trim();
      item.callbackMethod = textOf(node.callbackMethod).trim().toUpperCase() === 'GET' ? 'GET' : 'POST';
      item.callbackHeaders = textOf(node.callbackHeaders).trim();
      item.callbackBody = textOf(node.callbackBody);
      item.callbackTimeoutSeconds = (isFinite(cbTimeout) && cbTimeout >= 1 && cbTimeout <= 30) ? Math.round(cbTimeout) : 5;
    }
    return item;
  }

  function exprToDsl(expr) {
    var operator = expr.operator || 'EQ';
    var value;
    if (operator === 'IN') {
      value = [];
      var parts = splitList(expr.valueText);
      for (var i = 0; i < parts.length; i++) { value.push(toScalar(parts[i])); }
    } else if (operator === 'IS_EMPTY' || operator === 'NOT_EMPTY') {
      value = '';
    } else {
      value = toScalar(expr.valueText);
    }
    return { field: textOf(expr.field).trim(), operator: operator, value: value };
  }

  function edgeToDsl(model, edge) {
    var from = findNode(model, edge.from);
    var to = findNode(model, edge.to);
    if (!from || !to) { return null; }
    var type = EDGE_TYPES.indexOf(edge.edgeType) >= 0 ? edge.edgeType : 'normal';
    var priority = Number(edge.priority);
    if (!isFinite(priority) || priority <= 0) { priority = type === 'default' ? 99 : 1; }
    var item = {
      edgeType: type,
      from: from.nodeCode,
      to: to.nodeCode,
      priority: Math.round(priority),
      logic: edge.logic === 'OR' ? 'OR' : 'AND',
      expressions: []
    };
    if (type === 'condition') {
      for (var i = 0; i < edge.expressions.length; i++) {
        item.expressions.push(exprToDsl(edge.expressions[i]));
      }
    }
    return item;
  }

  function toDsl(model, flowCode) {
    var nodes = [];
    var edges = [];
    var i;
    for (i = 0; i < model.nodes.length; i++) { nodes.push(nodeToDsl(model.nodes[i])); }
    for (i = 0; i < model.edges.length; i++) {
      var item = edgeToDsl(model, model.edges[i]);
      if (item) { edges.push(item); }
    }
    var start = findStart(model);
    return {
      flowCode: flowCode || model.flowCode || '',
      startNode: start ? start.nodeCode : '',
      nodes: nodes,
      edges: edges
    };
  }

  function dslValueText(value) {
    if (value === null || value === undefined) { return ''; }
    if (Object.prototype.toString.call(value) === '[object Array]') { return value.join(','); }
    return String(value);
  }

  function fromDsl(text, fallbackFlowCode) {
    var model = { flowCode: fallbackFlowCode || '', nodes: [], edges: [] };
    var warnings = [];
    var raw = textOf(text).trim();
    if (!raw) { return { model: model, error: '', warnings: warnings, empty: true }; }
    var parsed = null;
    try {
      parsed = JSON.parse(raw);
    } catch (e) {
      return { model: model, error: 'JSON 解析失败：' + ((e && e.message) ? e.message : String(e)), warnings: warnings, empty: false };
    }
    if (!parsed || typeof parsed !== 'object') {
      return { model: model, error: 'JSON 根节点必须是对象', warnings: warnings, empty: false };
    }
    if (!parsed.nodes || typeof parsed.nodes.length !== 'number' || !parsed.nodes.length) {
      return { model: model, error: '缺少 nodes 数组（PLAN 5.2 要求至少包含一个节点）', warnings: warnings, empty: false };
    }
    model.flowCode = textOf(parsed.flowCode).trim() || (fallbackFlowCode || '');
    var codeToUid = {};
    for (var i = 0; i < parsed.nodes.length; i++) {
      var rawNode = parsed.nodes[i] || {};
      var type = textOf(rawNode.nodeType).trim();
      if (NODE_TYPES.indexOf(type) < 0) {
        warnings.push('节点 ' + textOf(rawNode.nodeCode) + ' 的 nodeType 不在 start/approval/callback/condition/cc/end 内，发布期会被 61008 拒绝');
        type = type || 'approval';
      }
      var node = newNode(type, 0, 0);
      node.nodeCode = textOf(rawNode.nodeCode);
      node.nodeName = textOf(rawNode.nodeName) || nodeMeta(node.nodeType).label;
      if (rawNode.approverRule) {
        node.approverRule = {
          ruleType: textOf(rawNode.approverRule.ruleType) || 'DEPT_LEADER',
          valuesText: dslValueText(rawNode.approverRule.values)
        };
      }
      if (textOf(rawNode.signMode)) { node.signMode = textOf(rawNode.signMode) === 'ALL' ? 'ALL' : 'ANY'; }
      if (rawNode.allowReturn === false) { node.allowReturn = false; }
      var due = Number(rawNode.dueHours);
      if (isFinite(due) && due > 0) { node.dueHours = due; }
      /* 回调节点：逐字读回 callback* 字段，缺失用默认值（POST / 空请求头 / 空请求体 / 5 秒） */
      if (type === 'callback') {
        node.callbackUrl = textOf(rawNode.callbackUrl);
        node.callbackMethod = textOf(rawNode.callbackMethod).trim().toUpperCase() === 'GET' ? 'GET' : 'POST';
        node.callbackHeaders = (rawNode.callbackHeaders && typeof rawNode.callbackHeaders === 'object') ? JSON.stringify(rawNode.callbackHeaders) : textOf(rawNode.callbackHeaders);
        node.callbackBody = (rawNode.callbackBody && typeof rawNode.callbackBody === 'object') ? JSON.stringify(rawNode.callbackBody) : textOf(rawNode.callbackBody);
        var cbTimeoutValue = Number(rawNode.callbackTimeoutSeconds);
        node.callbackTimeoutSeconds = (isFinite(cbTimeoutValue) && cbTimeoutValue >= 1 && cbTimeoutValue <= 30) ? Math.round(cbTimeoutValue) : 5;
      }
      model.nodes.push(node);
      if (!codeToUid[node.nodeCode]) { codeToUid[node.nodeCode] = node.uid; }
    }
    var rawEdges = parsed.edges || [];
    for (var j = 0; j < rawEdges.length; j++) {
      var rawEdge = rawEdges[j] || {};
      var fromCode = textOf(rawEdge.from).trim();
      var toCode = textOf(rawEdge.to).trim();
      var fromUid = codeToUid[fromCode];
      var toUid = codeToUid[toCode];
      if (!fromUid || !toUid) {
        warnings.push('连线 ' + fromCode + ' -> ' + toCode + ' 的一端在 nodes 中不存在，已跳过');
        continue;
      }
      var type2 = textOf(rawEdge.edgeType).trim().toLowerCase() || 'normal';
      if (EDGE_TYPES.indexOf(type2) < 0) {
        warnings.push('连线 ' + fromCode + ' -> ' + toCode + ' 的 edgeType 不合法：' + type2);
        type2 = 'normal';
      }
      var edge = {
        uid: uid('e'),
        edgeType: type2,
        from: fromUid,
        to: toUid,
        priority: Number(rawEdge.priority) > 0 ? Number(rawEdge.priority) : (type2 === 'default' ? 99 : 1),
        logic: textOf(rawEdge.logic) === 'OR' ? 'OR' : 'AND',
        expressions: []
      };
      var rawExprs = rawEdge.expressions || [];
      for (var k = 0; k < rawExprs.length; k++) {
        var rawExpr = rawExprs[k] || {};
        edge.expressions.push({
          field: textOf(rawExpr.field),
          operator: textOf(rawExpr.operator) || 'EQ',
          valueText: dslValueText(rawExpr.value)
        });
      }
      model.edges.push(edge);
    }
    autoLayout(model);
    return { model: model, error: '', warnings: warnings, empty: false };
  }

  /* ---------------- 前端基本校验（需求 6 四项） ---------------- */

  function validateModel(model) {
    var result = { errors: [], warnings: [] };
    var i;
    var nodes = (model && model.nodes) || [];
    var edges = (model && model.edges) || [];

    function addError(text, nodeUids, edgeUids) {
      result.errors.push({ text: text, nodeUids: nodeUids || [], edgeUids: edgeUids || [] });
    }
    function addWarning(text, nodeUids, edgeUids) {
      result.warnings.push({ text: text, nodeUids: nodeUids || [], edgeUids: edgeUids || [] });
    }

    if (!nodes.length) {
      addError('画布为空：请至少添加 1 个开始节点与 1 个结束节点');
      return result;
    }

    /* 节点编码非空且唯一（画布数据完整性，直接阻挡提交） */
    var codeMap = {};
    for (i = 0; i < nodes.length; i++) {
      var node = nodes[i];
      var code = textOf(node.nodeCode).trim();
      var name = textOf(node.nodeName) || nodeMeta(node.nodeType).label;
      if (!code) {
        addError('节点「' + name + '」的 nodeCode 不能为空', [node.uid]);
      } else if (codeMap[code]) {
        addError('节点编码重复：' + code + '（nodeCode 必须唯一）', [node.uid, codeMap[code]]);
      } else {
        codeMap[code] = node.uid;
      }
      if (NODE_TYPES.indexOf(node.nodeType) < 0) {
        addError('节点 ' + (code || name) + ' 的 nodeType 不合法：' + textOf(node.nodeType), [node.uid]);
      }
    }

    /* 开始节点恰好 1 个 / 结束节点至少 1 个 */
    var starts = [];
    var ends = [];
    var conditions = [];
    var approvals = [];
    var ccs = [];
    var callbacks = [];
    for (i = 0; i < nodes.length; i++) {
      if (nodes[i].nodeType === 'start') { starts.push(nodes[i]); }
      if (nodes[i].nodeType === 'end') { ends.push(nodes[i]); }
      if (nodes[i].nodeType === 'condition') { conditions.push(nodes[i]); }
      if (nodes[i].nodeType === 'approval') { approvals.push(nodes[i]); }
      if (nodes[i].nodeType === 'cc') { ccs.push(nodes[i]); }
      if (nodes[i].nodeType === 'callback') { callbacks.push(nodes[i]); }
    }
    var startUids = [];
    for (i = 0; i < starts.length; i++) { startUids.push(starts[i].uid); }
    if (starts.length !== 1) {
      addError('开始节点（nodeType=start）必须有且仅有 1 个，当前 ' + starts.length + ' 个', startUids);
    }
    if (!ends.length) {
      addError('至少需要 1 个结束节点（nodeType=end）');
    }

    /* 连线端点必须存在 */
    for (i = 0; i < edges.length; i++) {
      var edge = edges[i];
      var fromNode = findNode(model, edge.from);
      var toNode = findNode(model, edge.to);
      if (!fromNode || !toNode) {
        addError('存在连线的一端节点已被删除，请重新连线', [], [edge.uid]);
      }
    }

    /* 从开始节点可达全部节点（无孤立节点） */
    if (starts.length >= 1) {
      var visited = {};
      var queue = [starts[0].uid];
      var guard = 0;
      while (queue.length && guard < 5000) {
        guard += 1;
        var current = queue.shift();
        if (visited[current]) { continue; }
        visited[current] = true;
        var outs = outEdgesOf(model, current);
        for (var m = 0; m < outs.length; m++) {
          if (!visited[outs[m].to]) { queue.push(outs[m].to); }
        }
      }
      for (i = 0; i < nodes.length; i++) {
        if (!visited[nodes[i].uid]) {
          addError('节点「' + (textOf(nodes[i].nodeName) || textOf(nodes[i].nodeCode)) + '」从开始节点不可达（孤立节点）', [nodes[i].uid]);
        }
      }
    }

    /* condition 节点必须有且仅有 1 条默认出边 */
    for (i = 0; i < conditions.length; i++) {
      var cond = conditions[i];
      var outs2 = outEdgesOf(model, cond.uid);
      var defaultCount = 0;
      for (var n = 0; n < outs2.length; n++) {
        if (outs2[n].edgeType === 'default') { defaultCount += 1; }
      }
      if (defaultCount !== 1) {
        addError('条件节点「' + (textOf(cond.nodeName) || textOf(cond.nodeCode)) + '」必须有且仅有 1 条默认连线（edgeType=default），当前 ' + defaultCount + ' 条', [cond.uid]);
      }
    }

    /* 以下为提示项（发布期由后端 61008 判定，前端只提醒） */
    for (i = 0; i < approvals.length; i++) {
      var approval = approvals[i];
      var rule = approval.approverRule || {};
      var ruleType = textOf(rule.ruleType).trim().toUpperCase();
      var ruleValues = splitList(rule.valuesText);
      if (!ruleType) {
        addWarning('审批节点「' + textOf(approval.nodeCode) + '」缺少 approverRule.ruleType，发布期会被拒绝', [approval.uid]);
      } else if (ruleType === 'LEADER_LEVEL') {
        if (!ruleValues.length) {
          addWarning('审批节点「' + textOf(approval.nodeCode) + '」的 LEADER_LEVEL 规则值为空（应为 1-5 的单个数字），发布期会被拒绝', [approval.uid]);
        } else if (ruleValues.length > 1 || !/^[1-5]$/.test(ruleValues[0])) {
          addWarning('审批节点「' + textOf(approval.nodeCode) + '」的 LEADER_LEVEL 规则值「' + textOf(rule.valuesText) + '」非法，应为 1-5 的单个数字', [approval.uid]);
        }
      } else if (ruleType === 'FORM_FIELD') {
        if (!ruleValues.length) {
          addWarning('审批节点「' + textOf(approval.nodeCode) + '」的 FORM_FIELD 规则值为空（应填表单人员字段标识，如 owner），发布期会被拒绝', [approval.uid]);
        } else if (ruleValues.length > 1) {
          addWarning('审批节点「' + textOf(approval.nodeCode) + '」的 FORM_FIELD 只接受 1 个字段标识，当前 ' + ruleValues.length + ' 个', [approval.uid]);
        }
      } else if ((ruleType === 'USER' || ruleType === 'ROLE' || ruleType === 'DEPT_MEMBER') && !ruleValues.length) {
        addWarning('审批节点「' + textOf(approval.nodeCode) + '」的 ' + ruleType + ' 规则值为空，发布期会被拒绝', [approval.uid]);
      }
      /* SELF_SELECT 规则值允许为空：留空表示全部用户可选，故不提示 */
    }
    /* 抄送节点：approverRule 与审批节点同结构（后端 resolveCc 读同一份），未配置时发布期 61008 拒绝 */
    for (i = 0; i < ccs.length; i++) {
      var ccNode = ccs[i];
      var ccRule = ccNode.approverRule || {};
      var ccType = textOf(ccRule.ruleType).trim().toUpperCase();
      var ccValues = splitList(ccRule.valuesText);
      var ccName = textOf(ccNode.nodeCode) || textOf(ccNode.nodeName);
      if (!ccType) {
        addWarning('抄送节点「' + ccName + '」未配置 approverRule.ruleType（抄送人规则），发布期会被后端 61008 拒绝', [ccNode.uid]);
      } else if ((ccType === 'USER' || ccType === 'ROLE' || ccType === 'DEPT_MEMBER') && !ccValues.length) {
        addWarning('抄送节点「' + ccName + '」的 ' + ccType + ' 抄送人为空，发布期会被拒绝', [ccNode.uid]);
      }
    }
    /* 回调节点：callbackUrl 必填且必须以 http:// 或 https:// 开头；callbackHeaders 必须是 JSON 对象字符串。
     * 以上按 error 阻挡保存（模板页提交前调用 validate，errors 非空不提交）；最终以后端 61008 为准并原样展示。 */
    for (i = 0; i < callbacks.length; i++) {
      var cbNode = callbacks[i];
      var cbName = textOf(cbNode.nodeCode) || textOf(cbNode.nodeName);
      var cbUrl = textOf(cbNode.callbackUrl).trim();
      if (!cbUrl) {
        addError('回调节点「' + cbName + '」缺少回调地址 callbackUrl（必填，如 http://127.0.0.1:9000/hook）', [cbNode.uid]);
      } else if (!/^https?:\/\/\S+$/i.test(cbUrl)) {
        addError('回调节点「' + cbName + '」的 callbackUrl 必须以 http:// 或 https:// 开头：' + cbUrl, [cbNode.uid]);
      }
      var cbHeaders = textOf(cbNode.callbackHeaders).trim();
      if (cbHeaders) {
        var cbHeadersFail = '';
        try {
          var cbHeadersObj = JSON.parse(cbHeaders);
          if (!cbHeadersObj || typeof cbHeadersObj !== 'object' || isArrayLike(cbHeadersObj)) {
            cbHeadersFail = '必须是 JSON 对象（如 {"X-Token":"abc"}）';
          }
        } catch (e) {
          cbHeadersFail = 'JSON 解析失败：' + ((e && e.message) ? e.message : String(e));
        }
        if (cbHeadersFail) {
          addError('回调节点「' + cbName + '」的 callbackHeaders 不是合法 JSON 对象字符串：' + cbHeadersFail, [cbNode.uid]);
        }
      }
      if (textOf(cbNode.callbackMethod).trim().toUpperCase() === 'GET' && textOf(cbNode.callbackBody).trim()) {
        addWarning('回调节点「' + cbName + '」请求方法为 GET，callbackBody 不会随请求发送', [cbNode.uid]);
      }
      var cbTimeoutCheck = Number(cbNode.callbackTimeoutSeconds);
      if (!isFinite(cbTimeoutCheck) || cbTimeoutCheck < 1 || cbTimeoutCheck > 30) {
        addWarning('回调节点「' + cbName + '」的 callbackTimeoutSeconds 不在 1-30 秒内，序列化时按默认 5 秒处理', [cbNode.uid]);
      }
    }
    for (i = 0; i < nodes.length; i++) {
      var anyNode = nodes[i];
      if (anyNode.nodeType === 'end' || anyNode.nodeType === 'condition') { continue; }
      var normalCount = 0;
      var outs3 = outEdgesOf(model, anyNode.uid);
      for (var p = 0; p < outs3.length; p++) {
        if (outs3[p].edgeType === 'normal') { normalCount += 1; }
      }
      if (normalCount !== 1) {
        addWarning('节点「' + textOf(anyNode.nodeCode) + '」的 normal 出边应为 1 条（当前 ' + normalCount + ' 条）', [anyNode.uid]);
      }
    }
    for (i = 0; i < conditions.length; i++) {
      var cond2 = conditions[i];
      var outs4 = outEdgesOf(model, cond2.uid);
      for (var q = 0; q < outs4.length; q++) {
        if (outs4[q].edgeType === 'condition' && !outs4[q].expressions.length) {
          addWarning('条件节点「' + textOf(cond2.nodeCode) + '」的条件连线没有表达式，将恒为真', [], [outs4[q].uid]);
        }
      }
    }
    return result;
  }

  /* ---------------- 示例流程（开始→主管审批→条件(天数>=3)→人事审批→抄送王芳(1004)→结束 / 直接结束） ---------------- */

  function sampleModel(flowCode) {
    var model = { flowCode: flowCode || 'leave_flow', nodes: [], edges: [] };
    var start = newNode('start', 110, 130);
    start.nodeCode = 'n_start';
    start.nodeName = '开始';
    var leader = newNode('approval', 330, 130);
    leader.nodeCode = 'n_leader';
    leader.nodeName = '直属主管审批';
    leader.approverRule = { ruleType: 'DEPT_LEADER', valuesText: '' };
    leader.signMode = 'ANY';
    leader.allowReturn = true;
    leader.dueHours = 24;
    var cond = newNode('condition', 560, 130);
    cond.nodeCode = 'n_cond';
    cond.nodeName = '请假天数判断';
    var hr = newNode('approval', 790, 70);
    hr.nodeCode = 'n_hr';
    hr.nodeName = '人事审批';
    hr.approverRule = { ruleType: 'USER', valuesText: '1003' };
    hr.signMode = 'ANY';
    hr.allowReturn = true;
    hr.dueHours = 24;
    /* 抄送节点示例：USER 规则 + 王芳 1004，演示抄送人配置 */
    var cc = newNode('cc', 1030, 130);
    cc.nodeCode = 'n_cc';
    cc.nodeName = '抄送王芳';
    cc.approverRule = { ruleType: 'USER', valuesText: '1004' };
    var end = newNode('end', 790, 230);
    end.nodeCode = 'n_end';
    end.nodeName = '结束';
    model.nodes.push(start, leader, cond, hr, cc, end);
    var e1 = { uid: uid('e'), edgeType: 'normal', from: start.uid, to: leader.uid, priority: 1, logic: 'AND', expressions: [] };
    var e2 = { uid: uid('e'), edgeType: 'normal', from: leader.uid, to: cond.uid, priority: 1, logic: 'AND', expressions: [] };
    var e3 = {
      uid: uid('e'), edgeType: 'condition', from: cond.uid, to: hr.uid, priority: 1, logic: 'AND',
      expressions: [{ field: 'days', operator: 'GE', valueText: '3' }]
    };
    var e4 = { uid: uid('e'), edgeType: 'default', from: cond.uid, to: end.uid, priority: 99, logic: 'AND', expressions: [] };
    var e5 = { uid: uid('e'), edgeType: 'normal', from: hr.uid, to: cc.uid, priority: 1, logic: 'AND', expressions: [] };
    var e6 = { uid: uid('e'), edgeType: 'normal', from: cc.uid, to: end.uid, priority: 1, logic: 'AND', expressions: [] };
    model.edges.push(e1, e2, e3, e4, e5, e6);
    return model;
  }

  /* ---------------- 组件模板 ---------------- */

  var HTML = [
    '<div class="fd-wrap">',
    '  <div class="fd-palette">',
    '    <div class="fd-palette-title">节点</div>',
    '    <button v-for="item in palette" :key="item.type" type="button" class="fd-palette-item" :class="paletteClass(item)" @mousedown.prevent="startPaletteDrag(item.type, $event)" @click="addNodeCenter(item.type)">',
    '      <i v-if="item.icon" class="fd-palette-icon" :class="item.icon"></i><span v-else class="fd-palette-dot"></span><span class="fd-palette-name">{{ item.label }}</span>',
    '    </button>',
    '    <div class="fd-palette-hint">拖到画布<br>或点击添加</div>',
    '  </div>',
    '  <div class="fd-stage" ref="stage">',
    '    <svg class="fd-svg" ref="svg" @mousedown="onStageDown" @wheel.prevent="onWheel" @contextmenu.prevent>',
    '      <defs>',
    '        <marker id="fd-arrow-normal" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto"><path d="M0,0 L10,5 L0,10 z" fill="#909399"></path></marker>',
    '        <marker id="fd-arrow-condition" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto"><path d="M0,0 L10,5 L0,10 z" fill="#7d5fff"></path></marker>',
    '        <marker id="fd-arrow-default" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto"><path d="M0,0 L10,5 L0,10 z" fill="#e6a23c"></path></marker>',
    '        <pattern id="fd-grid" width="20" height="20" patternUnits="userSpaceOnUse"><path d="M20,0 L0,0 L0,20" fill="none" stroke="#e3e8f0" stroke-width="1"></path></pattern>',
    '      </defs>',
    '      <g :transform="viewTransform">',
    '        <rect class="fd-grid-rect" x="-6000" y="-6000" width="16000" height="16000" fill="url(#fd-grid)"></rect>',
    '        <path v-if="linking" :d="linkingPath" fill="none" stroke="#409eff" stroke-width="2" stroke-dasharray="6 4"></path>',
    '        <g v-for="edge in edges" :key="edge.uid" :class="edgeClass(edge)" @mousedown.stop.prevent="selectEdge(edge)">',
    '          <path :d="edgePath(edge)" fill="none" stroke-width="14" stroke="transparent"></path>',
    '          <path class="fd-edge-line" :d="edgePath(edge)" fill="none" :marker-end="edgeMarker(edge)"></path>',
    '          <g v-if="edgeLabel(edge)">',
    '            <rect class="fd-edge-label-bg" :x="edgeLabelRect(edge).x" :y="edgeLabelRect(edge).y" :width="edgeLabelRect(edge).w" :height="18" rx="9"></rect>',
    '            <text class="fd-edge-label" :x="edgeLabelRect(edge).x + edgeLabelRect(edge).w / 2" :y="edgeLabelRect(edge).y + 13" text-anchor="middle">{{ edgeLabel(edge) }}</text>',
    '          </g>',
    '        </g>',
    '        <g v-for="node in nodes" :key="node.uid" :class="nodeClass(node)" :transform="nodeTransform(node)" @mousedown.stop.prevent="startNodeDrag(node, $event)" @dblclick.stop="focusProperty(node)">',
    '          <rect v-if="!isDiamond(node)" class="fd-node-bg" :x="nodeLeft(node)" :y="nodeTop(node)" :width="nodeWidth(node)" :height="nodeHeight(node)" :rx="nodeRadius(node)"></rect>',
    '          <polygon v-if="isDiamond(node)" class="fd-node-bg" :points="diamondPoints(node)"></polygon>',
    '          <text v-if="nodeIcon(node)" class="fd-node-icon" :x="nodeLeft(node) + 14" :y="titleY(node)">{{ nodeIcon(node) }}</text>',
    '          <text class="fd-node-title" x="0" :y="titleY(node)" text-anchor="middle">{{ node.nodeName }}</text>',
    '          <text class="fd-node-code" x="0" :y="codeY(node)" text-anchor="middle">{{ node.nodeCode }}</text>',
    '          <circle v-if="hasInput(node)" class="fd-anchor" :cx="anchorInX(node)" cy="0" r="6"></circle>',
    '          <circle v-if="hasOutput(node)" class="fd-anchor fd-anchor-out" :cx="anchorOutX(node)" cy="0" r="6" @mousedown.stop.prevent="startLink(node, $event)"></circle>',
    '        </g>',
    '      </g>',
    '    </svg>',
    '    <div v-if="!nodes.length" class="fd-empty-tip">画布为空：从左侧点选「开始」或点「载入示例」快速生成一条流程</div>',
    '    <div class="fd-tools">',
    '      <button type="button" class="fd-tool-btn" title="缩小" @click="zoomOut">-</button>',
    '      <span class="fd-tool-value">{{ scaleText }}</span>',
    '      <button type="button" class="fd-tool-btn" title="放大" @click="zoomIn">+</button>',
    '      <button type="button" class="fd-tool-btn fd-tool-wide" title="恢复 100%" @click="zoomReset">100%</button>',
    '      <button type="button" class="fd-tool-btn fd-tool-wide" title="载入示例流程" @click="loadSample">载入示例</button>',
    '      <button type="button" class="fd-tool-btn fd-tool-wide" title="前端基本校验" @click="runCheck">校验</button>',
    '    </div>',
    '    <div v-if="loadError" class="fd-load-error">{{ loadError }}</div>',
    '  </div>',
    '  <div class="fd-props">',
    '    <div class="fd-props-head">属性面板</div>',
    '    <div v-if="selectedNode" class="fd-props-body">',
    '      <div class="fd-props-row"><span class="fd-badge" :class="typeBadgeClass(selectedNode)">{{ typeLabel(selectedNode.nodeType) }}</span></div>',
    '      <label class="fd-field"><span>节点名称</span><el-input ref="propName" v-model="selectedNode.nodeName" size="mini" maxlength="50" placeholder="如 直属主管审批"></el-input></label>',
    '      <label class="fd-field"><span>节点编码</span><el-input v-model="selectedNode.nodeCode" size="mini" maxlength="50" placeholder="如 n_leader"></el-input></label>',
    '      <div v-if="isCallback(selectedNode)" class="fd-callback-box">',
    '        <label class="fd-field"><span>回调地址（必填，http:// 或 https:// 开头）</span><el-input v-model="selectedNode.callbackUrl" size="mini" maxlength="500" clearable placeholder="http://127.0.0.1:9000/hook"></el-input></label>',
    '        <div v-if="callbackUrlError(selectedNode)" class="fd-callback-warn">{{ callbackUrlError(selectedNode) }}</div>',
    '        <label class="fd-field"><span>请求方法</span><el-select v-model="selectedNode.callbackMethod" size="mini"><el-option v-for="opt in callbackMethodOptions" :key="opt.value" :label="opt.label" :value="opt.value"></el-option></el-select></label>',
    '        <label class="fd-field"><span>请求头（JSON 对象字符串，可留空）</span><el-input type="textarea" v-model="selectedNode.callbackHeaders" :rows="3" size="mini" placeholder=\'{"X-Token":"abc"}\'></el-input></label>',
    '        <div v-if="callbackHeadersError(selectedNode)" class="fd-callback-warn">{{ callbackHeadersError(selectedNode) }}</div>',
    '        <label class="fd-field"><span>请求体模板（POST 时使用）</span><el-input type="textarea" v-model="selectedNode.callbackBody" :rows="4" size="mini" placeholder=\'{"instanceNo":"${instanceNo}"}\'></el-input></label>',
    '        <div class="fd-callback-hint">占位符：${instanceId} ${instanceNo} ${title} ${flowCode} ${flowName} ${initiatorId} ${initiatorName} ${deptId} ${deptName} ${status} ${nodeCode} ${nodeName} ${timestamp} ${formData.字段标识}。回调节点自动通过，步骤完成后自动发起 HTTP 请求（不阻塞流程）。</div>',
    '        <label class="fd-field"><span>超时秒数（1-30）</span><el-input-number v-model="selectedNode.callbackTimeoutSeconds" :min="1" :max="30" size="mini" controls-position="right"></el-input-number></label>',
    '      </div>',
    '      <div v-if="isRuleNode(selectedNode)">',
    '        <label class="fd-field"><span>{{ isCc(selectedNode) ? "抄送人规则" : "审批人规则" }}</span><el-select v-model="selectedNode.approverRule.ruleType" size="mini" placeholder="请选择规则类型" @change="onRuleTypeChange(selectedNode)"><el-option v-for="opt in ruleOptions" :key="opt.value" :label="opt.label" :value="opt.value"></el-option></el-select></label>',
    '        <div v-if="ruleTypeHint" class="fd-rule-hint">{{ ruleTypeHint }}</div>',
    '        <div v-if="rulePanelWarning" class="fd-rule-warn">{{ rulePanelWarning }}</div>',
    '        <div v-if="needRuleValues(selectedNode)" class="fd-field">',
    '          <span>{{ isCc(selectedNode) ? "抄送人" : "规则值" }}</span>',
    '          <el-select v-if="ruleValueMultiple" v-model="ruleValues" class="fd-rule-select" multiple filterable size="mini" :remote="ruleValueRemote" :remote-method="onRuleValueSearch" :loading="ruleValueLoading" :allow-create="ruleValueAllowCreate" :default-first-option="ruleValueAllowCreate" :reserve-keyword="ruleValueAllowCreate" :placeholder="ruleValuePlaceholder" @change="onRuleValuesChange">',
    '            <el-option v-for="item in ruleValueOptions" :key="item.value" :label="item.label" :value="item.value"></el-option>',
    '          </el-select>',
    '          <el-select v-else v-model="ruleValueSingle" class="fd-rule-select" filterable size="mini" :loading="ruleValueLoading" :allow-create="ruleValueAllowCreate" :default-first-option="ruleValueAllowCreate" :reserve-keyword="ruleValueAllowCreate" :placeholder="ruleValuePlaceholder" @change="onRuleValuesChange">',
    '            <el-option v-for="item in ruleValueOptions" :key="item.value" :label="item.label" :value="item.value"></el-option>',
    '          </el-select>',
    '          <div v-if="ruleValueFallback" class="fd-rule-fallback">{{ ruleValueFallbackText }}<el-button type="text" size="mini" @click="retryRuleOptions">重试加载</el-button></div>',
    '          <div v-else class="fd-rule-hint">{{ ruleValueHint }}</div>',
    '          <div v-if="ruleValueSelectedText" class="fd-rule-hint">{{ ruleValueSelectedText }}</div>',
    '        </div>',
    '        <div v-else class="fd-field"><span>{{ isCc(selectedNode) ? "抄送人" : "规则值" }}</span><div class="fd-rule-readonly">{{ ruleValueNoNeedText(selectedNode) }}</div></div>',
    '        <div v-if="isApproval(selectedNode)">',
    '          <label class="fd-field"><span>签核模式</span><el-select v-model="selectedNode.signMode" size="mini"><el-option v-for="opt in signModeOptions" :key="opt.value" :label="opt.label" :value="opt.value"></el-option></el-select></label>',
    '          <label class="fd-field"><span>处理期限(h)</span><el-input-number v-model="selectedNode.dueHours" :min="1" :max="720" size="mini" controls-position="right"></el-input-number></label>',
    '          <label class="fd-field fd-field-inline"><span>允许退回</span><el-switch v-model="selectedNode.allowReturn"></el-switch></label>',
    '        </div>',
    '      </div>',
    '      <div v-if="selectedOutEdges.length" class="fd-out-list">',
    '        <div class="fd-out-title">出边（{{ selectedOutEdges.length }} 条）</div>',
    '        <div v-for="edge in selectedOutEdges" :key="edge.uid" class="fd-out-row">',
    '          <el-select v-model="edge.edgeType" size="mini" @change="onEdgeTypeChange(edge)" class="fd-out-type"><el-option v-for="opt in edgeTypeOptions" :key="opt.value" :label="opt.label" :value="opt.value"></el-option></el-select>',
    '          <span class="fd-out-to">→ {{ nodeNameByUid(edge.to) }}</span>',
    '          <el-button type="text" size="mini" class="text-danger" @click="removeEdge(edge)">删除</el-button>',
    '        </div>',
    '      </div>',
    '      <el-button size="mini" type="danger" plain class="fd-del-btn" @click="removeSelected">删除节点</el-button>',
    '    </div>',
    '    <div v-else-if="selectedEdge" class="fd-props-body">',
    '      <div class="fd-props-row"><span class="fd-badge fd-badge-edge">{{ edgeTypeLabel(selectedEdge.edgeType) }}</span></div>',
    '      <div class="fd-field fd-field-read"><span>连线</span><b>{{ edgeSummary(selectedEdge) }}</b></div>',
    '      <label class="fd-field"><span>连线类型</span><el-select v-model="selectedEdge.edgeType" size="mini" @change="onEdgeTypeChange(selectedEdge)"><el-option v-for="opt in edgeTypeOptions" :key="opt.value" :label="opt.label" :value="opt.value"></el-option></el-select></label>',
    '      <div v-if="!edgeFromCondition(selectedEdge)" class="fd-props-tip">condition / default 只能从「条件」节点出发，否则发布期 61008 会拒绝。</div>',
    '      <label class="fd-field"><span>优先级</span><el-input-number v-model="selectedEdge.priority" :min="1" :max="999" size="mini" controls-position="right"></el-input-number></label>',
    '      <div v-if="isConditionEdge(selectedEdge)" class="fd-expr">',
    '        <div class="fd-expr-head"><span>条件表达式</span><el-select v-model="selectedEdge.logic" size="mini" class="fd-expr-logic"><el-option v-for="opt in logicOptions" :key="opt.value" :label="opt.label" :value="opt.value"></el-option></el-select></div>',
    '        <div v-for="(expr, idx) in selectedEdge.expressions" :key="idx" class="fd-expr-row">',
    '          <el-input v-model="expr.field" size="mini" placeholder="字段 days" class="fd-expr-field"></el-input>',
    '          <el-select v-model="expr.operator" size="mini" class="fd-expr-op"><el-option v-for="opt in operatorOptions" :key="opt.value" :label="opt.label" :value="opt.value"></el-option></el-select>',
    '          <el-input v-model="expr.valueText" size="mini" placeholder="值 3" class="fd-expr-value"></el-input>',
    '          <el-button type="text" size="mini" class="text-danger" @click="removeExpression(idx)">删</el-button>',
    '        </div>',
    '        <el-button size="mini" @click="addExpression">+ 添加表达式</el-button>',
    '      </div>',
    '      <el-button size="mini" type="danger" plain class="fd-del-btn" @click="removeSelected">删除连线</el-button>',
    '    </div>',
    '    <div v-else class="fd-props-body fd-props-empty">',
    '      <p>点击节点或连线，在此编辑属性。</p>',
    '      <p class="fd-props-tip">选中节点后按 Delete 删除；从节点右侧圆点拖到目标节点即建立有向连线。</p>',
    '      <div class="fd-stat">节点 {{ nodes.length }} 个 · 连线 {{ edges.length }} 条</div>',
    '    </div>',
    '    <div v-if="issues.length" class="fd-issues">',
    '      <div class="fd-issues-title">{{ issueSummary }}</div>',
    '      <div v-for="(item, idx) in issues" :key="idx" class="fd-issue" :class="issueItemClass(item)">{{ item.text }}</div>',
    '    </div>',
    '  </div>',
    '</div>'
  ].join(LINE);

  /* ---------------- Vue 组件 ---------------- */

  var options = {
    name: 'flow-designer',
    props: {
      value: { type: String, default: '' },
      flowCode: { type: String, default: '' },
      /* 流程绑定的表单编码：FORM_FIELD 规则值要读该表单 schema 列出人员控件字段 */
      formCode: { type: String, default: '' }
    },
    model: { prop: 'value', event: 'input' },
    data: function () {
      return {
        nodes: [],
        edges: [],
        view: { tx: 20, ty: 20, scale: 1 },
        selectedKind: '',
        selectedUid: '',
        palette: PALETTE,
        ruleOptions: RULE_OPTIONS,
        signModeOptions: SIGN_MODE_OPTIONS,
        callbackMethodOptions: [
          { value: 'POST', label: 'POST' },
          { value: 'GET', label: 'GET' }
        ],
        edgeTypeOptions: EDGE_TYPE_OPTIONS,
        logicOptions: LOGIC_OPTIONS,
        operatorOptions: OPERATOR_OPTIONS,
        linking: null,
        issues: [],
        issueNodeUids: [],
        issueEdgeUids: [],
        loadError: '',
        /* 审批人规则值下拉：按规则类型懒加载数据源，pool 缓存保证远程搜索换页后已选 tag 仍显示名称
         * USER/SELF_SELECT→用户 id、ROLE→角色编码、DEPT_MEMBER→部门 id、FORM_FIELD→表单人员字段 fieldKey */
        approverUserPool: {},
        approverRolePool: {},
        approverDeptPool: {},
        approverFormFieldPool: {},
        ruleUserOptions: [],
        ruleRoleOptions: [],
        ruleDeptOptions: [],
        ruleFormFieldOptions: [],
        ruleUserLoading: false,
        ruleRoleLoading: false,
        ruleDeptLoading: false,
        ruleFormFieldLoading: false,
        ruleUserLoaded: false,
        ruleUserFailed: false,
        ruleRoleLoaded: false,
        ruleRoleFailed: false,
        ruleDeptLoaded: false,
        ruleDeptFailed: false,
        ruleFormFieldLoaded: false,
        ruleFormFieldFailed: false,
        formFieldHint: '',
        ruleTypeHint: '',
        ruleSearchTimer: null,
        ruleUserSeq: 0,
        ruleRoleSeq: 0,
        ruleDeptSeq: 0,
        ruleFormFieldSeq: 0,
        silent: false,
        lastEmitted: '',
        suppressClick: false
      };
    },
    computed: {
      viewTransform: function () {
        return 'translate(' + this.view.tx + ',' + this.view.ty + ') scale(' + this.view.scale + ')';
      },
      scaleText: function () {
        return Math.round(this.view.scale * 100) + '%';
      },
      selectedNode: function () {
        if (this.selectedKind !== 'node') { return null; }
        return findNode({ nodes: this.nodes }, this.selectedUid);
      },
      selectedEdge: function () {
        if (this.selectedKind !== 'edge') { return null; }
        for (var i = 0; i < this.edges.length; i++) {
          if (this.edges[i].uid === this.selectedUid) { return this.edges[i]; }
        }
        return null;
      },
      selectedOutEdges: function () {
        if (!this.selectedNode) { return []; }
        return outEdgesOf({ nodes: this.nodes, edges: this.edges }, this.selectedNode.uid);
      },
      linkingPath: function () {
        if (!this.linking) { return ''; }
        var from = findNode({ nodes: this.nodes }, this.linking.fromUid);
        if (!from) { return ''; }
        var x1 = from.x + this.nodeWidth(from) / 2;
        var y1 = from.y;
        var x2 = this.linking.toX;
        var y2 = this.linking.toY;
        var dx = Math.max(40, Math.abs(x2 - x1) * 0.5);
        return 'M ' + x1 + ' ' + y1 + ' C ' + (x1 + dx) + ' ' + y1 + ', ' + (x2 - dx) + ' ' + y2 + ', ' + x2 + ' ' + y2;
      },
      issueSummary: function () {
        var errors = 0;
        var warns = 0;
        for (var i = 0; i < this.issues.length; i++) {
          if (this.issues[i].level === 'warn') { warns += 1; } else { errors += 1; }
        }
        if (errors) { return '前端校验未通过：' + errors + ' 项错误' + (warns ? '，' + warns + ' 项提示' : ''); }
        return '前端校验通过，' + warns + ' 项提示（发布以 61008 为准）';
      },
      /* 规则值：internal valuesText（逗号分隔）<-> el-select 的 values 数组（一律字符串） */
      ruleValues: {
        get: function () {
          var node = this.selectedNode;
          if (!node || !node.approverRule) { return []; }
          return splitList(node.approverRule.valuesText);
        },
        set: function (values) {
          var node = this.selectedNode;
          if (!node || !node.approverRule) { return; }
          var list = isArrayLike(values) ? values : ((values === null || values === undefined) ? [] : [values]);
          var out = [];
          for (var i = 0; i < list.length; i++) {
            var item = textOf(list[i]).trim();
            if (item) { out.push(item); }
          }
          node.approverRule.valuesText = out.join(',');
        }
      },
      /* 单选控件（LEADER_LEVEL / FORM_FIELD）与 valuesText 的桥接；仍然写入字符串 */
      ruleValueSingle: {
        get: function () {
          var values = this.ruleValues;
          return values.length ? values[0] : '';
        },
        set: function (value) {
          var node = this.selectedNode;
          if (!node || !node.approverRule) { return; }
          node.approverRule.valuesText = textOf(value).trim();
        }
      },
      /* 当前规则类型 -> 规则值控件数据源 USER/ROLE/LEVEL/DEPT/FORM/SELF；空串 = 无需填写规则值 */
      ruleValueSource: function () {
        var node = this.selectedNode;
        if (!node || !node.approverRule) { return ''; }
        var type = textOf(node.approverRule.ruleType).trim().toUpperCase();
        return (typeof VALUE_SOURCES[type] === 'string') ? VALUE_SOURCES[type] : '';
      },
      /* 多选 / 单选控件选择：LEADER_LEVEL 与 FORM_FIELD 为单选 */
      ruleValueMultiple: function () {
        var source = this.ruleValueSource;
        return !!source && MULTI_VALUE_SOURCES.indexOf(source) >= 0;
      },
      /* 下拉选项 = 接口结果 + 已选但当前结果缺失的值（缺失时 label 用原始值，绝不丢值） */
      ruleValueOptions: function () {
        var source = this.ruleValueSource;
        var base = [];
        var pool = {};
        if (source === 'USER' || source === 'SELF') {
          base = this.ruleUserOptions;
          pool = this.approverUserPool;
        } else if (source === 'ROLE') {
          base = this.ruleRoleOptions;
          pool = this.approverRolePool;
        } else if (source === 'DEPT') {
          base = this.ruleDeptOptions;
          pool = this.approverDeptPool;
        } else if (source === 'FORM') {
          base = this.ruleFormFieldOptions;
          pool = this.approverFormFieldPool;
        } else if (source === 'LEVEL') {
          base = LEADER_LEVEL_OPTIONS;
          pool = LEADER_LEVEL_POOL;
        }
        var values = this.ruleValues;
        var out = [];
        var seen = {};
        var i;
        for (i = 0; i < base.length; i++) {
          var option = base[i] || {};
          var optionValue = textOf(option.value);
          if (!optionValue || seen[optionValue]) { continue; }
          seen[optionValue] = true;
          out.push(option);
        }
        for (i = 0; i < values.length; i++) {
          var value = values[i];
          if (seen[value]) { continue; }
          seen[value] = true;
          out.push(pool[value] || { value: value, label: value });
        }
        return out;
      },
      ruleValueFallback: function () {
        var source = this.ruleValueSource;
        if (source === 'USER' || source === 'SELF') { return !!this.ruleUserFailed; }
        if (source === 'ROLE') { return !!this.ruleRoleFailed; }
        if (source === 'DEPT') { return !!this.ruleDeptFailed; }
        if (source === 'FORM') { return !!this.ruleFormFieldFailed; }
        return false;
      },
      /* FORM_FIELD 恒可手输 fieldKey；LEVEL 只能从 1-5 里选；其余数据源失败时降级手输 */
      ruleValueAllowCreate: function () {
        var source = this.ruleValueSource;
        if (source === 'FORM') { return true; }
        if (source === 'LEVEL') { return false; }
        return !!this.ruleValueFallback;
      },
      ruleValueRemote: function () {
        /* 用户列表支持按姓名/账号远程搜索：USER 与 SELF_SELECT 共用 GET /users/options */
        var source = this.ruleValueSource;
        return (source === 'USER' || source === 'SELF') && !this.ruleValueFallback;
      },
      ruleValueLoading: function () {
        var source = this.ruleValueSource;
        if (source === 'USER' || source === 'SELF') { return !!this.ruleUserLoading; }
        if (source === 'ROLE') { return !!this.ruleRoleLoading; }
        if (source === 'DEPT') { return !!this.ruleDeptLoading; }
        if (source === 'FORM') { return !!this.ruleFormFieldLoading; }
        return false;
      },
      ruleValuePlaceholder: function () {
        var source = this.ruleValueSource;
        if (this.ruleValueFallback) { return '数据源不可用：直接输入后回车，可多选'; }
        if (source === 'LEVEL') { return '选择向上第几级主管（1-5）'; }
        if (source === 'FORM') { return '选择或手输表单人员字段标识（如 owner）'; }
        if (source === 'DEPT') { return '搜索并选择部门（可多选）'; }
        if (source === 'ROLE') { return '搜索并选择角色（可多选）'; }
        return '搜索并选择用户（可多选）';
      },
      ruleValueHint: function () {
        var source = this.ruleValueSource;
        if (source === 'LEVEL') { return '值为 1-5 的单个数字：1=直属上级，2=上级的上级，最大到 5'; }
        if (source === 'FORM') {
          return '填表单中人员控件的字段标识，如 owner' + (this.formFieldHint ? '。' + this.formFieldHint : '');
        }
        if (source === 'DEPT') { return '值为部门 id（字符串，可多选）；该部门全员都会收到审批任务'; }
        if (source === 'ROLE') { return '值为角色编码 roleCode（如 EMPLOYEE），发布后按角色解析审批人'; }
        if (source === 'SELF') { return '值为候选用户 id（字符串，可多选）；留空表示全部用户可选'; }
        return '支持按姓名 / 账号搜索；值为用户 id（字符串），可多选';
      },
      ruleValueFallbackText: function () {
        var source = this.ruleValueSource;
        if (source === 'FORM') { return '未取到表单人员字段列表，可直接手输字段标识（如 owner）'; }
        if (source === 'DEPT') { return '部门列表加载失败，可直接输入部门 id 后回车（可多选）'; }
        if (source === 'ROLE') { return '角色列表加载失败，可直接输入角色编码（如 EMPLOYEE）后回车'; }
        return '人员列表加载失败，可直接输入用户 id 后回车（可多选）';
      },
      /* 下拉 tag 显示名称，这里回显真正写入 JSON 的原始值，满足「能查到用户 id / 部门 id / 字段标识」 */
      ruleValueSelectedText: function () {
        var values = this.ruleValues;
        if (!values.length) { return ''; }
        return '已选值（写入 JSON）：' + values.join(', ');
      },
    },
    watch: {
      nodes: { handler: function () { this.scheduleEmit(); }, deep: true },
      edges: { handler: function () { this.scheduleEmit(); }, deep: true },
      value: function (next) {
        if (next === this.lastEmitted) { return; }
        this.setJson(next, true);
      },
      /* 流程 / 绑定表单变化：FORM_FIELD 的人员字段列表需要重新取 */
      formCode: function () { this.resetFormFieldOptions(); },
      flowCode: function () { this.resetFormFieldOptions(); },
      /* 选中节点变化：取消上一节点的去抖搜索，按新节点规则类型准备下拉数据 */
      selectedNode: function (node) { this.onSelectedNodeChange(node); }
    },
    mounted: function () {
      var self = this;
      self.keyHandler = function (ev) { self.onKeyDown(ev); };
      window.addEventListener('keydown', self.keyHandler);
      self.setJson(self.value || '', true);
      if (!textOf(self.value).trim()) {
        /* 新建流程：空 DSL 时自动放一个 start 节点并回写父级，避免「流程定义必填」卡住保存 */
        self.$nextTick(function () {
          self.silent = false;
          self.emitChange();
        });
      }
    },
    beforeDestroy: function () {
      window.removeEventListener('keydown', this.keyHandler);
    },
    methods: {
      /* ---- 几何 ---- */
      nodeWidth: function (node) { return nodeMeta(node.nodeType).w; },
      nodeHeight: function (node) { return nodeMeta(node.nodeType).h; },
      nodeRadius: function (node) { return nodeMeta(node.nodeType).rx; },
      nodeLeft: function (node) { return -this.nodeWidth(node) / 2; },
      nodeTop: function (node) { return -this.nodeHeight(node) / 2; },
      isDiamond: function (node) { return nodeMeta(node.nodeType).shape === 'diamond'; },
      diamondPoints: function (node) {
        var w = this.nodeWidth(node) / 2;
        var h = this.nodeHeight(node) / 2;
        return '0,' + (-h) + ' ' + w + ',0 0,' + h + ' ' + (-w) + ',0';
      },
      titleY: function (node) { return this.isDiamond(node) ? -6 : -6; },
      codeY: function (node) { return this.isDiamond(node) ? 16 : 15; },
      nodeTransform: function (node) { return 'translate(' + node.x + ',' + node.y + ')'; },
      hasInput: function (node) { return node.nodeType !== 'start'; },
      hasOutput: function (node) { return node.nodeType !== 'end'; },
      anchorInX: function (node) { return -this.nodeWidth(node) / 2; },
      anchorOutX: function (node) { return this.nodeWidth(node) / 2; },
      edgeStartPoint: function (edge) {
        var from = findNode({ nodes: this.nodes }, edge.from);
        if (!from) { return null; }
        return { x: from.x + this.nodeWidth(from) / 2, y: from.y };
      },
      edgeEndPoint: function (edge) {
        var to = findNode({ nodes: this.nodes }, edge.to);
        if (!to) { return null; }
        return { x: to.x - this.nodeWidth(to) / 2, y: to.y };
      },
      edgePath: function (edge) {
        var start = this.edgeStartPoint(edge);
        var end = this.edgeEndPoint(edge);
        if (!start || !end) { return ''; }
        var dx = Math.max(50, Math.abs(end.x - start.x) * 0.5);
        return 'M ' + start.x + ' ' + start.y + ' C ' + (start.x + dx) + ' ' + start.y + ', ' + (end.x - dx) + ' ' + end.y + ', ' + end.x + ' ' + end.y;
      },
      edgeMarker: function (edge) {
        var type = EDGE_TYPES.indexOf(edge.edgeType) >= 0 ? edge.edgeType : 'normal';
        return 'url(#fd-arrow-' + type + ')';
      },
      edgeLabelPos: function (edge) {
        var start = this.edgeStartPoint(edge);
        var end = this.edgeEndPoint(edge);
        if (!start || !end) { return { x: 0, y: 0 }; }
        var dx = Math.max(50, Math.abs(end.x - start.x) * 0.5);
        var cx1 = start.x + dx;
        var cy1 = start.y;
        var cx2 = end.x - dx;
        var cy2 = end.y;
        return {
          x: (start.x + 3 * cx1 + 3 * cx2 + end.x) / 8,
          y: (start.y + 3 * cy1 + 3 * cy2 + end.y) / 8
        };
      },
      edgeLabelRect: function (edge) {
        var text = this.edgeLabel(edge);
        var pos = this.edgeLabelPos(edge);
        var width = Math.max(30, text.length * 7 + 14);
        return { x: pos.x - width / 2, y: pos.y - 9, w: width };
      },
      edgeLabel: function (edge) {
        if (edge.edgeType === 'default') { return '默认'; }
        if (edge.edgeType !== 'condition') { return ''; }
        if (!edge.expressions || !edge.expressions.length) { return '条件(空)'; }
        var parts = [];
        for (var i = 0; i < edge.expressions.length; i++) {
          var expr = edge.expressions[i];
          var symbol = OPERATOR_SYMBOLS[expr.operator] || expr.operator;
          var field = textOf(expr.field) || '?';
          if (expr.operator === 'IS_EMPTY' || expr.operator === 'NOT_EMPTY') {
            parts.push(field + ' ' + symbol);
          } else {
            parts.push(field + ' ' + symbol + ' ' + textOf(expr.valueText));
          }
        }
        return parts.join(edge.logic === 'OR' ? ' 或 ' : ' 且 ');
      },
      /* ---- 样式 ---- */
      paletteClass: function (item) { return 'fd-palette-' + item.type; },
      nodeClass: function (node) {
        var cls = 'fd-node fd-node-' + node.nodeType;
        if (this.selectedKind === 'node' && this.selectedUid === node.uid) { cls += ' is-selected'; }
        if (this.issueNodeUids.indexOf(node.uid) >= 0) { cls += ' is-error'; }
        return cls;
      },
      edgeClass: function (edge) {
        var cls = 'fd-edge fd-edge-' + (EDGE_TYPES.indexOf(edge.edgeType) >= 0 ? edge.edgeType : 'normal');
        if (this.selectedKind === 'edge' && this.selectedUid === edge.uid) { cls += ' is-selected'; }
        if (this.issueEdgeUids.indexOf(edge.uid) >= 0) { cls += ' is-error'; }
        return cls;
      },
      typeBadgeClass: function (node) { return 'fd-badge-' + node.nodeType; },
      issueItemClass: function (item) { return item.level === 'warn' ? 'fd-issue-warn' : 'fd-issue-error'; },
      typeLabel: function (type) {
        var meta = NODE_META[type];
        return meta ? meta.label : textOf(type);
      },
      edgeTypeLabel: function (type) {
        if (type === 'condition') { return '条件连线'; }
        if (type === 'default') { return '默认连线'; }
        return '普通连线';
      },
      isApproval: function (node) { return !!node && node.nodeType === 'approval'; },
      isCallback: function (node) { return !!node && node.nodeType === 'callback'; },
      /* 回调节点图标：与左侧工具栏一致（Element 图标字体 el-icon-s-promotion，码点 \e7ba） */
      nodeIcon: function (node) {
        return (!!node && node.nodeType === 'callback') ? '\ue7ba' : '';
      },
      /* 回调节点属性面板内联提示（与 validateModel 的 error 口径一致，校验列表底部同步展示） */
      callbackUrlError: function (node) {
        if (!node || node.nodeType !== 'callback') { return ''; }
        var url = textOf(node.callbackUrl).trim();
        if (!url) { return '⚠ 未填写回调地址 callbackUrl：保存/发布前必须填写，发布期会被后端 61008 拒绝。'; }
        if (!/^https?:\/\/\S+$/i.test(url)) { return '⚠ 回调地址必须以 http:// 或 https:// 开头。'; }
        return '';
      },
      callbackHeadersError: function (node) {
        if (!node || node.nodeType !== 'callback') { return ''; }
        var raw = textOf(node.callbackHeaders).trim();
        if (!raw) { return ''; }
        try {
          var parsedHeaders = JSON.parse(raw);
          if (!parsedHeaders || typeof parsedHeaders !== 'object' || isArrayLike(parsedHeaders)) {
            return '⚠ 请求头必须是 JSON 对象字符串，如 {"X-Token":"abc"}。';
          }
        } catch (e) {
          return '⚠ 请求头不是合法 JSON：' + ((e && e.message) ? e.message : String(e));
        }
        return '';
      },
      /* 审批节点与抄送节点共用「规则 + 规则值」属性区（cc 后端走 ApproverResolver.resolveCc） */
      isRuleNode: function (node) { return !!node && (node.nodeType === 'approval' || node.nodeType === 'cc'); },
      isCc: function (node) { return !!node && node.nodeType === 'cc'; },
      /* 抄送节点未配置 ruleType / 必填规则值为空时，面板显著提示会被后端 61008 拒绝 */
      rulePanelWarning: function () {
        var node = this.selectedNode;
        if (!node || node.nodeType !== 'cc' || !node.approverRule) { return ''; }
        var type = textOf(node.approverRule.ruleType).trim().toUpperCase();
        var values = splitList(node.approverRule.valuesText);
        if (!type) {
          return '⚠ 未配置「抄送人规则」ruleType：发布期会被后端 61008 拒绝。请先选择规则类型，再填写抄送人。';
        }
        if ((type === 'USER' || type === 'ROLE' || type === 'DEPT_MEMBER') && !values.length) {
          return '⚠ 未选择抄送人：' + type + ' 规则至少要 1 个抄送人，发布期会被后端 61008 拒绝。';
        }
        return '';
      },
      needRuleValues: function (node) {
        if (!node || !node.approverRule) { return false; }
        var type = textOf(node.approverRule.ruleType).trim().toUpperCase();
        return typeof VALUE_SOURCES[type] === 'string';
      },
      isConditionEdge: function (edge) { return !!edge && edge.edgeType === 'condition'; },
      edgeFromCondition: function (edge) {
        if (!edge) { return false; }
        var from = findNode({ nodes: this.nodes }, edge.from);
        return !!from && from.nodeType === 'condition';
      },
      edgeSummary: function (edge) {
        var from = findNode({ nodes: this.nodes }, edge.from);
        var to = findNode({ nodes: this.nodes }, edge.to);
        return (from ? textOf(from.nodeName) : '?') + ' → ' + (to ? textOf(to.nodeName) : '?');
      },
      nodeNameByUid: function (nodeUid) {
        var node = findNode({ nodes: this.nodes }, nodeUid);
        return node ? (textOf(node.nodeName) || textOf(node.nodeCode)) : '?';
      },
      /* ---- 视图/坐标 ---- */
      screenToWorld: function (clientX, clientY) {
        var stage = this.$refs.stage;
        if (!stage) { return { x: 0, y: 0 }; }
        var rect = stage.getBoundingClientRect();
        return {
          x: (clientX - rect.left - this.view.tx) / this.view.scale,
          y: (clientY - rect.top - this.view.ty) / this.view.scale
        };
      },
      pointInsideStage: function (clientX, clientY) {
        var stage = this.$refs.stage;
        if (!stage) { return false; }
        var rect = stage.getBoundingClientRect();
        return clientX >= rect.left && clientX <= rect.right && clientY >= rect.top && clientY <= rect.bottom;
      },
      clampScale: function (scale) {
        if (scale < MIN_SCALE) { return MIN_SCALE; }
        if (scale > MAX_SCALE) { return MAX_SCALE; }
        return scale;
      },
      onWheel: function (event) {
        var stage = this.$refs.stage;
        if (!stage) { return; }
        var rect = stage.getBoundingClientRect();
        var pointerX = event.clientX - rect.left;
        var pointerY = event.clientY - rect.top;
        var oldScale = this.view.scale;
        var nextScale = this.clampScale(oldScale * (event.deltaY < 0 ? 1.1 : 0.9));
        if (nextScale === oldScale) { return; }
        var worldX = (pointerX - this.view.tx) / oldScale;
        var worldY = (pointerY - this.view.ty) / oldScale;
        this.view.scale = nextScale;
        this.view.tx = pointerX - worldX * nextScale;
        this.view.ty = pointerY - worldY * nextScale;
      },
      zoomBy: function (ratio) {
        var stage = this.$refs.stage;
        if (!stage) { return; }
        var rect = stage.getBoundingClientRect();
        var centerX = rect.width / 2;
        var centerY = rect.height / 2;
        var oldScale = this.view.scale;
        var nextScale = this.clampScale(oldScale * ratio);
        var worldX = (centerX - this.view.tx) / oldScale;
        var worldY = (centerY - this.view.ty) / oldScale;
        this.view.scale = nextScale;
        this.view.tx = centerX - worldX * nextScale;
        this.view.ty = centerY - worldY * nextScale;
      },
      zoomIn: function () { this.zoomBy(1.2); },
      zoomOut: function () { this.zoomBy(0.8); },
      zoomReset: function () {
        var stage = this.$refs.stage;
        if (!stage) { return; }
        var rect = stage.getBoundingClientRect();
        var worldX = (rect.width / 2 - this.view.tx) / this.view.scale;
        var worldY = (rect.height / 2 - this.view.ty) / this.view.scale;
        this.view.scale = 1;
        this.view.tx = rect.width / 2 - worldX;
        this.view.ty = rect.height / 2 - worldY;
      },
      /* ---- 选中 ---- */
      selectNode: function (node) {
        this.selectedKind = 'node';
        this.selectedUid = node.uid;
      },
      selectEdge: function (edge) {
        this.selectedKind = 'edge';
        this.selectedUid = edge.uid;
      },
      clearSelection: function () {
        this.selectedKind = '';
        this.selectedUid = '';
      },
      focusProperty: function (node) {
        this.selectNode(node);
        var self = this;
        this.$nextTick(function () {
          var input = self.$refs.propName;
          if (input && input.focus) { input.focus(); }
        });
      },
      /* ---- 画布平移/拖拽 ---- */
      onStageDown: function (event) {
        if (event && event.button !== 0) { return; }
        this.clearSelection();
        var self = this;
        var startX = event.clientX;
        var startY = event.clientY;
        var originTx = this.view.tx;
        var originTy = this.view.ty;
        function onMove(ev) {
          self.view.tx = originTx + (ev.clientX - startX);
          self.view.ty = originTy + (ev.clientY - startY);
        }
        function onUp() {
          document.removeEventListener('mousemove', onMove);
          document.removeEventListener('mouseup', onUp);
        }
        document.addEventListener('mousemove', onMove);
        document.addEventListener('mouseup', onUp);
      },
      startNodeDrag: function (node, event) {
        if (event && event.button !== 0) { return; }
        this.selectNode(node);
        var self = this;
        var origin = this.screenToWorld(event.clientX, event.clientY);
        var baseX = node.x;
        var baseY = node.y;
        var moved = false;
        function onMove(ev) {
          var point = self.screenToWorld(ev.clientX, ev.clientY);
          node.x = snapValue(baseX + (point.x - origin.x));
          node.y = snapValue(baseY + (point.y - origin.y));
          moved = true;
        }
        function onUp() {
          document.removeEventListener('mousemove', onMove);
          document.removeEventListener('mouseup', onUp);
          if (moved) {
            layoutCache[node.nodeCode] = { x: node.x, y: node.y };
            self.emitChange();
          }
        }
        document.addEventListener('mousemove', onMove);
        document.addEventListener('mouseup', onUp);
      },
      startLink: function (node, event) {
        if (event && event.button !== 0) { return; }
        this.selectNode(node);
        var self = this;
        var point = this.screenToWorld(event.clientX, event.clientY);
        this.linking = { fromUid: node.uid, toX: point.x, toY: point.y };
        function onMove(ev) {
          var movePoint = self.screenToWorld(ev.clientX, ev.clientY);
          if (self.linking) {
            self.linking.toX = movePoint.x;
            self.linking.toY = movePoint.y;
          }
        }
        function onUp(ev) {
          document.removeEventListener('mousemove', onMove);
          document.removeEventListener('mouseup', onUp);
          var dropPoint = self.screenToWorld(ev.clientX, ev.clientY);
          var target = self.nodeAtPoint(dropPoint.x, dropPoint.y);
          var fromUid = self.linking ? self.linking.fromUid : '';
          self.linking = null;
          if (target && target.uid !== fromUid) {
            self.createEdge(fromUid, target.uid);
          }
        }
        document.addEventListener('mousemove', onMove);
        document.addEventListener('mouseup', onUp);
      },
      nodeAtPoint: function (worldX, worldY) {
        for (var i = this.nodes.length - 1; i >= 0; i--) {
          var node = this.nodes[i];
          if (Math.abs(worldX - node.x) <= this.nodeWidth(node) / 2 && Math.abs(worldY - node.y) <= this.nodeHeight(node) / 2) {
            return node;
          }
        }
        return null;
      },
      createEdge: function (fromUid, toUid) {
        var model = { nodes: this.nodes, edges: this.edges };
        for (var i = 0; i < this.edges.length; i++) {
          if (this.edges[i].from === fromUid && this.edges[i].to === toUid) {
            this.$message.warning('这两个节点之间已存在连线');
            return;
          }
        }
        var edge = addEdge(model, fromUid, toUid, '');
        if (edge) { this.selectEdge(edge); }
      },
      /* ---- 节点/连线增删 ---- */
      addNodeAt: function (type, worldX, worldY) {
        var model = { nodes: this.nodes, edges: this.edges };
        var node = addNode(model, type, worldX, worldY);
        this.selectNode(node);
        return node;
      },
      addNodeCenter: function (type) {
        if (this.suppressClick) { return; }
        var stage = this.$refs.stage;
        var width = stage ? stage.getBoundingClientRect().width : 600;
        var height = stage ? stage.getBoundingClientRect().height : 400;
        var point = this.screenToWorld(width / 2, height / 2);
        this.addNodeAt(type, point.x, point.y);
      },
      startPaletteDrag: function (type, event) {
        var self = this;
        var startX = event.clientX;
        var startY = event.clientY;
        var moved = false;
        function onMove(ev) {
          if (!moved && (Math.abs(ev.clientX - startX) > 4 || Math.abs(ev.clientY - startY) > 4)) { moved = true; }
        }
        function onUp(ev) {
          document.removeEventListener('mousemove', onMove);
          document.removeEventListener('mouseup', onUp);
          if (!moved) { return; }
          self.suppressClick = true;
          window.setTimeout(function () { self.suppressClick = false; }, 0);
          if (!self.pointInsideStage(ev.clientX, ev.clientY)) { return; }
          var point = self.screenToWorld(ev.clientX, ev.clientY);
          self.addNodeAt(type, point.x, point.y);
        }
        document.addEventListener('mousemove', onMove);
        document.addEventListener('mouseup', onUp);
      },
      removeEdge: function (edge) {
        for (var i = this.edges.length - 1; i >= 0; i--) {
          if (this.edges[i].uid === edge.uid) { this.edges.splice(i, 1); }
        }
        if (this.selectedKind === 'edge' && this.selectedUid === edge.uid) { this.clearSelection(); }
      },
      removeSelected: function () {
        var target = this.selectedUid;
        var kind = this.selectedKind;
        if (!target || !kind) { return; }
        var i;
        if (kind === 'node') {
          for (i = this.nodes.length - 1; i >= 0; i--) {
            if (this.nodes[i].uid === target) { this.nodes.splice(i, 1); }
          }
          for (i = this.edges.length - 1; i >= 0; i--) {
            if (this.edges[i].from === target || this.edges[i].to === target) { this.edges.splice(i, 1); }
          }
        } else {
          for (i = this.edges.length - 1; i >= 0; i--) {
            if (this.edges[i].uid === target) { this.edges.splice(i, 1); }
          }
        }
        this.clearSelection();
      },
      removeExpression: function (index) {
        if (!this.selectedEdge) { return; }
        this.selectedEdge.expressions.splice(index, 1);
      },
      addExpression: function () {
        if (!this.selectedEdge) { return; }
        this.selectedEdge.expressions.push({ field: '', operator: 'EQ', valueText: '' });
      },
      onEdgeTypeChange: function (edge) {
        if (!edge) { return; }
        if (edge.edgeType === 'condition' && !edge.expressions.length) {
          edge.expressions.push({ field: '', operator: 'EQ', valueText: '' });
        }
        if (edge.edgeType === 'default') {
          var priority = Number(edge.priority);
          if (!isFinite(priority) || priority < 50) { edge.priority = 99; }
        }
        if (edge.edgeType === 'normal' && Number(edge.priority) === 99) { edge.priority = 1; }
        this.emitChange();
      },
      /* ---- 审批人规则值下拉：按规则类型懒加载数据源（可查、可选，接口失败降级手输） ---- */
      ruleTypeShortLabel: function (type) {
        var code = textOf(type).trim().toUpperCase();
        for (var i = 0; i < RULE_OPTIONS.length; i++) {
          if (RULE_OPTIONS[i].value === code) { return RULE_OPTIONS[i].label; }
        }
        return textOf(type);
      },
      ruleValueNoNeedText: function (node) {
        var type = node && node.approverRule ? textOf(node.approverRule.ruleType).trim().toUpperCase() : '';
        if (type === 'INITIATOR') { return '无需填写，运行时按发起人本人解析'; }
        if (!type) { return '未配置规则类型：请先选择规则类型，否则发布期会被后端 61008 拒绝'; }
        return '无需填写，运行时按发起人所在部门的直属主管解析';
      },
      /* 切换规则类型时提示该类型「该选什么」 */
      ruleValueAskText: function (type) {
        var code = textOf(type).trim().toUpperCase();
        if (code === 'USER') { return '请选择用户（可搜索，多选）'; }
        if (code === 'ROLE') { return '请选择角色（可多选）'; }
        if (code === 'LEADER_LEVEL') { return '请选择向上第几级主管（1-5 单选）'; }
        if (code === 'DEPT_MEMBER') { return '请选择部门（可多选，部门全员参与审批）'; }
        if (code === 'FORM_FIELD') { return '请选择或手输表单人员字段标识（如 owner）'; }
        if (code === 'SELF_SELECT') { return '请选择候选用户（可多选；留空表示全部用户可选）'; }
        return '';
      },
      userOptionLabel: function (item) {
        var data = item || {};
        var id = textOf(data.id).trim();
        var username = textOf(data.username).trim();
        var realName = textOf(data.realName).trim();
        var name = realName || username || id;
        return name + '（' + (username || id) + '）';
      },
      roleOptionLabel: function (item) {
        var data = item || {};
        var code = textOf(data.roleCode).trim();
        var roleName = textOf(data.roleName).trim();
        return (roleName || code) + '（' + code + '）';
      },
      indexUserOptions: function (list) {
        var options = [];
        for (var i = 0; i < list.length; i++) {
          var item = list[i] || {};
          var id = textOf(item.id).trim();
          if (!id) { continue; }
          var option = { value: id, label: this.userOptionLabel(item) };
          this.approverUserPool[id] = option;
          options.push(option);
        }
        this.ruleUserOptions = options;
      },
      indexRoleOptions: function (list) {
        var options = [];
        for (var i = 0; i < list.length; i++) {
          var item = list[i] || {};
          var code = textOf(item.roleCode).trim();
          if (!code) { continue; }
          var option = { value: code, label: this.roleOptionLabel(item) };
          this.approverRolePool[code] = option;
          options.push(option);
        }
        this.ruleRoleOptions = options;
      },
      deptOptionLabel: function (item) {
        var data = item || {};
        var id = textOf(data.id).trim();
        var name = textOf(data.deptName).trim() || id;
        return name + '（' + id + '）';
      },
      formFieldOptionLabel: function (field) {
        var data = field || {};
        var key = textOf(data.fieldKey).trim();
        var label = textOf(data.label).trim() || key;
        return label + '（' + key + '）';
      },
      indexDeptOptions: function (list) {
        var options = [];
        for (var i = 0; i < list.length; i++) {
          var item = list[i] || {};
          var id = textOf(item.id).trim();
          if (!id) { continue; }
          var option = { value: id, label: this.deptOptionLabel(item) };
          this.approverDeptPool[id] = option;
          options.push(option);
        }
        this.ruleDeptOptions = options;
      },
      indexFormFieldOptions: function (fields) {
        var options = [];
        for (var i = 0; i < fields.length; i++) {
          var field = fields[i] || {};
          var key = textOf(field.fieldKey).trim();
          if (!key) { continue; }
          var option = { value: key, label: this.formFieldOptionLabel(field) };
          this.approverFormFieldPool[key] = option;
          options.push(option);
        }
        this.ruleFormFieldOptions = options;
      },
      /* 只取表单 schema 里的人员控件（widget=user），其它控件不参与审批人解析 */
      extractFormFields: function (schema) {
        var fields = (schema && schema.fields) || [];
        var out = [];
        for (var i = 0; i < fields.length; i++) {
          var field = fields[i] || {};
          var key = textOf(field.fieldKey).trim();
          if (!key || field.hidden === true) { continue; }
          if (textOf(field.widget).trim() !== 'user') { continue; }
          out.push(field);
        }
        return out;
      },
      applyFormFieldSchema: function (schema, formName) {
        var fields = this.extractFormFields(schema);
        this.indexFormFieldOptions(fields);
        this.ruleFormFieldLoaded = true;
        this.ruleFormFieldFailed = false;
        var keys = [];
        for (var i = 0; i < fields.length; i++) { keys.push(textOf(fields[i].fieldKey).trim()); }
        var name = textOf(formName).trim() || '未命名表单';
        this.formFieldHint = keys.length
          ? '已读取表单「' + name + '」的人员字段：' + keys.join('、')
          : '表单「' + name + '」没有人员控件字段，可直接手输字段标识';
      },
      /* DEPT_MEMBER 值源：GET /depts/options（登录即可读，扁平数组 [{id, deptName, parentId}]） */
      loadRuleDeptOptions: function () {
        var self = this;
        var api = window.APP && window.APP.api;
        self.ruleDeptSeq += 1;
        var seq = self.ruleDeptSeq;
        if (!api || typeof api.deptOptions !== 'function') {
          self.ruleDeptFailed = true;
          self.ruleDeptLoading = false;
          self.ruleDeptLoaded = true;
          return;
        }
        self.ruleDeptLoading = true;
        var request;
        try {
          request = api.deptOptions();
        } catch (e) {
          self.ruleDeptFailed = true;
          self.ruleDeptLoading = false;
          self.ruleDeptLoaded = true;
          return;
        }
        Promise.resolve(request).then(function (list) {
          if (seq !== self.ruleDeptSeq) { return; }
          if (!isArrayLike(list)) { throw new Error('部门选项返回格式非数组'); }
          self.indexDeptOptions(list);
          self.ruleDeptLoaded = true;
          self.ruleDeptFailed = false;
        }).catch(function () {
          if (seq !== self.ruleDeptSeq) { return; }
          self.ruleDeptFailed = true;
        }).then(function () {
          if (seq !== self.ruleDeptSeq) { return; }
          self.ruleDeptLoading = false;
        });
      },
      /* FORM_FIELD 值源：优先 GET /flows/{flowCode}/form-schema（登录即可读，含绑定表单 schema 原文）；
       * 失败回退 GET /forms?keyword=<formCode> + GET /forms/{id}（管理员接口，需要 form:def:list）；
       * 两者都失败就只留手输（ruleValueAllowCreate 对 FORM 恒为 true）。 */
      loadRuleFormFieldOptions: function () {
        var self = this;
        var api = (window.APP && window.APP.api) || {};
        var parser = window.APP && window.APP.safeJsonParse;
        self.ruleFormFieldSeq += 1;
        var seq = self.ruleFormFieldSeq;
        var flowCode = textOf(self.flowCode).trim();
        var formCode = textOf(self.formCode).trim();
        self.ruleFormFieldLoading = true;
        self.ruleFormFieldFailed = false;
        function alive() { return seq === self.ruleFormFieldSeq; }
        function parseSchema(text) {
          if (typeof parser !== 'function') { return null; }
          var parsed = parser(textOf(text));
          return (parsed && parsed.ok) ? parsed.value : null;
        }
        function fromFlow() {
          if (!flowCode || typeof api.flowFormSchema !== 'function') {
            return Promise.reject(new Error('缺少流程编码'));
          }
          return Promise.resolve(api.flowFormSchema(flowCode)).then(function (data) {
            var schema = parseSchema(data && data.formSchema);
            if (!schema) { throw new Error('流程绑定表单 schema 解析失败'); }
            return { schema: schema, formName: textOf(data && (data.formName || data.formCode)) };
          });
        }
        function fromForms() {
          if (typeof api.formList !== 'function' || typeof api.formDetail !== 'function') {
            return Promise.reject(new Error('缺少表单接口'));
          }
          return Promise.resolve(api.formList({ keyword: formCode, pageNum: 1, pageSize: 20 })).then(function (page) {
            var rows = (page && page.list) ? page.list : (isArrayLike(page) ? page : []);
            var target = null;
            for (var i = 0; i < rows.length; i++) {
              var row = rows[i] || {};
              if (formCode && textOf(row.formCode).trim() === formCode) { target = row; break; }
            }
            if (!target) { throw new Error('未找到表单 ' + (formCode || flowCode)); }
            return Promise.resolve(api.formDetail(target.id)).then(function (detail) {
              var schema = parseSchema(detail && detail.schemaJson);
              if (!schema) { throw new Error('表单 schema 解析失败'); }
              return { schema: schema, formName: textOf(detail && (detail.formName || target.formName)) };
            });
          });
        }
        fromFlow().catch(fromForms).then(function (result) {
          if (!alive()) { return; }
          self.applyFormFieldSchema(result.schema, result.formName);
          self.ruleFormFieldLoading = false;
        }).catch(function () {
          if (!alive()) { return; }
          self.ruleFormFieldFailed = true;
          self.ruleFormFieldLoading = false;
          self.formFieldHint = '';
        });
      },
      loadRuleUserOptions: function (keyword) {
        var self = this;
        var api = window.APP && window.APP.api;
        var text = textOf(keyword).trim();
        self.ruleUserSeq += 1;
        var seq = self.ruleUserSeq;
        if (!api || typeof api.userOptions !== 'function') {
          self.ruleUserFailed = true;
          self.ruleUserLoading = false;
          return;
        }
        self.ruleUserLoading = true;
        var request;
        try {
          request = api.userOptions({ keyword: text, limit: 100 });
        } catch (e) {
          self.ruleUserFailed = true;
          self.ruleUserLoading = false;
          return;
        }
        Promise.resolve(request).then(function (list) {
          if (seq !== self.ruleUserSeq) { return; }
          if (!isArrayLike(list)) { throw new Error('用户选项返回格式非数组'); }
          self.indexUserOptions(list);
          self.ruleUserLoaded = true;
          self.ruleUserFailed = false;
        }).catch(function () {
          if (seq !== self.ruleUserSeq) { return; }
          self.ruleUserFailed = true;
        }).then(function () {
          if (seq !== self.ruleUserSeq) { return; }
          self.ruleUserLoading = false;
        });
      },
      loadRuleRoleOptions: function () {
        var self = this;
        var api = window.APP && window.APP.api;
        self.ruleRoleSeq += 1;
        var seq = self.ruleRoleSeq;
        if (!api || typeof api.roleOptions !== 'function') {
          self.ruleRoleFailed = true;
          self.ruleRoleLoading = false;
          return;
        }
        self.ruleRoleLoading = true;
        var request;
        try {
          request = api.roleOptions();
        } catch (e) {
          self.ruleRoleFailed = true;
          self.ruleRoleLoading = false;
          return;
        }
        Promise.resolve(request).then(function (list) {
          if (seq !== self.ruleRoleSeq) { return; }
          if (!isArrayLike(list)) { throw new Error('角色选项返回格式非数组'); }
          self.indexRoleOptions(list);
          self.ruleRoleLoaded = true;
          self.ruleRoleFailed = false;
        }).catch(function () {
          if (seq !== self.ruleRoleSeq) { return; }
          self.ruleRoleFailed = true;
        }).then(function () {
          if (seq !== self.ruleRoleSeq) { return; }
          self.ruleRoleLoading = false;
        });
      },
      ensureRuleOptions: function (force) {
        var source = this.ruleValueSource;
        if (source === 'USER' || source === 'SELF') {
          if (force || (!this.ruleUserLoaded && !this.ruleUserFailed)) { this.loadRuleUserOptions(''); }
        } else if (source === 'ROLE') {
          if (force || (!this.ruleRoleLoaded && !this.ruleRoleFailed)) { this.loadRuleRoleOptions(); }
        } else if (source === 'DEPT') {
          if (force || (!this.ruleDeptLoaded && !this.ruleDeptFailed)) { this.loadRuleDeptOptions(); }
        } else if (source === 'FORM') {
          if (force || (!this.ruleFormFieldLoaded && !this.ruleFormFieldFailed)) { this.loadRuleFormFieldOptions(); }
        }
      },
      retryRuleOptions: function () { this.ensureRuleOptions(true); },
      /* 流程 / 绑定表单切换后清掉 FORM_FIELD 的旧字段列表，必要时重新拉取 */
      resetFormFieldOptions: function () {
        this.ruleFormFieldLoaded = false;
        this.ruleFormFieldFailed = false;
        this.formFieldHint = '';
        if (this.ruleValueSource === 'FORM') { this.ensureRuleOptions(false); }
      },
      cancelRuleSearch: function () {
        if (this.ruleSearchTimer) {
          window.clearTimeout(this.ruleSearchTimer);
          this.ruleSearchTimer = null;
        }
      },
      onRuleValueSearch: function (keyword) {
        var self = this;
        var source = this.ruleValueSource;
        if ((source !== 'USER' && source !== 'SELF') || this.ruleValueFallback) { return; }
        this.cancelRuleSearch();
        this.ruleSearchTimer = window.setTimeout(function () {
          self.ruleSearchTimer = null;
          self.loadRuleUserOptions(keyword);
        }, 300);
      },
      onRuleValuesChange: function (values) {
        this.ruleTypeHint = '';
        var source = this.ruleValueSource;
        var target = null;
        if (source === 'USER' || source === 'SELF') { target = this.approverUserPool; }
        else if (source === 'ROLE') { target = this.approverRolePool; }
        else if (source === 'DEPT') { target = this.approverDeptPool; }
        else if (source === 'FORM') { target = this.approverFormFieldPool; }
        if (!target) { return; }
        /* 单选控件 @change 传字符串，多选传数组，这里统一成字符串数组 */
        var list = isArrayLike(values) ? values : (textOf(values).trim() ? [textOf(values).trim()] : []);
        var hits = this.ruleValueOptions;
        for (var i = 0; i < list.length; i++) {
          var value = textOf(list[i]).trim();
          if (!value || target[value]) { continue; }
          for (var j = 0; j < hits.length; j++) {
            if (textOf(hits[j].value) === value) {
              target[value] = hits[j];
              break;
            }
          }
        }
      },
      onSelectedNodeChange: function (node) {
        this.cancelRuleSearch();
        this.ruleTypeHint = '';
        /* 审批节点与抄送节点共用规则值下拉的数据源装载 */
        if (!node || !this.isRuleNode(node) || !node.approverRule) { return; }
        this.ensureRuleOptions(false);
      },
      onRuleTypeChange: function (node) {
        if (!node || !node.approverRule) { return; }
        var type = textOf(node.approverRule.ruleType).trim().toUpperCase();
        var hadValue = textOf(node.approverRule.valuesText).trim() !== '';
        /* 切换类型一律清空上一类型的规则值，避免 USER 的 id 残留到 ROLE 的 roleCode / 部门 id / 字段标识 */
        node.approverRule.valuesText = '';
        this.cancelRuleSearch();
        if (typeof VALUE_SOURCES[type] === 'string') {
          var ask = this.ruleValueAskText(type);
          this.ruleTypeHint = hadValue
            ? '已切换为「' + this.ruleTypeShortLabel(type) + '」：上一类型规则值已清空，' + ask
            : '已切换为「' + this.ruleTypeShortLabel(type) + '」：' + ask;
        } else {
          this.ruleTypeHint = hadValue
            ? '已切换为「' + this.ruleTypeShortLabel(type) + '」：规则值已清空，该类型无需填写'
            : '已切换为「' + this.ruleTypeShortLabel(type) + '」：该类型无需填写规则值';
        }
        this.ensureRuleOptions(false);
      },
      onKeyDown: function (event) {
        var target = event.target;
        if (target && (target.tagName === 'INPUT' || target.tagName === 'TEXTAREA' || target.tagName === 'SELECT' || target.isContentEditable)) { return; }
        if (!this.$el || !this.$el.contains(target)) { return; }
        if (event.key === 'Escape') {
          if (this.linking) { this.linking = null; event.preventDefault(); }
          return;
        }
        if (event.key === 'Delete' || event.key === 'Backspace') {
          if (this.selectedKind) {
            event.preventDefault();
            this.removeSelected();
          }
        }
      },
      /* ---- 数据同步 ---- */
      scheduleEmit: function () {
        var self = this;
        if (self.silent) { return; }
        self.$nextTick(function () {
          if (self.silent) { return; }
          self.emitChange();
        });
      },
      emitChange: function () {
        var json = JSON.stringify(this.getJson(), null, 2);
        this.lastEmitted = json;
        this.$emit('input', json);
      },
      getJson: function () {
        var code = textOf(this.flowCode).trim();
        return toDsl({ nodes: this.nodes, edges: this.edges, flowCode: '' }, code);
      },
      setJson: function (text, silent) {
        var self = this;
        var parsed = fromDsl(text, self.flowCode);
        self.silent = true;
        if (parsed.error) {
          self.loadError = parsed.error;
          self.nodes = [];
          self.edges = [];
          self.clearSelection();
        } else {
          self.loadError = '';
          if (parsed.empty) {
            var startNode = newNode('start', 110, 130);
            startNode.nodeCode = 'n_start';
            parsed.model.nodes.push(startNode);
          }
          self.nodes = parsed.model.nodes;
          self.edges = parsed.model.edges;
          self.clearSelection();
          self.issues = [];
          self.issueNodeUids = [];
          self.issueEdgeUids = [];
          if (parsed.warnings && parsed.warnings.length) {
            var warns = [];
            for (var i = 0; i < parsed.warnings.length; i++) {
              warns.push({ level: 'warn', text: '! ' + parsed.warnings[i] });
            }
            self.issues = warns;
          }
        }
        self.$nextTick(function () { self.silent = false; });
      },
      /* ---- 校验 ---- */
      validate: function () {
        var result = validateModel({ nodes: this.nodes, edges: this.edges });
        var flat = [];
        var nodeUids = [];
        var edgeUids = [];
        var i;
        var j;
        for (i = 0; i < result.errors.length; i++) {
          flat.push({ level: 'error', text: '× ' + result.errors[i].text });
          for (j = 0; j < result.errors[i].nodeUids.length; j++) {
            if (nodeUids.indexOf(result.errors[i].nodeUids[j]) < 0) { nodeUids.push(result.errors[i].nodeUids[j]); }
          }
          for (j = 0; j < result.errors[i].edgeUids.length; j++) {
            if (edgeUids.indexOf(result.errors[i].edgeUids[j]) < 0) { edgeUids.push(result.errors[i].edgeUids[j]); }
          }
        }
        for (i = 0; i < result.warnings.length; i++) {
          flat.push({ level: 'warn', text: '! ' + result.warnings[i].text });
        }
        this.issues = flat;
        this.issueNodeUids = nodeUids;
        this.issueEdgeUids = edgeUids;
        return result;
      },
      runCheck: function () {
        var result = this.validate();
        if (result.errors.length) {
          this.$message.error('前端校验未通过：' + result.errors[0].text);
        } else {
          this.$message.success('前端基本校验通过，问题节点已高亮' + (result.warnings.length ? '（' + result.warnings.length + ' 项提示）' : ''));
        }
      },
      loadSample: function () {
        var sample = sampleModel(textOf(this.flowCode).trim() || 'leave_flow');
        this.silent = true;
        this.nodes = sample.nodes;
        this.edges = sample.edges;
        rememberPositions(sample);
        this.clearSelection();
        this.issues = [];
        this.issueNodeUids = [];
        this.issueEdgeUids = [];
        this.loadError = '';
        var self = this;
        this.$nextTick(function () {
          self.silent = false;
          self.emitChange();
          self.$message.success('已载入示例：开始 → 主管审批 → 条件(天数>=3) → 人事审批 → 抄送王芳(1004) → 结束 / 直接结束');
        });
      }
    },
    template: HTML
  };

  A.FlowDesigner = {
    html: HTML,
    NODE_META: NODE_META,
    NODE_TYPES: NODE_TYPES,
    EDGE_TYPES: EDGE_TYPES,
    RULE_OPTIONS: RULE_OPTIONS,
    LEADER_LEVEL_OPTIONS: LEADER_LEVEL_OPTIONS,
    VALUE_SOURCES: VALUE_SOURCES,
    MULTI_VALUE_SOURCES: MULTI_VALUE_SOURCES,
    nodeToDsl: nodeToDsl,
    edgeToDsl: edgeToDsl,
    toDsl: toDsl,
    fromDsl: fromDsl,
    validate: validateModel,
    sample: sampleModel,
    newNode: newNode,
    addNode: addNode,
    addEdge: addEdge
  };

  if (window.Vue && window.Vue.component) {
    window.Vue.component('flow-designer', options);
    A.flowDesignerOptions = options;
  }
})(window.APP);
