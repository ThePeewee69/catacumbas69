// Lists that sort by any column and keep their order (orch.md decisions 122, 139 and 142), and the head that stays
// in place over them.

/** Where the browser keeps the order of each activity list (orch.md decision 139). */
const ACTIVITY_KEPT = 'catasonarr.activity.v1';

/** Each quality's weight, as Sonarr's defaults, by its id: the quality columns sort by it. */
const QUALITY_WEIGHTS = {
  0: 1,
  1: 2,
  12: 3,
  8: 3,
  2: 4,
  13: 5,
  22: 6,
  4: 7,
  9: 8,
  10: 9,
  14: 10,
  5: 10,
  6: 11,
  15: 12,
  3: 12,
  7: 13,
  20: 14,
  16: 15,
  17: 16,
  18: 16,
  19: 17,
  21: 18,
};

/**
 * What a quality sorts by: its weight, then its revision.
 *
 * @param {object} [q] Sonarr's quality ({quality, revision})
 * @returns {Array<number>} the weight and the version
 */
function qualityOrder(q) {
  return [q && q.quality ? QUALITY_WEIGHTS[q.quality.id] || 0 : -1, q && q.revision ? q.revision.version : 0];
}

/**
 * An activity list's order, as last chosen.
 *
 * @param {string} list queue, history or blocklist
 * @param {{sort: string|null, desc: boolean}} start the order at first
 * @returns {{sort: string|null, desc: boolean}} the order
 */
function activityOrder(list, start) {
  try {
    return { ...start, ...(JSON.parse(localStorage.getItem(ACTIVITY_KEPT)) || {})[list] };
  } catch {
    return { ...start };
  }
}

/**
 * Keeps an activity list's order; nothing happens when the browser refuses.
 *
 * @param {string} list queue, history or blocklist
 * @param {{sort: string|null, desc: boolean}} order the order
 */
function keepActivityOrder(list, order) {
  try {
    const all = JSON.parse(localStorage.getItem(ACTIVITY_KEPT)) || {};
    all[list] = { sort: order.sort, desc: order.desc };
    localStorage.setItem(ACTIVITY_KEPT, JSON.stringify(all));
  } catch {
    // private browsing: the order lasts until the page is closed
  }
}

/**
 * Compares two values to sort by: numbers, text (as a person reads it), or lists of them, one after the other.
 *
 * @param {*} a one
 * @param {*} b the other
 * @returns {number} below, at or above zero
 */
function compareValues(a, b) {
  if (Array.isArray(a)) {
    for (let i = 0; i < a.length; i++) {
      const c = compareValues(a[i], b[i]);
      if (c) {
        return c;
      }
    }
    return 0;
  }
  if (typeof a === 'string' || typeof b === 'string') {
    return String(a ?? '').localeCompare(String(b ?? ''), undefined, { numeric: true, sensitivity: 'base' });
  }
  return (a ?? 0) - (b ?? 0);
}

/**
 * The records in an order, without changing the list given; the list as it came when there is no order.
 *
 * @param {Array<object>} records the records
 * @param {Object<string, function(object): *>} by what each column sorts by
 * @param {{sort: string|null, desc: boolean}} order the order
 * @returns {Array<object>} the records sorted
 */
function sortedRecords(records, by, order) {
  const key = by[order.sort];
  if (!key) {
    return records;
  }
  return [...records].sort((a, b) => (order.desc ? -1 : 1) * compareValues(key(a), key(b)));
}

/**
 * Headings that sort (orch.md decision 139): a click sorts by the column, again reverses it; the order is kept.
 *
 * @param {Array<Array>} columns each column's key (or null when it does not sort), heading and whether it starts
 *     with the highest (dates, sizes) rather than A to Z
 * @param {{sort: string|null, desc: boolean}} order the order, changed by the clicks
 * @param {string} list queue, history or blocklist, where the order is kept
 * @param {function(): void} sorted called after a click
 * @returns {HTMLElement} the headings' row
 */
function sortingHeadings(columns, order, list, sorted) {
  return el(
    'tr',
    {},
    columns.map(([key, label, highestFirst]) => {
      if (!key) {
        return el('th', { scope: 'col', textContent: label });
      }
      const on = key === order.sort;
      const th = el('th', {
        scope: 'col',
        className: 'sortable',
        textContent: label,
        tip: `Sort by ${label.toLowerCase()}; again to reverse`,
        dataset: { sort: on ? (order.desc ? 'desc' : 'asc') : '' },
      });
      th.setAttribute('aria-sort', on ? (order.desc ? 'descending' : 'ascending') : 'none');
      th.addEventListener('click', () => {
        order.desc = on ? !order.desc : Boolean(highestFirst);
        order.sort = key;
        keepActivityOrder(list, order);
        sorted();
      });
      return th;
    }),
  );
}

/**
 * The tabs and the buttons of an activity list, which stay in place while the list scrolls, as its headings do
 * (orch.md decision 139): their height is given to the headings, which stop right under them.
 *
 * @param {HTMLElement} tabs the tabs
 * @param {HTMLElement} toolbar the buttons
 * @returns {HTMLElement} the two together
 */
function activityHead(tabs, toolbar) {
  const head = el('div', { className: 'activity-head' }, [tabs, toolbar]);
  const tell = () => document.documentElement.style.setProperty('--activity-head-h', `${head.offsetHeight}px`);
  new ResizeObserver(tell).observe(head);
  return head;
}
