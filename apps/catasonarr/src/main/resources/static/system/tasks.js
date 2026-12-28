// System → Tasks (orch.md decision 153): what runs now, what is scheduled, and what ran.

/** Each kind of background work, as the page names it; its colour is the CSS class kind-<key>. */
const TASK_KINDS = [
  ['scheduled', 'Scheduled', 'A task Catasonarr runs on its own, again and again'],
  ['command', 'Command', 'Asked for on a page or through the API: a search, a rescan, a rename…'],
  [
    'internal',
    'Catasonarr',
    'Catasonarr’s own work after a change: Wanted graded again, the TRaSH Guides, catasonarr.yml',
  ],
  ['recyclarr', 'Recyclarr', 'A Recyclarr sync through /recyclarr'],
];

/** The statuses of a run that ended. */
const TASK_ENDED = [
  ['completed', 'Completed'],
  ['failed', 'Failed'],
  ['cancelled', 'Cancelled'],
  ['interrupted', 'Interrupted'],
];

/** The history's filters and page, kept while the page is open. */
const taskHistory = { kind: '', status: '', task: '', page: 1 };

/**
 * A kind's badge.
 *
 * @param {string} kind the kind
 * @returns {HTMLElement} the badge
 */
function kindBadge(kind) {
  const k = TASK_KINDS.find(([key]) => key === kind) || [kind, kind, ''];
  return el('span', { className: `badge kind kind-${kind}`, textContent: k[1], tip: k[2] });
}

/**
 * A run's status, with its icon, so it is never told by colour alone.
 *
 * @param {string} status the status
 * @returns {HTMLElement} the badge
 */
function runStatus(status) {
  const icons = { completed: '✓', failed: '✗', cancelled: '–', interrupted: '!', running: '●', queued: '…' };
  return el('span', {
    className: `badge run-${status}`,
    textContent: `${icons[status] || ''} ${status}`.trim(),
  });
}

/**
 * Who asked, as a person reads it.
 *
 * @param {object} r the run
 * @returns {string} e.g. schedule, hugo (manual)
 */
function runCause(r) {
  const triggers = {
    schedule: 'on its schedule',
    manual: actorName(r.actor),
    event: `after a change by ${actorName(r.actor)}`,
    start: 'when Catasonarr started',
    recyclarr: 'by Recyclarr',
  };
  return triggers[r.trigger] || `${r.trigger} · ${actorName(r.actor)}`;
}

/**
 * Cancels a queued command.
 *
 * @param {object} r the run
 */
async function cancelRun(r) {
  try {
    await api('DELETE', `/api/v3/command/${r.commandId}`);
    toast(`${r.name} cancelled`);
  } catch (e) {
    toast(e.message, true);
  }
}

/**
 * The runs open now as rows: what runs, since when, and what waits.
 *
 * @param {Array<object>} runs the open runs
 * @returns {Array<HTMLElement>} the rows
 */
function openRows(runs) {
  return runs.map((r) =>
    el('tr', {}, [
      el('td', {}, [runStatus(r.status)]),
      el('td', {}, [kindBadge(r.kind)]),
      el('td', {}, [r.name, r.percent === null || r.percent === undefined ? null : progressBar(r.percent, r.detail)]),
      el('td', { className: 'muted', textContent: runCause(r) }),
      el('td', {
        className: 'muted run-since',
        dataset: { since: r.status === 'running' ? r.startedAt : r.queuedAt },
        textContent: r.status === 'running' ? `for ${span(Date.now() - new Date(r.startedAt))}` : fromNow(r.queuedAt),
      }),
      el('td', {}, [
        r.status === 'queued' && r.commandId
          ? button('Cancel', 'Take this command out of the queue', () => cancelRun(r), 'danger')
          : null,
      ]),
    ]),
  );
}

/** Keeps the times of the runs shown counting, while the page stays the same. */
function tickRunTimes() {
  const mine = generation;
  const timer = setInterval(() => {
    if (mine !== generation) {
      clearInterval(timer);
      return;
    }
    document.querySelectorAll('.run-since').forEach((td) => {
      const running = td.textContent.startsWith('for ');
      td.textContent = running ? `for ${span(Date.now() - new Date(td.dataset.since))}` : fromNow(td.dataset.since);
    });
  }, 1000);
}

/**
 * System → Tasks: what runs now and what waits, the scheduled tasks, the history and the dashboard.
 *
 * @param {string} tab now, scheduled, history or dashboard
 */
async function systemPage(tab) {
  const tabs = tabBar(
    [
      ['now', 'Now', '#/system', 'What runs in the background now, what waits, and what comes next'],
      ['scheduled', 'Scheduled', '#/system/scheduled', 'The tasks Catasonarr runs on its own: last and next run'],
      ['history', 'History', '#/system/history', 'Every run of the last 7 days'],
      ['dashboard', 'Dashboard', '#/system/dashboard', 'The runs in figures: by hour, by day, by task'],
      [
        'backups',
        'Backups',
        '#/system/backups',
        'Catasonarr’s backups: make one, download it, load one (decision 171)',
      ],
    ],
    tab,
  );
  const views = {
    scheduled: tasksScheduledView,
    history: tasksHistoryView,
    dashboard: tasksDashboardView,
    backups: backupsView,
  };
  await (views[tab] || tasksNowView)(tabs);
  tickRunTimes();
}

/** Tasks → Now drawn again while a run says how far it is. */
let tasksNowTimer = null;

/**
 * Now: what runs, what waits, and the next scheduled runs.
 *
 * @param {HTMLElement} tabs the tabs
 */
async function tasksNowView(tabs) {
  const [runs, scheduled] = await Promise.all([api('GET', '/api/v1/tasks/now'), api('GET', '/api/v1/tasks/scheduled')]);
  const next = scheduled
    .filter((t) => t.enabled && t.next)
    .sort((a, b) => new Date(a.next) - new Date(b.next))
    .slice(0, 6);
  const running = runs.filter((r) => r.status === 'running').length;
  const toolbar = el('div', { className: 'toolbar' }, [
    el('span', {
      className: 'muted',
      textContent: runs.length ? `${running} running, ${runs.length - running} waiting` : 'Nothing runs now',
    }),
  ]);
  page.replaceChildren(
    activityHead(tabs, toolbar),
    el('section', {}, [
      el('h2', { textContent: 'Running and waiting' }),
      runs.length
        ? el('table', { className: 'activity tasks' }, [el('tbody', {}, openRows(runs))])
        : el('p', { className: 'empty', textContent: 'Nothing runs in the background now.' }),
    ]),
    el('section', {}, [
      el('h2', { textContent: 'Next' }),
      el('table', { className: 'activity tasks' }, [
        el(
          'tbody',
          {},
          next.map((t) =>
            el('tr', {}, [
              el('td', { className: 'muted run-since', dataset: { since: t.next }, textContent: fromNow(t.next) }),
              el('td', {}, [kindBadge(t.external ? 'recyclarr' : 'scheduled')]),
              el('td', { textContent: t.name, tip: t.description }),
              el('td', { className: 'muted', textContent: dateTime(t.next) }),
            ]),
          ),
        ),
      ]),
    ]),
  );
  onChange = (change) => {
    if (['task', 'command'].includes(change.entity)) {
      redraw(() => tasksNowView(tabs));
    }
  };
  // A run that says how far it is is read again every 2 s while it runs (decision 172); one timer, however drawn
  clearTimeout(tasksNowTimer);
  if (runs.some((r) => r.percent !== null && r.percent !== undefined)) {
    const mine = generation;
    tasksNowTimer = setTimeout(() => mine === generation && tasksNowView(tabs).catch(() => {}), 2000);
  }
}

/**
 * Scheduled: each task with its last run, its next one, Run now, and switched on or off.
 *
 * @param {HTMLElement} tabs the tabs
 */
async function tasksScheduledView(tabs) {
  const tasks = await api('GET', '/api/v1/tasks/scheduled');
  const runNow = async (t) => {
    try {
      await api('POST', `/api/v1/tasks/scheduled/${t.key}/run`);
      toast(`${t.name}: started`);
    } catch (e) {
      toast(e.message, true);
    }
  };
  const rows = tasks.map((t) => {
    const enabled = tickBox(
      t.enabled,
      t.canSwitch
        ? 'On: it runs on its schedule. Off: skipped until switched on'
        : 'Switched in Recyclarr’s settings.yml',
    );
    enabled.disabled = !t.canSwitch;
    enabled.addEventListener('change', async () => {
      try {
        await api('PUT', `/api/v1/tasks/scheduled/${t.key}`, { enabled: enabled.checked });
        toast(`${t.name} ${enabled.checked ? 'on' : 'off'}`);
      } catch (e) {
        enabled.checked = !enabled.checked;
        toast(e.message, true);
      }
    });
    const last = t.last;
    return el('tr', {}, [
      el('td', {}, [enabled]),
      el('td', {}, [
        el('div', { textContent: t.name, tip: t.description }),
        kindBadge(t.external ? 'recyclarr' : 'scheduled'),
      ]),
      el('td', { className: 'muted', textContent: t.schedule }),
      el(
        'td',
        {},
        last
          ? [
              runStatus(last.status),
              el('div', {
                className: 'muted small',
                textContent: `${fromNow(last.endedAt || last.queuedAt)} · ${span(last.durationMs)}`,
              }),
            ]
          : [el('span', { className: 'muted', textContent: 'not yet' })],
      ),
      el('td', { className: 'muted small', textContent: last ? last.message || '' : '' }),
      el(
        'td',
        { className: 'muted' },
        t.running
          ? [runStatus('running')]
          : [
              el('span', {
                className: t.enabled && t.next ? 'run-since' : '',
                dataset: { since: t.next || '' },
                textContent: !t.enabled ? 'off' : t.next ? fromNow(t.next) : '—',
                tip: t.next ? dateTime(t.next) : '',
              }),
            ],
      ),
      el('td', {}, [button('Run now', `Run ${t.name} now; it waits for the one running`, () => runNow(t))]),
    ]);
  });
  page.replaceChildren(
    activityHead(
      tabs,
      el('div', { className: 'toolbar' }, [el('span', { className: 'muted', textContent: `${tasks.length} tasks` })]),
    ),
    el('table', { className: 'activity tasks sticky-head' }, [
      el('thead', {}, [
        el(
          'tr',
          {},
          ['On', 'Task', 'Schedule', 'Last run', 'What it did', 'Next', ''].map((h) => el('th', { textContent: h })),
        ),
      ]),
      el('tbody', {}, rows),
    ]),
  );
  onChange = (change) => {
    if (change.entity === 'task' && !document.querySelector('dialog[open]')) {
      redraw(() => tasksScheduledView(tabs));
    }
  };
}

/**
 * History: every run that ended in the last 7 days, newest first, with filters.
 *
 * @param {HTMLElement} tabs the tabs
 */
async function tasksHistoryView(tabs) {
  const f = taskHistory;
  const query = new URLSearchParams({ page: f.page, pageSize: 50 });
  ['kind', 'status', 'task'].forEach((k) => f[k] && query.set(k, f[k]));
  const [data, names] = await Promise.all([
    api('GET', `/api/v1/tasks/history?${query}`),
    api('GET', '/api/v1/tasks/names'),
  ]);
  const again = () => tasksHistoryView(tabs);
  const filter = (key, options, tip) => {
    const node = select(options, f[key], { tip });
    node.addEventListener('change', () => {
      f[key] = node.value;
      f.page = 1;
      again();
    });
    return node;
  };
  const pages = Math.max(1, Math.ceil(data.totalRecords / data.pageSize));
  const row = (name, key, options, tip) => {
    const control = filter(key, options, tip);
    return {
      name,
      control,
      shown: () => (control.value ? control.selectedOptions[0].textContent : ''),
      clear: () => {
        f[key] = '';
        f.page = 1;
        again();
      },
    };
  };
  const filters = filterPanel('runs', 'Filter by kind, outcome and task', [
    row('Kind', 'kind', [['', 'Every kind'], ...TASK_KINDS.map(([k, n]) => [k, n])], 'Only this kind'),
    row('Outcome', 'status', [['', 'Every status'], ...TASK_ENDED], 'Only this outcome'),
    row(
      'Task',
      'task',
      [['', 'Every task'], ...Object.entries(names).sort((a, b) => a[1].localeCompare(b[1]))],
      'Only this task',
    ),
  ]);
  const newer = signButton('‹', 'The page before: newer runs', () => {
    f.page -= 1;
    again();
  });
  const older = signButton('›', 'The next page: older runs', () => {
    f.page += 1;
    again();
  });
  const toolbar = el('div', { className: 'toolbar history-toolbar' }, [
    ...filters.nodes,
    historyRefresh(again),
    newer,
    el('span', {
      className: 'muted',
      tip: 'Page and runs',
      textContent: `${data.page} of ${pages} (${data.totalRecords.toLocaleString()})`,
    }),
    older,
  ]);
  newer.disabled = f.page <= 1;
  older.disabled = f.page >= pages;
  page.replaceChildren(
    activityHead(tabs, toolbar),
    data.records.length
      ? el('table', { className: 'activity tasks sticky-head' }, [
          el('thead', {}, [
            el(
              'tr',
              {},
              ['When', 'Task', 'Kind', 'Why', 'Outcome', 'Took', 'What it did'].map((h) =>
                el('th', { textContent: h }),
              ),
            ),
          ]),
          el(
            'tbody',
            {},
            data.records.map((r) =>
              el('tr', {}, [
                el('td', { className: 'muted', textContent: dateTime(r.startedAt || r.queuedAt) }),
                el('td', { textContent: r.name }),
                el('td', {}, [kindBadge(r.kind)]),
                el('td', { className: 'muted', textContent: runCause(r) }),
                el('td', {}, [runStatus(r.status)]),
                el('td', { className: 'muted', textContent: span(r.durationMs) }),
                el('td', { className: 'muted small', textContent: r.message || '' }),
              ]),
            ),
          ),
        ])
      : el('p', { className: 'empty', textContent: 'No run matches.' }),
  );
  onChange = (change) => {
    if (change.entity === 'task' && f.page === 1 && ['completed', 'failed', 'cancelled'].includes(change.action)) {
      redraw(again);
    }
  };
}
