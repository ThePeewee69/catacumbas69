// Activity → Blocklist (orch.md decision 122).

/** The blocklist's columns: key, heading, highest first. */
const BLOCKLIST_COLUMNS = [
  ['date', 'Date', true],
  ['series', 'Series'],
  ['sourceTitle', 'Source'],
  ['quality', 'Quality', true],
  ['indexer', 'Indexer'],
  ['message', 'Why'],
  [null, ''],
];

/** What each of the blocklist's columns sorts by. */
const BLOCKLIST_SORT = {
  date: (b) => Date.parse(b.date) || 0,
  series: (b) => (b.series ? b.series.sortTitle || b.series.title : ''),
  sourceTitle: (b) => b.sourceTitle,
  quality: (b) => qualityOrder(b.quality),
  indexer: (b) => b.indexer || '',
  message: (b) => b.message || '',
};

/**
 * The blocklist.
 *
 * @param {HTMLElement} tabs the tabs
 */
async function blocklistView(tabs) {
  const data = await api('GET', '/api/v3/blocklist?page=1&pageSize=500&includeSeries=true');
  const unblock = async (ids) => {
    try {
      await api('DELETE', '/api/v3/blocklist/bulk', { ids });
      toast('Removed from the blocklist');
      route();
    } catch (e) {
      toast(e.message, true);
    }
  };
  const rowOf = (b) =>
    el('tr', {}, [
      el('td', { textContent: dateTime(b.date) }),
      el('td', {}, [
        b.series
          ? el('a', { href: `#/series/${b.seriesId}`, textContent: b.series.title, tip: 'Open the series' })
          : '',
      ]),
      el('td', { className: 'release-title', textContent: b.sourceTitle }),
      el('td', { textContent: qualityName(b.quality) }),
      el('td', { textContent: b.indexer || '' }),
      el('td', { className: 'muted small', textContent: b.message || '' }),
      el('td', {}, [button('Remove', 'Let this release be grabbed again', () => unblock([b.id]), 'danger')]),
    ]);
  // Each column sorts in the browser, as the whole blocklist is here; the order is kept (orch.md decision 139)
  const order = activityOrder('blocklist', { sort: 'date', desc: true });
  const thead = el('thead');
  const tbody = el('tbody');
  const made = new Map(data.records.map((b) => [b, rowOf(b)]));
  const draw = () => {
    thead.replaceChildren(sortingHeadings(BLOCKLIST_COLUMNS, order, 'blocklist', draw));
    tbody.replaceChildren(...sortedRecords(data.records, BLOCKLIST_SORT, order).map((b) => made.get(b)));
  };
  draw();
  const toolbar = el('div', { className: 'toolbar' }, [
    el('span', { className: 'muted', textContent: `${data.totalRecords} releases blocked` }),
    data.records.length
      ? button(
          'Clear the blocklist',
          'Let every release on the blocklist be grabbed again; asks first',
          () => window.confirm('Clear the whole blocklist?') && unblock(data.records.map((b) => b.id)),
          'danger',
        )
      : null,
  ]);
  page.replaceChildren(
    activityHead(tabs, toolbar),
    data.records.length
      ? el('table', { className: 'activity sticky-head' }, [thead, tbody])
      : el('p', { className: 'empty', textContent: 'The blocklist is empty.' }),
  );
  onChange = (change) => {
    if (change.entity === 'blocklist') {
      redraw(() => blocklistView(tabs));
    }
  };
}
