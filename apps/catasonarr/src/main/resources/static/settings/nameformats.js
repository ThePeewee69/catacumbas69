// File name formats (orch.md decision 209): Hugo's formats written with tags, the general ones (Settings → Media
// → File name formats) and a series' (its Edit… → File name formats…), Sonarr's built-in ones, the test of a name
// and the preview of a format on a series' files no episode has.

/** How a name was read, in words. */
const NAME_FORMAT_KINDS = {
  series: 'its series’ format',
  general: 'a general format',
  builtIn: 'the built-in format',
};

/** What the form shows in its empty fields: a general format's example is one that suits every series. */
const NAME_FORMAT_EXAMPLES = {
  general: {
    template: '{series} - {date} - {title}',
    note: 'e.g. the talk shows, by date',
    name: 'The Daily Show - 2005-02-20 - Interview.avi',
  },
  series: {
    template: '{series} - {season}x{absolute} - {title}',
    note: 'e.g. Carnivàle’s 2x19',
    name: 'Carnivale - 2x19 - Damascus.avi',
  },
};

/** What a general format with {season} and {absolute} does to the other series (orch.md decision 212). */
const NAME_FORMAT_RISK =
  'With {season} and {absolute}, a general format reads every series’ 2x16 as the 16th episode of the whole series, ' +
  'not S02E16, and it wins over the built-in formats. If only one series names its files so, add it to that series: ' +
  'its Edit… → File name formats…';

/**
 * Whether a format, if general, would take other series' ordinary names (2x16) for numbers in the whole series.
 *
 * @param {string} template the format
 * @returns {boolean} whether it has both {season} and {absolute}
 */
function risksOtherSeries(template) {
  return /\{\s*season\s*\}/i.test(template) && /\{\s*absolute\s*\}/i.test(template);
}

/**
 * Settings → Media → File name formats: the general formats, the form to add one, the tags, the test of a name and
 * Sonarr's built-in formats.
 *
 * @param {HTMLElement} tabs the settings' tabs
 * @param {HTMLElement} subTabs Media management's sub-tabs
 */
async function nameFormatsSettings(tabs, subTabs) {
  const [data, series] = await Promise.all([
    api('GET', '/api/v1/nameformats'),
    api('GET', '/api/v3/series').then((all) => all.map((s) => ({ id: s.id, title: s.title }))),
  ]);
  const list = el('div');
  const form = formatForm({ tags: data.tags, seriesId: null, onSaved: () => reload() });
  const reload = async () => {
    const fresh = await api('GET', '/api/v1/nameformats');
    list.replaceChildren(
      formatsTable(fresh.general, {
        orderPath: '/api/v1/nameformats/order',
        onEdit: (f) => form.edit(f),
        onChanged: reload,
        empty: 'No general format yet: Catasonarr reads names with its built-in formats.',
      }),
    );
  };
  await reload();
  const body = el('section', { className: 'name-formats' }, [
    el('h2', { textContent: 'File name formats' }),
    el('p', {
      className: 'muted',
      textContent:
        'How Catasonarr reads the names of the files on disk, of those that come from the downloads, and of the releases. ' +
        'A series’ own formats are tried first (its Edit… → File name formats…), then these, in this order, then the ' +
        'built-in ones: the first that reads a name decides. A release’s title is read only by a format with {series}.',
    }),
    list,
    el('h3', { textContent: 'Add a general format' }),
    form.node,
    tagsReference(data.tags, form.insert),
    el('h3', { textContent: 'Test a name' }),
    nameTester(series, null),
    builtInTable(data.builtIn, null),
  ]);
  settingsView(tabs, subTabs, body, null);
}

/**
 * A series' file name formats (its Edit… → File name formats…): its own, the general ones and Sonarr's built-in ones it
 * uses, the form to add one with its preview on the series' files no episode has, and the test of a name.
 *
 * @param {object} s the series: id and title
 */
async function seriesNameFormatsDialog(s) {
  let basics;
  let mine;
  try {
    [basics, mine] = await Promise.all([
      api('GET', '/api/v1/nameformats'),
      api('GET', `/api/v1/series/${s.id}/nameformats`),
    ]);
  } catch (e) {
    toast(e.message, true);
    return;
  }
  const own = el('div');
  const general = el('div');
  const builtIn = el('div');
  const form = formatForm({ tags: basics.tags, seriesId: s.id, onSaved: () => reload() });
  const choose = async (offBuiltIn, offGeneral) => {
    try {
      mine = await api('PUT', `/api/v1/series/${s.id}/nameformats/choices`, {
        offBuiltIn: [...offBuiltIn],
        offGeneral: [...offGeneral],
      });
      draw();
    } catch (e) {
      toast(e.message, true);
    }
  };
  const offOf = (items) => new Set(items.filter((x) => x.off).map((x) => x.id));
  const draw = () => {
    own.replaceChildren(
      formatsTable(mine.own, {
        orderPath: `/api/v1/series/${s.id}/nameformats/order`,
        onEdit: (f) => form.edit(f),
        onChanged: reload,
        empty: `No format of its own: ${s.title}’s names are read by the general and built-in formats.`,
      }),
    );
    general.replaceChildren(
      mine.general.length
        ? el('ul', { className: 'name-format-general' }, [
            ...mine.general.map((f) =>
              el('li', {}, [
                toggleSwitch('', !f.off, `Use it for ${s.title}`, (on) => {
                  const off = offOf(mine.general);
                  if (on) {
                    off.delete(f.id);
                  } else {
                    off.add(f.id);
                  }
                  choose(offOf(mine.builtIn), off);
                }),
                el('code', { textContent: f.template }),
                f.enabled ? '' : el('span', { className: 'muted small', textContent: ' (not used anywhere)' }),
              ]),
            ),
          ])
        : el('p', {
            className: 'muted small',
            textContent: 'No general format (Settings → Media → File name formats).',
          }),
    );
    // Drawn again after a choice, the list stays open and filtered as it was
    const wasOpen = Boolean(builtIn.querySelector('details[open]'));
    const words = builtIn.querySelector('details > input')?.value || '';
    builtIn.replaceChildren(
      builtInTable(mine.builtIn, (id, on) => {
        const off = offOf(mine.builtIn);
        if (on) {
          off.delete(id);
        } else {
          off.add(id);
        }
        choose(off, offOf(mine.general));
      }),
    );
    builtIn.querySelector('details').open = wasOpen;
    const filter = builtIn.querySelector('details > input');
    filter.value = words;
    filter.dispatchEvent(new Event('input'));
  };
  const reload = async () => {
    try {
      mine = await api('GET', `/api/v1/series/${s.id}/nameformats`);
      draw();
    } catch (e) {
      toast(e.message, true);
    }
  };
  draw();
  const dialog = modal(
    `File name formats of ${s.title}`,
    [
      el('p', {
        className: 'muted small',
        textContent:
          'Its own formats are tried first, then the general ones it uses, then the built-in ones it uses: the first ' +
          'that reads a name decides. The next rescan reads its files again (or Refresh ▾ → Only rescan the folder).',
      }),
      el('h3', { textContent: 'Its own formats' }),
      own,
      el('h3', { textContent: 'Add a format to it' }),
      form.node,
      tagsReference(basics.tags, form.insert),
      el('h3', { textContent: 'General formats' }),
      general,
      builtIn,
      el('h3', { textContent: 'Test a name' }),
      nameTester(null, s),
      el('div', { className: 'browser-actions' }, [button('Close', 'Close', () => dialog.close())]),
    ],
    'wide name-formats',
  );
}

/**
 * How many formats a series has and turned off, for its Edit….
 *
 * @param {object} s the series
 * @returns {Promise<string>} e.g. 1 of its own · 2 built-in off
 */
async function nameFormatsSummary(s) {
  const mine = await api('GET', `/api/v1/series/${s.id}/nameformats`);
  const parts = [`${mine.own.length} of its own`];
  const general = mine.general.filter((f) => f.off).length;
  const builtIn = mine.builtIn.filter((f) => f.off).length;
  if (general) {
    parts.push(`${general} general off`);
  }
  if (builtIn) {
    parts.push(`${builtIn} built-in off`);
  }
  return parts.join(' · ');
}

/**
 * A list of formats, in the order they are tried: move up or down, use or not, edit, delete.
 *
 * @param {Array<object>} formats the formats
 * @param {object} opts orderPath, onEdit(format), onChanged() and empty (what is said without any)
 * @returns {HTMLElement} the list
 */
function formatsTable(formats, opts) {
  if (!formats.length) {
    return el('p', { className: 'muted small', textContent: opts.empty });
  }
  const move = async (from, to) => {
    const ids = formats.map((f) => f.id);
    const [moved] = ids.splice(from, 1);
    ids.splice(to, 0, moved);
    try {
      await api('PUT', opts.orderPath, { ids });
      opts.onChanged();
    } catch (e) {
      toast(e.message, true);
    }
  };
  const change = async (f, body, done) => {
    try {
      await api('PUT', `/api/v1/nameformats/${f.id}`, body);
      toast(done);
      opts.onChanged();
    } catch (e) {
      toast(e.message, true);
    }
  };
  const remove = async (f) => {
    if (!window.confirm(`Delete the format ${f.template}?`)) {
      return;
    }
    try {
      await api('DELETE', `/api/v1/nameformats/${f.id}`);
      toast('Format deleted');
      opts.onChanged();
    } catch (e) {
      toast(e.message, true);
    }
  };
  return el('table', { className: 'activity name-format-list' }, [
    el('thead', {}, [
      el('tr', {}, [
        el('th', { textContent: 'Order' }),
        el('th', { textContent: 'Format' }),
        el('th', { textContent: 'Note' }),
        el('th', { textContent: 'Used' }),
        el('th', { textContent: '' }),
      ]),
    ]),
    el(
      'tbody',
      {},
      formats.map((f, i) =>
        el('tr', { className: f.enabled ? '' : 'name-format-off' }, [
          el('td', { className: 'name-format-order' }, [
            el('button', {
              type: 'button',
              className: 'icon-button',
              textContent: '↑',
              disabled: i === 0,
              tip: 'Try it before the one above',
              'aria-label': `Move ${f.template} up`,
              onclick: () => move(i, i - 1),
            }),
            el('button', {
              type: 'button',
              className: 'icon-button',
              textContent: '↓',
              disabled: i === formats.length - 1,
              tip: 'Try it after the one below',
              'aria-label': `Move ${f.template} down`,
              onclick: () => move(i, i + 1),
            }),
          ]),
          el('td', {}, [
            el('code', { className: 'name-format-template', textContent: f.template }),
            f.error ? el('div', { className: 'warning small', textContent: `⚠ ${f.error}: it reads no name` }) : '',
            f.enabled && !f.seriesId && risksOtherSeries(f.template)
              ? el('div', { className: 'warning small', textContent: `⚠ ${NAME_FORMAT_RISK}` })
              : '',
          ]),
          el('td', { className: 'small', textContent: f.note || '' }),
          el('td', {}, [
            toggleSwitch('', f.enabled, 'Off: kept, but it reads no name', (on) =>
              change(f, { enabled: on }, on ? 'Format used' : 'Format not used'),
            ),
          ]),
          el('td', { className: 'name-format-actions' }, [
            button('Edit', 'Change it in the form below', () => opts.onEdit(f)),
            button('Delete', 'Delete it', () => remove(f), 'danger'),
          ]),
        ]),
      ),
    ),
  ]);
}

/**
 * The form to add a format or change one: the format, its note, a name to try it on and, for a series, what it would
 * read in its files no episode has.
 *
 * @param {object} opts tags, seriesId (or null) and onSaved()
 * @returns {{node: HTMLElement, edit: Function, insert: Function}} the form; edit(format) loads a format to change;
 *          insert(text) writes a tag where the cursor is
 */
function formatForm(opts) {
  let editing = null;
  const example = opts.seriesId === null ? NAME_FORMAT_EXAMPLES.general : NAME_FORMAT_EXAMPLES.series;
  const template = textField('', `The format, with its tags, e.g. ${example.template}`, {
    className: 'name-format-input',
    placeholder: example.template,
    size: 60,
    'data-testid': 'name-format-template',
  });
  const note = textField('', 'What it is for, in your words (optional)', { placeholder: example.note });
  const sample = textField('', 'A file’s name, to see what the format reads in it', {
    className: 'name-format-input',
    placeholder: example.name,
    size: 60,
  });
  const result = el('div', { className: 'name-format-result', 'aria-live': 'polite' });
  const preview = el('div', { className: 'name-format-preview' });
  const caution = el('div', { className: 'name-format-caution', 'aria-live': 'polite' });
  const warn = () => {
    const risky = opts.seriesId === null && risksOtherSeries(template.value);
    caution.replaceChildren(risky ? el('p', { className: 'warning small', textContent: `⚠ ${NAME_FORMAT_RISK}` }) : '');
  };
  const title = el('strong');
  const add = button('Add', 'Add the format, last of the list', () => save(), 'primary');
  const cancel = button('Cancel', 'Stop changing it', () => reset());
  let timer = null;
  const reset = () => {
    editing = null;
    template.value = '';
    note.value = '';
    add.textContent = 'Add';
    cancel.hidden = true;
    title.textContent = '';
    result.replaceChildren();
    preview.replaceChildren();
    warn();
  };
  const tryIt = async () => {
    const text = template.value.trim();
    if (!text) {
      result.replaceChildren();
      preview.replaceChildren();
      return;
    }
    if (sample.value.trim()) {
      try {
        const t = await api('POST', '/api/v1/nameformats/test', {
          name: sample.value.trim(),
          template: text,
          seriesId: opts.seriesId,
        });
        result.replaceChildren(testResult(t, opts.seriesId !== null, true));
      } catch (e) {
        result.replaceChildren(el('p', { className: 'error', textContent: e.message }));
        preview.replaceChildren();
        return;
      }
    } else {
      result.replaceChildren();
    }
    if (opts.seriesId !== null) {
      await drawPreview(text);
    }
  };
  const drawPreview = async (text) => {
    let p;
    try {
      p = await api('POST', `/api/v1/series/${opts.seriesId}/nameformats/preview`, { template: text });
    } catch (e) {
      preview.replaceChildren(el('p', { className: 'error', textContent: e.message }));
      return;
    }
    if (!p.total) {
      preview.replaceChildren(
        el('p', { className: 'muted small', textContent: 'Every file of its folder has its episode.' }),
      );
      return;
    }
    preview.replaceChildren(
      el('p', {
        textContent: `With this format ${p.fits} of its ${p.total} files no episode has would get one (${p.fitNow} had a guess before).`,
      }),
      el('div', { className: 'name-format-preview-table' }, [
        el('table', { className: 'activity' }, [
          el('thead', {}, [
            el('tr', {}, [
              el('th', { textContent: 'File' }),
              el('th', { textContent: 'Guess now' }),
              el('th', { textContent: 'This format reads' }),
              el('th', { textContent: 'Episode' }),
            ]),
          ]),
          el(
            'tbody',
            {},
            p.files.map((f) =>
              el('tr', {}, [
                el('td', {}, [el('code', { textContent: f.file })]),
                el('td', { className: 'small', textContent: f.now || '—' }),
                el('td', { className: 'small', textContent: f.read || 'nothing' }),
                el('td', {}, [
                  el('span', { className: f.fits ? 'fit yes' : 'fit no', textContent: f.fits ? '✓ ' : '✗' }),
                  f.episodes.map((e) => `${e.label} ${e.title}`).join(', '),
                ]),
              ]),
            ),
          ),
        ]),
      ]),
    );
  };
  const later = () => {
    warn();
    clearTimeout(timer);
    timer = setTimeout(tryIt, 400);
  };
  const save = async () => {
    const body = { template: template.value.trim(), note: note.value.trim() };
    try {
      if (editing) {
        await api('PUT', `/api/v1/nameformats/${editing.id}`, body);
        toast('Format saved');
      } else if (opts.seriesId !== null) {
        await api('POST', `/api/v1/series/${opts.seriesId}/nameformats`, body);
        toast('Format added');
      } else {
        await api('POST', '/api/v1/nameformats', body);
        toast('Format added');
      }
    } catch (e) {
      result.replaceChildren(el('p', { className: 'error', textContent: e.message }));
      return;
    }
    reset();
    opts.onSaved();
  };
  [template, sample].forEach((f) => f.addEventListener('input', later));
  reset();
  const node = el('div', { className: 'name-format-form' }, [
    title,
    el('div', { className: 'form' }, [
      ...formRow('Format', template),
      ...formRow('Note', note),
      ...formRow('Try it on', sample),
    ]),
    caution,
    result,
    preview,
    el('div', { className: 'toolbar' }, [cancel, add]),
  ]);
  return {
    node,
    edit: (f) => {
      editing = f;
      template.value = f.template;
      note.value = f.note || '';
      add.textContent = 'Save';
      cancel.hidden = false;
      title.textContent = `Changing ${f.template}`;
      warn();
      node.scrollIntoView({ behavior: 'smooth', block: 'center' });
      template.focus();
      tryIt();
    },
    insert: (text) => {
      const at = template.selectionStart ?? template.value.length;
      template.value = template.value.slice(0, at) + text + template.value.slice(template.selectionEnd ?? at);
      template.focus();
      template.selectionStart = at + text.length;
      template.selectionEnd = at + text.length;
      later();
    },
  };
}

/**
 * What a test read: which format, what each tag read, what the name says and its episodes.
 *
 * @param {object} t the test's answer
 * @param {boolean} withSeries whether a series was given (its episodes are shown)
 * @param {boolean} [draft] whether it is the format being written that was tried
 * @returns {HTMLElement} the result
 */
function testResult(t, withSeries, draft = false) {
  if (!t.matched) {
    return el('p', { className: 'fit no', textContent: '✗ Not read: the name is not in this format.' });
  }
  const how = draft
    ? 'this format'
    : t.format
      ? `${NAME_FORMAT_KINDS[t.kind]} ${t.format.template}`
      : t.builtIn
        ? `${NAME_FORMAT_KINDS.builtIn} #${t.builtIn.place + 1} (${t.builtIn.description})`
        : NAME_FORMAT_KINDS[t.kind] || 'this format';
  const tags = Object.entries(t.tags || {});
  return el('div', {}, [
    el('p', {}, [
      el('span', { className: 'fit yes', textContent: '✓ ' }),
      `Read by ${how}: `,
      el('strong', { textContent: t.read }),
    ]),
    tags.length
      ? el(
          'p',
          { className: 'small name-format-tags-read' },
          tags.flatMap(([k, v]) => [el('code', { textContent: `{${k}}` }), ` ${v}  `]),
        )
      : '',
    withSeries
      ? el('p', {
          className: t.episodes.length ? 'small' : 'warning small',
          textContent: t.episodes.length
            ? `Episode: ${t.episodes.map((e) => `${e.label} ${e.title}`).join(', ')}`
            : '⚠ The series has no such episode.',
        })
      : '',
  ]);
}

/**
 * The tags a format is written with, each with what it means and an example; a click writes it in the format.
 *
 * @param {Array<object>} tags the tags
 * @param {Function} insert writes a tag where the cursor is
 * @returns {HTMLElement} the list, folded
 */
function tagsReference(tags, insert) {
  return el('details', { className: 'name-format-tags' }, [
    el('summary', { textContent: `Tags available (${tags.length})` }),
    el('p', {
      className: 'muted small',
      textContent:
        'The text between the tags is matched in any case; spaces, dots, underscores and dashes match one another; the ' +
        'video extension is left out; after the last number anything may follow (.720p.WEB-DL); a format ending with a ' +
        'text tag reads to the end. Click a tag to write it in the format.',
    }),
    el('table', { className: 'activity' }, [
      el('thead', {}, [
        el('tr', {}, [
          el('th', { textContent: 'Tag' }),
          el('th', { textContent: 'What it reads' }),
          el('th', { textContent: 'Example' }),
        ]),
      ]),
      el(
        'tbody',
        {},
        tags.map((t) =>
          el('tr', {}, [
            el('td', {}, [
              el('button', {
                type: 'button',
                className: 'name-format-tag',
                textContent: `{${t.name}}`,
                tip: `Write {${t.name}} in the format`,
                onclick: () => insert(`{${t.name}}`),
              }),
            ]),
            el('td', { className: 'small', textContent: t.description }),
            el('td', {}, [el('code', { textContent: t.example })]),
          ]),
        ),
      ),
    ]),
  ]);
}

/**
 * The test of a name as Catasonarr reads it: which format reads it and, with a series, its episodes.
 *
 * @param {Array<object>|null} series the series to choose from, or null when the series is given
 * @param {object|null} fixed the series given, or null
 * @returns {HTMLElement} the test
 */
function nameTester(series, fixed) {
  const name = textField('', 'A file’s name or path, or a release’s title', {
    placeholder: 'Season #02/Carnivale - 2x19 - Damascus.avi',
    size: 60,
  });
  const which = fixed
    ? null
    : select(
        [['', 'No series (a release, read only by formats with {series})'], ...series.map((s) => [s.id, s.title])],
        '',
        { tip: 'The series whose formats and episodes to use' },
      );
  const result = el('div', { className: 'name-format-result', 'aria-live': 'polite' });
  let timer = null;
  const test = async () => {
    if (!name.value.trim()) {
      result.replaceChildren();
      return;
    }
    const seriesId = fixed ? fixed.id : which.value ? Number(which.value) : null;
    try {
      const t = await api('POST', '/api/v1/nameformats/test', { name: name.value.trim(), seriesId });
      result.replaceChildren(
        t.matched
          ? testResult(t, seriesId !== null)
          : el('p', { className: 'fit no', textContent: '✗ No format reads it.' }),
      );
    } catch (e) {
      result.replaceChildren(el('p', { className: 'error', textContent: e.message }));
    }
  };
  name.addEventListener('input', () => {
    clearTimeout(timer);
    timer = setTimeout(test, 400);
  });
  if (which) {
    which.addEventListener('change', test);
  }
  return el('div', { className: 'name-format-tester' }, [
    el('div', { className: 'form' }, [...formRow('Name', name), ...(which ? formRow('Series', which) : [])]),
    result,
  ]);
}

/**
 * Sonarr's built-in formats, in the order they are tried after Hugo's: what each is for and a name it reads; for a
 * series, whether it uses each.
 *
 * @param {Array<object>} formats the built-in formats
 * @param {Function|null} onToggle for a series: called with a format's id and whether it is used
 * @returns {HTMLElement} the list, folded
 */
function builtInTable(formats, onToggle) {
  const filter = textField('', 'Show only the formats with these words', { placeholder: 'Filter', size: 24 });
  const off = formats.filter((f) => f.off).length;
  const rows = formats.map((f) =>
    el(
      'tr',
      { className: f.off ? 'name-format-off' : '', 'data-text': `${f.description} ${f.example || ''}`.toLowerCase() },
      [
        el('td', { textContent: String(f.place + 1) }),
        el('td', { className: 'small', textContent: f.description }),
        el('td', {}, [
          f.example
            ? el('code', { textContent: f.example })
            : el('span', { className: 'muted small', textContent: 'no example' }),
        ]),
        ...(onToggle
          ? [el('td', {}, [toggleSwitch('', !f.off, 'Off: this series does not use it', (on) => onToggle(f.id, on))])]
          : []),
      ],
    ),
  );
  filter.addEventListener('input', () => {
    const words = filter.value.toLowerCase().split(/\s+/).filter(Boolean);
    rows.forEach((r) => {
      r.hidden = !words.every((w) => r.dataset.text.includes(w));
    });
  });
  return el('details', { className: 'name-format-builtin' }, [
    el('summary', {
      textContent: `Built-in formats (${formats.length}${off ? `, ${off} not used by this series` : ''}), tried after yours`,
    }),
    el('p', {
      className: 'muted small',
      textContent:
        'They are Catasonarr’s own reading of names; the expressions and examples come from Sonarr’s source code.',
    }),
    filter,
    el('div', { className: 'name-format-builtin-table' }, [
      el('table', { className: 'activity' }, [
        el('thead', {}, [
          el('tr', {}, [
            el('th', { textContent: '#' }),
            el('th', { textContent: 'What it is for' }),
            el('th', { textContent: 'A name it reads' }),
            ...(onToggle ? [el('th', { textContent: 'Used' })] : []),
          ]),
        ]),
        el('tbody', {}, rows),
      ]),
    ]),
  ]);
}
