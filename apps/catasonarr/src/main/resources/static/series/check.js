// Series → Library check (orch.md decision 202, was System → Health): Sonarr's health checks that warn, and the
// series that may be in another series' folder, each with Fix match and Rescan.

/**
 * The Series page's tabs: the series, and the Library check with how many series may be in another's folder.
 *
 * @param {string} current series or check
 * @returns {HTMLElement} the tabs
 */
function seriesTabs(current) {
  const n = matchSuspects.size;
  return tabBar(
    [
      ['series', 'Series', '#/', 'Every series in the library'],
      [
        'check',
        `Library check${n ? ` (${n})` : ''}`,
        '#/library-check',
        'What may be wrong in the library: series that may be in another series’ folder, and Sonarr’s health checks',
      ],
    ],
    current,
  );
}

/** Series → Library check. */
async function libraryCheckPage() {
  await readSuspects();
  await libraryCheckView(seriesTabs('check'));
}

/**
 * The Library check: the checks that warn, and the series that may be in another series' folder.
 *
 * @param {HTMLElement} tabs the tabs
 */
async function libraryCheckView(tabs) {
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
          el('h2', { textContent: 'Series that may be in another series’ folder, or with files not recognised' }),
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
                    x.unrecognised
                      ? button('Import files…', 'Choose the episode of each file not recognised, and import it', () =>
                          importFilesDialog({ id: x.seriesId, title: x.title }),
                        )
                      : null,
                    x.unrecognised
                      ? button(
                          'Compare numbering…',
                          'Each episode beside its file, and the files that fit no episode',
                          () => openNumberingPreview({ id: x.seriesId, title: x.title }),
                        )
                      : button('Fix match…', 'Choose the series this folder belongs to', () =>
                          fixMatchDialog({ id: x.seriesId, title: x.title, path: x.path }),
                        ),
                    splitButton(
                      'Refresh',
                      'Read this series again from TVmaze, TMDB and IMDb, then its folder',
                      () => refresh(x.seriesId),
                      [
                        [
                          'Only rescan the folder',
                          'Read only its folder again, without the internet',
                          () => command({ name: 'RescanSeries', seriesId: x.seriesId }, `Rescan of ${x.title}`),
                        ],
                      ],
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
      redraw(() => libraryCheckPage());
    }
  };
}
