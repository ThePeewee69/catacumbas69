// System → Tasks → Dashboard (orch.md decisions 153 and 158): the runs in charts and by task.

/**
 * Stacked bars of the runs in time, by kind, with a tooltip per bar (a chart drawn in SVG, no library).
 *
 * @param {Array<object>} buckets the runs by time and kind
 * @param {Array<string>} slots every time, in order
 * @param {function(string): string} label a time's label on the axis
 * @param {number} every label one time in this many
 * @param {string} noun what is counted, for the tooltip: runs or failed
 * @returns {HTMLElement} the chart
 */
function runsChart(buckets, slots, label, every, noun = 'runs') {
  const w = 1000;
  const h = 200;
  const pad = { l: 36, r: 8, t: 8, b: 24 };
  const byAt = new Map(slots.map((s) => [s, new Map()]));
  buckets.forEach((b) => byAt.has(b.at) && byAt.get(b.at).set(b.kind, b));
  const totals = slots.map((s) => [...byAt.get(s).values()].reduce((n, b) => n + b.runs, 0));
  const max = Math.max(1, ...totals);
  const step = Math.pow(10, Math.floor(Math.log10(max)));
  const top = Math.ceil(max / step) * step;
  const band = (w - pad.l - pad.r) / slots.length;
  const bar = Math.max(2, Math.min(28, band - 4));
  const y = (v) => pad.t + (h - pad.t - pad.b) * (1 - v / top);
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  svg.setAttribute('viewBox', `0 0 ${w} ${h}`);
  svg.setAttribute('class', 'runs-chart');
  svg.setAttribute('role', 'img');
  const add = (tag, attrs, text) => {
    const n = document.createElementNS('http://www.w3.org/2000/svg', tag);
    Object.entries(attrs).forEach(([k, v]) => n.setAttribute(k, v));
    if (text !== undefined) {
      n.textContent = text;
    }
    svg.append(n);
    return n;
  };
  [0, top / 2, top].forEach((v) => {
    add('line', { x1: pad.l, x2: w - pad.r, y1: y(v), y2: y(v), class: 'grid' });
    add('text', { x: pad.l - 6, y: y(v) + 4, class: 'axis', 'text-anchor': 'end' }, String(Math.round(v)));
  });
  slots.forEach((s, i) => {
    const x = pad.l + band * i + (band - bar) / 2;
    let base = 0;
    const parts = [];
    TASK_KINDS.forEach(([kind, name]) => {
      const b = byAt.get(s).get(kind);
      if (!b || !b.runs) {
        return;
      }
      const y0 = y(base);
      const y1 = y(base + b.runs);
      // A 2 px gap of the panel between the parts, the top one rounded
      add('rect', {
        x,
        y: y1 + 1,
        width: bar,
        height: Math.max(1, y0 - y1 - 2),
        rx: 2,
        class: `kind-fill kind-${kind}`,
      });
      base += b.runs;
      parts.push(`${name}: ${b.runs}${b.failed && noun === 'runs' ? ` (${b.failed} failed)` : ''}`);
    });
    // The hover target is the whole column, wider than the bar
    const hit = add('rect', { x: pad.l + band * i, y: pad.t, width: band, height: h - pad.t - pad.b, class: 'hit' });
    hit.dataset.tip = `${label(s)}: ${totals[i]} ${noun}${parts.length ? ` · ${parts.join(' · ')}` : ''}`;
    if (i % every === 0) {
      add('text', { x: x + bar / 2, y: h - 6, class: 'axis', 'text-anchor': 'middle' }, label(s));
    }
  });
  add('line', { x1: pad.l, x2: w - pad.r, y1: y(0), y2: y(0), class: 'baseline' });
  if (!totals.some((n) => n)) {
    add(
      'text',
      { x: w / 2, y: h / 2, class: 'axis', 'text-anchor': 'middle' },
      `No ${noun === 'runs' ? 'runs' : 'failures'}`,
    );
  }
  return svg;
}

/**
 * The legend of the kinds, so a colour is never the only clue.
 *
 * @returns {HTMLElement} the legend
 */
function kindsLegend() {
  return el(
    'div',
    { className: 'chart-legend' },
    TASK_KINDS.map(([kind, name, tip]) =>
      el('span', { tip }, [el('span', { className: `swatch kind-fill kind-${kind}` }), ` ${name}`]),
    ),
  );
}

/** The dashboard's sub-tabs, as Settings' (orch.md decision 153): key, label and what each chart holds. */
const DASHBOARD_SUBTABS = [
  ['all', 'Every run', 'Every run, by kind'],
  ['failures', 'Failures', 'Only the runs that failed, by kind'],
  ['lessfrequent', 'Without frequent', 'Without the scheduled tasks run every 10 minutes or more often'],
  ['bytask', 'By task', 'Each task’s runs, failures and times, last 7 days'],
];

/**
 * Dashboard: four figures and the sub-tabs, which stay under the top bar while the page scrolls; one pair of charts at
 * a time (every run, only the failures, without the frequent scheduled tasks), by hour of the last 24 hours and by
 * day of the 7 days, by kind; or, in By task, each task's runs, failures and times. It opens on the sub-tab last used
 * in this browser.
 *
 * @param {HTMLElement} tabs the tabs
 */
async function tasksDashboardView(tabs) {
  const s = await api('GET', '/api/v1/tasks/stats');
  const draw = (sub) => {
    const subTabs = subTabBar(
      DASHBOARD_SUBTABS,
      sub,
      (key) => {
        keepSubTab('dashboard', key);
        draw(key);
      },
      'Dashboard',
    );
    // The figures and the sub-tabs stay under the top bar while the charts scroll
    page.replaceChildren(activityHead(tabs, el('div', {}, [dashboardFigures(s), subTabs])), dashboardBody(s, sub));
  };
  draw(lastSubTab('dashboard', DASHBOARD_SUBTABS));
  onChange = null;
}

/**
 * The dashboard's four figures: runs and failures in 24 hours and in 7 days.
 *
 * @param {object} s the figures, from /api/v1/tasks/stats
 * @returns {HTMLElement} the figures
 */
function dashboardFigures(s) {
  const sum = (list, key) => list.reduce((n, b) => n + b[key], 0);
  const tile = (value, label, tip) =>
    el('div', { className: 'stat-tile', tip }, [
      el('div', { className: 'stat-value', textContent: value }),
      el('div', { className: 'muted small', textContent: label }),
    ]);
  return el('div', { className: 'dashboard-figures' }, [
    el('div', { className: 'stat-tiles' }, [
      tile(String(sum(s.byHour, 'runs')), 'runs in 24 h', 'Every run that started in the last 24 hours'),
      tile(String(sum(s.byHour, 'failed')), 'failed in 24 h', 'Runs that failed in the last 24 hours'),
      tile(String(sum(s.byDay, 'runs')), 'runs in 7 days', 'Every run kept'),
      tile(String(sum(s.byDay, 'failed')), 'failed in 7 days', 'Runs that failed in the 7 days kept'),
    ]),
    el('span', { className: 'muted small', textContent: 'Times in UTC hours and days' }),
  ]);
}

/**
 * The dashboard under its sub-tabs: the sub-tab's pair of charts, or the table of the tasks (By task).
 *
 * @param {object} s the figures, from /api/v1/tasks/stats
 * @param {string} sub all, failures, lessfrequent or bytask
 * @returns {HTMLElement} the body
 */
function dashboardBody(s, sub) {
  const hours = [];
  for (let i = 23; i >= 0; i -= 1) {
    hours.push(new Date(Date.now() - i * 3600000).toISOString().slice(0, 13));
  }
  const days = [];
  for (let i = 6; i >= 0; i -= 1) {
    days.push(new Date(Date.now() - i * 86400000).toISOString().slice(0, 10));
  }
  const maxMean = Math.max(1, ...s.byTask.map((t) => t.meanMs));
  // The failures alone, counted as runs, so the same chart draws them
  const failures = (list) => list.filter((b) => b.failed).map((b) => ({ ...b, runs: b.failed, failed: 0 }));
  const hourLabel = (at) => `${at.slice(11, 13)}h`;
  const dayLabel = (at) => at.slice(5);
  const pair = (title, tip, hourly, daily, noun) =>
    el('section', {}, [
      el('h2', { textContent: title, tip }),
      kindsLegend(),
      el('h3', { className: 'muted small', textContent: 'By hour, last 24 hours' }),
      runsChart(hourly, hours, hourLabel, 3, noun),
      el('h3', { className: 'muted small', textContent: 'By day, last 7 days' }),
      runsChart(daily, days, dayLabel, 1, noun),
    ]);
  const lessFrequent = `Without ${s.frequent.join(', ')}: they run every few minutes and would hide the rest`;
  const charts = {
    all: () => pair('Every run', 'Every run, by kind', s.byHour, s.byDay, 'runs'),
    failures: () =>
      pair('Failures', 'Only the runs that failed, by kind', failures(s.byHour), failures(s.byDay), 'failed'),
    lessfrequent: () =>
      pair('Without the frequent tasks', lessFrequent, s.byHourLessFrequent, s.byDayLessFrequent, 'runs'),
  };
  if (sub !== 'bytask') {
    return el('div', {}, [(charts[sub] || charts.all)()]);
  }
  return el('div', {}, [
    el('section', {}, [
      el('h2', { textContent: 'By task, last 7 days' }),
      el('table', { className: 'activity tasks' }, [
        el('thead', {}, [
          el(
            'tr',
            {},
            ['Task', 'Kind', 'Runs', 'Failed', 'Mean time', 'Longest'].map((h) => el('th', { textContent: h })),
          ),
        ]),
        el(
          'tbody',
          {},
          s.byTask.map((t) =>
            el('tr', {}, [
              el('td', { textContent: t.name }),
              el('td', {}, [kindBadge(t.kind)]),
              el('td', { className: 'number', textContent: String(t.runs) }),
              el('td', { className: t.failed ? 'number failed-count' : 'number muted', textContent: String(t.failed) }),
              el('td', {}, [
                el('div', { className: 'mean-bar' }, [
                  el('span', {
                    className: `kind-fill kind-${t.kind}`,
                    style: `width: ${Math.max(2, (t.meanMs / maxMean) * 100)}%`,
                  }),
                ]),
                el('span', { className: 'muted small', textContent: span(t.meanMs) }),
              ]),
              el('td', { className: 'muted', textContent: span(t.maxMs) }),
            ]),
          ),
        ),
      ]),
    ]),
  ]);
}
