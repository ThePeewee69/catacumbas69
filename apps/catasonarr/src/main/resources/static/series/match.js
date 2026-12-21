// Fix match (orch.md decision 176): a folder's series chosen from TVmaze, as Plex's, the two series swapping folders
// when the one chosen is in the library; the series that seem to be in another's folder; and, after a series' type,
// its season folders or a Fix match changed (decision 177), putting its files in their season folders or renaming
// them, the original names kept.

/** The series that seem to be in another's folder, by id, read with the Series page (decision 176). */
let matchSuspects = new Map();

/**
 * Reads the suspects again; nothing when Catasonarr does not answer.
 *
 * @returns {Promise<Map<number, object>>} the suspects by series id
 */
async function readSuspects() {
  try {
    const list = await api('GET', '/api/v1/series/suspects');
    matchSuspects = new Map(list.map((x) => [x.seriesId, x]));
  } catch {
    // the marks wait for the next read
  }
  return matchSuspects;
}

/**
 * What to search TVmaze for a folder: its name without a year, ids or brackets.
 *
 * @param {string} path the folder
 * @returns {string} e.g. One Piece
 */
function folderTerm(path) {
  const name = String(path || '')
    .split('/')
    .filter(Boolean)
    .pop();
  return (name || '')
    .replace(/\{[^}]*\}|\[[^\]]*\]/g, ' ')
    .replace(/\((19|20)\d\d\)/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

/**
 * The candidates' list: each series TVmaze found, with where it is in the library.
 *
 * @param {Array<object>} found the candidates
 * @param {number} [current] the series that has the folder now, which cannot be chosen
 * @param {function(object): void} pick what a choice does
 * @returns {HTMLElement} the list
 */
function candidateList(found, current, pick) {
  if (!found.length) {
    return el('p', { className: 'muted', textContent: 'TVmaze found nothing: search other words.' });
  }
  return el(
    'ul',
    { className: 'fix-candidates' },
    found.map((c) => {
      const itself = c.seriesId && c.seriesId === current;
      const where = itself
        ? 'the series it is now'
        : c.seriesId
          ? `in Catasonarr, with ${c.path}`
          : c.tvdbId
            ? 'not in Catasonarr'
            : 'TVmaze knows no TheTVDB id for it: it cannot be added';
      const choose = button(
        'This one',
        'This folder is this series',
        () => pick(c),
        itself || !c.tvdbId ? '' : 'primary',
      );
      choose.disabled = itself || !c.tvdbId;
      return el('li', { className: 'fix-candidate' }, [
        c.poster
          ? el('img', { src: smaller(c.poster, 'w92'), alt: '', loading: 'lazy' })
          : el('div', { className: 'fix-noposter' }),
        el('div', {}, [
          el('strong', { textContent: `${c.title}${c.year ? ` (${c.year})` : ''}` }),
          el('div', {
            className: 'muted small',
            textContent: [c.network, c.status].filter(Boolean).join(' · '),
          }),
          el('div', { className: c.seriesId && !itself ? 'small fix-in' : 'muted small', textContent: where }),
        ]),
        choose,
      ]);
    }),
  );
}

/**
 * Fix match of a series' folder: search TVmaze, choose the series the folder belongs to, confirm what happens
 * (the two swap folders, or the one chosen is added and this one leaves the library), then it runs as a command
 * and the dialog says what it did.
 *
 * @param {object} s the series that has the folder now ({id, title, path})
 */
function fixMatchDialog(s) {
  const term = textField(folderTerm(s.path), 'What to search TVmaze for', {
    type: 'search',
    'data-testid': 'fix-term',
  });
  const results = el('div', { className: 'fix-results' });
  const body = el('div', {}, [
    el('p', {}, ['The folder ', el('code', { textContent: s.path }), ` is ${s.title}’s now. Which series is it?`]),
    el('div', { className: 'toolbar' }, [term, button('Search', 'Search TVmaze', () => search(), 'primary')]),
    results,
  ]);
  const close = button('Cancel', 'Close without changing anything', () => dialog.close());
  const dialog = modal(
    `Fix match: ${s.title}`,
    [body, el('div', { className: 'browser-actions' }, [close])],
    'fix-match',
  );
  dialog.dataset.testid = 'fix-match-dialog';
  const confirm = (c) => {
    const swap = Boolean(c.seriesId);
    body.replaceChildren(
      el('h3', { textContent: `${s.path} is ${c.title}${c.year ? ` (${c.year})` : ''}` }),
      swap
        ? el('ul', {}, [
            el('li', {}, [`${c.title} gets `, el('code', { textContent: s.path })]),
            el('li', {}, [`${s.title} gets `, el('code', { textContent: c.path })]),
          ])
        : el('p', {
            textContent: `${c.title} is added with this folder, ${s.title}’s profile and monitoring; ${s.title} leaves Catasonarr (its files stay on the NAS).`,
          }),
      el('p', {
        className: 'muted small',
        textContent:
          'Nothing moves on the NAS: the files are linked again to the episodes of the series that has their folder; those that fit none stay where they are, and are listed.',
      }),
    );
    const go = button(
      swap ? 'Swap the folders' : `Add ${c.title}`,
      'Fix the match now, in the background',
      () => run(c),
      'primary',
    );
    dialog.querySelector('.browser-actions').replaceChildren(
      button('Back', 'Choose another series', () => search()),
      go,
    );
  };
  const run = async (c) => {
    body.replaceChildren(progressBar(0, 'Fixing the match…'));
    dialog.querySelector('.browser-actions').replaceChildren(close);
    close.textContent = 'Close';
    let cmd;
    try {
      cmd = await api('POST', '/api/v3/command', { name: 'FixMatch', seriesId: s.id, tvdbId: c.tvdbId });
    } catch (e) {
      body.replaceChildren(el('p', { className: 'error', textContent: e.message }));
      return;
    }
    const done = await followCommand(cmd.id, body);
    if (!done) {
      return;
    }
    const outcome = [
      el('p', {
        className: done.status === 'completed' ? 'fix-done' : 'error',
        textContent: done.message || done.status,
      }),
    ];
    if (done.status === 'completed') {
      const again = swapOrAdded(s, c);
      outcome.push(
        el('p', {
          className: 'muted small',
          textContent: 'Now put their files in the season folders, or rename them, if you want.',
        }),
        el(
          'div',
          { className: 'toolbar' },
          again.map((x) =>
            button(`${x.title}: files…`, 'Move its files to their season folders or rename them', () =>
              filesPlaceDialog(x, 'Its folder changed with the Fix match.'),
            ),
          ),
        ),
      );
    }
    body.replaceChildren(...outcome);
    close.onclick = () => {
      dialog.close();
      route();
    };
  };
  const search = async () => {
    dialog.querySelector('.browser-actions').replaceChildren(close);
    body.replaceChildren(
      el('p', {}, ['The folder ', el('code', { textContent: s.path }), ` is ${s.title}’s now. Which series is it?`]),
      el('div', { className: 'toolbar' }, [term, button('Search', 'Search TVmaze', () => search(), 'primary')]),
      results,
    );
    results.replaceChildren(el('p', { className: 'muted', textContent: 'Searching TVmaze…' }));
    try {
      const found = await api('GET', `/api/v1/fixmatch/candidates?term=${encodeURIComponent(term.value.trim())}`);
      results.replaceChildren(candidateList(found, s.id, confirm));
    } catch (e) {
      results.replaceChildren(el('p', { className: 'error', textContent: e.message }));
    }
  };
  term.addEventListener('keydown', (e) => e.key === 'Enter' && search());
  search();
}

/**
 * The series whose files may want moving after a Fix match: both of a swap, or the one added (found again by its
 * id from TheTVDB).
 *
 * @param {object} s the series that had the folder
 * @param {object} c the series chosen
 * @returns {Array<object>} the series, as {id, title}
 */
function swapOrAdded(s, c) {
  return c.seriesId
    ? [
        { id: c.seriesId, title: c.title },
        { id: s.id, title: s.title },
      ]
    : [{ tvdbId: c.tvdbId, title: c.title }];
}

/**
 * Follows a command until it ends, saying so in the element given.
 *
 * @param {number} id the command
 * @param {HTMLElement} where where to say it
 * @returns {Promise<object|null>} the command as it ended, or null when the dialog was closed
 */
async function followCommand(id, where) {
  for (let i = 0; where.isConnected; i++) {
    let c;
    try {
      c = await api('GET', `/api/v3/command/${id}`);
    } catch {
      c = null;
    }
    if (c && ['completed', 'failed', 'cancelled', 'aborted'].includes(c.status)) {
      return c;
    }
    where.replaceChildren(
      el('progress', { className: 'progress-bar', 'aria-label': 'Fixing the match' }),
      el('p', {
        className: 'muted small',
        textContent: c && c.status === 'started' ? 'Linking the files again…' : 'Waiting for its turn…',
      }),
    );
    await new Promise((r) => setTimeout(r, Math.min(3000, 800 + i * 200)));
  }
  return null;
}

/**
 * Fix match of a folder no series has yet (Import library): the series chosen, when in the library, takes this
 * folder (its old one is left to import); when not, the row's match is set, for the import.
 *
 * @param {{name: string, path: string}} folder the folder
 * @param {function(object): void} matched sets the row's match to a series not in the library
 */
function fixFolderDialog(folder, matched) {
  const term = textField(folderTerm(folder.path), 'What to search TVmaze for', { type: 'search' });
  const results = el('div', { className: 'fix-results' });
  const body = el('div', {}, [
    el('p', {}, ['Which series is ', el('code', { textContent: folder.path }), '?']),
    el('div', { className: 'toolbar' }, [term, button('Search', 'Search TVmaze', () => search(), 'primary')]),
    results,
  ]);
  const close = button('Cancel', 'Close', () => dialog.close());
  const dialog = modal(
    `Fix match: ${folder.name}`,
    [body, el('div', { className: 'browser-actions' }, [close])],
    'fix-match',
  );
  const pick = async (c) => {
    if (!c.seriesId) {
      dialog.close();
      matched(c);
      return;
    }
    if (
      !window.confirm(
        `${c.title} takes this folder instead of ${c.path}, whose files stay there, unlinked (to import). Go on?`,
      )
    ) {
      return;
    }
    body.replaceChildren(progressBar(0, 'Fixing the match…'));
    let cmd;
    try {
      cmd = await api('POST', '/api/v3/command', { name: 'FixMatch', path: folder.path, tvdbId: c.tvdbId });
    } catch (e) {
      body.replaceChildren(el('p', { className: 'error', textContent: e.message }));
      return;
    }
    const done = await followCommand(cmd.id, body);
    if (done) {
      body.replaceChildren(
        el('p', {
          className: done.status === 'completed' ? 'fix-done' : 'error',
          textContent: done.message || done.status,
        }),
      );
      close.textContent = 'Close';
      close.onclick = () => {
        dialog.close();
        route();
      };
    }
  };
  const search = async () => {
    results.replaceChildren(el('p', { className: 'muted', textContent: 'Searching TVmaze…' }));
    try {
      const found = await api('GET', `/api/v1/fixmatch/candidates?term=${encodeURIComponent(term.value.trim())}`);
      results.replaceChildren(candidateList(found, 0, pick));
    } catch (e) {
      results.replaceChildren(el('p', { className: 'error', textContent: e.message }));
    }
  };
  term.addEventListener('keydown', (e) => e.key === 'Enter' && search());
  search();
}

/**
 * After a series' type, its season folders or its folder changed (decision 177): asks whether to move its files to
 * their season folders (names kept), and whether to rename them; each shows what it would change first. The files'
 * original names are kept, and shown in the preview.
 *
 * @param {object} s the series ({id, title}), or {tvdbId, title} for one just added
 * @param {string} why what changed
 */
async function filesPlaceDialog(s, why) {
  let series = s;
  if (!s.id && s.tvdbId) {
    try {
      series = (await api('GET', '/api/v3/series')).find((x) => x.tvdbId === s.tvdbId) || s;
    } catch {
      // asked again below without it
    }
  }
  if (!series.id) {
    toast(`${s.title} is not in the list yet: open it and use Rename…`, true);
    return;
  }
  const move = tickBox(true, 'Each file in its season’s folder, keeping its name');
  const rename = tickBox(false, 'Name the files with the naming (Episode naming); their original names are kept');
  const dialog = modal(`${series.title}: its files`, [
    el('p', { textContent: why }),
    el('label', { className: 'choice' }, [move, ' Move the files to their season folders (names kept)']),
    el('label', { className: 'choice' }, [rename, ' Rename the files too']),
    el('p', {
      className: 'muted small',
      textContent: 'Each shows first what it would change, file by file, and you choose. The original names are kept.',
    }),
    el('div', { className: 'browser-actions' }, [
      button('Not now', 'Leave the files as they are; Rename… does it later', () => dialog.close()),
      button(
        'See what changes…',
        'Show what would change, and choose',
        () => {
          dialog.close();
          if (rename.checked) {
            renameDialog(series);
          } else if (move.checked) {
            renameDialog(series, undefined, { keepNames: true });
          }
        },
        'primary',
      ),
    ]),
  ]);
  dialog.dataset.testid = 'files-place-dialog';
}

/**
 * A suspect's mark for a series' page: why, and Fix match.
 *
 * @param {object} s the series
 * @param {object} suspect what the rescan saw
 * @returns {HTMLElement} the mark
 */
function suspectBanner(s, suspect) {
  // Orch.md decision 205: its own files, only named in a way Catasonarr does not read, are no other series'
  if (suspect.unrecognised) {
    return el('div', { className: 'suspect-banner', 'data-testid': 'suspect-banner' }, [
      el('span', { textContent: `⚠ ${suspect.why}.`, tip: (suspect.examples || []).join('\n') }),
      button(
        'Import files…',
        'Choose the episode of each file not recognised, and import it where it is',
        () => importFilesDialog(s),
        'primary',
      ),
      button('Compare numbering…', 'Each episode beside its file, and the files that fit no episode', () =>
        openNumberingPreview(s),
      ),
    ]);
  }
  return el('div', { className: 'suspect-banner', 'data-testid': 'suspect-banner' }, [
    el('span', { textContent: `⚠ This folder may be another series’: ${suspect.why}.` }),
    button('Fix match…', 'Choose the series this folder belongs to', () => fixMatchDialog(s), 'primary'),
  ]);
}
