// recyclarr.yml and catasonarr.yml (orch.md decision 152): what changed since, export and import.

/**
 * Whether a profile or a custom format is Recyclarr's: what recyclarr.yml (and catasonarr.yml, for profiles) is
 * exported with. Marked by itself when Recyclarr or an import of recyclarr.yml creates or changes it; a click
 * changes it.
 *
 * @param {string} kind qualityprofile or customformat
 * @param {object} item the profile or format
 * @param {boolean} on whether it is marked
 * @param {function(): Promise<void>} done draws the list again
 * @returns {HTMLElement} the button
 */
function recyclarrMark(kind, item, on, done) {
  return el('button', {
    type: 'button',
    className: on ? 'badge recyclarr-mark' : 'badge off recyclarr-mark',
    textContent: on ? 'Recyclarr' : 'local',
    tip: on
      ? 'Recyclarr’s: it goes to the exported recyclarr.yml. Click: only Catasonarr’s'
      : 'Only Catasonarr’s: not in the exported recyclarr.yml. Click: Recyclarr’s',
    onclick: async () => {
      try {
        await api('PUT', `/api/v1/${kind}/${item.id}/recyclarr`, { managed: !on });
        toast(`${item.name}: ${on ? 'only Catasonarr’s' : 'Recyclarr’s'}`);
        await done();
      } catch (e) {
        toast(e.message, true);
      }
    },
  });
}

/** The changes that may make the repository's recyclarr.yml or catasonarr.yml differ from Catasonarr. */
const YAML_CHANGES =
  /^\/api\/(v3\/(qualityprofile|customformat|qualitydefinition|delayprofile)|v1\/(qualityprofile|customformat\/trash))/;

let yamlCheck = 0;

/**
 * What catarr's api() tells after each change it made (orch.md decision 180): one that may make the repository's
 * files differ is compared with them soon.
 *
 * @param {string} path the call's path, e.g. /api/v3/qualityprofile/4
 */
function onApiWrite(path) {
  if (YAML_CHANGES.test(path)) {
    checkYamlSoon();
  }
}

/** After a change (several calls of one Save count once), compares the repository's files with Catasonarr. */
function checkYamlSoon() {
  clearTimeout(yamlCheck);
  yamlCheck = setTimeout(showYamlChanges, 700);
}

/**
 * Shows the repository's recyclarr.yml and catasonarr.yml written again, with what differs, when Catasonarr no longer
 * matches them: to commit, or Recyclarr's next sync (and the next start) would undo the change. Nothing when the
 * files are not mounted or still match.
 */
async function showYamlChanges() {
  let files;
  try {
    files = await api('GET', '/api/v1/profiles/changes');
  } catch {
    return;
  }
  const changed = files.filter((f) => f.changed);
  if (!changed.length) {
    return;
  }
  const parts = changed.flatMap((f) => {
    const area = el('textarea', { className: 'json', rows: 12, readOnly: true, value: f.text, 'aria-label': f.name });
    return [
      el('h3', { textContent: f.name, tip: f.path }),
      el(
        'ul',
        { className: 'yaml-differences' },
        f.differences.map((d) =>
          // A profile in the file that Catasonarr does not have yet: not one to remove (orch.md decision 153)
          (f.notYet || []).includes(d)
            ? el('li', { className: 'not-yet' }, [
                el('span', { textContent: `${d.slice(0, d.indexOf(']:') + 1)} ` }),
                el('span', {
                  className: 'badge not-yet-badge',
                  textContent: '⚠ Not in Catasonarr yet',
                  tip: 'In the file, but Catasonarr does not have this profile yet: Recyclarr’s next sync, or Import YAML…, brings it. The text below leaves it out: keep it in the repository’s file.',
                }),
              ])
            : el('li', { textContent: d }),
        ),
      ),
      area,
      el('div', { className: 'toolbar' }, [
        button('Copy', `Copy the new ${f.name}`, async () => {
          try {
            await navigator.clipboard.writeText(f.text);
            toast('Copied');
          } catch {
            area.select();
            toast('Select and copy it by hand', true);
          }
        }),
        button('Download', `Save the new ${f.name}`, () => download(f.name, f.text)),
      ]),
    ];
  });
  const dialog = modal(
    changed.length === 1 ? `${changed[0].name} changed` : 'recyclarr.yml and catasonarr.yml changed',
    [
      el('p', {
        className: 'muted small',
        textContent:
          'Catasonarr no longer matches the repository’s file. Commit the new one in microshift/apps/catacumbas69-apps/catasonarr/profiles/, or Recyclarr’s next sync (and Catasonarr’s next start) undoes the change.',
      }),
      ...parts,
      el('div', { className: 'browser-actions' }, [button('Close', 'Close', () => dialog.close(), 'primary')]),
    ],
    'quality-profile',
  );
}

const YAML_FILES = [
  {
    name: 'recyclarr.yml',
    tip: 'Profiles, sizes of the qualities the TRaSH Guides size, and their custom formats (by trash_id), as Recyclarr reads them',
  },
  {
    name: 'catasonarr.yml',
    tip: 'What Recyclarr does not cover: the cap on each episode, the default profile, delay profiles, other sizes and own custom formats',
  },
];

/**
 * Shows recyclarr.yml and catasonarr.yml, each to copy or download. Custom formats without a trash_id are matched
 * with the TRaSH Guides first.
 */
async function exportYamlDialog() {
  let texts;
  try {
    texts = await Promise.all(
      YAML_FILES.map((f) => api('GET', `/api/v1/profiles/${f.name}`, undefined, { text: true })),
    );
  } catch (e) {
    toast(e.message, true);
    return;
  }
  const parts = YAML_FILES.flatMap((f, i) => {
    const area = el('textarea', { className: 'json', rows: 14, readOnly: true, value: texts[i], 'aria-label': f.name });
    return [
      el('h3', { textContent: f.name, tip: f.tip }),
      area,
      el('div', { className: 'toolbar' }, [
        button('Copy', `Copy ${f.name}`, async () => {
          try {
            await navigator.clipboard.writeText(texts[i]);
            toast('Copied');
          } catch {
            area.select();
            toast('Select and copy it by hand', true);
          }
        }),
        button('Download', `Save ${f.name}`, () => download(f.name, texts[i])),
      ]),
    ];
  });
  const dialog = modal(
    'Export YAML',
    [
      el('p', {
        className: 'muted small',
        textContent:
          'Only what is marked Recyclarr (Quality profiles, Custom formats) and those profiles’ own settings. For the repository: recyclarr.yml in microshift/apps/media/recyclarr/ (Recyclarr syncs it through /recyclarr), catasonarr.yml in microshift/apps/catacumbas69-apps/catasonarr/profiles/ (Catasonarr reads it at start).',
      }),
      ...parts,
      el('div', { className: 'browser-actions' }, [button('Close', 'Close', () => dialog.close())]),
    ],
    'quality-profile',
  );
}

/**
 * Applies recyclarr.yml and catasonarr.yml, pasted or read from files, in that order (the second names the profiles
 * the first makes); then shows what changed and what was left out.
 *
 * @param {function(): Promise<void>} done draws the list again
 */
function importYamlDialog(done) {
  const areas = YAML_FILES.map((f) =>
    el('textarea', {
      className: 'json',
      rows: 10,
      placeholder: `Paste ${f.name}, or choose the file`,
      'aria-label': f.name,
    }),
  );
  const parts = YAML_FILES.flatMap((f, i) => {
    const chooser = el('input', {
      type: 'file',
      accept: '.yml,.yaml,text/yaml,application/yaml',
      'aria-label': `Choose ${f.name}`,
      onchange: async (e) => {
        const file = e.target.files[0];
        if (file) {
          areas[i].value = await file.text();
        }
      },
    });
    return [el('h3', { textContent: f.name, tip: f.tip }), areas[i], el('div', { className: 'toolbar' }, [chooser])];
  });
  const report = el('div', { className: 'import-report' });
  const run = async (e) => {
    const b = e.currentTarget;
    const chosen = YAML_FILES.map((f, i) => [f.name, areas[i].value]).filter(([, text]) => text.trim());
    if (!chosen.length) {
      toast('Paste or choose at least one file', true);
      return;
    }
    b.disabled = true;
    const lines = [];
    try {
      for (const [name, text] of chosen) {
        const r = await api('POST', `/api/v1/profiles/${name}`, text, { text: true });
        lines.push(el('h4', { textContent: name }));
        lines.push(
          el(
            'ul',
            {},
            [
              ...r.changes.map((c) => el('li', { textContent: c })),
              ...r.warnings.map((w) => el('li', { className: 'warning', textContent: w })),
              ...(r.missingProfiles || []).map((m) =>
                el('li', { className: 'warning', textContent: `No profile ${m}: import recyclarr.yml first` }),
              ),
            ].concat(r.changes.length || r.warnings.length ? [] : [el('li', { textContent: 'Nothing to change' })]),
          ),
        );
      }
      toast('Imported');
      await done();
    } catch (err) {
      lines.push(el('p', { className: 'warning', textContent: err.message }));
      toast(err.message, true);
    }
    report.replaceChildren(...lines);
    b.disabled = false;
  };
  const dialog = modal(
    'Import YAML',
    [
      el('p', {
        className: 'muted small',
        textContent:
          'recyclarr.yml is applied as Recyclarr would (custom formats by trash_id come from the TRaSH Guides), then catasonarr.yml. Profiles and formats are found by name.',
      }),
      ...parts,
      report,
      el('div', { className: 'browser-actions' }, [
        button('Close', 'Close', () => dialog.close()),
        button('Import', 'Apply the files given', run, 'primary'),
      ]),
    ],
    'quality-profile',
  );
}
