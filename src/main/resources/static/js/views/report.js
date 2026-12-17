/* 审批中心 · 统计报表 #/report
 * 接口契约（后端并行实现，前端契约逐字对应 js/api.js 中 reportOverview/reportTrend/reportByFlow/
 * reportByDept/reportByUser/reportNodeCost 六个方法，参数 startDate/endDate = yyyy-MM-dd）：
 *   1 GET /api/v1/reports/overview                   今日概览（无参数）
 *   2 GET /api/v1/reports/trend?startDate&endDate    按天趋势
 *   3 GET /api/v1/reports/by-flow?startDate&endDate  流程维度
 *   4 GET /api/v1/reports/by-dept?startDate&endDate  部门维度
 *   5 GET /api/v1/reports/by-user?startDate&endDate  用户维度（需要 system:user:list；普通员工 40300）
 *   6 GET /api/v1/reports/node-cost?startDate&endDate 节点耗时（卡点）
 *
 * 图表说明：vendor 目录没有 ECharts（离线环境，禁止安装任何图表库），趋势图用原生 SVG 手绘：
 *   - 双柱：发起（蓝）/ 完成（绿），左轴为数量，刻度由数据量级推算；
 *   - 折线：平均耗时，右轴为时长，刻度按 1s/5s/15s/30s/1m/… 自适应；
 *   - 数值提示：区间 <= 14 天时柱顶直接标数值；任意区间都可用 <title> 原生提示 + 图表上方悬停明细条。
 *
 * 权限口径：路由只要求登录（见 js/app.js）。菜单可见性用 report:view（ADMIN 的 perms=["*"] 由
 * layout.js hasPerm 特判放行）。普通员工直连 #/report 仍可看概览/趋势/流程/部门/节点报表；
 * 人员维度 by-user 需要 system:user:list，页面按权限码预判 + 40300 兜底降级为「仅管理员可见」灰条，
 * 不弹全局错误。
 */
window.APP = window.APP || {};
(function (A) {
  'use strict';

  var DAY_MS = 24 * 60 * 60 * 1000;
  var DEFAULT_DAYS = 30;
  /* 双轴图表尺寸（viewBox 坐标，SVG 自适应容器宽度等比缩放） */
  var CHART = { W: 920, H: 340, left: 58, right: 66, top: 26, bottom: 48 };

  function isBlank(v) { return v === null || v === undefined || v === ''; }
  function toText(v) { return isBlank(v) ? '' : String(v); }
  function toNumber(v) { var n = Number(v); return isFinite(n) ? n : 0; }
  function pad2(n) { return n < 10 ? '0' + n : String(n); }
  function dateText(d) {
    return d.getFullYear() + '-' + pad2(d.getMonth() + 1) + '-' + pad2(d.getDate());
  }
  function defaultRange() {
    var end = new Date();
    var start = new Date(end.getTime() - (DEFAULT_DAYS - 1) * DAY_MS);
    return [dateText(start), dateText(end)];
  }
  function asList(value) { return Array.isArray(value) ? value : []; }

  /* ---------- 展示格式化 ---------- */
  /* 数量：整数 + 千分位（榜单数字不大，保留原始值更直观） */
  function fmtCount(value) {
    if (isBlank(value)) { return '—'; }
    var n = Number(value);
    if (!isFinite(n)) { return '—'; }
    return String(Math.round(n));
  }

  /* 耗时统一「x 秒」/「x 小时 y 分」（分钟级补「分 秒」），保证任何量级都可读 */
  function fmtDuration(seconds) {
    if (isBlank(seconds)) { return '—'; }
    var n = Number(seconds);
    if (!isFinite(n) || n < 0) { return '—'; }
    if (n < 60) { return Math.round(n) + ' 秒'; }
    var total = Math.round(n);
    var hours = Math.floor(total / 3600);
    var minutes = Math.floor((total % 3600) / 60);
    var secs = total % 60;
    if (hours > 0) { return hours + ' 小时 ' + minutes + ' 分'; }
    if (minutes > 0) { return secs > 0 ? minutes + ' 分 ' + secs + ' 秒' : minutes + ' 分'; }
    return total + ' 秒';
  }

  /* node-cost 的 avgHours 以小时为单位 */
  function fmtHours(hours) {
    if (isBlank(hours)) { return '—'; }
    var n = Number(hours);
    if (!isFinite(n) || n < 0) { return '—'; }
    return fmtDuration(n * 3600);
  }

  /* 比率兼容两种后端口径：0~1 视为比例、>1 视为已乘 100 的百分数 */
  function ratePercent(rate) {
    if (isBlank(rate)) { return null; }
    var n = Number(rate);
    if (!isFinite(n)) { return null; }
    var pct = n <= 1 ? n * 100 : n;
    return Math.min(100, Math.max(0, pct));
  }

  function fmtRate(rate) {
    var pct = ratePercent(rate);
    if (pct === null) { return '—'; }
    return (Math.round(pct * 10) / 10).toFixed(1) + '%';
  }

  /* 右轴时长刻度：s / m / h 自适应 */
  function shortDuration(seconds) {
    var n = toNumber(seconds);
    if (n <= 0) { return '0'; }
    if (n < 60) { return Math.round(n) + 's'; }
    if (n < 3600) { return Math.round(n / 60) + 'm'; }
    var h = n / 3600;
    return (h >= 10 ? Math.round(h) : Math.round(h * 10) / 10) + 'h';
  }

  function barPercent(value, max) {
    var n = toNumber(value);
    var m = toNumber(max);
    if (m <= 0 || n <= 0) { return '0%'; }
    var pct = Math.round(n / m * 100);
    pct = Math.max(2, Math.min(100, pct));
    return pct + '%';
  }

  function maxField(list, field) {
    var max = 0;
    var rows = asList(list);
    for (var i = 0; i < rows.length; i++) {
      var v = toNumber(rows[i] && rows[i][field]);
      if (v > max) { max = v; }
    }
    return max;
  }

  function sortRows(list, primary, secondary) {
    var rows = asList(list).slice();
    rows.sort(function (a, b) {
      var diff = toNumber(b && b[primary]) - toNumber(a && a[primary]);
      if (diff !== 0) { return diff; }
      if (secondary) {
        var diff2 = toNumber(b && b[secondary]) - toNumber(a && a[secondary]);
        if (diff2 !== 0) { return diff2; }
      }
      return 0;
    });
    return rows;
  }

  /* ---------- SVG 趋势图几何计算（纯手算，无图表库） ---------- */
  function niceIntStep(raw) {
    var cands = [1, 2, 3, 4, 5, 10, 15, 20, 25, 30, 40, 50, 75, 100, 150, 200, 250, 300, 400, 500,
      750, 1000, 2000, 5000, 10000, 20000, 50000];
    for (var i = 0; i < cands.length; i++) {
      if (cands[i] >= raw) { return cands[i]; }
    }
    return Math.ceil(raw);
  }

  var DURATION_STEPS = [1, 2, 5, 10, 15, 30, 60, 120, 180, 300, 600, 900, 1200, 1800, 3600,
    5400, 7200, 10800, 14400, 21600, 43200, 86400, 172800, 604800];

  function durationStep(raw) {
    for (var i = 0; i < DURATION_STEPS.length; i++) {
      if (DURATION_STEPS[i] >= raw) { return DURATION_STEPS[i]; }
    }
    return DURATION_STEPS[DURATION_STEPS.length - 1];
  }

  function buildChart(rows) {
    var W = CHART.W, H = CHART.H, left = CHART.left, right = CHART.right;
    var top = CHART.top, bottom = CHART.bottom;
    var plotW = W - left - right;
    var plotH = H - top - bottom;
    var baseY = top + plotH;
    var list = asList(rows).map(function (row) {
      var item = row || {};
      return {
        date: toText(item.date),
        startCount: toNumber(item.startCount),
        finishCount: toNumber(item.finishCount),
        avg: toNumber(item.avgDurationSeconds)
      };
    });
    var chart = {
      viewBox: '0 0 ' + W + ' ' + H,
      width: W, height: H,
      left: left, right: right, top: top, bottom: bottom,
      plotW: plotW, plotH: plotH, baseY: baseY, groupW: 0,
      points: [], xTicks: [], yTicks: [], rightTicks: [],
      startLabels: [], finishLabels: [],
      linePoints: '', hasData: list.length > 0,
      showLabels: list.length > 0 && list.length <= 14
    };
    if (!list.length) { return chart; }

    var n = list.length;
    var groupW = plotW / n;
    var barW = Math.max(1.5, Math.min(24, groupW / 2 - 1.5));
    var maxCount = 0, maxDur = 0, i;
    for (i = 0; i < n; i++) {
      if (list[i].startCount > maxCount) { maxCount = list[i].startCount; }
      if (list[i].finishCount > maxCount) { maxCount = list[i].finishCount; }
      if (list[i].avg > maxDur) { maxDur = list[i].avg; }
    }
    var countStep = niceIntStep(maxCount > 0 ? maxCount / 4 : 1);
    var countTop = countStep * 4;
    var durStep = maxDur > 0 ? durationStep(maxDur / 4) : 15;
    var durTop = durStep * 4;
    chart.groupW = groupW;

    for (i = 0; i <= 4; i++) {
      var tickValue = i * countStep;
      chart.yTicks.push({
        value: tickValue,
        y: baseY - (tickValue / countTop) * plotH,
        text: String(tickValue)
      });
    }
    for (i = 0; i <= 4; i++) {
      var durValue = i * durStep;
      chart.rightTicks.push({
        value: durValue,
        y: baseY - (durValue / durTop) * plotH,
        text: shortDuration(durValue)
      });
    }

    var lineParts = [];
    for (i = 0; i < n; i++) {
      var cx = left + groupW * (i + 0.5);
      var startH = (list[i].startCount / countTop) * plotH;
      var finishH = (list[i].finishCount / countTop) * plotH;
      var lineY = baseY - (list[i].avg / durTop) * plotH;
      var barXStart = cx - barW - 1;
      var barXFinish = cx + 1;
      var point = {
        index: i,
        date: list[i].date || '—',
        startCount: list[i].startCount,
        finishCount: list[i].finishCount,
        avg: list[i].avg,
        avgText: fmtDuration(list[i].avg),
        cx: cx,
        bandX: cx - groupW / 2,
        lineY: lineY,
        startBar: { x: barXStart, y: baseY - startH, w: barW, h: startH },
        finishBar: { x: barXFinish, y: baseY - finishH, w: barW, h: finishH }
      };
      chart.points.push(point);
      if (chart.showLabels) {
        if (list[i].startCount > 0) {
          chart.startLabels.push({ key: 's' + i, x: barXStart + barW / 2, y: baseY - startH - 3, text: String(list[i].startCount) });
        }
        if (list[i].finishCount > 0) {
          chart.finishLabels.push({ key: 'f' + i, x: barXFinish + barW / 2, y: baseY - finishH - 3, text: String(list[i].finishCount) });
        }
      }
      lineParts.push(cx + ',' + lineY);
    }
    chart.linePoints = lineParts.join(' ');

    /* 横轴刻度：约 8 个一组；末尾日期与上一个刻度太近时丢掉上一个，避免标签叠字 */
    var stepX = Math.max(1, Math.ceil(n / 8));
    var tickIndexes = [];
    for (i = 0; i < n; i++) {
      if (i % stepX === 0) { tickIndexes.push(i); }
    }
    var lastIndex = n - 1;
    if (tickIndexes[tickIndexes.length - 1] !== lastIndex) {
      var prevX = left + groupW * (tickIndexes[tickIndexes.length - 1] + 0.5);
      var lastX = left + groupW * (lastIndex + 0.5);
      if (lastX - prevX < 58) { tickIndexes.pop(); }
      tickIndexes.push(lastIndex);
    }
    for (i = 0; i < tickIndexes.length; i++) {
      var idx = tickIndexes[i];
      var date = list[idx].date;
      chart.xTicks.push({
        x: left + groupW * (idx + 0.5),
        text: date.length >= 10 ? date.slice(5) : (date || '—')
      });
    }
    return chart;
  }

  window.Vue.component('report-page', {
    props: {
      params: { type: Object, default: function () { return {}; } }
    },
    data: function () {
      return {
        /* 日期区间：dateRange 是选择器当前值，appliedRange 是真正查询的口径 */
        dateRange: [],
        appliedRange: [],
        overview: null,
        overviewLoading: false,
        overviewError: '',
        trend: [],
        trendLoading: false,
        trendError: '',
        byFlow: [],
        byFlowLoading: false,
        byFlowError: '',
        byDept: [],
        byDeptLoading: false,
        byDeptError: '',
        byUser: [],
        byUserLoading: false,
        byUserError: '',
        byUserDenied: false,
        byUserMsg: '',
        nodeCost: [],
        nodeCostLoading: false,
        nodeCostError: '',
        hoverIndex: -1
      };
    },
    computed: {
      /* 权限未知（userinfo 失败时 perms 为空）交给接口判断，避免错误隐藏 */
      canViewUsers: function () {
        var perms = (A.auth && A.auth.perms) || [];
        if (!perms.length) { return true; }
        if (perms.indexOf('*') >= 0) { return true; }
        return perms.indexOf('system:user:list') >= 0;
      },
      anyLoading: function () {
        return !!(this.overviewLoading || this.trendLoading || this.byFlowLoading ||
          this.byDeptLoading || this.byUserLoading || this.nodeCostLoading);
      },
      appliedHint: function () {
        var range = this.appliedRange || [];
        if (range.length !== 2 || !range[0] || !range[1]) { return '统计区间：—'; }
        return '统计区间：' + toText(range[0]) + ' 至 ' + toText(range[1]) +
          '（趋势 / 流程 / 部门 / 人员 / 节点报表按该区间查询）';
      },
      cards: function () {
        var o = this.overview || {};
        var loaded = !!this.overview;
        var timeoutDanger = loaded && toNumber(o.timeoutCount) > 0;
        return [
          {
            key: 'todayStart', label: '今日发起',
            value: loaded ? fmtCount(o.todayStart) : '—',
            hint: '今日新提交审批单', icon: 'el-icon-document-add', tone: '', valueClass: ''
          },
          {
            key: 'todo', label: '待办',
            value: loaded ? fmtCount(o.todoCount) : '—',
            hint: '当前待处理任务', icon: 'el-icon-s-order', tone: 'is-warn', valueClass: ''
          },
          {
            key: 'doneToday', label: '今日已办',
            value: loaded ? fmtCount(o.doneToday) : '—',
            hint: '今日已处理任务', icon: 'el-icon-finished', tone: 'is-success', valueClass: ''
          },
          {
            key: 'passRate', label: '今日通过率',
            value: loaded ? fmtRate(o.passRate) : '—',
            hint: '今日已通过 / 已结束', icon: 'el-icon-s-claim', tone: 'is-success', valueClass: ''
          },
          {
            key: 'avgDuration', label: '平均耗时',
            value: loaded ? fmtDuration(o.avgDurationSeconds) : '—',
            hint: '今日平均处理耗时', icon: 'el-icon-time', tone: 'is-info', valueClass: 'is-compact'
          },
          {
            key: 'timeout', label: '超时任务',
            value: loaded ? fmtCount(o.timeoutCount) : '—',
            hint: '当前超时未处理任务', icon: 'el-icon-warning', tone: 'is-danger',
            valueClass: timeoutDanger ? 'is-danger' : ''
          }
        ];
      },
      chart: function () { return buildChart(this.trend); },
      hoverPoint: function () {
        var points = this.chart.points;
        if (this.hoverIndex < 0 || this.hoverIndex >= points.length) { return null; }
        return points[this.hoverIndex];
      },
      byFlowSorted: function () { return sortRows(this.byFlow, 'startCount', 'passRate'); },
      byDeptSorted: function () { return sortRows(this.byDept, 'startCount', 'timeoutRate'); },
      byUserSorted: function () { return sortRows(this.byUser, 'doneCount', 'timeoutCount'); },
      nodeCostSorted: function () { return sortRows(this.nodeCost, 'avgHours', 'handleCount'); },
      flowMax: function () { return maxField(this.byFlow, 'startCount'); },
      deptMax: function () { return maxField(this.byDept, 'startCount'); },
      userMax: function () { return maxField(this.byUser, 'doneCount'); },
      nodeMaxHours: function () { return maxField(this.nodeCost, 'avgHours'); }
    },
    created: function () {
      var range = defaultRange();
      this.dateRange = range;
      this.appliedRange = range.slice();
      this.loadAll();
    },
    methods: {
      /* 六个接口相互独立，各自维护 loading / 错误，一个失败不影响其余区块 */
      loadAll: function () {
        this.loadOverview();
        this.loadTrend();
        this.loadByFlow();
        this.loadByDept();
        this.loadByUser();
        this.loadNodeCost();
      },
      rangeParams: function () {
        var range = this.appliedRange || [];
        return { startDate: toText(range[0]), endDate: toText(range[1]) };
      },
      search: function () {
        var range = this.dateRange || [];
        if (range.length !== 2 || !range[0] || !range[1]) {
          this.$message.warning('请选择完整的统计区间（开始日期与结束日期）');
          return;
        }
        this.appliedRange = [toText(range[0]), toText(range[1])];
        this.hoverIndex = -1;
        this.loadAll();
      },
      reset: function () {
        var range = defaultRange();
        this.dateRange = range;
        this.appliedRange = range.slice();
        this.hoverIndex = -1;
        this.loadAll();
      },
      loadOverview: function () {
        var self = this;
        this.overviewLoading = true;
        this.overviewError = '';
        A.api.reportOverview().then(function (data) {
          self.overview = (data && typeof data === 'object') ? data : null;
        }).catch(function (err) {
          self.overview = null;
          self.overviewError = (err && err.message) || '接口暂不可用';
        }).then(function () {
          self.overviewLoading = false;
        });
      },
      loadTrend: function () {
        var self = this;
        this.trendLoading = true;
        this.trendError = '';
        A.api.reportTrend(this.rangeParams()).then(function (list) {
          self.trend = asList(list);
        }).catch(function (err) {
          self.trend = [];
          self.trendError = '趋势数据加载失败：' + ((err && err.message) || '接口暂不可用');
        }).then(function () {
          self.trendLoading = false;
        });
      },
      loadByFlow: function () {
        var self = this;
        this.byFlowLoading = true;
        this.byFlowError = '';
        A.api.reportByFlow(this.rangeParams()).then(function (list) {
          self.byFlow = asList(list);
        }).catch(function (err) {
          self.byFlow = [];
          self.byFlowError = '流程报表加载失败：' + ((err && err.message) || '接口暂不可用');
        }).then(function () {
          self.byFlowLoading = false;
        });
      },
      loadByDept: function () {
        var self = this;
        this.byDeptLoading = true;
        this.byDeptError = '';
        A.api.reportByDept(this.rangeParams()).then(function (list) {
          self.byDept = asList(list);
        }).catch(function (err) {
          self.byDept = [];
          self.byDeptError = '部门报表加载失败：' + ((err && err.message) || '接口暂不可用');
        }).then(function () {
          self.byDeptLoading = false;
        });
      },
      /* 人员维度：先按权限码预判（非管理员不发请求），40300 再兜底降级为灰条，绝不弹错误 */
      loadByUser: function () {
        var self = this;
        this.byUserLoading = false;
        this.byUserError = '';
        this.byUserDenied = false;
        this.byUserMsg = '';
        if (!this.canViewUsers) {
          this.byUser = [];
          this.byUserDenied = true;
          this.byUserMsg = '仅管理员可见';
          return;
        }
        this.byUserLoading = true;
        A.api.reportByUser(this.rangeParams()).then(function (list) {
          self.byUser = asList(list);
        }).catch(function (err) {
          self.byUser = [];
          if (err && Number(err.code) === 40300) {
            self.byUserDenied = true;
            self.byUserMsg = '仅管理员可见';
          } else {
            self.byUserError = '人员产出加载失败：' + ((err && err.message) || '接口暂不可用');
          }
        }).then(function () {
          self.byUserLoading = false;
        });
      },
      loadNodeCost: function () {
        var self = this;
        this.nodeCostLoading = true;
        this.nodeCostError = '';
        A.api.reportNodeCost(this.rangeParams()).then(function (list) {
          self.nodeCost = asList(list);
        }).catch(function (err) {
          self.nodeCost = [];
          self.nodeCostError = '节点耗时加载失败：' + ((err && err.message) || '接口暂不可用');
        }).then(function () {
          self.nodeCostLoading = false;
        });
      },
      /* 模板内使用的格式化包装 */
      fmtCount: fmtCount,
      fmtRate: fmtRate,
      fmtDuration: fmtDuration,
      fmtHours: fmtHours,
      barWidth: barPercent,
      rateClass: function (rate) {
        var pct = ratePercent(rate);
        if (pct === null) { return ''; }
        if (pct >= 80) { return 'rp-rate-good'; }
        if (pct >= 50) { return 'rp-rate-warn'; }
        return 'rp-rate-bad';
      },
      timeoutClass: function (rate) {
        var pct = ratePercent(rate);
        if (pct === null) { return ''; }
        if (pct >= 30) { return 'rp-rate-bad'; }
        if (pct >= 10) { return 'rp-rate-warn'; }
        return '';
      },
      dangerIf: function (value) {
        return toNumber(value) > 0 ? 'text-danger' : '';
      }
    },
    template: `
<div class="page report-page">
  <div class="page-toolbar">
    <div class="toolbar-row">
      <el-form :inline="true" size="small" class="filter-form" @submit.native.prevent>
        <el-form-item label="统计区间">
          <el-date-picker v-model="dateRange" type="daterange" value-format="yyyy-MM-dd"
            range-separator="至" start-placeholder="开始日期" end-placeholder="结束日期"
            style="width: 280px"></el-date-picker>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" icon="el-icon-search" :loading="anyLoading" @click="search">查询</el-button>
          <el-button icon="el-icon-refresh" @click="reset">重置</el-button>
        </el-form-item>
      </el-form>
      <div class="rp-toolbar-note">
        <div class="page-sub">{{ appliedHint }}</div>
        <div class="page-sub">概览卡片为今日 / 实时口径，不受日期区间影响</div>
      </div>
    </div>
  </div>

  <el-alert v-if="overviewError" :title="'概览数据加载失败：' + overviewError" type="error"
    show-icon :closable="false" class="page-alert"></el-alert>

  <div class="rp-cards" v-loading="overviewLoading">
    <div class="rp-card" v-for="card in cards" :key="card.key">
      <div class="rp-card-icon" :class="card.tone"><i :class="card.icon"></i></div>
      <div class="rp-card-body">
        <div class="rp-card-label">{{ card.label }}</div>
        <div class="rp-card-value" :class="card.valueClass">{{ card.value }}</div>
        <div class="rp-card-hint">{{ card.hint }}</div>
      </div>
    </div>
  </div>

  <div class="card rp-chart-card">
    <h4 class="card-title">趋势：每日发起 / 完成量与平均耗时</h4>
    <div class="rp-legend">
      <span class="rp-legend-item"><i class="rp-legend-swatch"></i>发起</span>
      <span class="rp-legend-item"><i class="rp-legend-swatch is-finish"></i>完成</span>
      <span class="rp-legend-item"><i class="rp-legend-line"></i>平均耗时（右轴 s / m / h 自适应）</span>
      <span class="rp-legend-item is-muted">左轴：数量</span>
      <span class="rp-legend-item is-muted">柱顶数值在区间 ≤ 14 天时显示，更长区间悬停查看</span>
    </div>
    <div class="rp-hover-info" :class="{ 'is-empty': !hoverPoint }">
      <template v-if="hoverPoint">
        <b>{{ hoverPoint.date }}</b>
        <span class="rp-sep">·</span>发起 <b>{{ hoverPoint.startCount }}</b>
        <span class="rp-sep">·</span>完成 <b>{{ hoverPoint.finishCount }}</b>
        <span class="rp-sep">·</span>平均耗时 <b>{{ hoverPoint.avgText }}</b>
      </template>
      <span v-else>鼠标移到柱子或折点上查看当日明细</span>
    </div>
    <div v-if="trendError" class="rp-error">{{ trendError }}</div>
    <div class="rp-chart-wrap" v-loading="trendLoading">
      <el-empty v-if="!trendLoading && !trend.length" :image-size="80" description="所选区间没有趋势数据"></el-empty>
      <svg v-else-if="trend.length" class="rp-svg" :viewBox="chart.viewBox" preserveAspectRatio="xMidYMid meet">
        <g>
          <line v-for="t in chart.yTicks" :key="'grid' + t.value" class="rp-grid-line"
            :x1="chart.left" :y1="t.y" :x2="chart.width - chart.right" :y2="t.y"></line>
          <line class="rp-grid-line" :x1="chart.left" :y1="chart.top" :x2="chart.left" :y2="chart.baseY"></line>
          <line class="rp-grid-line" :x1="chart.width - chart.right" :y1="chart.top" :x2="chart.width - chart.right" :y2="chart.baseY"></line>
          <line class="rp-axis-line" :x1="chart.left" :y1="chart.baseY" :x2="chart.width - chart.right" :y2="chart.baseY"></line>
          <text v-for="t in chart.yTicks" :key="'yl' + t.value" class="rp-axis-text"
            :x="chart.left - 8" :y="t.y + 4" text-anchor="end">{{ t.text }}</text>
          <text v-for="t in chart.rightTicks" :key="'yr' + t.value" class="rp-axis-text rp-axis-dur"
            :x="chart.width - chart.right + 8" :y="t.y + 4" text-anchor="start">{{ t.text }}</text>
          <text v-for="t in chart.xTicks" :key="'xl' + t.x" class="rp-axis-text"
            :x="t.x" :y="chart.baseY + 17" text-anchor="middle">{{ t.text }}</text>
        </g>
        <rect v-if="hoverPoint" class="rp-hover-band" :x="hoverPoint.bandX" :y="chart.top"
          :width="chart.groupW" :height="chart.plotH"></rect>
        <g>
          <g v-for="p in chart.points" :key="'bar' + p.index">
            <rect class="rp-bar rp-bar-start" :x="p.startBar.x" :y="p.startBar.y" :width="p.startBar.w"
              :height="p.startBar.h" rx="1.5"><title>{{ p.date }} 发起 {{ p.startCount }}</title></rect>
            <rect class="rp-bar rp-bar-finish" :x="p.finishBar.x" :y="p.finishBar.y" :width="p.finishBar.w"
              :height="p.finishBar.h" rx="1.5"><title>{{ p.date }} 完成 {{ p.finishCount }}</title></rect>
          </g>
        </g>
        <g v-if="chart.showLabels">
          <text v-for="l in chart.startLabels" :key="'ls' + l.key" class="rp-value-label"
            :x="l.x" :y="l.y">{{ l.text }}</text>
          <text v-for="l in chart.finishLabels" :key="'lf' + l.key" class="rp-value-label rp-value-finish"
            :x="l.x" :y="l.y">{{ l.text }}</text>
        </g>
        <polyline v-if="chart.points.length > 1" class="rp-line" :points="chart.linePoints"></polyline>
        <circle v-for="p in chart.points" :key="'dot' + p.index" class="rp-dot"
          :cx="p.cx" :cy="p.lineY" r="3.5"><title>{{ p.date }} 平均耗时 {{ p.avgText }}</title></circle>
        <rect v-for="p in chart.points" :key="'hit' + p.index" class="rp-hit"
          :x="p.bandX" :y="chart.top" :width="chart.groupW" :height="chart.plotH"
          @mouseenter="hoverIndex = p.index" @mouseleave="hoverIndex = -1"></rect>
      </svg>
    </div>
  </div>

  <div class="card">
    <h4 class="card-title">流程排行（按发起量排序）</h4>
    <div v-if="byFlowError" class="rp-error">{{ byFlowError }}</div>
    <el-table v-loading="byFlowLoading" :data="byFlowSorted" border stripe size="small" class="data-table">
      <el-table-column type="index" label="排名" width="64" align="center"></el-table-column>
      <el-table-column label="流程" min-width="200" show-overflow-tooltip>
        <template slot-scope="scope">
          <div class="rp-cell-main">{{ scope.row.flowName || scope.row.flowCode || '—' }}</div>
          <div class="rp-cell-sub">{{ scope.row.flowCode || '—' }}</div>
        </template>
      </el-table-column>
      <el-table-column label="发起数" width="170">
        <template slot-scope="scope">
          <div class="rp-metric">
            <span class="rp-metric-value">{{ fmtCount(scope.row.startCount) }}</span>
            <span class="rp-mini-bar"><i :style="{ width: barWidth(scope.row.startCount, flowMax) }"></i></span>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="通过率" width="130">
        <template slot-scope="scope">
          <span :class="rateClass(scope.row.passRate)">{{ fmtRate(scope.row.passRate) }}</span>
        </template>
      </el-table-column>
      <el-table-column label="平均耗时" width="180">
        <template slot-scope="scope">{{ fmtDuration(scope.row.avgDurationSeconds) }}</template>
      </el-table-column>
      <template slot="empty">
        <el-empty :image-size="70" description="所选区间没有流程报表数据"></el-empty>
      </template>
    </el-table>
  </div>

  <div class="card">
    <h4 class="card-title">部门对比（按发起量排序）</h4>
    <div v-if="byDeptError" class="rp-error">{{ byDeptError }}</div>
    <el-table v-loading="byDeptLoading" :data="byDeptSorted" border stripe size="small" class="data-table">
      <el-table-column type="index" label="排名" width="64" align="center"></el-table-column>
      <el-table-column label="部门" min-width="200" show-overflow-tooltip>
        <template slot-scope="scope">
          <div class="rp-cell-main">{{ scope.row.deptName || '—' }}</div>
          <div class="rp-cell-sub">ID：{{ scope.row.deptId || '—' }}</div>
        </template>
      </el-table-column>
      <el-table-column label="发起数" width="170">
        <template slot-scope="scope">
          <div class="rp-metric">
            <span class="rp-metric-value">{{ fmtCount(scope.row.startCount) }}</span>
            <span class="rp-mini-bar"><i :style="{ width: barWidth(scope.row.startCount, deptMax) }"></i></span>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="平均耗时" width="180">
        <template slot-scope="scope">{{ fmtDuration(scope.row.avgDurationSeconds) }}</template>
      </el-table-column>
      <el-table-column label="超时率" width="150">
        <template slot-scope="scope">
          <div class="rp-metric">
            <span class="rp-metric-value" :class="timeoutClass(scope.row.timeoutRate)">{{ fmtRate(scope.row.timeoutRate) }}</span>
            <span class="rp-mini-bar is-warn"><i :style="{ width: barWidth(scope.row.timeoutRate, 0.5) }"></i></span>
          </div>
        </template>
      </el-table-column>
      <template slot="empty">
        <el-empty :image-size="70" description="所选区间没有部门报表数据"></el-empty>
      </template>
    </el-table>
  </div>

  <div class="card">
    <h4 class="card-title">节点耗时（卡点，平均处理耗时从高到低）</h4>
    <div v-if="nodeCostError" class="rp-error">{{ nodeCostError }}</div>
    <el-table v-loading="nodeCostLoading" :data="nodeCostSorted" border stripe size="small"
      class="data-table" max-height="380">
      <el-table-column type="index" label="排名" width="64" align="center"></el-table-column>
      <el-table-column label="节点" min-width="200" show-overflow-tooltip>
        <template slot-scope="scope">
          <div class="rp-cell-main">{{ scope.row.nodeName || scope.row.nodeCode || '—' }}</div>
          <div class="rp-cell-sub">{{ scope.row.nodeCode || '—' }}</div>
        </template>
      </el-table-column>
      <el-table-column label="处理次数" width="120" align="right">
        <template slot-scope="scope">{{ fmtCount(scope.row.handleCount) }}</template>
      </el-table-column>
      <el-table-column label="平均处理耗时" width="240">
        <template slot-scope="scope">
          <div class="rp-metric">
            <span class="rp-metric-value">{{ fmtHours(scope.row.avgHours) }}</span>
            <span class="rp-mini-bar is-warn"><i :style="{ width: barWidth(scope.row.avgHours, nodeMaxHours) }"></i></span>
          </div>
        </template>
      </el-table-column>
      <template slot="empty">
        <el-empty :image-size="70" description="所选区间没有节点耗时数据"></el-empty>
      </template>
    </el-table>
  </div>

  <div class="card">
    <h4 class="card-title">人员产出（仅管理员）</h4>
    <div v-if="byUserDenied" class="rp-notice">
      <i class="el-icon-lock"></i>
      <div class="rp-notice-body">
        <b>{{ byUserMsg }}</b>
        <div class="rp-notice-sub">人员维度报表需要 system:user:list 权限；普通员工账号仍可查看概览、趋势与流程 / 部门 / 节点报表。</div>
      </div>
    </div>
    <div v-else-if="byUserError" class="rp-error">{{ byUserError }}</div>
    <el-table v-else v-loading="byUserLoading" :data="byUserSorted" border stripe size="small"
      class="data-table" max-height="380">
      <el-table-column type="index" label="排名" width="64" align="center"></el-table-column>
      <el-table-column label="姓名" min-width="160" show-overflow-tooltip>
        <template slot-scope="scope">
          <div class="rp-cell-main">{{ scope.row.userName || '—' }}</div>
          <div class="rp-cell-sub">ID：{{ scope.row.userId || '—' }}</div>
        </template>
      </el-table-column>
      <el-table-column label="已办数" width="170">
        <template slot-scope="scope">
          <div class="rp-metric">
            <span class="rp-metric-value">{{ fmtCount(scope.row.doneCount) }}</span>
            <span class="rp-mini-bar"><i :style="{ width: barWidth(scope.row.doneCount, userMax) }"></i></span>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="平均处理耗时" width="190">
        <template slot-scope="scope">{{ fmtDuration(scope.row.avgHandleSeconds) }}</template>
      </el-table-column>
      <el-table-column label="超时数" width="110" align="right">
        <template slot-scope="scope">
          <span :class="dangerIf(scope.row.timeoutCount)">{{ fmtCount(scope.row.timeoutCount) }}</span>
        </template>
      </el-table-column>
      <template slot="empty">
        <el-empty :image-size="70" description="所选区间没有人员产出数据"></el-empty>
      </template>
    </el-table>
  </div>
</div>
`
  });
})(window.APP);
