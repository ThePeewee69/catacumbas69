// The NAS's folders: what a folder holds, folders suggested as one types, and the folder browser (orch.md decision
// 114).

/**
 * What a folder holds, from the application's folder browser (Sonarr's /api/v3/filesystem, orch.md decision 114).
 *
 * @param {string} path the folder, ending with /; or what is typed, whose folder is the text up to its last /
 * @returns {Promise<{parent: string, directories: Array<{name: string, path: string}>}>} the folder's contents
 */
function folderContents(path) {
  return api('GET', `/api/v3/filesystem?${new URLSearchParams({ path })}`);
}

/**
 * Suggests, as it is typed, the folders below what a path field holds.
 *
 * @param {HTMLInputElement} input the field, with an id
 * @returns {HTMLDataListElement} the suggestions, to put in the page next to the field
 */
function suggestFolders(input) {
  const list = el('datalist', { id: `${input.id}-suggestions` });
  input.setAttribute('list', list.id);
  let timer;
  input.addEventListener('input', () => {
    clearTimeout(timer);
    timer = setTimeout(async () => {
      try {
        const contents = await folderContents(input.value);
        list.replaceChildren(...contents.directories.map((d) => el('option', { value: d.path })));
      } catch {
        list.replaceChildren();
      }
    }, 250);
  });
  return list;
}

/**
 * Opens the folder browser at what the field holds (or /); Select puts the chosen folder in the field.
 *
 * @param {HTMLInputElement} input the path field
 */
function browseFolders(input) {
  const where = el('p', { className: 'browser-path' });
  const list = el('ul', { className: 'browser-list' });
  const dialog = el('dialog', { className: 'browser', 'aria-label': 'Choose a folder' });
  let folder = '/';
  const show = async (path) => {
    try {
      const contents = await folderContents(path);
      folder = path;
      where.textContent = folder;
      const up = contents.parent
        ? [
            el('li', {}, [
              el('button', {
                type: 'button',
                textContent: '..',
                tip: 'Up to the folder above',
                onclick: () => show(contents.parent),
              }),
            ]),
          ]
        : [];
      const down = contents.directories.map((d) =>
        el('li', {}, [
          el('button', { type: 'button', textContent: d.name, tip: `Open ${d.path}`, onclick: () => show(d.path) }),
        ]),
      );
      const none = down.length ? [] : [el('li', { className: 'muted', textContent: 'No folders here.' })];
      list.replaceChildren(...up, ...down, ...none);
    } catch (e) {
      toast(e.message, true);
    }
  };
  const select = () => {
    input.value = folder.length > 1 ? folder.replace(/\/$/, '') : folder;
    dialog.close();
  };
  dialog.append(
    el('h2', { textContent: 'Choose a folder' }),
    where,
    list,
    el('div', { className: 'browser-actions' }, [
      el('button', {
        type: 'button',
        textContent: 'Cancel',
        tip: 'Close without choosing',
        onclick: () => dialog.close(),
      }),
      el('button', {
        type: 'button',
        className: 'primary',
        textContent: 'Select',
        tip: 'Put the folder shown at the top in the field',
        onclick: select,
      }),
    ]),
  );
  dialog.addEventListener('close', () => dialog.remove());
  document.body.append(dialog);
  dialog.showModal();
  const typed = input.value.trim();
  show(typed ? `${typed.replace(/\/+$/, '')}/` : '/');
}
