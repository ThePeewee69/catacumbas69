// Settings → Qualities: their sizes (orch.md decision 152) and which series have files of each (decision 151).

/**
 * The quality sizes, as Sonarr's Settings → Quality: MB per minute of episode, minimum, preferred and maximum, best
 * quality first; an empty maximum or preferred is unlimited. Save sends the changed ones.
 *
 * @param {Array<object>} definitions Sonarr's quality definitions
 * @param {function(): Promise<void>} done draws the sub-tab again
 * @returns {HTMLElement} the section
 */
function qualitySizes(definitions, done) {
  const rows = [...definitions].reverse().map((d) => {
    const field = (value, tip) =>
      textField(value ?? '', tip, { type: 'number', min: 0, step: 'any', size: 6, placeholder: 'unlimited' });
    const min = field(d.minSize ?? 0, `${d.title}: a release below this many MB per minute is refused`);
    const preferred = field(d.preferredSize, `${d.title}: releases nearest this size are preferred; empty: unlimited`);
    const max = field(d.maxSize, `${d.title}: a release above this many MB per minute is refused; empty: unlimited`);
    const hour = el('td', { className: 'muted small' });
    const show = () => {
      hour.textContent = max.value === '' ? 'no limit' : `60 min ≤ ${((Number(max.value) * 60) / 1024).toFixed(1)} GB`;
    };
    max.addEventListener('input', show);
    show();
    return {
      d,
      min,
      preferred,
      max,
      row: el('tr', {}, [
        el('td', { textContent: d.title }),
        el('td', {}, [min]),
        el('td', {}, [preferred]),
        el('td', {}, [max]),
        hour,
      ]),
    };
  });
  const number = (input) => (input.value === '' ? null : Number(input.value));
  const save = async () => {
    const changed = rows
      .map((r) => ({ ...r.d, minSize: number(r.min) ?? 0, preferredSize: number(r.preferred), maxSize: number(r.max) }))
      .filter((n, i) => {
        const d = rows[i].d;
        return (
          n.minSize !== (d.minSize ?? 0) ||
          n.preferredSize !== (d.preferredSize ?? null) ||
          n.maxSize !== (d.maxSize ?? null)
        );
      });
    if (!changed.length) {
      toast('Nothing changed');
      return;
    }
    try {
      await api('PUT', '/api/v3/qualitydefinition/update', changed);
      toast(`Sizes of ${changed.length === 1 ? changed[0].title : `${changed.length} qualities`} saved`);
      await done();
    } catch (e) {
      toast(e.message, true);
    }
  };
  return el('section', {}, [
    el('h2', { textContent: 'Sizes' }),
    el('p', {
      className: 'muted',
      textContent:
        'MB per minute of episode, as Sonarr’s: a release outside minimum and maximum is refused, and the one nearest the preferred size wins a tie. Recyclarr’s quality_definition syncs these.',
    }),
    el('table', { className: 'quality-sizes' }, [
      el('thead', {}, [
        el(
          'tr',
          {},
          ['Quality', 'Minimum', 'Preferred', 'Maximum', ''].map((t) => el('th', { textContent: t })),
        ),
      ]),
      el(
        'tbody',
        {},
        rows.map((r) => r.row),
      ),
    ]),
    el('div', { className: 'browser-actions' }, [button('Save sizes', 'Save the sizes changed', save, 'primary')]),
  ]);
}

/**
 * The quality sizes, then each quality with how many files and series have it; a quality's series in a list with
 * their scores.
 *
 * @param {HTMLElement} tabs the settings' tabs
 * @param {HTMLElement} subTabs Media management's sub-tabs
 */
async function qualitiesSettings(tabs, subTabs) {
  const [all, profiles, definitions] = await Promise.all([
    api('GET', '/api/v1/series/scores'),
    api('GET', '/api/v3/qualityprofile'),
    api('GET', '/api/v3/qualitydefinition'),
  ]);
  const byQuality = new Map();
  all.forEach((sum) =>
    sum.qualities.forEach((q) => {
      const kept = byQuality.get(q.name) || { name: q.name, id: q.qualityId, files: 0, series: 0 };
      kept.files += q.files;
      kept.series += 1;
      byQuality.set(q.name, kept);
    }),
  );
  const rows = [...byQuality.values()]
    .sort((a, b) => b.files - a.files)
    .map((q) =>
      el('tr', {}, [
        el('td', {}, [el('span', { className: 'badge', textContent: q.name })]),
        el('td', { textContent: q.files === 1 ? '1 file' : `${q.files} files` }),
        el('td', {}, [
          el('button', {
            type: 'button',
            className: 'text-link',
            textContent: q.series === 1 ? '1 series' : `${q.series} series`,
            tip: 'The series with files in this quality, with their scores',
            onclick: () =>
              seriesListDialog(
                `Series with ${q.name}`,
                all.filter((sum) => sum.qualities.some((x) => x.name === q.name)),
                profiles,
                q.name,
              ),
          }),
        ]),
      ]),
    );
  const empty = all.filter((sum) => !sum.files).length;
  const again = () => qualitiesSettings(tabs, subTabs);
  const body = el('div', {}, [
    qualitySizes(definitions, again),
    el('section', {}, [
      el('h2', { textContent: 'Qualities on disk' }),
      el('p', {
        className: 'muted',
        textContent: `What the series have on disk, by quality${empty ? `; ${empty} series have no files yet` : ''}.`,
      }),
      rows.length
        ? el('table', {}, [el('tbody', {}, rows)])
        : el('p', { className: 'empty', textContent: 'No files yet.' }),
    ]),
  ]);
  settingsView(tabs, subTabs, body, null);
  onChange = (change) => {
    const editing = document.activeElement && document.activeElement.closest('.quality-sizes');
    if (
      ['episodefile', 'series', 'wanted', 'qualitydefinition'].includes(change.entity) &&
      !document.querySelector('dialog[open]') &&
      !editing
    ) {
      redraw(again);
    }
  };
}

/**
 * Series with their scores and qualities, in a dialog (orch.md decision 151): those of a profile, or those with files
 * of a quality. Sorted by title, by the lowest score or by the average; each opens its page.
 *
 * @param {string} title the dialog's title
 * @param {Array<object>} list Catasonarr's series scores
 * @param {Array<object>} profiles the quality profiles
 * @param {string} [quality] the quality the list is of: how many of each series' files have it
 */
function seriesListDialog(title, list, profiles, quality) {
  const byId = new Map(profiles.map((p) => [p.id, p]));
  const order = select(
    [
      ['title', 'By title'],
      ['lowest', 'Lowest score first'],
      ['average', 'Lowest average first'],
      ['unmet', 'Most below the cutoff first'],
    ],
    'title',
    { 'aria-label': 'Order', tip: 'The order of the series' },
  );
  const tbody = el('tbody');
  const draw = () => {
    const by = {
      title: () => 0,
      lowest: (a, b) => (a.minScore ?? Infinity) - (b.minScore ?? Infinity),
      average: (a, b) => (a.averageScore ?? Infinity) - (b.averageScore ?? Infinity),
      unmet: (a, b) => b.cutoffUnmet - a.cutoffUnmet,
    }[order.value];
    tbody.replaceChildren(
      ...[...list].sort(by).map((sum) => {
        const profile = byId.get(sum.qualityProfileId);
        const inQuality = quality ? (sum.qualities.find((q) => q.name === quality) || { files: 0 }).files : null;
        return el('tr', {}, [
          el('td', {}, [
            el('a', {
              href: `#/series/${sum.seriesId}`,
              textContent: sum.title,
              tip: 'Open the series',
              onclick: () => dialog.close(),
            }),
          ]),
          el('td', { textContent: profile ? profile.name : '' }),
          quality ? el('td', { textContent: `${inQuality} of ${sum.files}` }) : null,
          el('td', {}, [seriesScoreBadge(sum, profile)]),
          el('td', { className: 'quality-badges' }, qualityBadges(sum)),
          el('td', {
            className: sum.cutoffUnmet ? '' : 'muted',
            textContent: sum.cutoffUnmet ? `${sum.cutoffUnmet} below the cutoff` : '—',
          }),
        ]);
      }),
    );
  };
  order.addEventListener('change', draw);
  draw();
  const dialog = modal(
    `${title} (${list.length})`,
    [
      el('div', { className: 'toolbar' }, [order]),
      list.length
        ? el('table', { className: 'series-scores' }, [
            el('thead', {}, [
              el('tr', {}, [
                el('th', { textContent: 'Series' }),
                el('th', { textContent: 'Profile' }),
                quality ? el('th', { textContent: `In ${quality}` }) : null,
                el('th', {
                  textContent: 'Score',
                  tip: 'Its files’ lowest custom format score · their average; the tooltip says how it comes about',
                }),
                el('th', { textContent: 'Qualities' }),
                el('th', { textContent: 'Cutoff' }),
              ]),
            ]),
            tbody,
          ])
        : el('p', { className: 'empty', textContent: 'No series.' }),
      el('div', { className: 'browser-actions' }, [button('Close', 'Close the list', () => dialog.close())]),
    ],
    'wide',
  );
}
