// Activity → History (orch.md decision 122).

/** The history page shown, kept when the page is drawn again. */
let historyPageNumber = 1;

/** The history's event filter. */
let historyEvent = '';

/** Sonarr's history events, by its numbers. */
const HISTORY_EVENTS = [
  ['', 'All events'],
  ['1', 'Grabbed'],
  ['2', 'Found on disk'],
  ['3', 'Imported'],
  ['4', 'Download failed'],
  ['5', 'File deleted'],
];

/**
 * Reads the list shown again, by hand (orch.md decision 214); it waits, faded, until the answer comes.
 *
 * @param {() => Promise<void>} read reads and draws it
 * @returns {HTMLElement} the button
 */
function historyRefresh(read) {
  const again = signButton('⟳', 'Refresh: read the list again now', async () => {
    again.disabled = true;
    page.querySelector('table.activity tbody')?.classList.add('reordering');
    try {
      await read();
    } catch (e) {
      page.querySelector('table.activity tbody')?.classList.remove('reordering');
      toast(e.message, true);
    } finally {
      again.disabled = false;
    }
  });
  return again;
}

/** The history's columns: Sonarr's sort key, heading, highest first; sorted by Catasonarr over every page. */
const HISTORY_COLUMNS = [
  ['date', 'Date', true],
  ['eventType', 'Event'],
  ['series', 'Series'],
  ['episode', 'Episode'],
  ['sourceTitle', 'Source'],
  ['quality', 'Quality', true],
  [null, 'Details'],
  [null, ''],
];

/** The most history records read at once and sorted in the browser (orch.md decision 144). */
const HISTORY_IN_BROWSER = 2000;

/** The history read whole, with the event filter it was read for; null when it is to be read again. */
let historyAll = null;

/** What each of the history's columns sorts by in the browser: as Catasonarr does over every page. */
const HISTORY_SORT = {
  date: (h) => Date.parse(h.date) || 0,
  eventType: (h) => h.eventType || '',
  series: (h) => (h.series ? h.series.sortTitle || h.series.title : ''),
  episode: (h) => [
    h.series ? h.series.sortTitle || h.series.title : '',
    h.episode ? h.episode.seasonNumber : -1,
    h.episode ? h.episode.episodeNumber : -1,
  ],
  sourceTitle: (h) => h.sourceTitle || '',
  quality: (h) => qualityOrder(h.quality),
};

/** The history's events by their name, where Sonarr's name says less than it should (orch.md decision 160). */
const HISTORY_EVENT_NAMES = { seriesFolderImported: 'File found on disk' };

/**
 * A history record's event, as the history shows it.
 *
 * @param {string} eventType Sonarr's name, e.g. grabbed
 * @returns {string} its name
 */
function historyEventName(eventType) {
  return HISTORY_EVENT_NAMES[eventType] || eventType;
}

/**
 * What a history record says beyond its title.
 *
 * @param {object} h the record
 * @returns {string} e.g. the message, or where it was imported
 */
function historyDetail(h) {
  const d = h.data || {};
  if (h.eventType === 'downloadFolderImported') {
    return d.importedPath || '';
  }
  if (h.eventType === 'seriesFolderImported') {
    return d.path || '';
  }
  if (h.eventType === 'episodeFileDeleted') {
    return d.reason || '';
  }
  if (h.eventType === 'grabbed') {
    return [d.indexer, d.downloadClientName].filter(Boolean).join(' · ');
  }
  return d.message || '';
}

/**
 * The history, a page at a time.
 *
 * @param {HTMLElement} tabs the tabs
 */
async function historyView(tabs) {
  const pageSize = 50;
  const order = activityOrder('history', { sort: 'date', desc: true });
  const eventQuery = historyEvent ? `&eventType=${historyEvent}` : '';
  // lightSeries: only each series' id and titles, Catasonarr's own (orch.md decision 142)
  const base = '/api/v3/history?includeSeries=true&lightSeries=true&includeEpisode=true';
  // Up to HISTORY_IN_BROWSER records the history is read once and sorted and paged here, at once; beyond that
  // Catasonarr sorts it over every page (orch.md decisions 139 and 144)
  if (!historyAll || historyAll.event !== historyEvent) {
    const first = await api(
      'GET',
      `${base}&page=1&pageSize=${HISTORY_IN_BROWSER}&sortKey=date&sortDirection=descending${eventQuery}`,
    );
    historyAll = {
      event: historyEvent,
      records: first.totalRecords <= HISTORY_IN_BROWSER ? first.records : null,
    };
  }
  let records;
  let total;
  if (historyAll.records) {
    const all = sortedRecords(historyAll.records, HISTORY_SORT, order);
    total = all.length;
    records = all.slice((historyPageNumber - 1) * pageSize, historyPageNumber * pageSize);
  } else {
    const sortQuery = `&sortKey=${order.sort || 'date'}&sortDirection=${order.desc ? 'descending' : 'ascending'}`;
    const data = await api('GET', `${base}&page=${historyPageNumber}&pageSize=${pageSize}${sortQuery}${eventQuery}`);
    records = data.records;
    total = data.totalRecords;
  }
  const pages = Math.max(1, Math.ceil(total / pageSize));
  const filter = select(HISTORY_EVENTS, historyEvent, { tip: 'Show only one kind of event' });
  filter.addEventListener('change', () => {
    historyEvent = filter.value;
    historyPageNumber = 1;
    historyView(tabs);
  });
  const rows = records.map((h) =>
    el('tr', {}, [
      el('td', { textContent: dateTime(h.date) }),
      el('td', { textContent: historyEventName(h.eventType) }),
      el('td', {}, [
        h.series
          ? el('a', { href: `#/series/${h.seriesId}`, textContent: h.series.title, tip: 'Open the series' })
          : '',
      ]),
      el('td', { textContent: h.episode ? episodeCode(h.episode) : '' }),
      el('td', { className: 'release-title', textContent: h.sourceTitle }),
      el('td', { textContent: qualityName(h.quality) }),
      el('td', { className: 'muted small', textContent: historyDetail(h) }),
      el('td', {}, [
        h.eventType === 'grabbed'
          ? button(
              'Mark as failed',
              'Blocklist this release and search for another one; asks first',
              async () => {
                if (!window.confirm(`Mark ${h.sourceTitle} as failed?`)) {
                  return;
                }
                try {
                  await api('POST', `/api/v3/history/failed/${h.id}`);
                  toast('Marked as failed');
                  route();
                } catch (e) {
                  toast(e.message, true);
                }
              },
              'danger',
            )
          : null,
      ]),
    ]),
  );
  const go = async (n) => {
    historyPageNumber = n;
    await historyView(tabs);
    window.scrollTo(0, 0);
  };
  const thead = el('thead');
  const tbody = el('tbody', {}, rows);
  const sorted = async () => {
    historyPageNumber = 1;
    if (!historyAll.records) {
      // Catasonarr sorts it: the arrow moves at once, and the rows shown fade until the new order comes
      thead.replaceChildren(sortingHeadings(HISTORY_COLUMNS, order, 'history', sorted));
      tbody.classList.add('reordering');
    }
    const y = window.scrollY;
    await historyView(tabs);
    window.scrollTo(0, y);
  };
  thead.append(sortingHeadings(HISTORY_COLUMNS, order, 'history', sorted));
  const previous = signButton('‹', 'The previous page', () => go(historyPageNumber - 1));
  const next = signButton('›', 'The next page', () => go(historyPageNumber + 1));
  previous.disabled = historyPageNumber <= 1;
  next.disabled = historyPageNumber >= pages;
  const toolbar = el('div', { className: 'toolbar history-toolbar' }, [
    historyKindSelect('files'),
    filter,
    el('span', { className: 'toolbar-space' }),
    historyRefresh(async () => {
      historyAll = null;
      await historyView(tabs);
    }),
    previous,
    el('span', {
      className: 'muted',
      tip: 'Page and records',
      textContent: `${historyPageNumber} of ${pages} (${total.toLocaleString()})`,
    }),
    next,
  ]);
  page.replaceChildren(
    activityHead(tabs, toolbar),
    rows.length
      ? el('table', { className: 'activity sticky-head' }, [thead, tbody])
      : el('p', { className: 'empty', textContent: 'No history yet.' }),
  );
  onChange = (change) => {
    if (['download', 'release', 'episodefile', 'blocklist'].includes(change.entity)) {
      historyAll = null; // read again, with what changed
      if (historyPageNumber === 1) {
        redraw(() => historyView(tabs));
      }
    }
  };
}
