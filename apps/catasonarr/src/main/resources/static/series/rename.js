// Renames (orch.md decision 147): what the naming would change, for a series, a season or the library, and
// choosing; only the folders (decision 175); only the files' season folders, names kept, and each file's original
// name (decision 177).

/**
 * A rename's preview for one series or one of its seasons: the name it goes by (the series only), its folder, its
 * files, each chosen or not; Rename runs it in the background. Nothing is renamed without it.
 *
 * @param {object} s the series
 * @param {number} [seasonNumber] only this season's files
 * @param {{keepNames: boolean}} [options] keepNames: only move the files to their season folders, keeping their names
 */
async function renameDialog(s, seasonNumber, options = {}) {
  const keepNames = Boolean(options.keepNames);
  const season = (seasonNumber !== undefined && seasonNumber !== null) || keepNames;
  let choice = null;
  const body = el('div', { className: 'rename' });
  const go = button('Rename', 'Rename what is chosen, in the background', () => {}, 'primary');
  const dialog = modal(
    keepNames
      ? `Move the files of ${s.title} to their season folders`
      : season
        ? `Rename ${s.title}, season ${seasonNumber}`
        : `Rename ${s.title}`,
    [body, el('div', { className: 'browser-actions' }, [button('Cancel', 'Close', () => dialog.close()), go])],
    'rename-dialog',
  );
  const draw = async () => {
    body.replaceChildren(el('p', { className: 'muted', textContent: 'Reading what a rename would change…' }));
    go.disabled = true;
    const query =
      `seriesIds=${s.id}${season && !keepNames ? `&seasonNumber=${seasonNumber}` : ''}` +
      `${choice ? `&titleChoice=${choice}` : ''}${keepNames ? '&keepNames=true' : ''}`;
    let p;
    try {
      [p] = await api('GET', `/api/v1/rename?${query}`);
    } catch (e) {
      body.replaceChildren(el('p', { className: 'error', textContent: e.message }));
      return;
    }
    choice = p.titleChoice;
    const parts = [];
    if (!season) {
      const names = NAME_CHOICES.map(([key, label]) => {
        const name = p.titles ? p.titles[key] : null;
        const radio = el('input', { type: 'radio', name: 'rename-name', value: key, checked: key === choice });
        radio.addEventListener('change', () => {
          choice = key;
          draw();
        });
        return el('label', { className: 'rename-name' }, [
          radio,
          ` ${label}: `,
          el('strong', { textContent: name || '—' }),
          name ? null : el('span', { className: 'muted', textContent: p.titles ? ' not known' : ' not read yet' }),
        ]);
      });
      parts.push(
        el('h3', { className: 'rename-section', textContent: 'Name' }),
        el('div', { className: 'rename-names' }, names),
      );
      if (!p.titles) {
        const read = button(
          'Read its names',
          'Refresh the series from TVmaze and TMDB, to know its names',
          async () => {
            read.disabled = true;
            read.textContent = 'Reading…';
            const found = await readNames(s.id);
            toast(found ? 'Names read' : 'Its names did not come yet; try again in a moment', !found);
            draw();
          },
        );
        parts.push(el('div', { className: 'toolbar' }, [read]));
      }
    }
    if (p.warnings.length) {
      parts.push(
        el(
          'ul',
          { className: 'rename-warnings' },
          p.warnings.map((w) => el('li', { textContent: w })),
        ),
      );
    }
    const folderBox = p.folder ? el('input', { type: 'checkbox', checked: true }) : null;
    if (!season) {
      parts.push(el('h3', { className: 'rename-section', textContent: 'Folder' }));
      parts.push(
        p.folder
          ? el('label', { className: 'rename-move' }, [
              folderBox,
              ' Move it: ',
              el('code', { className: 'rename-old', textContent: p.folder.existingPath }),
              ' → ',
              el('code', { textContent: p.folder.newPath }),
            ])
          : el('p', { className: 'muted', textContent: 'It keeps its name.' }),
      );
    }
    const boxes = p.files.map((f) => ({ f, box: el('input', { type: 'checkbox', checked: true }) }));
    parts.push(el('h3', { className: 'rename-section', textContent: `Files (${p.files.length})` }));
    if (boxes.length) {
      const all = el('input', { type: 'checkbox', checked: true, 'aria-label': 'Choose every file' });
      all.addEventListener('change', () => {
        boxes.forEach((b) => (b.box.checked = all.checked));
        count();
      });
      parts.push(
        el('label', {}, [all, ' Every file']),
        el(
          'div',
          { className: 'rename-files' },
          boxes.map(({ f, box }) =>
            el('label', { className: 'rename-file' }, [
              box,
              el('span', {}, [
                // Its original name, kept for good (decision 177)
                f.originalName
                  ? el('span', { className: 'muted small rename-original', textContent: `Original: ${f.originalName}` })
                  : null,
                el('code', { className: 'rename-old', textContent: f.existingPath }),
                el('code', { textContent: f.newPath }),
              ]),
            ]),
          ),
        ),
      );
    } else {
      parts.push(
        el('p', {
          className: 'muted',
          textContent: keepNames
            ? 'Every file is already in its season folder.'
            : 'Every file already has the name the naming gives.',
        }),
      );
    }
    const newName = !season && choice !== (s.titleChoice || 'tvmaze');
    const count = () => {
      const files = boxes.filter((b) => b.box.checked).length;
      const folder = folderBox && folderBox.checked;
      go.disabled = !files && !folder && !newName;
      go.textContent = keepNames
        ? `Move ${files} file${files === 1 ? '' : 's'}`
        : `Rename${files ? ` ${files} file${files === 1 ? '' : 's'}` : ''}${folder ? `${files ? ' and' : ''} the folder` : ''}${!files && !folder && newName ? ': only the name' : ''}`;
    };
    boxes.forEach((b) => b.box.addEventListener('change', count));
    if (folderBox) {
      folderBox.addEventListener('change', count);
    }
    count();
    go.onclick = async () => {
      const files = boxes.filter((b) => b.box.checked).map((b) => b.f.episodeFileId);
      const asked = { name: 'Rename', seriesId: s.id, moveFolder: Boolean(folderBox && folderBox.checked), files };
      if (!season) {
        asked.titleChoice = choice;
      }
      if (keepNames) {
        asked.keepNames = true;
      }
      dialog.close();
      await command(asked, keepNames ? `Moving the files of ${s.title}` : `Rename of ${s.title}`);
    };
    body.replaceChildren(...parts);
  };
  await draw();
}

/**
 * The renames of several series: every series the naming (or the name chosen for all) would rename, each with its
 * folder and its files, chosen or not; Rename runs one rename per series chosen. Never by itself.
 *
 * @param {string} [why] what to say first, e.g. that the naming changed
 * @param {{foldersOnly: boolean}} [options] foldersOnly: only the series whose folder changes, and only their folder
 *   (decision 175)
 */
async function renameLibraryDialog(why, options = {}) {
  const foldersOnly = Boolean(options.foldersOnly);
  let choice = '';
  const body = el('div', { className: 'rename' });
  const go = button('Rename', 'Rename the series chosen, one after the other, in the background', () => {}, 'primary');
  const dialog = modal(
    'Rename series',
    [body, el('div', { className: 'browser-actions' }, [button('Cancel', 'Close', () => dialog.close()), go])],
    'rename-dialog',
  );
  const draw = async () => {
    body.replaceChildren(
      el('p', { className: 'muted', textContent: 'Reading what a rename would change in every series…' }),
    );
    go.disabled = true;
    let previews;
    try {
      previews = await api('GET', `/api/v1/rename?all=true${choice ? `&titleChoice=${choice}` : ''}`);
      if (foldersOnly) {
        previews = previews.filter((p) => p.folder).map((p) => ({ ...p, files: [] }));
      }
    } catch (e) {
      body.replaceChildren(el('p', { className: 'error', textContent: e.message }));
      return;
    }
    const names = select([['', 'Each keeps the name it goes by'], ...NAME_CHOICES], choice, {
      tip: 'The name every series chosen goes by after the rename',
    });
    names.addEventListener('change', () => {
      choice = names.value;
      draw();
    });
    const rows = previews.map((p) => {
      const box = el('input', { type: 'checkbox', checked: true });
      const files = p.files.map((f) =>
        el('div', { className: 'rename-file' }, [
          el('code', { className: 'rename-old', textContent: f.existingPath }),
          el('code', { textContent: f.newPath }),
        ]),
      );
      return {
        p,
        box,
        row: el('details', { className: 'rename-series' }, [
          el('summary', {}, [
            box,
            ' ',
            el('strong', { textContent: p.title }),
            el('span', {
              className: 'muted',
              textContent: ` · ${p.folder ? 'folder and ' : ''}${p.files.length} file${p.files.length === 1 ? '' : 's'}${p.warnings.length ? ' · ⚠' : ''}`,
            }),
          ]),
          ...p.warnings.map((w) => el('p', { className: 'muted small', textContent: w })),
          p.folder
            ? el('div', { className: 'rename-file' }, [
                el('code', { className: 'rename-old', textContent: p.folder.existingPath }),
                el('code', { textContent: p.folder.newPath }),
              ])
            : null,
          ...files,
        ]),
      };
    });
    const count = () => {
      const n = rows.filter((r) => r.box.checked).length;
      go.disabled = n === 0;
      go.textContent = `Rename ${n} series`;
    };
    rows.forEach((r) => r.box.addEventListener('change', count));
    const all = el('input', { type: 'checkbox', checked: true, 'aria-label': 'Choose every series' });
    all.addEventListener('change', () => {
      rows.forEach((r) => (r.box.checked = all.checked));
      count();
    });
    count();
    go.onclick = async () => {
      const chosen = rows.filter((r) => r.box.checked).map((r) => r.p);
      dialog.close();
      for (const p of chosen) {
        const asked = {
          name: 'Rename',
          seriesId: p.seriesId,
          moveFolder: Boolean(p.folder),
          files: p.files.map((f) => f.episodeFileId),
        };
        if (choice) {
          asked.titleChoice = choice;
        }
        await api('POST', '/api/v3/command', asked).catch((e) => toast(`${p.title}: ${e.message}`, true));
      }
      toast(`Rename of ${chosen.length} series started; they run one after the other in the background`);
    };
    body.replaceChildren(
      ...(why ? [el('p', { textContent: why })] : []),
      el('p', {
        className: 'muted',
        textContent:
          'Only what you choose is renamed. Sonarr, while it runs on the same folders, loses the files renamed here.',
      }),
      el('div', { className: 'toolbar' }, [
        el('label', {}, ['Name: ', names]),
        el('label', {}, [all, ' Every series']),
      ]),
      previews.length
        ? el(
            'div',
            { className: 'rename-list' },
            rows.map((r) => r.row),
          )
        : el('p', {
            className: 'empty',
            textContent: 'Nothing to rename: every folder and file already has its name.',
          }),
    );
  };
  await draw();
}

/** After the naming changed: offers to show what a rename would change, never renames by itself (decision 147). */
function namingChanged() {
  const dialog = modal('The naming changed', [
    el('p', {
      textContent:
        'Nothing is renamed by itself: the files and folders keep their names until you rename them. See what a rename would change now?',
    }),
    el('div', { className: 'browser-actions' }, [
      button('Not now', 'Close; Series → Rename… shows it later', () => dialog.close()),
      button(
        'See the rename…',
        'Show every series the new naming would rename, and choose',
        () => {
          dialog.close();
          renameLibraryDialog('The naming changed: these series would get new names.');
        },
        'primary',
      ),
    ]),
  ]);
}
