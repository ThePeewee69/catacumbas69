// Import files… (orch.md decision 206): a series' files no episode has, imported by hand where they are with the
// episodes chosen (renamed to the series' format if ticked), or ignored when they are no episodes.

/** How a guess was made, in words. */
const FILE_GUESSES = {
  name: 'read in its name',
  number: 'its number in the season folder',
  title: 'the episode’s title in its name',
  format: 'one of your file name formats',
};

/**
 * Import files…: each file of the series' folder no episode has, with its episode guessed (changeable), to import
 * where it is; Ignore for those that are no episodes, and the ignored ones to bring back.
 *
 * @param {object} s the series: id and title
 */
async function importFilesDialog(s) {
  let data;
  let episodes;
  try {
    [data, episodes] = await Promise.all([
      api('GET', `/api/v1/series/${s.id}/files/unrecognised`),
      api('GET', `/api/v3/episode?seriesId=${s.id}`),
    ]);
  } catch (e) {
    toast(e.message, true);
    return;
  }
  episodes.sort((a, b) => a.seasonNumber - b.seasonNumber || a.episodeNumber - b.episodeNumber);
  const seasons = [...new Set(episodes.map((e) => e.seasonNumber))];
  const ignore = async (files) => {
    try {
      await api('PUT', `/api/v1/series/${s.id}/files/ignored`, { files });
      dialog.close();
      importFilesDialog(s);
    } catch (e) {
      toast(e.message, true);
    }
  };
  const rows = data.files.map((f) => {
    const tick = tickBox(f.episodeIds.length > 0, 'Import this file');
    tick.setAttribute('aria-label', `Import ${f.file}`);
    const pick = el('select', { tip: 'Its episode: the one guessed, or another' }, [
      el('option', {
        value: '',
        textContent: f.episodeIds.length ? `As guessed (${f.episodes})` : 'Choose its episode…',
      }),
      ...seasons.map((n) =>
        el(
          'optgroup',
          { label: n === 0 ? 'Specials' : `Season ${n}` },
          episodes
            .filter((e) => e.seasonNumber === n)
            .map((e) =>
              el('option', {
                value: String(e.id),
                textContent: `${episodeCode(e)} ${e.title || ''}${e.hasFile ? ' (has a file)' : ''}`,
              }),
            ),
        ),
      ),
    ]);
    pick.setAttribute('aria-label', `Episode of ${f.file}`);
    pick.addEventListener('change', () => {
      tick.checked = Boolean(pick.value) || f.episodeIds.length > 0;
    });
    const row = el('tr', {}, [
      el('td', { className: 'select' }, [tick]),
      el('td', {}, [
        el('div', { className: 'release-title', textContent: f.file }),
        el('div', {
          className: 'muted small',
          textContent: [bytes(f.size), f.how ? `guessed from ${FILE_GUESSES[f.how] || f.how}` : 'no guess']
            .filter(Boolean)
            .join(' · '),
        }),
      ]),
      el('td', {}, [pick]),
      el('td', {}, [
        button(
          'Ignore',
          'It is no episode (an extra, a trailer): a rescan leaves it, the Library check does not count it',
          () => ignore([...data.ignored, f.file]),
        ),
      ]),
    ]);
    return { f, tick, pick, row };
  });
  const renameTick = tickBox(true, 'Rename them to the series’ format once imported, as Rename… does');
  const go = async () => {
    const chosen = rows.filter((r) => r.tick.checked);
    if (!chosen.length) {
      toast('Tick at least one file', true);
      return;
    }
    const unmatched = chosen.find((r) => !r.pick.value && !r.f.episodeIds.length);
    if (unmatched) {
      toast(`Choose the episode of ${unmatched.f.file}`, true);
      unmatched.pick.focus();
      return;
    }
    importButton.disabled = true;
    try {
      await api('POST', `/api/v1/series/${s.id}/files/import`, {
        rename: renameTick.checked,
        files: chosen.map((r) => ({
          file: r.f.file,
          episodeIds: r.pick.value ? [Number(r.pick.value)] : r.f.episodeIds,
        })),
      });
      dialog.close();
      toast(`Importing ${chosen.length} file${chosen.length === 1 ? '' : 's'} in the background`);
    } catch (e) {
      importButton.disabled = false;
      toast(e.message, true);
    }
  };
  const importButton = button(
    'Import',
    'Import the ticked files with their episodes, where they are, in the background',
    go,
    'primary',
  );
  const dialog = modal(
    `Import files of ${s.title}`,
    [
      el('p', {
        textContent:
          'The files of its folder no episode has. Each ticked file is imported where it is with its episode; an episode’s file already there goes to the recycle bin, as for an upgrade.',
      }),
      rows.length
        ? el('div', { className: 'import-anyway-files' }, [
            el('table', { className: 'activity import-anyway' }, [
              el('thead', {}, [
                el('tr', {}, [
                  el('th', { className: 'select' }),
                  el('th', { textContent: 'File' }),
                  el('th', { textContent: 'Episode' }),
                  el('th'),
                ]),
              ]),
              el(
                'tbody',
                {},
                rows.map((r) => r.row),
              ),
            ]),
          ])
        : el('p', { className: 'empty', textContent: 'Every file of its folder has its episode.' }),
      data.ignored.length
        ? el('section', {}, [
            el('h3', { textContent: `Ignored (${data.ignored.length})` }),
            el(
              'ul',
              { className: 'numbering-unlinked' },
              data.ignored.map((file) =>
                el('li', {}, [
                  el('code', { textContent: file }),
                  ' ',
                  button('Not ignored', 'Count it again: a rescan tries it', () =>
                    ignore(data.ignored.filter((x) => x !== file)),
                  ),
                ]),
              ),
            ),
          ])
        : null,
      el('div', { className: 'toolbar' }, [
        el('label', {}, [renameTick, ' Rename to the series’ format']),
        importButton,
        button('Cancel', 'Import nothing', () => dialog.close()),
      ]),
    ],
    'wide import-anyway-dialog',
  );
  importButton.disabled = rows.length === 0;
}
