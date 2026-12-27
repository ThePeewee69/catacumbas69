// Activity → History → Everything → Summary (orch.md decision 218): how many times each thing happened, and on which
// days, counted by Cataudit when asked for, with the list's own filters; and how much was watched, from Tautulli.

/**
 * The first of the last 30 days, which the summary is about unless days are chosen.
 *
 * @returns {string} e.g. 2026-11-28
 */
function summaryStart() {
  const day = new Date();
  day.setDate(day.getDate() - 29);
  return `${day.getFullYear()}-${String(day.getMonth() + 1).padStart(2, '0')}-${String(day.getDate()).padStart(2, '0')}`;
}

/**
 * Every day from the first to the last, those without events too; the days Cataudit counted, when they are too many.
 *
 * @param {Array<{name: string, count: number}>} days the days with events, oldest first
 * @param {object} f the filters: from and to
 * @returns {{bucket: string, parts: Array<{start: string, values: Array<number>}>}} the chart's parts, days or months
 */
function summaryParts(days, f) {
  const iso = (d) =>
    `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
  const counts = new Map(days.map((d) => [d.name, d.count]));
  const first = f.from ? new Date(changesInstant(f.from, 0)) : days.length ? chartDay(days[0].name) : new Date();
  const now = new Date();
  const asked = f.to ? new Date(changesInstant(f.to, 0)) : now;
  const last = asked > now ? now : asked;
  const daily = (last - first) / 86400000 <= 92;
  const parts = new Map();
  for (
    let d = new Date(first.getFullYear(), first.getMonth(), first.getDate());
    d <= last;
    d.setDate(d.getDate() + 1)
  ) {
    const key = daily ? iso(d) : `${iso(d).slice(0, 7)}-01`;
    parts.set(key, (parts.get(key) || 0) + (counts.get(iso(d)) || 0));
  }
  return { bucket: daily ? 'day' : 'month', parts: [...parts].map(([start, n]) => ({ start, values: [n] })) };
}

/**
 * How much was watched in the same days, by the day it was watched on; nothing without Tautulli.
 *
 * @param {object} f the filters
 * @returns {Promise<number|null>} the viewings, or null when they are not counted
 */
async function summaryViewings(f) {
  const query = new URLSearchParams();
  if (f.from) {
    query.set('from', changesInstant(f.from, 0));
  }
  if (f.to) {
    query.set('to', changesInstant(f.to, 1));
  }
  if (f.seriesId) {
    query.set('seriesId', f.seriesId);
  }
  try {
    const counted = await api('GET', `/api/v1/statistics/viewings/count?${query}`);
    return counted.configured ? counted.viewings : null;
  } catch {
    return null; // the events are shown without them
  }
}

/**
 * The summary of the changes the filters ask for.
 *
 * @param {object} f the filters, as changesFilters() reads them
 * @param {(kind: string) => void} open opens the list on one kind
 * @returns {Promise<Array<Node>>} the summary
 */
async function changesSummary(f, open) {
  const query = new URLSearchParams(changesQuery({ ...f, page: 0 }, false).split('?')[1]);
  ['page', 'size', 'count'].forEach((k) => query.delete(k));
  query.set('tz', timeZone());
  const [s, viewings] = await Promise.all([api('GET', `/api/v1/changes/summary?${query}`), summaryViewings(f)]);
  const events = `${s.total.toLocaleString()} event${s.total === 1 ? '' : 's'}`;
  const total = el('p', { className: 'summary-total' }, [events]);
  if (viewings !== null) {
    total.append(
      ' · ',
      el('a', {
        href: statisticsHref('watched', { from: f.from, to: f.to }),
        textContent: `${viewings.toLocaleString()} viewing${viewings === 1 ? '' : 's'}`,
        tip: 'Episodes watched in Plex in the same days, by whoever: see which',
      }),
    );
  }
  const narrowed = f.text || f.who || f.kind.length || f.trackingId;
  const { bucket, parts } = summaryParts(s.days, f);
  return [
    total,
    viewings !== null && narrowed
      ? el('p', {
          className: 'muted small',
          textContent: 'The viewings follow only the days and the series, not the other filters.',
        })
      : null,
    ...(s.total
      ? [
          chartPanel(`Events by ${bucket}`, [
            columnChart({
              title: `Events by ${bucket}`,
              bucket,
              parts,
              names: ['Events'],
              say: (n) => n.toLocaleString(),
              whole: true,
            }),
          ]),
          chartPanel(
            'What happened',
            [
              barChart(
                s.kinds.map((k) => ({
                  name: changeName(...k.name.split('.')),
                  value: k.count,
                  text: k.count.toLocaleString(),
                  tip: `${changeName(...k.name.split('.'))}: ${k.count.toLocaleString()}. Click to see them`,
                  open: () => open(k.name),
                })),
                20,
              ),
            ],
            'A click on one opens the list with only those.',
          ),
        ]
      : [el('p', { className: 'empty', textContent: 'Nothing like that in these days.' })]),
  ].filter(Boolean);
}
