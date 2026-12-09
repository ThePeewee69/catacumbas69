// What a page shows while it loads, and when it did not load (orch.md decisions 127 and 129).

/**
 * What a page shows while it loads (orch.md decision 129): the grid's shape with a shine passing over it where posters
 * come, the symbol beating softly elsewhere.
 *
 * @param {string} name the page: series, add, import, detail, calendar, activity or settings
 * @returns {HTMLElement} the view
 */
function loadingView(name) {
  if (name === 'series') {
    return el('div', { className: 'loading', 'aria-label': 'Loading' }, [
      el('div', { className: 'skeleton skeleton-bar' }),
      el(
        'div',
        { className: 'grid' },
        Array.from({ length: 18 }, () => el('div', { className: 'skeleton skeleton-card' })),
      ),
    ]);
  }
  if (name === 'calendar') {
    return el('div', { className: 'loading', 'aria-label': 'Loading' }, [
      el('div', { className: 'skeleton skeleton-bar' }),
      el(
        'div',
        { className: 'cal-grid' },
        Array.from({ length: 35 }, () => el('div', { className: 'skeleton skeleton-day' })),
      ),
    ]);
  }
  return el('div', { className: 'loading loading-symbol', 'aria-label': 'Loading' }, [
    el('img', { src: 'catasonarr-icon.svg', alt: '', width: 72, height: 72 }),
    el('p', { className: 'muted', textContent: 'Loading…' }),
  ]);
}

/**
 * When a call failed, for the logs (orch.md decision 129): the time (here and in UTC), the call, its answer's code
 * and its trace id, with Copy details and, when there is a trace id, the request in Grafana (Tempo).
 *
 * @param {object} request method, path, time, status and traceId of the call
 * @returns {{list: HTMLElement, actions: HTMLElement}} the details and their buttons
 */
function problemDetails(request) {
  const rows = [
    ['When', `${request.time.toLocaleString()} (${request.time.toISOString()})`],
    ['Request', `${request.method} ${request.path}`],
    ['Answer', request.status ? String(request.status) : 'none'],
    ['Trace id', request.traceId || '—'],
  ];
  const text = rows.map(([k, v]) => `${k}: ${v}`).join('\n');
  const copy = button('Copy details', 'Copy the time, the request, the answer and the trace id', () =>
    navigator.clipboard.writeText(text).then(
      () => toast('Details copied'),
      (e) => toast(e.message, true),
    ),
  );
  const grafana =
    request.traceId && versionInfo && versionInfo.grafanaUrl
      ? el('a', {
          className: 'button-link',
          href: traceUrl(versionInfo.grafanaUrl, request.traceId),
          target: '_blank',
          rel: 'noopener',
          textContent: 'Open in Grafana',
          tip: 'This request in Grafana (Tempo), step by step; from there, its logs in Loki',
        })
      : null;
  return {
    list: el(
      'dl',
      { className: 'problem-details' },
      rows.flatMap(([k, v]) => [el('dt', { textContent: k }), el('dd', { textContent: v })]),
    ),
    actions: el('span', { className: 'problem-actions' }, [copy, grafana]),
  };
}

/**
 * Grafana's Explore on a trace in Tempo.
 *
 * @param {string} grafana Grafana's address
 * @param {string} traceId the trace id
 * @returns {string} the address
 */
function traceUrl(grafana, traceId) {
  const pane = {
    datasource: 'tempo',
    queries: [{ refId: 'A', datasource: { type: 'tempo', uid: 'tempo' }, queryType: 'traceql', query: traceId }],
    range: { from: 'now-6h', to: 'now' },
  };
  return `${grafana}/explore?schemaVersion=1&orgId=1&panes=${encodeURIComponent(JSON.stringify({ a: pane }))}`;
}

/**
 * What a page that did not load shows: when Catasonarr is not answering (restarting after a deploy, or out of
 * reach), a card that tries again every 5 s; otherwise the error, with Try again.
 *
 * @param {Error} e what went wrong
 * @param {number} mine the page change it belongs to, so a later page stops its retries
 * @returns {HTMLElement} the card
 */
function problemCard(e, mine) {
  const down = e.unavailable || e instanceof TypeError;
  const status = el('p', { className: 'muted small' });
  const details = e.request ? problemDetails(e.request) : null;
  const card = el('div', { className: 'problem' }, [
    el('div', { className: 'problem-icon', textContent: '!', 'aria-hidden': 'true' }),
    el('h2', { textContent: down ? 'Catasonarr is not answering' : 'This page did not load' }),
    el('p', {
      textContent: down
        ? 'It may be restarting after a deploy, or meloes is out of reach. The page comes back by itself.'
        : e.message,
    }),
    status,
    el('div', { className: 'problem-actions' }, [
      button('Try again', 'Load this page again now', () => route(), 'primary'),
      details ? details.actions : null,
    ]),
    details ? details.list : null,
  ]);
  if (down) {
    let left = 5;
    status.textContent = `Trying again in ${left} s…`;
    const timer = setInterval(() => {
      if (generation !== mine) {
        clearInterval(timer);
        return;
      }
      left -= 1;
      status.textContent = left > 0 ? `Trying again in ${left} s…` : 'Trying again…';
      if (left <= 0) {
        clearInterval(timer);
        route();
      }
    }, 1000);
  }
  return card;
}
