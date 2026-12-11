// Settings → Media management → Folders (orch.md decision 175): the series' folder chosen from a few formats (with
// the year or not) or written by hand, the season and specials folders, how they look with series of the library,
// and the folders that would change, offered to rename.

/** The series folder formats to choose from; Custom shows the text. */
const SERIES_FOLDER_FORMATS = [
  ['{Series Title}', 'Title', 'e.g. One Piece'],
  ['{Series TitleYear}', 'Title (Year)', 'e.g. One Piece (1999): two series of the same name keep apart'],
  [
    '{Series TitleYear} {tvdb-{TvdbId}}',
    'Title (Year) {tvdb-id}',
    'e.g. One Piece (1999) {tvdb-81797}: Plex finds the series by its id',
  ],
];

/** The value of the choice that shows the text. */
const CUSTOM_FORMAT = 'custom';

/**
 * The Folders sub-tab: the formats, a preview with series of the library, Save.
 *
 * @param {HTMLElement} tabs the settings' tabs
 * @param {HTMLElement} subTabs media management's sub-tabs
 */
async function foldersSettings(tabs, subTabs) {
  const naming = await api('GET', '/api/v3/config/naming');
  const known = SERIES_FOLDER_FORMATS.some(([f]) => f === naming.seriesFolderFormat);
  const choice = select(
    [...SERIES_FOLDER_FORMATS.map(([f, label]) => [f, label]), [CUSTOM_FORMAT, 'Custom…']],
    known ? naming.seriesFolderFormat : CUSTOM_FORMAT,
    { tip: 'How a series’ folder is named', 'data-testid': 'series-folder-choice' },
  );
  const custom = textField(naming.seriesFolderFormat, 'Sonarr’s tokens, e.g. {Series Title} ({Series Year})', {
    'data-testid': 'series-folder-custom',
  });
  const season = textField(naming.seasonFolderFormat, 'The name of a season’s folder, e.g. Season {season:00}');
  const specials = textField(naming.specialsFolderFormat, 'The name of the specials’ folder');
  const hint = el('p', { className: 'muted small' });
  const preview = el('div', { className: 'folders-preview', 'data-testid': 'folders-preview' });
  const format = () => (choice.value === CUSTOM_FORMAT ? custom.value.trim() : choice.value);
  let timer = null;
  let last = null;
  const draw = async () => {
    const asked = new URLSearchParams({
      seriesFolderFormat: format(),
      seasonFolderFormat: season.value.trim(),
      specialsFolderFormat: specials.value.trim(),
    });
    let p;
    try {
      p = await api('GET', `/api/v1/rename/folders?${asked}`);
    } catch (e) {
      preview.replaceChildren(el('p', { className: 'error', textContent: e.message }));
      last = null;
      return;
    }
    last = p;
    const clashes = Object.entries(p.clashes || {});
    const parts = [
      el('h3', { textContent: 'How it looks' }),
      el('table', { className: 'activity folders-examples' }, [
        el('thead', {}, [
          el('tr', {}, [
            el('th', { textContent: 'Series' }),
            el('th', { textContent: 'Its folder now' }),
            el('th', { textContent: 'With this format' }),
          ]),
        ]),
        el(
          'tbody',
          {},
          p.examples.map((x) =>
            el('tr', { className: x.next === x.current ? '' : 'folder-changes' }, [
              el('td', { textContent: x.title }),
              el('td', {}, [el('code', { textContent: x.current || '—' })]),
              el('td', {}, [el('code', { textContent: x.next })]),
            ]),
          ),
        ),
      ]),
      el('p', { className: 'muted small' }, [
        'Seasons: ',
        el('code', { textContent: p.season }),
        ' · specials: ',
        el('code', { textContent: p.specials }),
      ]),
      el('p', {
        textContent: p.changes
          ? `${p.changes} series’ folders would get another name, if you rename them.`
          : 'Every series’ folder already has this name.',
      }),
      clashes.length
        ? el('div', { className: 'folders-clashes' }, [
            el('p', {
              className: 'warning',
              textContent: `⚠ ${clashes.length} folder name${clashes.length === 1 ? '' : 's'} would be shared by more than one series (a rename refuses those):`,
            }),
            el(
              'ul',
              {},
              clashes
                .slice(0, 8)
                .map(([name, series]) => el('li', {}, [el('code', { textContent: name }), ` ← ${series.join(', ')}`])),
            ),
          ])
        : null,
      /\{tvdb/i.test(format()) && p.withoutTvdb
        ? el('p', {
            className: 'warning',
            textContent: `⚠ ${p.withoutTvdb} series have no TheTVDB id: their folder would say tvdb-0.`,
          })
        : null,
    ];
    preview.replaceChildren(...parts.filter(Boolean));
  };
  const later = () => {
    clearTimeout(timer);
    timer = setTimeout(draw, 300);
  };
  const showCustom = () => {
    custom.hidden = choice.value !== CUSTOM_FORMAT;
    const picked = SERIES_FOLDER_FORMATS.find(([f]) => f === choice.value);
    hint.textContent = picked
      ? picked[2]
      : 'Sonarr’s tokens: {Series Title}, {Series TitleYear}, {Series Year}, {TvdbId}, {TmdbId}, {ImdbId}…';
  };
  choice.addEventListener('change', () => {
    if (choice.value !== CUSTOM_FORMAT) {
      custom.value = choice.value;
    }
    showCustom();
    draw();
  });
  [custom, season, specials].forEach((f) => f.addEventListener('input', later));
  const save = async () => {
    const body = {
      seriesFolderFormat: format(),
      seasonFolderFormat: season.value.trim(),
      specialsFolderFormat: specials.value.trim(),
    };
    try {
      await api('PUT', '/api/v3/config/naming', body);
      toast('Folders saved');
    } catch (e) {
      toast(e.message, true);
      return;
    }
    const changed = ['seriesFolderFormat', 'seasonFolderFormat', 'specialsFolderFormat'].some(
      (k) => naming[k] !== body[k],
    );
    Object.assign(naming, body);
    await draw();
    if (changed && last && last.changes) {
      foldersChangedDialog(last.changes);
    }
  };
  showCustom();
  const body = el('section', {}, [
    el('h2', { textContent: 'Folders' }),
    el('p', {
      className: 'muted',
      textContent:
        'These names are given to the series added from now on. The folders already on the NAS keep theirs until you rename them (Series → Rename…, or after saving).',
    }),
    el('div', { className: 'form' }, [
      ...formRow('Series folder', el('div', { className: 'folder-format' }, [choice, custom, hint])),
      ...formRow('Season folder', season),
      ...formRow('Specials folder', specials),
    ]),
    preview,
    el('div', { className: 'toolbar' }, [button('Save', 'Save the folders’ formats', save, 'primary')]),
  ]);
  settingsView(tabs, subTabs, body);
  await draw();
}

/**
 * After a folder format changed: how many folders would change, and the rename of only those, chosen (never by
 * itself).
 *
 * @param {number} changes how many series' folders would get another name
 */
function foldersChangedDialog(changes) {
  const dialog = modal('The folders’ format changed', [
    el('p', {
      textContent: `Nothing is renamed by itself. ${changes} series’ folders would get another name: see them and choose which to rename?`,
    }),
    el('div', { className: 'browser-actions' }, [
      button('Not now', 'Close; Series → Rename… shows them later', () => dialog.close()),
      button(
        'See the folders…',
        'Show the series whose folder would get another name, and choose',
        () => {
          dialog.close();
          renameLibraryDialog('The folders’ format changed: these series’ folders would get another name.', {
            foldersOnly: true,
          });
        },
        'primary',
      ),
    ]),
  ]);
}
