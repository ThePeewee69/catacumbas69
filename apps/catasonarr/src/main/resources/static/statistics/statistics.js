// Statistics (orch.md decision 217): the space the series take, what is watched and what is not, from Tautulli, and
// the downloads. In the menu only once Tautulli's key is set and accepted (Settings → Tautulli).

/** The periods the charts offer. */
const STAT_PERIODS = [
  ['30d', 'Last 30 days'],
  ['12m', 'Last 12 months'],
  ['all', 'All'],
];

/** For how long nobody watched a series, for it to be unwatched. */
const UNWATCHED_MONTHS = [
  ['6', '6 months'],
  ['12', '12 months'],
  ['24', '24 months'],
];

/** Shows Statistics in the menu when Tautulli is set, and hides it when it is not. */
async function statisticsMenu() {
  try {
    const tautulli = await api('GET', '/api/v1/tautulli');
    document.querySelector('.sidebar-nav a[data-page="statistics"]').hidden = !tautulli.configured;
  } catch {
    // Catasonarr does not answer: the menu stays as it is
  }
}

/**
 * The browser's time zone, whose days the charts are cut into.
 *
 * @returns {string} e.g. Europe/Lisbon
 */
function timeZone() {
  return Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC';
}

/**
 * The address of one of the Statistics pages.
 *
 * @param {string} tab space, watched, unwatched or downloads
 * @param {object} [values] what follows ?: period, months, from, to
 * @returns {string} e.g. #/statistics/watched?period=30d
 */
function statisticsHref(tab, values = {}) {
  const query = new URLSearchParams(Object.entries(values).filter(([, v]) => v));
  return `#/statistics/${tab}${query.size ? `?${query}` : ''}`;
}

/**
 * Statistics: four pages, each worked out when it is opened.
 *
 * @param {string} tab space, watched, unwatched or downloads
 * @param {URLSearchParams} query the address' query
 */
async function statisticsPage(tab, query) {
  const tautulli = await api('GET', '/api/v1/tautulli');
  if (!tautulli.configured) {
    page.replaceChildren(
      el('div', { className: 'empty' }, [
        el('p', { textContent: 'Statistics needs Tautulli, which knows what is watched in Plex.' }),
        el('p', {}, [
          el('a', {
            href: '#/settings/tautulli',
            textContent: 'Set Tautulli’s address and key',
            tip: 'Settings → Tautulli',
          }),
        ]),
      ]),
    );
    onChange = (change) => {
      if (change.entity === 'tautulli') {
        redraw(() => statisticsPage(tab, query));
      }
    };
    return;
  }
  const tabs = tabBar(
    [
      ['space', 'Space', '#/statistics', 'What the series take on the disk, by series, quality and codec'],
      ['watched', 'Watched', '#/statistics/watched', 'What is watched in Plex: over the time, by series, by person'],
      ['unwatched', 'Unwatched', '#/statistics/unwatched', 'The series nobody has watched for long, and their space'],
      ['downloads', 'Downloads', '#/statistics/downloads', 'What was grabbed, what failed, and from which indexers'],
    ],
    tab,
  );
  const views = { space: spaceView, watched: watchedView, unwatched: unwatchedView, downloads: downloadsView };
  const { controls, content } = await views[tab](query, tautulli);
  const opened = document.querySelector('.chart-slot[aria-expanded="true"]')?.dataset.start;
  page.replaceChildren(
    activityHead(tabs, el('div', { className: 'toolbar statistics-toolbar' }, controls)),
    ...content,
  );
  // Drawn again, what was open stays open
  document.querySelector(`.chart-slot[aria-expanded][data-start="${opened}"]`)?.click();
  onChange = (change) => {
    if (['tautulli', 'statistics'].includes(change.entity) && !document.querySelector('dialog[open]')) {
      redraw(() => statisticsPage(tab, query));
    }
  };
}

/**
 * The choice of a period, or of months, which the address keeps.
 *
 * @param {string} tab the page
 * @param {string} key period or months
 * @param {Array<[string, string]>} options the choices
 * @param {string} value the one chosen
 * @param {string} tip its tooltip
 * @returns {HTMLElement} the select
 */
function statisticsChoice(tab, key, options, value, tip) {
  const choice = select(options, value, { tip });
  choice.addEventListener('change', () => {
    window.location.hash = statisticsHref(tab, { [key]: choice.value });
  });
  return choice;
}

/**
 * The period an address asks for.
 *
 * @param {URLSearchParams} query the address' query
 * @returns {string} 30d, 12m or all
 */
function statisticsPeriod(query) {
  const asked = query.get('period');
  return STAT_PERIODS.some(([key]) => key === asked) ? asked : '12m';
}

/**
 * How fresh what Tautulli told is, when there is something to say.
 *
 * @param {object} tautulli its view: lastSuccess, failedSince, error and refused
 * @returns {HTMLElement|null} the warning
 */
function tautulliNote(tautulli) {
  if (tautulli.failedSince) {
    const asOf = tautulli.lastSuccess ? `These figures are as of ${dateTime(tautulli.lastSuccess)}. ` : '';
    return el('p', { className: 'statistics-warning', role: 'status' }, [
      el('strong', { textContent: tautulli.refused ? '⚠ Tautulli refuses the key. ' : '⚠ Tautulli does not answer. ' }),
      `${asOf}${tautulli.error || ''} `,
      el('a', { href: '#/settings/tautulli', textContent: 'Settings → Tautulli', tip: 'Test it, or change its key' }),
    ]);
  }
  return tautulli.lastSuccess
    ? null
    : el('p', { className: 'muted', role: 'status', textContent: 'Reading Tautulli’s history for the first time…' });
}

/**
 * The space the series take.
 *
 * @param {URLSearchParams} query the address' query
 * @returns {Promise<{controls: Array<Node>, content: Array<Node>}>} the page's parts
 */
async function spaceView(query) {
  const period = statisticsPeriod(query);
  const s = await api('GET', `/api/v1/statistics/space?${new URLSearchParams({ period, tz: timeZone() })}`);
  const uses = (list) =>
    list.map((u) => ({
      name: u.key,
      value: u.bytes,
      text: bytes(u.bytes),
      tip: `${u.key}: ${bytes(u.bytes)}, ${u.files.toLocaleString()} files`,
    }));
  const growth = s.growth.map((p) => ({ start: p.start, value: p.bytes }));
  const unit = bytesUnit(Math.max(0, ...growth.map((p) => p.value)));
  const unitName = { [1024 ** 4]: 'TB', [1024 ** 3]: 'GB', [1024 ** 2]: 'MB' }[unit];
  const estimated = s.growth.some((p) => !p.recorded);
  return {
    controls: [statisticsChoice('space', 'period', STAT_PERIODS, period, 'How far back the growth goes')],
    content: [
      el('div', { className: 'stats' }, [
        statTile('On the disk', bytes(s.bytes)),
        statTile('Episode files', s.files.toLocaleString()),
        statTile('Series with files', s.series.toLocaleString()),
      ]),
      chartPanel(
        'How it grew',
        [
          lineChart({
            title: 'Space used over the time',
            name: 'Space used',
            bucket: s.bucket,
            points: growth,
            say: (v) =>
              `${(v / unit).toLocaleString(undefined, { minimumFractionDigits: 2, maximumFractionDigits: 2 })} ${unitName}`,
            sayTick: (v) => `${Number((v / unit).toFixed(1)).toLocaleString()} ${unitName}`,
            unit,
          }),
        ],
        estimated
          ? `${s.recordedSince ? `Kept every day since ${chartDay(s.recordedSince).toLocaleDateString()}. Before that` : 'Until it has been kept for a day'}, it counts the files still here by the date they have on the disk: those deleted since are not in it.`
          : '',
      ),
      el('div', { className: 'chart-pair' }, [
        chartPanel('Largest series', [
          barChart(
            s.largest.map((l) => ({
              name: l.title,
              value: l.bytes,
              text: bytes(l.bytes),
              tip: `${l.title}: ${bytes(l.bytes)}, ${l.files.toLocaleString()} files`,
              href: `#/series/${l.seriesId}`,
            })),
          ),
        ]),
        el('div', {}, [
          chartPanel('By quality', [barChart(uses(s.qualities), 8)]),
          chartPanel('By video codec', [barChart(uses(s.codecs), 8)]),
        ]),
      ]),
    ],
  };
}

/**
 * What is watched.
 *
 * @param {URLSearchParams} query the address' query: period, or from and to (days, or instants)
 * @param {object} tautulli Tautulli's view
 * @returns {Promise<{controls: Array<Node>, content: Array<Node>}>} the page's parts
 */
async function watchedView(query, tautulli) {
  const [from, to] = ['from', 'to'].map((k) => query.get(k) || '');
  const period = statisticsPeriod(query);
  const asked = new URLSearchParams({ period, tz: timeZone() });
  if (from || to) {
    asked.set('from', from ? changesInstant(from, 0) : new Date(0).toISOString());
  }
  if (to) {
    asked.set('to', changesInstant(to, 1));
  }
  const s = await api('GET', `/api/v1/statistics/watched?${asked}`);
  const w = s.watched;
  const day = (v) => (v ? new Date(changesInstant(v, 0)).toLocaleDateString() : '…');
  const options = from || to ? [['', `${day(from)} – ${day(to)}`], ...STAT_PERIODS] : STAT_PERIODS;
  const episodes = (n) => `${n.toLocaleString()} episode${n === 1 ? '' : 's'}`;
  const list = el('div', { 'aria-live': 'polite' });
  const show = (part) => partViewings(list, part, s);
  return {
    controls: [statisticsChoice('watched', 'period', options, from || to ? '' : period, 'Which viewings')],
    content: [
      tautulliNote(tautulli),
      el('div', { className: 'stats' }, [
        statTile('Watched', hours(w.seconds)),
        statTile('Episodes', w.viewings.toLocaleString()),
        statTile('Series', w.series.length.toLocaleString()),
        statTile('People', w.people.length.toLocaleString()),
      ]),
      ...(w.viewings
        ? [
            chartPanel(
              `Hours watched by ${s.bucket}`,
              [
                columnChart({
                  title: `Hours watched by ${s.bucket}`,
                  bucket: s.bucket,
                  parts: w.parts.map((p) => ({ start: p.start, values: [p.seconds], viewings: p.viewings })),
                  names: ['Watched'],
                  say: hours,
                  sayTick: (v) => `${Number((v / HOUR).toFixed(1)).toLocaleString()} h`,
                  unit: HOUR,
                  more: (p) => episodes(p.viewings),
                  open: show,
                }),
              ],
              `A click on a ${s.bucket} lists what was watched in it.`,
            ),
            list,
            el('div', { className: 'chart-pair' }, [
              chartPanel(
                'Most watched series',
                [
                  barChart(
                    w.series.map((t) => ({
                      name: t.name,
                      value: t.seconds,
                      text: hours(t.seconds),
                      tip: `${t.name}: ${hours(t.seconds)}, ${episodes(t.viewings)}, ${t.others} ${t.others === 1 ? 'person' : 'people'}. Click for who and when`,
                      open: () => viewingsDialog(t, s.from, s.to),
                    })),
                  ),
                ],
                'A click on a series says who watched it and when.',
              ),
              chartPanel(
                'By person',
                [
                  barChart(
                    w.people.map((t) => ({
                      name: t.name,
                      value: t.seconds,
                      text: hours(t.seconds),
                      tip: `${t.name}: ${hours(t.seconds)}, ${episodes(t.viewings)}, ${t.others} series. Click for which`,
                      open: () => personDialog(t, s.from, s.to),
                    })),
                  ),
                ],
                'A click on a person lists the series watched.',
              ),
            ]),
          ]
        : [el('p', { className: 'empty', textContent: 'Nothing was watched to its end in this time.' })]),
      el('p', {
        className: 'muted small',
        textContent: `Only episodes watched to their end, as Tautulli marks them${s.since ? `; its history starts on ${date(s.since)}` : ''}.`,
      }),
    ].filter(Boolean),
  };
}

/**
 * What was watched in a day, a week or a month of the chart, under it: each episode, when and by whom, newest first.
 * A second click on the same part closes it.
 *
 * @param {HTMLElement} list where it goes
 * @param {{start: string, viewings: number}} part the part of the chart
 * @param {object} shown what the page shows: bucket, from, to and watched
 */
async function partViewings(list, part, shown) {
  const slots = [...document.querySelectorAll('.chart-slot[aria-expanded]')];
  const slot = slots.find((s) => s.dataset.start === part.start);
  const closes = !slot || slot.getAttribute('aria-expanded') === 'true';
  slots.forEach((s) => s.setAttribute('aria-expanded', String(s === slot && !closes)));
  if (closes) {
    list.replaceChildren();
    return;
  }
  const end = chartDay(part.start);
  if (shown.bucket === 'month') {
    end.setMonth(end.getMonth() + 1);
  } else {
    end.setDate(end.getDate() + (shown.bucket === 'week' ? 7 : 1));
  }
  // The first part and the last can be cut by the period
  const from = new Date(Math.max(chartDay(part.start), new Date(shown.from))).toISOString();
  const to = new Date(Math.min(end, new Date(shown.to))).toISOString();
  let viewings;
  try {
    viewings = await api('GET', `/api/v1/statistics/viewings?${new URLSearchParams({ from, to })}`);
  } catch (e) {
    slot.setAttribute('aria-expanded', 'false');
    list.replaceChildren();
    toast(e.message, true);
    return;
  }
  if (slot.getAttribute('aria-expanded') !== 'true') {
    return; // Another part was clicked meanwhile
  }
  const ids = new Map(shown.watched.series.map((t) => [t.name, t.seriesId]));
  const more = part.viewings > viewings.length ? `The newest ${viewings.length} of ${part.viewings}.` : '';
  list.replaceChildren(
    chartPanel(
      `Watched: ${chartLabel(part.start, shown.bucket, true)}`,
      [
        el('div', { className: 'viewings' }, [
          el('table', { className: 'activity' }, [
            el('thead', {}, [
              el(
                'tr',
                {},
                ['Episode', 'When', 'Who'].map((h) => el('th', { scope: 'col', textContent: h })),
              ),
            ]),
            el(
              'tbody',
              {},
              viewings.map((v) =>
                el('tr', {}, [
                  el('td', {}, [
                    ids.get(v.title)
                      ? el('a', { href: `#/series/${ids.get(v.title)}`, textContent: v.title, tip: 'Open the series' })
                      : v.title,
                    ` ${episodeCode({ seasonNumber: v.season, episodeNumber: v.episode })} ${v.episodeTitle || ''}`,
                  ]),
                  el('td', { className: 'change-date', textContent: dateTime(v.startedAt) }),
                  el('td', { textContent: v.person }),
                ]),
              ),
            ),
          ]),
        ]),
        button('Close', 'Close this list', () => slot.click()),
      ],
      more,
    ),
  );
}

/**
 * Who watched a series and when.
 *
 * @param {object} series its name in Plex and, when it is in the library, its id
 * @param {string} from the first instant
 * @param {string} to the end
 */
async function viewingsDialog(series, from, to) {
  let viewings;
  try {
    viewings = await api('GET', `/api/v1/statistics/viewings?${new URLSearchParams({ title: series.name, from, to })}`);
  } catch (e) {
    toast(e.message, true);
    return;
  }
  const dialog = modal(
    series.name,
    [
      el('div', { className: 'viewings' }, [
        el('table', { className: 'activity' }, [
          el('thead', {}, [
            el(
              'tr',
              {},
              ['When', 'Who', 'Episode', 'For'].map((h) => el('th', { scope: 'col', textContent: h })),
            ),
          ]),
          el(
            'tbody',
            {},
            viewings.map((v) =>
              el('tr', {}, [
                el('td', { className: 'change-date', textContent: dateTime(v.startedAt) }),
                el('td', { textContent: v.person }),
                el('td', {
                  textContent: `${episodeCode({ seasonNumber: v.season, episodeNumber: v.episode })} ${v.episodeTitle || ''}`,
                }),
                el('td', { className: 'change-date', textContent: hours(v.seconds) }),
              ]),
            ),
          ),
        ]),
      ]),
      viewings.length >= 500 ? el('p', { className: 'muted small', textContent: 'The newest 500.' }) : null,
      el('div', { className: 'toolbar' }, [
        series.seriesId
          ? el('a', {
              href: `#/series/${series.seriesId}`,
              textContent: 'Open the series',
              tip: 'Its page',
              onclick: () => dialog.close(),
            })
          : null,
        button('Close', 'Close this window', () => dialog.close()),
      ]),
    ].filter(Boolean),
    'wide',
  );
}

/**
 * The series a person watched in the page's time, the most watched first (orch.md decision 231). A click on one lists
 * under it the episodes that person watched (decision 232); a second one closes them.
 *
 * @param {{key: string, name: string, seconds: number, viewings: number, series: Array<object>}} person who, and each
 *   series
 * @param {string} from the first instant
 * @param {string} to the end
 */
function personDialog(person, from, to) {
  const cells = (tag, values) => values.map((v, i) => el(tag, { className: i ? 'change-date' : '' }, [v]));
  const row = (s) => {
    const name = el('button', {
      type: 'button',
      className: 'text-link',
      'aria-expanded': 'false',
      textContent: `▸ ${s.name}`,
    });
    const inside = el('td', { colSpan: 4 });
    const under = el('tr', { className: 'person-episodes', hidden: true }, [inside]);
    // The name's click, and Enter on it, come up to the row
    const line = el(
      'tr',
      {
        className: 'opens',
        tip: `The episodes ${person.name} watched`,
        onclick: async () => {
          under.hidden = !under.hidden;
          name.setAttribute('aria-expanded', String(!under.hidden));
          name.textContent = `${under.hidden ? '▸' : '▾'} ${s.name}`;
          if (under.hidden || inside.hasChildNodes()) {
            return;
          }
          inside.replaceChildren(el('span', { className: 'muted', textContent: 'Reading…' }));
          try {
            inside.replaceChildren(...(await personEpisodes(person, s, from, to, () => dialog.close())));
          } catch (e) {
            inside.replaceChildren();
            line.click();
            toast(e.message, true);
          }
        },
      },
      cells('td', [name, hours(s.seconds), s.viewings.toLocaleString(), dateTime(s.last)]),
    );
    return [line, under];
  };
  const dialog = modal(
    person.name,
    [
      el('p', {
        className: 'muted small',
        textContent: `${hours(person.seconds)}, ${person.viewings.toLocaleString()} episode${person.viewings === 1 ? '' : 's'}, ${person.series.length} series. A click on a series lists the episodes.`,
      }),
      el('div', { className: 'viewings' }, [
        el('table', { className: 'activity' }, [
          el('thead', {}, [el('tr', {}, cells('th', ['Series', 'Watched', 'Episodes', 'Last']))]),
          el('tbody', {}, person.series.flatMap(row)),
        ]),
      ]),
      el('div', { className: 'toolbar' }, [button('Close', 'Close this window', () => dialog.close())]),
    ],
    'wide',
  );
}

/**
 * The episodes of a series that a person watched, newest first.
 *
 * @param {{key: string}} person who
 * @param {{name: string, seriesId: number|null}} series which
 * @param {string} from the first instant
 * @param {string} to the end
 * @param {() => void} close closes the window, when the series' page is opened
 * @returns {Promise<Array<Node>>} the list and what follows it
 */
async function personEpisodes(person, series, from, to, close) {
  const asked = new URLSearchParams({ title: series.name, person: person.key, from, to });
  const viewings = await api('GET', `/api/v1/statistics/viewings?${asked}`);
  return [
    el(
      'ul',
      {},
      viewings.map((v) =>
        el('li', {}, [
          el('span', {
            textContent: `${episodeCode({ seasonNumber: v.season, episodeNumber: v.episode })} ${v.episodeTitle || ''}`,
          }),
          el('span', { className: 'muted', textContent: `${dateTime(v.startedAt)} · ${hours(v.seconds)}` }),
        ]),
      ),
    ),
    viewings.length < series.viewings
      ? el('p', { className: 'muted small', textContent: `The newest ${viewings.length} of ${series.viewings}.` })
      : null,
    series.seriesId
      ? el('a', {
          href: `#/series/${series.seriesId}`,
          textContent: 'Open the series',
          tip: 'Its page',
          onclick: close,
        })
      : null,
  ].filter(Boolean);
}

/**
 * The series nobody has watched for long: only shown, nothing is deleted here.
 *
 * @param {URLSearchParams} query the address' query
 * @param {object} tautulli Tautulli's view
 * @returns {Promise<{controls: Array<Node>, content: Array<Node>}>} the page's parts
 */
async function unwatchedView(query, tautulli) {
  const months = UNWATCHED_MONTHS.some(([key]) => key === query.get('months')) ? query.get('months') : '12';
  const s = await api('GET', `/api/v1/statistics/unwatched?months=${months}`);
  const order = activityOrder('unwatched', { sort: 'size', desc: true });
  const by = {
    series: (r) => r.title,
    size: (r) => r.bytes,
    files: (r) => r.files,
    watched: (r) => r.lastWatched || '',
    person: (r) => r.lastPerson || '',
    since: (r) => r.since,
  };
  const list = el('div');
  const draw = () =>
    list.replaceChildren(
      el('table', { className: 'activity sticky-head unwatched' }, [
        el('thead', {}, [
          sortingHeadings(
            [
              ['series', 'Series'],
              ['size', 'Space', true],
              ['files', 'Files', true],
              ['watched', 'Last watched', true],
              ['person', 'By'],
              ['since', 'Waiting since'],
            ],
            order,
            'unwatched',
            draw,
          ),
        ]),
        el(
          'tbody',
          {},
          sortedRecords(s.series, by, order).map((r) =>
            el('tr', {}, [
              el('td', {}, [el('a', { href: `#/series/${r.seriesId}`, textContent: r.title, tip: 'Open the series' })]),
              el('td', { className: 'change-date', textContent: bytes(r.bytes) }),
              el('td', { textContent: r.files.toLocaleString() }),
              el('td', { textContent: r.lastWatched ? date(r.lastWatched) : 'Never' }),
              el('td', { textContent: r.lastPerson || '—' }),
              el('td', { textContent: date(r.since) }),
            ]),
          ),
        ),
      ]),
    );
  if (s.series.length) {
    draw();
  } else {
    list.append(el('p', { className: 'empty', textContent: `Every series was watched in the last ${months} months.` }));
  }
  return {
    controls: [
      el('span', { className: 'muted', textContent: 'Not watched by anyone for' }),
      statisticsChoice('unwatched', 'months', UNWATCHED_MONTHS, months, 'For how long nobody watched them'),
    ],
    content: [
      tautulliNote(tautulli),
      el('div', { className: 'stats' }, [
        statTile('Series nobody watches', s.series.length.toLocaleString()),
        statTile('Space they take', bytes(s.bytes)),
      ]),
      el('p', {
        className: 'muted small',
        textContent: `Counted from the last time anyone watched the series or, when nobody did, from the day its last file arrived${s.since ? `. Tautulli’s history starts on ${date(s.since)}: what was watched before is not known` : ''}. Nothing is deleted here.`,
      }),
      list,
      s.unknown.length
        ? el('details', { className: 'chart-table' }, [
            el('summary', { textContent: `Watched in Plex, but no series here by that name (${s.unknown.length})` }),
            el('p', {
              className: 'muted small',
              textContent: 'If one of these is a series listed above, it is watched: its name in Plex is another.',
            }),
            el(
              'ul',
              {},
              s.unknown.map((t) => el('li', { textContent: t })),
            ),
          ])
        : null,
    ].filter(Boolean),
  };
}

/**
 * The downloads: grabbed and failed, over the time and by indexer.
 *
 * @param {URLSearchParams} query the address' query
 * @returns {Promise<{controls: Array<Node>, content: Array<Node>}>} the page's parts
 */
async function downloadsView(query) {
  const period = statisticsPeriod(query);
  const s = await api('GET', `/api/v1/statistics/downloads?${new URLSearchParams({ period, tz: timeZone() })}`);
  const d = s.downloads;
  const count = (n) => n.toLocaleString();
  const share = (i) => (i.grabbed ? `${Math.round((i.failed / i.grabbed) * 100)} %` : '—');
  const failing = d.indexers.filter((i) => i.failed).sort((a, b) => b.failed - a.failed);
  return {
    controls: [statisticsChoice('downloads', 'period', STAT_PERIODS, period, 'Which downloads')],
    content: [
      el('div', { className: 'stats' }, [
        statTile('Grabbed', count(d.grabbed)),
        statTile('Failed', count(d.failed)),
        statTile('Failed, of those grabbed', share(d)),
      ]),
      ...(d.grabbed || d.failed
        ? [
            chartPanel(`Downloads by ${s.bucket}`, [
              columnChart({
                title: `Downloads by ${s.bucket}`,
                bucket: s.bucket,
                parts: d.parts.map((p) => ({ start: p.start, values: [p.grabbed, p.failed] })),
                names: ['Grabbed', 'Failed'],
                say: count,
                whole: true,
              }),
            ]),
            el('div', { className: 'chart-pair' }, [
              chartPanel('Indexers that give the most', [
                barChart(
                  d.indexers
                    .filter((i) => i.grabbed)
                    .map((i) => ({
                      name: i.name,
                      value: i.grabbed,
                      text: count(i.grabbed),
                      tip: `${i.name}: ${count(i.grabbed)} grabbed, ${count(i.failed)} failed (${share(i)})`,
                    })),
                ),
              ]),
              chartPanel('Indexers that fail the most', [
                failing.length
                  ? barChart(
                      failing.map((i) => ({
                        name: i.name,
                        value: i.failed,
                        text: count(i.failed),
                        tip: `${i.name}: ${count(i.failed)} failed of ${count(i.grabbed)} grabbed (${share(i)})`,
                      })),
                    )
                  : el('p', { className: 'muted', textContent: 'None failed.' }),
              ]),
            ]),
          ]
        : [el('p', { className: 'empty', textContent: 'No downloads in this time.' })]),
      el('p', {
        className: 'muted small',
        textContent:
          'A download counts once however many episodes it has, and again each time it is grabbed. From Catasonarr’s own history.',
      }),
    ],
  };
}
