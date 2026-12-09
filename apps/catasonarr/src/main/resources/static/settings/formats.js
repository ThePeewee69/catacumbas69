// Settings → Custom formats (orch.md decision 151): their conditions, export and import.

/**
 * A condition in a few words, for the list: e.g. Release Title \bx265\b, or not Source Web.
 *
 * @param {object} c Sonarr's condition
 * @returns {string} the words
 */
function conditionText(c) {
  const fields = c.fields || [];
  const value = fields.find((f) => f.name === 'value');
  let shown = '';
  if (c.implementation === 'SizeSpecification') {
    const min = fields.find((f) => f.name === 'min');
    const max = fields.find((f) => f.name === 'max');
    shown = `${min ? min.value : 0}–${max ? max.value : 0} GB`;
  } else if (value && value.selectOptions) {
    const option = value.selectOptions.find((o) => o.value === Number(value.value));
    shown = option ? option.name : String(value.value);
  } else if (value) {
    shown = String(value.value);
  }
  const except = fields.find((f) => f.name === 'exceptLanguage' && f.value) ? 'except ' : '';
  return `${c.negate ? 'not ' : ''}${c.required ? 'must ' : ''}${c.implementationName} ${except}${shown}`.trim();
}

/**
 * The custom formats, in Media management (orch.md decision 151), as Sonarr's Settings → Custom Formats: each with
 * its conditions, whether it goes into file names and the points each profile gives it; Add, Import JSON…, and on
 * each Edit, Clone, Export and Delete. Each change sends its customformat event; a change to one a profile scores
 * grades those profiles' files again.
 *
 * @param {HTMLElement} tabs the settings' tabs
 * @param {HTMLElement} subTabs Media management's sub-tabs
 * @param {function(): Promise<void>} again draws this sub-tab again
 */
async function customFormatsSettings(tabs, subTabs, again) {
  const [formats, schema, profiles, managed] = await Promise.all([
    api('GET', '/api/v3/customformat'),
    api('GET', '/api/v3/customformat/schema'),
    api('GET', '/api/v3/qualityprofile'),
    api('GET', '/api/v1/recyclarr/managed'),
  ]);
  const scoredIn = (f) =>
    profiles
      .map((p) => [p, (p.formatItems || []).find((i) => i.format === f.id)])
      .filter(([, i]) => i && i.score !== 0)
      .map(([p, i]) => `${p.name} ${signed(i.score)}`);
  const rows = formats
    .slice()
    .sort((a, b) => a.name.localeCompare(b.name))
    .map((f) => {
      const scores = scoredIn(f);
      return el('tr', {}, [
        el('td', { textContent: f.name }),
        el('td', { className: 'muted', textContent: (f.specifications || []).map(conditionText).join(' · ') }),
        el('td', {
          textContent: f.includeCustomFormatWhenRenaming ? 'In file names' : '',
          tip: 'Its name goes into {Custom Formats} in the episode file names',
        }),
        el('td', {
          className: scores.length ? '' : 'muted',
          textContent: scores.length ? scores.join(', ') : 'no points in any profile',
          tip: 'The points each quality profile gives it (Quality profiles → Edit → Custom formats)',
        }),
        el('td', {}, [
          f.trashId
            ? el('span', {
                className: 'badge',
                textContent: 'TRaSH',
                tip: `In the TRaSH Guides (trash_id ${f.trashId}): it goes to recyclarr.yml`,
              })
            : el('span', {
                className: 'badge off',
                textContent: 'own',
                tip: 'Not in the TRaSH Guides (or not matched yet): it goes to catasonarr.yml',
              }),
        ]),
        el('td', {}, [recyclarrMark('customformat', f, managed.formats.includes(f.id), again)]),
        el('td', { className: 'actions' }, [
          button('Edit', 'Change this custom format', () => customFormatDialog(f, schema, again)),
          button('Clone', 'A new custom format, the same as this one', () =>
            customFormatDialog({ ...structuredClone(f), id: 0, name: `${f.name} (copy)`, trashId: '' }, schema, again),
          ),
          button('Export', 'Its JSON, as Sonarr exports it (TRaSH Guides take the same)', () => exportFormatDialog(f)),
          button(
            'Delete',
            'Delete this custom format and its points in every profile; asks first',
            () => deleteAfterAsking(`/api/v3/customformat/${f.id}`, `the custom format ${f.name}`),
            'danger',
          ),
        ]),
      ]);
    });
  const empty = { id: 0, name: '', includeCustomFormatWhenRenaming: false, specifications: [] };
  const actions = el('div', { className: 'toolbar' }, [
    button('Add custom format', 'A new custom format, with its conditions', () =>
      customFormatDialog(empty, schema, again),
    ),
    button('Import JSON…', 'Paste a custom format’s JSON, from Sonarr’s Export or the TRaSH Guides', () =>
      customFormatDialog(empty, schema, again, true),
    ),
    button(
      'Match with TRaSH',
      'Give each custom format without a trash_id the one of the TRaSH Guides’ format of the same name (case ignored)',
      async (e) => {
        const b = e.currentTarget;
        b.disabled = true;
        b.textContent = 'Reading the TRaSH Guides…';
        try {
          const m = await api('POST', '/api/v1/customformat/trash/match');
          const found = Object.keys(m.matched).length;
          toast(
            found || m.unmatched.length
              ? `${found} matched${m.unmatched.length ? `; not in the TRaSH Guides: ${m.unmatched.join(', ')}` : ''}`
              : 'Every custom format has its trash_id already',
          );
          await again();
        } catch (err) {
          toast(err.message, true);
          b.disabled = false;
          b.textContent = 'Match with TRaSH';
        }
      },
    ),
  ]);
  const body = el('section', {}, [
    el('h2', { textContent: 'Custom formats' }),
    el('p', {
      className: 'muted',
      textContent:
        'A custom format is a set of conditions a release or a file meets or not. Each quality profile gives it points; a release’s score is the sum of the points of the formats it meets.',
    }),
    rows.length
      ? el('table', {}, [el('tbody', {}, rows)])
      : el('p', { className: 'empty', textContent: 'No custom formats yet: add one, or import its JSON.' }),
  ]);
  settingsView(tabs, subTabs, body, actions);
  onChange = (change) => {
    if (
      ['customformat', 'qualityprofile', 'import'].includes(change.entity) &&
      !document.querySelector('dialog[open]')
    ) {
      redraw(again);
    }
  };
}

/**
 * A custom format as Sonarr exports it: each condition's fields as one object, as the TRaSH Guides publish them.
 *
 * @param {object} f Sonarr's custom format
 * @returns {object} the JSON
 */
function exportedFormat(f) {
  return {
    name: f.name,
    includeCustomFormatWhenRenaming: f.includeCustomFormatWhenRenaming,
    specifications: (f.specifications || []).map((c) => ({
      name: c.name,
      implementation: c.implementation,
      negate: c.negate,
      required: c.required,
      fields: Object.fromEntries((c.fields || []).map((x) => [x.name, x.value])),
    })),
  };
}

/**
 * Shows a custom format's JSON, to copy.
 *
 * @param {object} f Sonarr's custom format
 */
function exportFormatDialog(f) {
  const text = JSON.stringify(exportedFormat(f), null, 2);
  const area = el('textarea', { className: 'json', rows: 18, readOnly: true, value: text, 'aria-label': 'JSON' });
  const dialog = modal(`Export ${f.name}`, [
    area,
    el('div', { className: 'browser-actions' }, [
      button('Copy', 'Copy the JSON', async () => {
        try {
          await navigator.clipboard.writeText(text);
          toast('Copied');
        } catch {
          area.select();
          toast('Select and copy it by hand', true);
        }
      }),
      button('Close', 'Close', () => dialog.close()),
    ]),
  ]);
}

/**
 * A custom format from pasted JSON (Sonarr's export or the TRaSH Guides), its conditions made from the schema.
 *
 * @param {string} text the JSON
 * @param {Array<object>} schema Sonarr's condition templates
 * @returns {object} the format, as Sonarr's API takes it
 */
function importedFormat(text, schema) {
  const json = JSON.parse(text);
  const unknown = [];
  const specifications = (json.specifications || []).flatMap((c) => {
    const template = schema.find((t) => t.implementation === c.implementation);
    if (!template) {
      unknown.push(c.implementation);
      return [];
    }
    const given = Array.isArray(c.fields) ? Object.fromEntries(c.fields.map((x) => [x.name, x.value])) : c.fields || {};
    return [
      {
        ...structuredClone(template),
        name: c.name || template.implementationName,
        negate: Boolean(c.negate),
        required: Boolean(c.required),
        fields: template.fields.map((x) => ({ ...x, value: x.name in given ? given[x.name] : x.value })),
      },
    ];
  });
  if (unknown.length) {
    throw new Error(`Conditions Catasonarr does not know: ${[...new Set(unknown)].join(', ')}`);
  }
  return {
    name: json.name || '',
    includeCustomFormatWhenRenaming: Boolean(json.includeCustomFormatWhenRenaming),
    specifications,
    trashId: typeof json.trash_id === 'string' ? json.trash_id : '',
  };
}

/**
 * One field of a condition, as its type asks: an expression, a choice, a number or a box.
 *
 * @param {object} x Sonarr's field
 * @returns {HTMLElement} the input
 */
function conditionField(x) {
  if (x.type === 'select') {
    const choice = select(
      (x.selectOptions || []).map((o) => [o.value, o.name]),
      Number(x.value),
      { 'aria-label': x.label, onchange: (e) => (x.value = Number(e.target.value)) },
    );
    return el('label', {}, [`${x.label} `, choice]);
  }
  if (x.type === 'checkbox') {
    const box = tickBox(Boolean(x.value), x.label);
    box.addEventListener('change', () => (x.value = box.checked));
    return el('label', {}, [box, ` ${x.label}`]);
  }
  if (x.type === 'number') {
    const n = textField(x.value ?? 0, `${x.label}${x.unit ? ` (${x.unit})` : ''}`, {
      type: 'number',
      step: x.isFloat ? 'any' : '1',
      size: 6,
      oninput: (e) => (x.value = Number(e.target.value)),
    });
    return el('label', {}, [`${x.label} `, n, x.unit ? ` ${x.unit}` : '']);
  }
  const t = textField(x.value ?? '', 'A regular expression, as Sonarr’s (.NET), matched without case', {
    size: 34,
    'aria-label': x.label,
    oninput: (e) => (x.value = e.target.value),
  });
  return el('label', { className: 'condition-expression' }, [`${x.label} `, t]);
}

/**
 * Edits a custom format (orch.md decision 151): its name, whether it goes into file names, and its conditions, each
 * with its name, its value, Negate and Required, as Sonarr's: the format applies when every required condition
 * matches and, of each kind, at least one. Import JSON fills it from a paste; Save sends it through Sonarr's API.
 *
 * @param {object} format the format (id 0 for a new one)
 * @param {Array<object>} schema Sonarr's condition templates
 * @param {function(): Promise<void>} done draws the list again
 * @param {boolean} [importFirst] open with the paste box
 */
function customFormatDialog(format, schema, done, importFirst = false) {
  const f = structuredClone(format);
  const name = textField(f.name, 'A name, different from the other custom formats’');
  const renaming = tickBox(f.includeCustomFormatWhenRenaming, 'Put its name into {Custom Formats} in file names');
  const trashHolder = el('span', { className: 'trash-id' });
  const drawTrash = () => {
    trashHolder.replaceChildren(
      ...(f.trashId
        ? [
            el('code', { textContent: f.trashId, tip: 'Its id in the TRaSH Guides: recyclarr.yml names it so' }),
            button('Clear', 'Forget this trash_id: the format goes to catasonarr.yml until matched again', () => {
              f.trashId = '';
              drawTrash();
            }),
          ]
        : [
            el('span', {
              className: 'muted small',
              textContent: 'none: Match with TRaSH finds it by the name; without one it goes to catasonarr.yml',
            }),
          ]),
    );
  };
  drawTrash();
  const list = el('div', { className: 'conditions' });
  const draw = () => {
    list.replaceChildren(
      ...(f.specifications.length
        ? f.specifications.map((c, i) => {
            const cname = textField(c.name, 'The condition’s name', {
              size: 18,
              'aria-label': 'Condition name',
              oninput: (e) => (c.name = e.target.value),
            });
            const negate = tickBox(c.negate, 'Negate: the condition is met when this does not match');
            negate.addEventListener('change', () => (c.negate = negate.checked));
            const required = tickBox(c.required, 'Required: the format applies only when this matches');
            required.addEventListener('change', () => (c.required = required.checked));
            return el('div', { className: 'condition' }, [
              el('div', { className: 'condition-head' }, [
                el('strong', { textContent: c.implementationName }),
                cname,
                el('label', {}, [negate, ' Negate']),
                el('label', {}, [required, ' Required']),
                button(
                  '✕',
                  'Remove this condition',
                  () => {
                    f.specifications.splice(i, 1);
                    draw();
                  },
                  'danger',
                ),
              ]),
              el('div', { className: 'condition-fields' }, (c.fields || []).map(conditionField)),
            ]);
          })
        : [el('p', { className: 'muted', textContent: 'No conditions yet: add one below.' })]),
    );
  };
  draw();
  const kind = select(
    schema.map((t) => [t.implementation, t.implementationName]),
    schema.length ? schema[0].implementation : '',
    { 'aria-label': 'Kind of condition' },
  );
  const add = button('Add condition', 'Add a condition of the kind chosen', () => {
    const template = schema.find((t) => t.implementation === kind.value);
    f.specifications.push({ ...structuredClone(template), name: template.implementationName });
    draw();
  });
  const paste = el('textarea', {
    className: 'json',
    rows: 8,
    placeholder: '{ "name": "x265", "specifications": [ … ] }',
    'aria-label': 'Custom format JSON',
  });
  const importBox = el('details', { className: 'import-json', open: importFirst }, [
    el('summary', { textContent: 'Import JSON', tip: 'Paste Sonarr’s Export or a TRaSH Guides custom format' }),
    paste,
    button('Fill in', 'Replace what is in this dialog with the JSON pasted', () => {
      try {
        const imported = importedFormat(paste.value, schema);
        name.value = imported.name;
        renaming.checked = imported.includeCustomFormatWhenRenaming;
        f.specifications = imported.specifications;
        if (imported.trashId) {
          f.trashId = imported.trashId;
          drawTrash();
        }
        draw();
        toast(`${imported.specifications.length} conditions filled in: check them and Save`);
      } catch (e) {
        toast(`Not imported: ${e.message}`, true);
      }
    }),
  ]);
  const save = async () => {
    const body = {
      ...f,
      name: name.value.trim(),
      includeCustomFormatWhenRenaming: renaming.checked,
      trashId: f.trashId || '',
    };
    try {
      await api(f.id ? 'PUT' : 'POST', f.id ? `/api/v3/customformat/${f.id}` : '/api/v3/customformat', body);
      dialog.close();
      toast(`${body.name} saved`);
      await done();
    } catch (e) {
      toast(e.message, true);
    }
  };
  const dialog = modal(
    f.id ? `Edit ${f.name}` : 'Add a custom format',
    [
      el('div', { className: 'form' }, [
        ...formRow('Name', name),
        ...formRow('Include in file names', renaming),
        ...formRow('TRaSH Guides id', trashHolder),
      ]),
      importBox,
      el('h3', { textContent: 'Conditions' }),
      el('p', {
        className: 'muted small',
        textContent:
          'It applies when every Required condition matches and, of each kind, at least one condition does. Negate turns a condition around.',
      }),
      list,
      el('div', { className: 'toolbar' }, [kind, add]),
      el('div', { className: 'browser-actions' }, [
        button('Cancel', 'Close without saving', () => dialog.close()),
        button('Save', 'Save the custom format', save, 'primary'),
      ]),
    ],
    'quality-profile',
  );
}
