#!/usr/bin/env node
/**
 * 审批中心并发基线压测脚本（离线环境，纯 Node http，无第三方依赖）
 *
 * 用法：
 *   node scripts/loadtest.js --phase=probe           # 冒烟：登录/发起/查询/审批 各 1 次，打印原始返回
 *   node scripts/loadtest.js --phase=write           # 写场景：POST /api/v1/instances，并发 10 / 50
 *   node scripts/loadtest.js --phase=read            # 读场景：GET /tasks/todo + /instances/mine，并发 10/50/100/200
 *   node scripts/loadtest.js --phase=approve         # 并发审批同一 taskId：10 并发
 *   node scripts/loadtest.js --phase=all             # write -> read -> approve（读场景跑在已写入的数据集上）
 *
 * 选项（也可用同名环境变量）：--base=http://127.0.0.1:8080 --durationMs=30000 --maxRequests=2000
 * 每个梯度：30 秒或 2000 请求，先到者停。
 *
 * 账号：发起人 wang.fang(1004, 技术部, 上级 1002 zhang.lei)；审批人 zhang.lei(1002, 技术部负责人)。
 * 流程 leave_flow / 表单 leave_form；days>=3 时 n_leader -> n_hr，否则 n_leader -> n_end。
 */
'use strict';

const http = require('http');
const fs = require('fs');
const path = require('path');

const argMap = {};
for (const a of process.argv.slice(2)) {
  const m = a.match(/^--([^=]+)=(.*)$/);
  if (m) argMap[m[1]] = m[2]; else if (/^--/.test(a)) argMap[a.slice(2)] = 'true';
}
const BASE = argMap.base || process.env.AC_BASE || 'http://127.0.0.1:8080';
const HOST = BASE.replace(/^http:\/\/([^:/]+).*/, '$1');
const PORT = Number((BASE.match(/:([0-9]+)/) || [0, '8080'])[1]);
const DURATION_MS = Number(argMap.durationMs || process.env.LT_DURATION_MS || 30000);
const MAX_REQ = Number(argMap.maxRequests || process.env.LT_MAX_REQUESTS || 2000);
const RUN_ID = (argMap.runId || new Date().toISOString().replace(/[-:TZ.]/g, '').slice(0, 14));
const OUT_DIR = argMap.outDir || 'team/2026-12-14-101700';
const OUT_FILE = path.join(OUT_DIR, 'loadtest-raw.json');

const agent = new http.Agent({ keepAlive: true, maxSockets: 512 });

/* ---------------------------------------------------------------- http 客户端 */

function request(method, urlPath, opts) {
  opts = opts || {};
  return new Promise((resolve) => {
    const payload = opts.body === undefined ? null : Buffer.from(JSON.stringify(opts.body));
    const headers = { Accept: 'application/json' };
    if (payload) {
      headers['Content-Type'] = 'application/json; charset=utf-8';
      headers['Content-Length'] = payload.length;
    }
    if (opts.token) headers['Authorization'] = 'Bearer ' + opts.token;
    const t0 = process.hrtime.bigint();
    const req = http.request({ hostname: HOST, port: PORT, path: urlPath, method, headers, agent }, (res) => {
      let data = '';
      res.setEncoding('utf8');
      res.on('data', (c) => { data += c; });
      res.on('end', () => {
        const latencyMs = Number(process.hrtime.bigint() - t0) / 1e6;
        let json = null;
        try { json = JSON.parse(data); } catch (e) { /* 非 JSON */ }
        resolve({ status: res.statusCode, code: json ? json.code : null, msg: json ? json.msg : null, json, latencyMs });
      });
    });
    req.on('error', (e) => {
      const latencyMs = Number(process.hrtime.bigint() - t0) / 1e6;
      resolve({ status: 0, code: null, msg: null, error: e.code || e.message, latencyMs });
    });
    req.setTimeout(opts.timeoutMs || 15000, () => req.destroy(new Error('socket-timeout')));
    if (payload) req.write(payload);
    req.end();
  });
}

const api = {
  login: (u, p) => request('POST', '/api/v1/auth/login', { body: { username: u, password: p } }),
  mine: (token, pageNum, pageSize) => request('GET', '/api/v1/instances/mine?pageNum=' + pageNum + '&pageSize=' + (pageSize || 10), { token }),
  todo: (token, pageNum, pageSize, keyword) => request('GET', '/api/v1/tasks/todo?pageNum=' + (pageNum || 1) + '&pageSize=' + (pageSize || 10) + (keyword ? '&keyword=' + encodeURIComponent(keyword) : ''), { token }),
  submit: (token, title, days, reason) => request('POST', '/api/v1/instances', {
    token,
    body: {
      flowCode: 'leave_flow',
      title,
      formData: { leaveType: 'personal', startDate: '2026-12-14', endDate: '2026-12-14', days, reason }
    }
  }),
  approve: (token, taskId, opinion) => request('POST', '/api/v1/tasks/' + taskId + '/approve', { token, body: { opinion: opinion || '同意' } }),
  detail: (token, id) => request('GET', '/api/v1/instances/' + id, { token })
};

/* ---------------------------------------------------------------- 统计工具 */

function pct(sorted, p) {
  if (!sorted.length) return 0;
  const idx = Math.min(sorted.length - 1, Math.max(0, Math.ceil(p / 100 * sorted.length) - 1));
  return sorted[idx];
}

function summarize(label, samples, elapsedSec, extra) {
  const lats = samples.map((s) => s.latencyMs).sort((a, b) => a - b);
  const total = samples.length;
  const ok = samples.filter((s) => s.code === 0 && s.status === 200).length;
  const bad = total - ok;
  const errCodes = {};
  for (const s of samples) {
    if (!(s.code === 0 && s.status === 200)) {
      const k = s.error ? ('ERR:' + s.error) : ('code:' + s.code + '/http:' + s.status);
      errCodes[k] = (errCodes[k] || 0) + 1;
    }
  }
  const avg = lats.length ? lats.reduce((a, b) => a + b, 0) / lats.length : 0;
  return Object.assign({
    label,
    requests: total,
    ok,
    failed: bad,
    errorRate: total ? +(bad / total * 100).toFixed(2) : 0,
    errorCodes: errCodes,
    durationSec: +elapsedSec.toFixed(2),
    qps: elapsedSec > 0 ? +(total / elapsedSec).toFixed(1) : 0,
    avgMs: +avg.toFixed(1),
    p50Ms: +pct(lats, 50).toFixed(1),
    p95Ms: +pct(lats, 95).toFixed(1),
    p99Ms: +pct(lats, 99).toFixed(1),
    maxMs: lats.length ? +lats[lats.length - 1].toFixed(1) : 0,
    minMs: lats.length ? +lats[0].toFixed(1) : 0
  }, extra || {});
}

function line(r) {
  return '| ' + [
    r.label, r.concurrency, r.requests, r.qps, r.avgMs, r.p50Ms, r.p95Ms, r.p99Ms,
    r.errorRate + '%' + (r.failed ? ' (' + JSON.stringify(r.errorCodes) + ')' : '')
  ].join(' | ') + ' |';
}

function header() {
  return '| 场景 / 梯度 | 并发 | 完成请求 | QPS | 平均(ms) | P50(ms) | P95(ms) | P99(ms) | 错误率 |\n' +
    '| --- | --- | --- | --- | --- | --- | --- | --- | --- |';
}

/* ---------------------------------------------------------------- 并发执行器 */

async function drive(label, concurrency, make, opts) {
  opts = opts || {};
  const durationMs = opts.durationMs || DURATION_MS;
  const maxReq = opts.maxRequests || MAX_REQ;
  const samples = [];
  let issued = 0;
  // 预热（不计入统计）
  for (let i = 0; i < (opts.warmup === undefined ? 10 : opts.warmup); i++) {
    try { await make(-1 - i); } catch (e) { /* ignore */ }
  }
  const deadline = Date.now() + durationMs;
  const started = Date.now();
  const workers = [];
  for (let w = 0; w < concurrency; w++) {
    workers.push((async () => {
      for (;;) {
        if (Date.now() >= deadline) return;
        const seq = issued++;
        if (seq >= maxReq) return;
        const r = await make(seq);
        samples.push(r);
      }
    })());
  }
  await Promise.all(workers);
  const elapsed = (Date.now() - started) / 1000;
  const res = summarize(label, samples, elapsed, Object.assign({ concurrency }, opts.extra || {}));
  console.log(line(res));
  return res;
}

/* ---------------------------------------------------------------- 场景实现 */

let tokens = {};

async function doLogin() {
  const sub = await api.login('wang.fang', 'Test@123');
  const app = await api.login('zhang.lei', 'Test@123');
  if (!sub.json || sub.json.code !== 0) throw new Error('wang.fang 登录失败：' + JSON.stringify(sub.json));
  if (!app.json || app.json.code !== 0) throw new Error('zhang.lei 登录失败：' + JSON.stringify(app.json));
  tokens.submitter = sub.json.data.token;
  tokens.approver = app.json.data.token;
  return {
    submitter: sub.json.data.userId + '/' + sub.json.data.username,
    approver: app.json.data.userId + '/' + app.json.data.username,
    tokenType: sub.json.data.tokenType,
    expiresIn: sub.json.data.expiresIn
  };
}

async function countMine(token) {
  const r = await api.mine(token, 1, 1);
  return r.json && r.json.code === 0 ? r.json.data.total : null;
}

async function countTodo(token, userId) {
  const r = await api.todo(token, 1, 1);
  return r.json && r.json.code === 0 ? r.json.data.total : null;
}

async function phaseProbe() {
  const logins = await doLogin();
  const s = await api.submit(tokens.submitter, 'LT-PROBE-' + RUN_ID, 1, 'probe');
  console.log('LOGIN  :', JSON.stringify(logins));
  console.log('SUBMIT :', JSON.stringify(s.json));
  if (!s.json || s.json.code !== 0) throw new Error('submit 失败，probe 终止');
  const instId = s.json.data.instanceId;
  const todo = await api.todo(tokens.approver, 1, 50, s.json.data.instanceNo);
  console.log('TODO   : total=' + (todo.json && todo.json.data ? todo.json.data.total : '?') + ' list=' + JSON.stringify((todo.json && todo.json.data ? todo.json.data.list : []).slice(0, 2)));
  const taskId = todo.json && todo.json.data && todo.json.data.list.length ? todo.json.data.list[0].taskId : null;
  const one = await api.approve(tokens.approver, taskId, 'probe-approve');
  console.log('APPROVE:', JSON.stringify(one.json));
  const det = await api.detail(tokens.submitter, instId);
  console.log('DETAIL :', JSON.stringify(det.json && det.json.data ? { instance: det.json.data.instance, records: det.json.data.records, currentTasks: det.json.data.currentTasks } : det.json));
  return { instId, taskId, taskIds: todo.json && todo.json.data ? todo.json.data.list.map(x => x.taskId) : [] };
}

async function phaseWrite() {
  const before = await countMine(tokens.submitter);
  const rows = [];
  const results = [];
  let seq = 0;
  for (const c of [10, 50]) {
    const prefix = 'LT-' + RUN_ID + '-w' + c + '-';
    const metas = [];
    const beforePhase = await countMine(tokens.submitter);
    // 写场景关闭预热：预热请求同样会落库，会让“实例数 vs 成功请求数”的对账失准
    const r = await drive('写:POST /api/v1/instances (title 唯一)', c, async () => {
      const n = seq++;
      const s = await api.submit(tokens.submitter, prefix + n, 1, 'loadtest ' + RUN_ID);
      if (s.code === 0 && s.json && s.json.data) {
        const d = s.json.data;
        metas.push({ id: d.instanceId, no: d.instanceNo, title: prefix + n });
      }
      return s;
    }, { warmup: 0 });
    const distinctNo = new Set(metas.map((x) => x.no)).size;
    const distinctTitle = new Set(metas.map((x) => x.title)).size;
    const after = await countMine(tokens.submitter);
    const consistency = {
      phase: r.label,
      concurrency: c,
      successResponses: r.ok,
      createdRows: metas.length,
      instanceRowsBeforePhase: beforePhase,
      instanceRowsAfterPhase: after,
      deltaRows: after !== null && beforePhase !== null ? after - beforePhase : null,
      deltaEqualsCreated: after !== null && beforePhase !== null ? (after - beforePhase) === metas.length : null,
      distinctInstanceNo: distinctNo,
      distinctTitle,
      duplicateInstanceNo: metas.length - distinctNo,
      duplicateTitle: metas.length - distinctTitle,
      todoTotalAfter: await countTodo(tokens.approver)
    };
    console.log('  一致性[' + c + ']: ' + JSON.stringify(consistency));
    rows.push(r);
    results.push({ write: r, consistency, metas: metas.slice(0, 5), createdRows: metas.length });
  }
  const finalTotal = await countMine(tokens.submitter);
  const sumCreated = results.reduce((a, x) => a + x.createdRows, 0);
  const totalCheck = {
    instanceRowsBefore: before,
    instanceRowsFinal: finalTotal,
    totalCreated: sumCreated,
    deltaEqualsTotalCreated: finalTotal !== null && before !== null ? (finalTotal - before) === sumCreated : null
  };
  console.log('  写总量对账: ' + JSON.stringify(totalCheck));
  return { rows, results, instancesBefore: before, totalCheck };
}

async function phaseRead() {
  const rows = [];
  const counts = {
    mineTotal: await countMine(tokens.submitter),
    todoTotal: await countTodo(tokens.approver)
  };
  const endpoints = [
    { name: 'GET /api/v1/tasks/todo', token: tokens.approver, call: () => api.todo(tokens.approver, 1, 10) },
    { name: 'GET /api/v1/instances/mine', token: tokens.submitter, call: () => api.mine(tokens.submitter, 1, 10) }
  ];
  for (const c of [10, 50, 100, 200]) {
    for (const ep of endpoints) {
      const r = await drive('读:' + ep.name, c, ep.call);
      rows.push(r);
    }
  }
  return { rows, counts };
}

async function phaseApprove() {
  // 1) 构造 1 条待办：days=3 走 n_leader -> n_hr，便于验证"只前进一步"
  const seedPrefix = 'LT-APPROVE-' + RUN_ID;
  const s = await api.submit(tokens.submitter, seedPrefix, 3, 'approve-concurrency ' + RUN_ID);
  if (!s.json || s.json.code !== 0) throw new Error('approve 场景造数失败：' + JSON.stringify(s.json));
  const instId = s.json.data.instanceId;
  const instNo = s.json.data.instanceNo;
  const todo = await api.todo(tokens.approver, 1, 50, instNo);
  const list = (todo.json && todo.json.data && todo.json.data.list) || [];
  const hit = list.filter((x) => String(x.instanceNo) === String(instNo));
  if (hit.length !== 1) throw new Error('待办定位失败：期望 1 条，实际 ' + hit.length + '，todo=' + JSON.stringify(list));
  const taskId = hit[0].taskId;
  const before = await api.detail(tokens.submitter, instId);
  const beforeData = before.json.data;

  // 2) 10 个并发请求同时打同一 taskId
  const N = 10;
  const gate = new Promise((resolve) => setTimeout(resolve, 50));
  const reqs = [];
  for (let i = 0; i < N; i++) {
    reqs.push(gate.then(() => api.approve(tokens.approver, taskId, 'concurrent-approve-' + i)));
  }
  const [res] = await Promise.all([Promise.all(reqs)]);
  const codes = res.map((x) => (x.error ? 'ERR:' + x.error : x.code));
  const okCount = codes.filter((c) => c === 0).length;
  const handledCount = codes.filter((c) => c === 61004).length;

  // 3) 校验实例只前进一步
  const after = await api.detail(tokens.submitter, instId);
  const ad = after.json.data;
  const records = ad.records || [];
  const approveRecordsAtLeader = records.filter((r) => r.nodeCode === 'n_leader' && (r.action === 'APPROVE' || r.action === 'approve')).length;
  const taskIds = new Set(records.filter((r) => r.nodeCode === 'n_leader' && (r.action === 'APPROVE' || r.action === 'approve')).map((r) => String(r.taskId)));
  const verdict = {
    seed: { instanceId: instId, instanceNo: instNo, taskId },
    concurrency: N,
    responseCodes: codes,
    successCount: okCount,
    handled61004Count: handledCount,
    otherCount: N - okCount - handledCount,
    passOnlyOneSuccess: okCount === 1,
    passRest61004: handledCount === N - 1,
    before: { status: beforeData.instance.status, currentNode: beforeData.instance.currentNodeCode, records: (beforeData.records || []).length, currentTasks: (beforeData.currentTasks || []).length },
    after: { status: ad.instance.status, currentNode: ad.instance.currentNodeCode, currentNodeName: ad.instance.currentNodeName, records: records.length, currentTasks: (ad.currentTasks || []).length },
    approveRecordsAtLeader,
    distinctTaskIdsInLeaderApprove: taskIds.size,
    recordDelta: records.length - (beforeData.records || []).length,
    advancedExactlyOneNode: beforeData.instance.currentNodeCode === 'n_leader' && ad.instance.currentNodeCode === 'n_hr',
    passNoDuplicateTrace: approveRecordsAtLeader === 1,
    passSinglePendingTask: (ad.currentTasks || []).length === 1,
    currentTasks: (ad.currentTasks || []).map((t) => ({ taskId: t.taskId, nodeCode: t.nodeCode, assigneeId: t.assigneeId })),
    recordsAll: records.map((r) => ({ nodeCode: r.nodeCode, action: r.action, taskId: r.taskId, operatorName: r.operatorName }))
  };
  verdict.pass = verdict.passOnlyOneSuccess && verdict.passRest61004 && verdict.advancedExactlyOneNode && verdict.passNoDuplicateTrace && verdict.passSinglePendingTask;
  console.log('APPROVE 并发结论: ' + JSON.stringify(verdict));
  return verdict;
}

/* ---------------------------------------------------------------- main */

/** 串行单用户延迟探针：写库膨胀后单请求到底多慢（并发 = 1）。 */
async function phaseDegrade() {
  const N = Number(argMap.degradeN || 30);
  const rows = [];
  const probes = [
    { name: 'seq:GET /api/v1/instances/mine', call: () => api.mine(tokens.submitter, 1, 10) },
    { name: 'seq:GET /api/v1/tasks/todo', call: () => api.todo(tokens.approver, 1, 10) }
  ];
  for (const p of probes) {
    const samples = [];
    for (let i = 0; i < N; i++) {
      const s = await p.call();
      samples.push(s);
      if (!(s.code === 0 && s.status === 200)) console.log('  探针失败样本: ' + JSON.stringify({ code: s.code, status: s.status, error: s.error, latencyMs: Math.round(s.latencyMs) }));
    }
    const total = samples.reduce((a, s) => a + s.latencyMs, 0) / 1000;
    const r = summarize(p.name, samples, total, { concurrency: 1 });
    console.log(line(r));
    rows.push(r);
  }
  return rows;
}

async function main() {
  const phase = argMap.phase || 'all';
  const phases = phase === 'all' ? ['write', 'read', 'approve'] : phase.split(',').map((x) => x.trim()).filter(Boolean);
  const out = { runId: RUN_ID, base: BASE, durationMs: DURATION_MS, maxRequests: MAX_REQ, phase, startedAt: new Date().toISOString(), jdk: '1.8.0_503', app: 'approval-center-1.0.0.jar', db: 'H2 1.4.195 file ./data/approval', host: 'single node' };

  console.log('== 审批中心压测 runId=' + RUN_ID + ' base=' + BASE + ' 30s/' + MAX_REQ + ' req per gradient ==');
  out.login = await doLogin();
  console.log('登录完成: ' + JSON.stringify(out.login));

  for (const ph of phases) {
    if (ph === 'probe') { console.log('--- PROBE ---'); out.probe = await phaseProbe(); }
    if (ph === 'approve') {
      console.log('--- APPROVE 并发同一任务 ---');
      out.approve = await phaseApprove();
    }
    if (ph === 'read') {
      console.log('--- READ ---'); console.log(header());
      const r = await phaseRead();
      out.read = r.rows; out.readDataset = r.counts;
    }
    if (ph === 'write') {
      console.log('--- WRITE ---'); console.log(header());
      const w = await phaseWrite();
      out.write = w.rows; out.writeConsistency = w.results.map((x) => x.consistency); out.writeTotalCheck = w.totalCheck;
    }
    if (ph === 'degrade') {
      console.log('--- DEGRADE 串行单请求探针 ---');
      out.degrade = await phaseDegrade();
    }
  }
  out.finishedAt = new Date().toISOString();

  try {
    fs.mkdirSync(OUT_DIR, { recursive: true });
    let prev = {};
    if (fs.existsSync(OUT_FILE)) { try { prev = JSON.parse(fs.readFileSync(OUT_FILE, 'utf8')); } catch (e) { prev = {}; } }
    prev[RUN_ID + '-' + phase] = out;
    fs.writeFileSync(OUT_FILE, JSON.stringify(prev, null, 2));
    console.log('原始结果已写入 ' + OUT_FILE + ' (' + (RUN_ID + '-' + phase) + ')');
  } catch (e) {
    console.error('写结果文件失败: ' + e.message);
  }
}

main().then(() => process.exit(0)).catch((e) => { console.error('FAILED: ' + e.stack); process.exit(1); });
