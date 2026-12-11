// System → Backups (orch.md decision 171): Catasonarr's own backups in the NAS folder, Backup now, a backup
// downloaded, and a backup loaded from the folder or a file, merged or forced.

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
      loadBackupDialog(chosen.name, (force) => uploadBackup(chosen, force));
    }
  });
  const now = button(
    'Backup now',
    'Back up Catasonarr now: its settings, its library and its history, to the NAS',
    async () => {
      now.disabled = true;
      try {
        const made = await api('POST', '/api/v1/backups', { reason: 'by hand' });
        toast(`Backup ${made.name} made`);
        redraw(() => backupsView(tabs));
      } catch (e) {
        toast(e.message, true);
        now.disabled = false;
      }
    },
    'primary',
  );
  now.disabled = !data.available;
  const toolbar = el('div', { className: 'toolbar' }, [
    now,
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
    activityHead(tabs, toolbar),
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
  );
  onChange = (change) => {
    if (change.entity === 'backup') {
      redraw(() => backupsView(tabs));
    }
  };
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
  const load = button(
    'Load',
    'Load it now; a backup of how things are is made first',
    async () => {
      load.disabled = true;
      load.textContent = 'Loading…';
      try {
        const outcome = await go(force.checked);
        dialog.close();
        backupOutcomeDialog(outcome);
      } catch (e) {
        toast(e.message, true);
        load.disabled = false;
        load.textContent = 'Load';
      }
    },
    'primary',
  );
  const refresh = () => {
    sureRow.hidden = !force.checked;
    load.disabled = force.checked && !sure.checked;
  };
  [merge, force, sure].forEach((b) => b.addEventListener('change', refresh));
  const dialog = modal(`Load ${name}`, [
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
  refresh();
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
 * Loads a backup from a file of this computer.
 *
 * @param {File} file the file
 * @param {boolean} force exactly as the backup
 * @returns {Promise<object>} what the load did
 */
async function uploadBackup(file, force) {
  const form = new FormData();
  form.append('file', file);
  const response = await fetch(`/api/v1/backups/upload?force=${force}`, {
    method: 'POST',
    headers: { Accept: 'application/json', 'X-XSRF-TOKEN': csrfToken() },
    body: form,
  });
  const text = await response.text();
  let json;
  try {
    json = text ? JSON.parse(text) : null;
  } catch {
    throw new Error(`The load did not answer (${response.status})`);
  }
  if (!response.ok) {
    throw new Error(
      Array.isArray(json) ? json.map((f) => f.errorMessage).join('; ') : (json && json.message) || response.statusText,
    );
  }
  return json;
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
