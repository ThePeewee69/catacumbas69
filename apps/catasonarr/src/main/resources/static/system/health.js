// System → Health (orch.md decision 176): what may be wrong, as Sonarr's /api/v3/health says it; for now the series
// a rescan saw in what may be another series' folder, each with why and Fix match.

/**
 * Health: the checks that warn, and the series that may be in another series' folder.
 *
 * @param {HTMLElement} tabs the tabs
 */
async function healthView(tabs) {
  const [checks, suspects] = await Promise.all([api('GET', '/api/v3/health'), readSuspects()]);
  const list = [...suspects.values()];
  const showAll = button('Show them in Series', 'The Series page with only these series', () => {
    seriesFilters.match = 'suspect';
    window.location.hash = '#/';
  });
  showAll.disabled = list.length === 0;
  const toolbar = el('div', { className: 'toolbar' }, [
    showAll,
    el('span', {
      className: 'muted',
      textContent: checks.length ? `${checks.length} warning${checks.length === 1 ? '' : 's'}` : 'All is well',
    }),
  ]);
  const parts = [
    activityHead(tabs, toolbar),
    checks.length
      ? el(
          'ul',
          { className: 'health-checks' },
          checks.map((c) =>
            el('li', { className: `health-${c.type}` }, [el('strong', { textContent: '⚠ ' }), c.message]),
          ),
        )
      : el('p', { className: 'empty', textContent: 'Nothing to say: every check is well.' }),
    list.length
      ? el('section', {}, [
          el('h2', { textContent: 'Series that may be in another series’ folder' }),
          el('p', {
            className: 'muted small',
            textContent:
              'Seen by the last rescan of each. Fix match chooses the series a folder belongs to; a rescan that finds the folder right takes it off this list.',
          }),
          el('table', { className: 'activity health-suspects', 'data-testid': 'health-suspects' }, [
            el('thead', {}, [
              el('tr', {}, [
                el('th', { textContent: 'Series' }),
                el('th', { textContent: 'Folder' }),
                el('th', { textContent: 'Why' }),
                el('th'),
              ]),
            ]),
            el(
              'tbody',
              {},
              list.map((x) =>
                el('tr', {}, [
                  el('td', {}, [el('a', { href: `#/series/${x.seriesId}`, textContent: x.title })]),
                  el('td', {}, [el('code', { textContent: x.path })]),
                  el('td', { className: 'muted', textContent: x.why, tip: (x.examples || []).join('\n') }),
                  el('td', { className: 'actions' }, [
                    button('Fix match…', 'Choose the series this folder belongs to', () =>
                      fixMatchDialog({ id: x.seriesId, title: x.title, path: x.path }),
                    ),
                    button('Rescan', 'Look at the folder again', () =>
                      command({ name: 'RescanSeries', seriesId: x.seriesId }, `Rescan of ${x.title}`),
                    ),
                  ]),
                ]),
              ),
            ),
          ]),
        ])
      : null,
  ];
  page.replaceChildren(...parts.filter(Boolean));
  onChange = (change) => {
    if (change.entity === 'series' && ['matchfixed', 'rescanned', 'deleted'].includes(change.action)) {
      redraw(() => healthView(tabs));
    }
  };
}
