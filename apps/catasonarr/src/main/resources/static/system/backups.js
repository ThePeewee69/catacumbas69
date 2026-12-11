// System → Backups (orch.md decision 171): Catasonarr's own backups in the NAS folder, Backup now, a backup
// downloaded, and a backup loaded from the folder or a file, merged or forced. While one is made, how far it is, read
// again every 1.5 s, and Backup now's dialog follows it (decision 172); while one is loaded, the same: its phase, what it
// loads and each collection's counts so far, in the Load dialog, here and in the tasks' badge (decision 174).

/** How often the page reads again while a backup is made. */
const BACKUP_MAKING_MS = 1500;

/** System → Backups drawn again while a backup is made: one timer, however the page was drawn. */
let backupsTimer = null;

/**
 * Backups: each one with why, who and its size; Backup now; Load a file…; per backup Load… and Download.
 *
 * @param {HTMLElement} tabs the tabs
 */
async function backupsView(tabs) {
  const data = await api('GET', '/api/v1/backups');
  const list = data.backups || [];
  const file = el('input', { type: 'file', accept: '.gz,application/gzip', hidden: true });
  file.addEventListener('change', () => {
    const chosen = file.files[0];
    file.value = '';
    if (chosen) {
      loadBackupDialog(chosen.name, (force, onSent) => uploadBackup(chosen, force, onSent));
    }
  });
  const now = button(
    'Backup now',
    'Back up Catasonarr now: its settings, its library and its history, to the NAS',
    () => {
      now.disabled = true;
      const mine = generation;
      const again = () => (mine === generation ? backupsView(tabs) : Promise.resolve());
      backupNowDialog(again);
      setTimeout(() => again().catch(() => {}), 400);
    },
    'primary',
  );
  now.disabled = !data.available || !!data.making || !!data.loading;
  const toolbar = el('div', { className: 'toolbar' }, [
    now,
    button('Refresh', 'Read the backups again', () => backupsView(tabs).catch((e) => toast(e.message, true))),
    button('Load a file…', 'Load a backup from this computer: merged with what is here, or forced', () => file.click()),
    file,
    el('span', {
      className: 'muted',
      textContent: data.available
        ? `${list.length} backups · the newest 20 and the first of each of 6 months are kept`
        : 'The backups’ folder is not here (/backups)',
    }),
  ]);
  const rows = list.map((b) =>
    el('tr', {}, [
      el('td', { textContent: dateTime(b.createdAt), tip: b.name }),
      el('td', { textContent: b.reason || '—' }),
      el('td', { className: 'muted', textContent: b.by || '—' }),
      el('td', { className: 'muted', textContent: bytes(b.bytes) }),
      el('td', {
        className: 'muted',
        textContent: String(Object.values(b.counts || {}).reduce((a, n) => a + n, 0)),
        tip: Object.entries(b.counts || {})
          .map(([c, n]) => `${c.replace('catasonarr_', '')}: ${n}`)
          .join(', '),
      }),
      el('td', { className: 'actions' }, [
        button('Load…', 'Load this backup: merged with what is here, or forced', () =>
          loadBackupDialog(b.name, (force) =>
            api('POST', `/api/v1/backups/${encodeURIComponent(b.name)}/load?force=${force}`),
          ),
        ),
        button('Download', 'Save this backup on this computer; it holds the passwords, API keys and Plex’s token', () =>
          downloadBackup(b.name),
        ),
      ]),
    ]),
  );
  page.replaceChildren(
    ...[
      activityHead(tabs, toolbar),
      data.making ? makingCard(data.making) : null,
      data.loading ? loadingCard(data.loading) : null,
      list.length
        ? el('table', { className: 'activity backups' }, [
            el('thead', {}, [
              el('tr', {}, [
                el('th', { textContent: 'Made' }),
                el('th', { textContent: 'Why' }),
                el('th', { textContent: 'By' }),
                el('th', { textContent: 'Size' }),
                el('th', { textContent: 'Records' }),
                el('th'),
              ]),
            ]),
            el('tbody', {}, rows),
          ])
        : el('p', {
            className: 'empty',
            textContent: data.available ? 'No backup yet: the first comes with the backup of meloes at 04:00.' : '',
          }),
    ].filter(Boolean),
  );
  onChange = (change) => {
    if (change.entity === 'backup') {
      redraw(() => backupsView(tabs));
    }
  };
  clearTimeout(backupsTimer);
  if (data.making || data.loading) {
    const mine = generation;
    backupsTimer = setTimeout(() => mine === generation && backupsView(tabs).catch(() => {}), BACKUP_MAKING_MS);
  }
}

/**
 * A backup being made: how far, what it writes now, and each collection, done, being written or waiting.
 *
 * @param {object} m the backup being made, as GET /api/v1/backups gives it
 * @returns {HTMLElement} the card
 */
function makingCard(m) {
  const marks = { done: '✓', writing: '▶', waiting: '·' };
  return el('section', { className: 'backup-making', 'data-testid': 'backup-making' }, [
    el('h2', { textContent: `Making a backup (${m.reason}, by ${actorName(m.by)})` }),
    progressBar(m.percent, m.now),
    el(
      'ol',
      { className: 'backup-parts' },
      m.parts.map((p) =>
        el('li', { className: `backup-part backup-part-${p.state}` }, [
          el('span', { className: 'backup-part-mark', textContent: marks[p.state] || '·' }),
          el('span', { textContent: p.label }),
          el('span', { className: 'muted', textContent: partCount(p) }),
        ]),
      ),
    ),
  ]);
}

/**
 * A collection's records as the card counts them.
 *
 * @param {object} p the collection
 * @returns {string} e.g. "12,340 of 20,000 records"
 */
function partCount(p) {
  if (p.state === 'writing') {
    return `${p.written.toLocaleString()} of ${p.records.toLocaleString()} records`;
  }
  return `${(p.state === 'done' ? p.written : p.records).toLocaleString()} records`;
}

/**
 * Backup now: makes one and follows it in a dialog, which can be closed while it goes on; then says what it made.
 *
 * @param {() => Promise<void>} done draws the page again when it ends
 */
function backupNowDialog(done) {
  const body = el('div', { className: 'backup-now-body' }, [progressBar(0, 'Starting')]);
  const note = el('p', {
    className: 'muted',
    textContent: 'You can close this: the backup goes on, and System → Backups and the tasks’ badge show it.',
  });
  const close = button('Close', 'Close; the backup goes on', () => dialog.close());
  const dialog = modal('Backup now', [body, note, el('div', { className: 'browser-actions' }, [close])], 'backup-now');
  dialog.dataset.testid = 'backup-now-dialog';
  let ended = false;
  const follow = async () => {
    if (ended || !dialog.isConnected) {
      return;
    }
    try {
      const data = await api('GET', '/api/v1/backups');
      if (!ended && data.making) {
        body.replaceChildren(makingCard(data.making));
      }
    } catch {
      // read again
    }
    setTimeout(follow, 1000);
  };
  follow();
  api('POST', '/api/v1/backups', { reason: 'by hand' })
    .then((made) => {
      ended = true;
      const records = Object.values(made.counts || {}).reduce((a, n) => a + n, 0);
      body.replaceChildren(
        el('p', { className: 'backup-made', textContent: `✓ Backup ${made.name} made` }),
        el('p', { className: 'muted', textContent: `${records.toLocaleString()} records, ${bytes(made.bytes)}` }),
      );
      note.remove();
    })
    .catch((e) => {
      ended = true;
      body.replaceChildren(el('p', { className: 'backup-error', textContent: `Not made: ${e.message}` }));
      note.remove();
    })
    .finally(() => done().catch(() => {}));
}

/**
 * Asks how to load a backup: merged (the default) or forced, which asks again; then loads it and shows what it did.
 *
 * @param {string} name the backup, or the file's name
 * @param {function(boolean): Promise<object>} go loads it, forced or not, and gives what it did
 */
function loadBackupDialog(name, go) {
  const group = `load-kind-${Date.now()}`;
  const merge = el('input', { type: 'radio', name: group, checked: true });
  const force = el('input', { type: 'radio', name: group });
  const sure = tickBox(false, 'Everything not in the backup is deleted');
  const sureRow = el('label', { className: 'backup-force-sure', hidden: true }, [
    sure,
    ' I understand: what is not in the backup is deleted',
  ]);
  const progress = el('div', { className: 'backup-now-body', hidden: true, 'data-testid': 'load-progress' });
  const load = button(
    'Load',
    'Load it now; a backup of how things are is made first',
    async () => {
      choose.hidden = true;
      progress.hidden = false;
      progress.replaceChildren(progressBar(0, 'Starting'));
      // While the file is sent, its bar; then what Catasonarr says, read every second (decision 174)
      let sending = false;
      let ended = false;
      const follow = async () => {
        if (ended) {
          return;
        }
        try {
          const data = await api('GET', '/api/v1/backups');
          if (!ended && !sending && data.loading) {
            progress.replaceChildren(loadingCard(data.loading), goesOn);
          }
        } catch {
          // read again
        }
        setTimeout(follow, 1000);
      };
      const onSent = (sent, size, done) => {
        sending = !done;
        if (sending) {
          const pct = size ? Math.floor((sent * 100) / size) : 0;
          progress.replaceChildren(
            el('h2', { textContent: 'Sending the file' }),
            progressBar(pct, `${(sent / 1e6).toFixed(1)} of ${(size / 1e6).toFixed(1)} MB`),
            goesOn,
          );
        }
      };
      follow();
      try {
        const outcome = await go(force.checked, onSent);
        ended = true;
        if (dialog.open) {
          dialog.close();
        }
        backupOutcomeDialog(outcome);
      } catch (e) {
        ended = true;
        progress.replaceChildren(
          el('p', { className: 'backup-error', textContent: `Not loaded: ${e.message}` }),
          el('div', { className: 'browser-actions' }, [button('Close', 'Close', () => dialog.close())]),
        );
      }
    },
    'primary',
  );
  const goesOn = el('div', { className: 'browser-actions' }, [
    el('span', {
      className: 'muted small',
      textContent: 'You can close this: the load goes on, and System → Backups and the tasks’ badge show it.',
    }),
    button('Close', 'Close; the load goes on, and what it did shows when it ends', () => dialog.close()),
  ]);
  const refresh = () => {
    sureRow.hidden = !force.checked;
    load.disabled = force.checked && !sure.checked;
  };
  [merge, force, sure].forEach((b) => b.addEventListener('change', refresh));
  const choose = el('div', {}, [
    el('ul', { className: 'file-picks' }, [
      el('li', { className: 'file-pick' }, [
        el('label', { className: 'choice' }, [
          merge,
          ' Merge: what changed here after the backup stays; the rest becomes the backup’s; what is only in the ' +
            'backup is created; nothing is deleted. Loading it again changes nothing more.',
        ]),
      ]),
      el('li', { className: 'file-pick' }, [
        el('label', { className: 'choice' }, [
          force,
          ' Force: exactly as the backup, every record; what is not in it is deleted.',
        ]),
      ]),
    ]),
    sureRow,
    el('p', {
      className: 'muted small',
      textContent: 'A backup of how things are now is made first, so you can go back to it.',
    }),
    el('div', { className: 'browser-actions' }, [
      button('Cancel', 'Close without loading', () => dialog.close()),
      load,
    ]),
  ]);
  const dialog = modal(`Load ${name}`, [choose, progress], 'backup-now backup-load');
  refresh();
}

/**
 * A backup being loaded (decision 174): how far, what it loads now, its phases and each collection's counts so far.
 *
 * @param {object} l the load, as GET /api/v1/backups gives it
 * @returns {HTMLElement} the card
 */
function loadingCard(l) {
  const marks = { done: '✓', running: '▶', loading: '▶', waiting: '·', skipped: '–' };
  const count = (v) => el('td', { className: v ? '' : 'muted', textContent: v.toLocaleString() });
  return el('section', { className: 'backup-making', 'data-testid': 'backup-loading' }, [
    el('h2', { textContent: `Loading ${l.source} (${l.force ? 'forced' : 'merged'}, by ${actorName(l.by)})` }),
    progressBar(l.percent, l.now),
    el(
      'ol',
      { className: 'backup-phases' },
      l.phases.map((p) =>
        el('li', { className: `backup-part backup-part-${p.state === 'running' ? 'writing' : p.state}` }, [
          el('span', { className: 'backup-part-mark', textContent: marks[p.state] || '·' }),
          el('span', { textContent: p.state === 'skipped' ? `${p.label} (no folder)` : p.label }),
        ]),
      ),
    ),
    l.parts.length
      ? el('div', { className: 'backup-load-scroll' }, [
          el('table', { className: 'activity backups-outcome backup-load-parts' }, [
            el('thead', {}, [
              el(
                'tr',
                {},
                ['', 'Collection', 'Loaded', 'Created', 'Updated', 'Kept', 'Same', 'Deleted'].map((h) =>
                  el('th', { textContent: h }),
                ),
              ),
            ]),
            el(
              'tbody',
              {},
              l.parts.map((p) =>
                el('tr', { className: `backup-part-${p.state === 'loading' ? 'writing' : p.state}` }, [
                  el('td', { className: 'backup-part-mark', textContent: marks[p.state] || '·' }),
                  el('td', { textContent: p.label }),
                  el('td', {
                    className: 'nowrap',
                    textContent: `${p.done.toLocaleString()} / ${p.records.toLocaleString()}`,
                  }),
                  count(p.created),
                  count(p.updated),
                  count(p.kept),
                  count(p.unchanged),
                  count(p.deleted),
                ]),
              ),
            ),
          ]),
        ])
      : null,
  ]);
}

/**
 * What a load did: created, updated, kept, unchanged and deleted, in all and per collection.
 *
 * @param {object} outcome the answer of the load
 */
function backupOutcomeDialog(outcome) {
  const t = outcome.total;
  const dialog = modal(outcome.force ? 'Backup forced' : 'Backup loaded', [
    el('p', {
      textContent:
        `${outcome.backup}, made ${dateTime(outcome.createdAt)}: ${t.created} created, ${t.updated} updated, ` +
        `${t.kept} kept (changed after it), ${t.unchanged} the same, ${t.deleted} deleted.`,
    }),
    outcome.safety
      ? el('p', { className: 'muted small', textContent: `How things were just before: ${outcome.safety}.` })
      : null,
    el('table', { className: 'activity backups-outcome' }, [
      el('thead', {}, [
        el(
          'tr',
          {},
          ['Collection', 'Created', 'Updated', 'Kept', 'Same', 'Deleted'].map((h) => el('th', { textContent: h })),
        ),
      ]),
      el(
        'tbody',
        {},
        Object.entries(outcome.collections).map(([c, n]) =>
          el('tr', {}, [
            el('td', { textContent: c.replace('catasonarr_', '') }),
            ...[n.created, n.updated, n.kept, n.unchanged, n.deleted].map((v) =>
              el('td', { className: v ? '' : 'muted', textContent: String(v) }),
            ),
          ]),
        ),
      ),
    ]),
    el('div', { className: 'browser-actions' }, [
      button(
        'Close',
        'Close; the pages show what was loaded',
        () => {
          dialog.close();
          route();
        },
        'primary',
      ),
    ]),
  ]);
}

/**
 * Loads a backup from a file of this computer, saying how much of it is sent (decision 174).
 *
 * @param {File} file the file
 * @param {boolean} force exactly as the backup
 * @param {function(number, number, boolean): void} [onSent] bytes sent, of how many, and whether all are
 * @returns {Promise<object>} what the load did
 */
function uploadBackup(file, force, onSent = () => {}) {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    xhr.open('POST', `/api/v1/backups/upload?force=${force}`);
    xhr.setRequestHeader('Accept', 'application/json');
    xhr.setRequestHeader('X-XSRF-TOKEN', csrfToken());
    xhr.upload.addEventListener('progress', (e) => onSent(e.loaded, e.lengthComputable ? e.total : file.size, false));
    xhr.upload.addEventListener('load', () => onSent(file.size, file.size, true));
    xhr.addEventListener('error', () => reject(new Error('The file was not sent: Catasonarr did not answer')));
    xhr.addEventListener('load', () => {
      let json;
      try {
        json = xhr.responseText ? JSON.parse(xhr.responseText) : null;
      } catch {
        reject(new Error(`The load did not answer (${xhr.status})`));
        return;
      }
      if (xhr.status >= 200 && xhr.status < 300) {
        resolve(json);
        return;
      }
      reject(
        new Error(
          Array.isArray(json)
            ? json.map((f) => f.errorMessage).join('; ')
            : (json && json.message) || xhr.statusText || String(xhr.status),
        ),
      );
    });
    const form = new FormData();
    form.append('file', file);
    xhr.send(form);
  });
}

/**
 * Downloads a backup, after saying it holds the secrets.
 *
 * @param {string} name the backup
 */
function downloadBackup(name) {
  if (
    window.confirm(
      `${name} holds every password, API key and Plex’s token, as they are. Keep the file somewhere safe. Download it?`,
    )
  ) {
    window.location.href = `/api/v1/backups/${encodeURIComponent(name)}/download`;
  }
}
