// The filters of a list in one button, Filters ▾, as the Series page's (orch.md decisions 178 and 228): those in use are
// told as chips beside it, so the row stays one row. The panel closes on a click elsewhere, or Escape (series/list.js).

/**
 * A list's filters.
 *
 * @param {string} key names the list: a panel left open is open again when its page is drawn again
 * @param {string} tip what can be filtered
 * @param {Array<{name: string, control: HTMLElement, shown: () => string, clear: () => void}>} rows each filter: its
 *   field, what its chip says (empty when not in use) and how to take it off
 * @returns {{nodes: Array<HTMLElement>, show: () => void}} the button with its panel, and the chips, for the toolbar; and
 *   what tells the chips again after a change
 */
function filterPanel(key, tip, rows) {
  const open = Boolean(document.querySelector(`.filters-panel[data-list="${key}"]:not([hidden])`));
  const panel = el('div', { className: 'filters-panel', hidden: !open, 'data-list': key }, [
    el(
      'div',
      { className: 'form' },
      rows.flatMap((r) => formRow(r.name, r.control)),
    ),
  ]);
  panel.addEventListener('click', (e) => e.stopPropagation());
  const toggle = el('button', {
    type: 'button',
    className: 'filters-button',
    'aria-haspopup': 'true',
    'aria-expanded': String(open),
    tip,
    onclick: (e) => {
      e.stopPropagation();
      panel.hidden = !panel.hidden;
      toggle.setAttribute('aria-expanded', String(!panel.hidden));
    },
  });
  const chips = el('div', { className: 'filter-chips' });
  const show = () => {
    const used = rows.filter((r) => r.shown());
    toggle.replaceChildren(
      'Filters ▾',
      used.length ? el('span', { className: 'filters-count', textContent: String(used.length) }) : '',
    );
    chips.replaceChildren(
      ...used.map((r) =>
        el('span', { className: 'filter-chip' }, [
          r.shown(),
          el('button', {
            type: 'button',
            className: 'filter-chip-x',
            textContent: '×',
            'aria-label': `Clear ${r.name}`,
            onclick: r.clear,
          }),
        ]),
      ),
    );
  };
  show();
  return { nodes: [el('div', { className: 'filters-wrap' }, [toggle, panel]), chips], show };
}

/**
 * A button that is only a sign, named for who cannot see it.
 *
 * @param {string} sign e.g. ‹
 * @param {string} name what it does
 * @param {() => void} onclick what it does
 * @returns {HTMLElement} the button
 */
function signButton(sign, name, onclick) {
  const node = button(sign, name, onclick, 'sign-button');
  node.setAttribute('aria-label', name);
  return node;
}
