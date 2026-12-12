// The badge of what runs in the background, in the top bar (orch.md decision 153).

/** When the badge reads again: once a burst of task events is over. */
let tasksBadgeTimer = null;

/** While a run says how far it is, the badge reads again every 2 s (orch.md decision 172). */
let tasksProgressTimer = null;

/** Reads what runs and waits, and shows the badge; hidden when nothing does. */
async function refreshTasksBadge() {
  const box = document.querySelector('[data-testid="tasks"]');
  if (!box) {
    return;
  }
  let runs;
  try {
    runs = await api('GET', '/api/v1/tasks/now');
  } catch {
    return;
  }
  const running = runs.filter((r) => r.status === 'running');
  clearTimeout(tasksProgressTimer);
  if (running.some((r) => r.percent !== null && r.percent !== undefined)) {
    tasksProgressTimer = setTimeout(refreshTasksBadge, 2000);
  }
  if (!runs.length) {
    box.replaceChildren();
    return;
  }
  const panel = el('div', { className: 'tasks-panel', hidden: !box.querySelector('.tasks-panel:not([hidden])') }, [
    el('table', { className: 'activity tasks' }, [el('tbody', {}, openRows(runs))]),
    el('a', {
      className: 'tasks-panel-link',
      href: '#/system',
      textContent: 'System → Tasks',
      tip: 'What runs, what is scheduled, the history',
    }),
  ]);
  const badge = el('button', {
    type: 'button',
    className: running.length ? 'tasks-badge busy' : 'tasks-badge',
    textContent: String(runs.length),
    tip: `${running.length} running, ${runs.length - running.length} waiting: click to see them`,
    'aria-label': `${runs.length} background tasks`,
    onclick: (e) => {
      e.stopPropagation();
      panel.hidden = !panel.hidden;
    },
  });
  box.replaceChildren(badge, panel);
}

/** Reads the badge again soon: after a task or command changes. */
function tasksBadgeSoon() {
  clearTimeout(tasksBadgeTimer);
  tasksBadgeTimer = setTimeout(refreshTasksBadge, 400);
}

document.addEventListener('click', (e) => {
  const panel = document.querySelector('.tasks-panel');
  if (panel && !panel.hidden && !e.target.closest('.tasks-indicator')) {
    panel.hidden = true;
  }
});
