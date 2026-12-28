// Activity → History → Everything (orch.md decision 213): all that Catasonarr did, from Cataudit's audit trail, which
// keeps every event for good. The filters are in the address, so a notice, a series' page or a link opens the list on
// what it is about: #/activity/history?show=all&seriesId=12&kind=episodefile.added

/** How many changes a page shows. */
const CHANGES_PAGE = 50;

/** The background runs and the commands no one asked for by hand: left out until asked for. */
const CHANGES_BACKGROUND = [
  'task',
  'rss',
  'recyclebin',
  'statistics',
  'tautulli.synced',
  'command@app',
  'command@apiKey',
];

/** What changes are about, where the event's own word says less than it should. */
const CHANGE_ENTITIES = {
  episodefile: 'episode file',
  rootfolder: 'root folder',
  nameformat: 'file name format',
  pendingrelease: 'held release',
  recyclebin: 'recycle bin',
};

/** Who made a change, for the filter: as the notices' rules name them. */
const CHANGE_WHOS = [
  ['', 'Anyone'],
  ['user', 'People'],
  ['apiKey', 'API keys'],
  ['recyclarr', 'Recyclarr'],
  ['app', 'Catasonarr itself'],
];

/** The kinds of change made so far, for the filter; read once. */
let changeKinds = null;

/** The changes whose details are open, by id: still open when the list is drawn again. */
const openChanges = new Set();

/** When the list is read again after a change: Cataudit stores it a moment after the page is told. */
let changesTimer = null;

/**
 * The address of the whole history on some changes.
 *
 * @param {object} filters kind (a list), text, who, seriesId, trackingId, from, to, background, summary, page (from 0); and
 *   for the pages after the first, until, the instant they stop at (orch.md decision 215), and olderThan or newerThan,
 *   the place they start from (decision 216)
 * @returns {string} e.g. #/activity/history?show=all&seriesId=12
 */
function changesHref(filters = {}) {
  const query = new URLSearchParams({ show: 'all' });
  Object.entries(filters).forEach(([key, value]) => {
    if (Array.isArray(value)) {
      value.forEach((v) => query.append(key, v));
    } else if (value) {
      query.set(key, value);
    }
  });
  return `#/activity/history?${query}`;
}

/**
 * The filters an address asks for.
 *
 * @param {URLSearchParams} query the address' query
 * @returns {object} the filters, as changesHref() takes them
 */
function changesFilters(query) {
  const filters = { kind: query.getAll('kind'), page: Number(query.get('page')) || 0 };
  [
    'text',
    'who',
    'seriesId',
    'trackingId',
    'from',
    'to',
    'background',
    'summary',
    'until',
    'olderThan',
    'newerThan',
  ].forEach((key) => {
    filters[key] = query.get(key) || '';
  });
  return filters;
}

/**
 * A day or an instant of the filters as Cataudit takes it: a day is the browser's, from its first minute.
 *
 * @param {string} value 2026-12-22, or an instant
 * @param {number} days added to a day: 1 for the end of a range, whose day counts whole
 * @returns {string} the instant
 */
function changesInstant(value, days) {
  const day = value.match(/^(\d{4})-(\d{2})-(\d{2})$/);
  return day ? new Date(Number(day[1]), Number(day[2]) - 1, Number(day[3]) + days).toISOString() : value;
}

/**
 * The search the filters make.
 *
 * @param {object} f the filters
 * @param {boolean} [count] whether to count them all; the dearest part, so once is enough
 * @param {number} [size] how many changes
 * @returns {string} the API's address
 */
function changesQuery(f, count = true, size = CHANGES_PAGE) {
  const query = new URLSearchParams({ size, count });
  const place = f.page > 0 && ['olderThan', 'newerThan'].find((k) => f[k]);
  if (place) {
    query.set(place, f[place]);
  } else {
    query.set('page', f.page);
  }
  f.kind.forEach((k) => query.append('kind', k));
  ['text', 'who', 'seriesId', 'trackingId'].filter((k) => f[k]).forEach((k) => query.set(k, f[k]));
  if (f.from) {
    query.set('from', changesInstant(f.from, 0));
  }
  const ends = [f.to && changesInstant(f.to, 1), f.page > 0 && f.until].filter(Boolean);
  if (ends.length) {
    query.set('to', new Date(Math.min(...ends.map((e) => Date.parse(e)))).toISOString());
  }
  // A kind asked for, or all of a run, is shown whole
  if (!f.background && !f.kind.length && !f.trackingId) {
    CHANGES_BACKGROUND.forEach((k) => query.append('without', k));
  }
  return `/api/v1/changes?${query}`;
}

/**
 * Just after the newest of some changes: where the pages after the first stop, so that what happens meanwhile does not
 * push the list down (orch.md decision 215).
 *
 * @param {Array<object>} items the changes, newest first
 * @returns {string} the instant, empty without changes
 */
function changesUntil(items) {
  return items.length ? new Date(Date.parse(items[0].time) + 1).toISOString() : '';
}

/**
 * A change's place in the list, from which the next or the previous page is read (orch.md decision 216).
 *
 * @param {object} [c] the change
 * @returns {string} its time and id, empty without a change
 */
function changePlace(c) {
  return c ? `${c.time}_${c.id}` : '';
}

/**
 * A kind of change in words.
 *
 * @param {string} entity e.g. episodefile
 * @param {string} action e.g. filesIgnored
 * @returns {string} e.g. episode file: files ignored
 */
function changeName(entity, action) {
  return `${CHANGE_ENTITIES[entity] || entity}: ${action.replace(/([A-Z])/g, (c) => ` ${c.toLowerCase()}`)}`;
}

/**
 * The series a change is about.
 *
 * @param {object} c the change
 * @returns {string|null} its id
 */
function changeSeries(c) {
  const all = [c.details, c.after, c.before].filter(Boolean);
  const named = all.find((v) => v.seriesId);
  if (named) {
    return named.seriesId;
  }
  if (c.entity !== 'series') {
    return null;
  }
  const own = all.find((v) => v.id);
  const inSubject = (c.subject || '').match(/\((\d+)\)$/);
  return own ? own.id : inSubject ? inSubject[1] : null;
}

/**
 * What a change says, in short: what it changed, or its first details.
 *
 * @param {object} c the change
 * @returns {string} e.g. added 17 · removed 0 · not added 3
 */
function changeSummary(c) {
  const short = (v) => (v.length > 60 ? `${v.slice(0, 59)}…` : v);
  if (c.before && c.after) {
    return changedKeys(c)
      .slice(0, 3)
      .map((k) => `${k}: ${short(c.before[k] || '—')} → ${short(c.after[k] || '—')}`)
      .join(' · ');
  }
  return Object.entries(c.details || c.after || c.before || {})
    .filter(([k, v]) => v && !['seriesId', 'id', 'path', 'relativePath'].includes(k) && !k.startsWith('notAdded.'))
    .slice(0, 4)
    .map(([k, v]) => `${k} ${short(v)}`)
    .join(' · ');
}

/**
 * The values a change made different.
 *
 * @param {object} c a change with before and after
 * @returns {Array<string>} their names
 */
function changedKeys(c) {
  return [...new Set([...Object.keys(c.before), ...Object.keys(c.after)])].filter((k) => c.before[k] !== c.after[k]);
}

/**
 * A small table of names and values.
 *
 * @param {string} title above it
 * @param {Array<string>} headings its columns
 * @param {Array<Array<string>>} rows its rows
 * @returns {HTMLElement} the table
 */
function changeTable(title, headings, rows) {
  return el('div', {}, [
    el('h3', { textContent: title }),
    el('table', { className: 'change-values' }, [
      el('thead', {}, [
        el(
          'tr',
          {},
          headings.map((h) => el('th', { className: 'change-cell', textContent: h })),
        ),
      ]),
      el(
        'tbody',
        {},
        rows.map((r) =>
          el(
            'tr',
            {},
            r.map((v) => el('td', { className: 'change-cell', textContent: v })),
          ),
        ),
      ),
    ]),
  ]);
}

/**
 * All a change says: what it made different, its values, and a rescan's files that were not added, with why.
 *
 * @param {object} c the change
 * @returns {HTMLElement} the details
 */
function changeDetails(c) {
  const parts = [];
  if (c.before && c.after) {
    const keys = changedKeys(c);
    parts.push(
      keys.length
        ? changeTable(
            'What changed',
            ['', 'Before', 'After'],
            keys.map((k) => [k, c.before[k] || '—', c.after[k] || '—']),
          )
        : el('p', { className: 'muted', textContent: 'Saved with nothing different.' }),
    );
  } else if (c.before || c.after) {
    parts.push(changeTable(c.after ? 'As created' : 'As it was', ['', 'Value'], Object.entries(c.after || c.before)));
  }
  const details = Object.entries(c.details || {});
  const notAdded = details.filter(([k]) => k.startsWith('notAdded.'));
  const others = details.filter(([k, v]) => v && !k.startsWith('notAdded.'));
  if (notAdded.length) {
    parts.push(
      changeTable(
        `Files not added (${notAdded.length})`,
        ['File', 'Why'],
        notAdded.map(([k, v]) => [k.slice('notAdded.'.length), v]),
      ),
    );
  }
  if (others.length) {
    parts.push(changeTable('Details', ['', 'Value'], others));
  }
  const seriesId = changeSeries(c);
  const links = [
    c.trackingId
      ? el('a', {
          href: changesHref({ trackingId: c.trackingId }),
          textContent: 'All that came with it',
          tip: 'Every change of the same run: the rest of its rescan, or a search with its grab and its import',
        })
      : null,
    seriesId
      ? el('a', {
          href: changesHref({ seriesId }),
          textContent: 'Only this series’ changes',
          tip: 'Everything that happened to this series',
        })
      : null,
    seriesId ? el('a', { href: `#/series/${seriesId}`, textContent: 'Open the series', tip: 'Its page' }) : null,
  ].filter(Boolean);
  if (links.length) {
    parts.unshift(el('p', { className: 'change-links' }, links));
  }
  return el('div', { className: 'change-details' }, parts);
}

/**
 * A change's rows: what happened, and its details when open.
 *
 * @param {object} c the change
 * @returns {Array<HTMLElement>} two rows
 */
function changeRows(c) {
  const holder = el('td', { colSpan: 6 });
  const details = el('tr', { className: 'change-more' }, [holder]);
  const toggle = el('button', {
    type: 'button',
    className: 'icon-button',
    tip: 'All it says: before and after, files',
  });
  const show = (open) => {
    toggle.textContent = open ? '▾' : '▸';
    toggle.setAttribute('aria-expanded', String(open));
    toggle.setAttribute('aria-label', `Details of ${c.subject || c.entity}`);
    details.hidden = !open;
    if (open && !holder.firstChild) {
      holder.append(changeDetails(c));
    }
  };
  toggle.addEventListener('click', () => {
    const open = !openChanges.has(c.id);
    if (open) {
      openChanges.add(c.id);
    } else {
      openChanges.delete(c.id);
    }
    show(open);
  });
  show(openChanges.has(c.id));
  return [
    el('tr', {}, [
      el('td', {}, [toggle]),
      el('td', { className: 'change-date', textContent: dateTime(c.time) }),
      el('td', { textContent: changeName(c.entity, c.action) }),
      el('td', { className: 'release-title', textContent: c.subject || '' }),
      el('td', { textContent: actorName(c.actor) }),
      el('td', { className: 'muted small change-summary', textContent: changeSummary(c) }),
    ]),
    details,
  ];
}

/**
 * The choice between Sonarr's history and everything, first in either's toolbar.
 *
 * @param {string} shown files or all
 * @returns {HTMLElement} the select
 */
function historyKindSelect(shown) {
  const choice = select(
    [
      ['files', 'Downloads and files'],
      ['all', 'Everything'],
    ],
    shown,
    { tip: 'Grabs, imports and deleted files; or everything Catasonarr did, also what the notices told' },
  );
  choice.addEventListener('change', () => {
    window.location.hash = choice.value === 'all' ? changesHref() : '#/activity/history';
  });
  return choice;
}

/**
 * What the list is narrowed to besides the fields: a series, a run, or a notice's changes; ✕ takes it off.
 *
 * @param {object} f the filters
 * @param {Function} off given the filters to clear
 * @returns {HTMLElement} the marks, empty without any
 */
function changesMarks(f, off) {
  const marks = el('div', { className: 'change-marks' });
  const mark = (text, tip, cleared) => {
    const label = el('span', { textContent: text });
    marks.append(
      el('span', { className: 'change-mark' }, [
        label,
        el('button', {
          type: 'button',
          textContent: '✕',
          tip,
          'aria-label': `${tip}: ${text}`,
          onclick: () => off(cleared),
        }),
      ]),
    );
    return label;
  };
  if (f.seriesId) {
    const label = mark(`Series ${f.seriesId}`, 'Show every series', { seriesId: '' });
    api('GET', `/api/v3/series/${f.seriesId}`)
      .then((s) => {
        label.textContent = s.title;
      })
      .catch(() => {}); // deleted since: its number says enough
  }
  if (f.trackingId) {
    mark('All that came together', 'Show every change', { trackingId: '' });
  }
  if (f.kind.length > 1 || f.kind.some((k) => k.includes('@')) || f.from.includes('T')) {
    mark('What the notice told', 'Show every change', { kind: [], from: '', to: '' });
  }
  return marks;
}

/**
 * The days chosen, for their chip.
 *
 * @param {string} from the first day, e.g. 2026-12-22, or empty
 * @param {string} to the last, or empty
 * @returns {string} e.g. 22/12 – 28/12, with the year when it is not this one; empty without either
 */
function changesDays(from, to) {
  const day = (value) => {
    const date = new Date(`${value}T00:00:00`);
    const year = date.getFullYear() === new Date().getFullYear() ? undefined : 'numeric';
    return date.toLocaleDateString(undefined, { day: '2-digit', month: '2-digit', year });
  };
  if (from && to) {
    return from === to ? day(from) : `${day(from)} – ${day(to)}`;
  }
  return from ? `From ${day(from)}` : to ? `Up to ${day(to)}` : '';
}

/**
 * Everything Catasonarr did, newest first, a page at a time.
 *
 * @param {HTMLElement} tabs the activity's tabs
 * @param {URLSearchParams} query the address' query: the filters
 */
async function changesView(tabs, query) {
  const f = changesFilters(query);
  if (!changeKinds) {
    changeKinds = await api('GET', '/api/v1/changes/kinds');
  }
  const list = el('div', { 'aria-live': 'polite' });
  const paging = el('span', { className: 'muted' });
  const marks = el('div');
  let asked = 0;
  let last = 0;
  let total = -1; // of every page, until counted
  let shown = []; // the changes of the page shown
  let newest = ''; // just after the newest change of the first page shown
  const drawSummary = async () => {
    asked += 1;
    const mine = asked;
    let parts;
    try {
      parts = await changesSummary(f, (k) => {
        kind.value = k;
        changed({ kind: [k], summary: '' });
      });
    } catch (e) {
      parts = [el('p', { className: 'error', textContent: e.message })];
    }
    if (mine === asked) {
      list.replaceChildren(...parts);
    }
  };
  const draw = async () => {
    [previous, paging, next].forEach((node) => {
      node.hidden = Boolean(f.summary);
    });
    summary.textContent = f.summary ? 'List' : 'Summary';
    summary.dataset.tip = f.summary
      ? 'Back to the changes, one by one'
      : 'How many of each, and on which days, with these filters';
    if (f.summary) {
      await drawSummary();
      return;
    }
    asked += 1;
    const mine = asked;
    let found;
    try {
      // A later page without its instant (just refreshed, or an older link) takes the newest change's now
      if (f.page > 0 && !f.until) {
        const until = changesUntil((await api('GET', changesQuery({ ...f, page: 0 }, false, 1))).items);
        if (mine !== asked) {
          return;
        }
        f.until = until;
        window.history.replaceState(null, '', changesHref(f));
      }
      found = await api('GET', changesQuery(f, f.page === 0 || total < 0));
    } catch (e) {
      if (mine === asked) {
        list.replaceChildren(el('p', { className: 'error', textContent: e.message }));
      }
      return;
    }
    if (mine !== asked) {
      return; // the filters changed meanwhile
    }
    if (found.total >= 0) {
      total = found.total;
    }
    shown = found.items;
    last = Math.max(0, Math.ceil(total / CHANGES_PAGE) - 1);
    if (f.page === 0) {
      newest = changesUntil(found.items);
    }
    paging.textContent = `${f.page + 1} of ${last + 1} (${total.toLocaleString()})`;
    paging.dataset.tip = f.page > 0 && f.until ? `Page and changes, as of ${dateTime(f.until)}` : 'Page and changes';
    previous.disabled = f.page <= 0;
    next.disabled = f.page >= last;
    list.replaceChildren(
      found.items.length
        ? el('table', { className: 'activity sticky-head changes' }, [
            el('thead', {}, [
              el('tr', {}, [
                el('th', { textContent: '' }),
                ...['Date', 'What', 'About', 'By', 'Details'].map((h) => el('th', { textContent: h })),
              ]),
            ]),
            el('tbody', {}, found.items.flatMap(changeRows)),
          ])
        : el('p', { className: 'empty', textContent: 'No change like that.' }),
    );
  };
  // The address follows the filters, so Back, a reload or a copied link keep them; the page is not drawn again whole
  const changed = async (values) => {
    Object.assign(f, { page: 0, until: '', olderThan: '', newerThan: '' }, values);
    window.history.replaceState(null, '', changesHref(f));
    marks.replaceChildren(changesMarks(f, cleared));
    filters.show();
    await draw();
  };
  const cleared = (values) => {
    if (values.kind) {
      kind.value = f.background ? '*' : '';
      from.value = '';
      to.value = '';
    }
    changed(values);
  };
  const go = async (n) => {
    // The first page is read whole again, with what is new; the others from the changes shown now
    const place = n > f.page ? { olderThan: changePlace(shown.at(-1)) } : { newerThan: changePlace(shown[0]) };
    await changed(n > 0 ? { page: n, until: f.until || newest, ...place } : {});
    window.scrollTo(0, 0);
  };
  const previous = signButton('‹', 'The previous page', () => go(f.page - 1));
  const next = signButton('›', 'The next page', () => go(f.page + 1));
  // Without days chosen, the summary is of the last 30 (orch.md decision 218)
  const summary = button('Summary', '', () => {
    if (!f.summary && !f.from && !f.to) {
      from.value = summaryStart();
      changed({ summary: '1', from: from.value });
    } else {
      changed({ summary: f.summary ? '' : '1' });
    }
  });
  const single = f.kind.length === 1 && changeKinds.includes(f.kind[0]) ? f.kind[0] : '';
  const kind = select(
    [
      ['', 'All but background runs'],
      ['*', 'All, background runs too'],
      ...changeKinds.map((k) => [k, changeName(...k.split('.'))]).sort((a, b) => a[1].localeCompare(b[1])),
    ],
    single || (f.background ? '*' : ''),
    { tip: 'Which changes: background runs are the scheduled tasks and the commands of the API keys' },
  );
  kind.addEventListener('change', () => {
    const notice = f.from.includes('T'); // its times go with its kinds
    changed({
      kind: ['', '*'].includes(kind.value) ? [] : [kind.value],
      background: kind.value === '*' ? '1' : '',
      ...(notice ? { from: '', to: '' } : {}),
    });
  });
  const who = select(CHANGE_WHOS, f.who, { tip: 'Who made the change' });
  who.addEventListener('change', () => changed({ who: who.value }));
  const text = textField(f.text, 'A series, a file, a release, a value: anywhere in the change', {
    type: 'search',
    placeholder: 'Search',
    className: 'queue-text-filter',
  });
  let typing = null;
  text.addEventListener('input', () => {
    clearTimeout(typing);
    typing = setTimeout(() => changed({ text: text.value.trim() }), 400);
  });
  const day = (value, tip) =>
    el('input', { type: 'date', value: value.includes('T') ? '' : value, tip, 'aria-label': tip });
  const from = day(f.from, 'From this day');
  const to = day(f.to, 'Up to this day, included');
  from.addEventListener('change', () => changed({ from: from.value }));
  to.addEventListener('change', () => changed({ to: to.value }));
  marks.append(changesMarks(f, cleared));
  const picked = (field) => (field.value ? field.selectedOptions[0].textContent : '');
  const filters = filterPanel('changes', 'Filter by what was changed, by whom and when', [
    {
      name: 'What',
      control: kind,
      shown: () => picked(kind),
      clear: () => {
        kind.value = '';
        changed({ kind: [], background: '' });
      },
    },
    {
      name: 'Who',
      control: who,
      shown: () => picked(who),
      clear: () => {
        who.value = '';
        changed({ who: '' });
      },
    },
    {
      name: 'Days',
      control: el('span', { className: 'change-days' }, [from, '–', to]),
      shown: () => changesDays(from.value, to.value),
      clear: () => {
        from.value = '';
        to.value = '';
        changed({ from: '', to: '' });
      },
    },
  ]);
  page.replaceChildren(
    activityHead(
      tabs,
      el('div', { className: 'toolbar history-toolbar' }, [
        historyKindSelect('all'),
        text,
        ...filters.nodes,
        summary,
        historyRefresh(() => {
          // The later pages start again from the newest change, and everything is counted again
          Object.assign(f, { until: '', olderThan: '', newerThan: '' });
          total = -1;
          return draw();
        }),
        previous,
        paging,
        next,
      ]),
    ),
    marks,
    list,
  );
  await draw();
  onChange = (change) => {
    // The background runs would read it again all the time; later pages, closed ranges and the summary stay as they are
    if (
      f.summary ||
      f.page > 0 ||
      f.to ||
      (!f.background && ['task', 'rss', 'recyclebin', 'statistics'].includes(change.entity))
    ) {
      return;
    }
    clearTimeout(changesTimer);
    changesTimer = setTimeout(() => redraw(draw), 1500);
  };
}
