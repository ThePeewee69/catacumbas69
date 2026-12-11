// The Series page's order (orch.md decision 173): by title, year, genre (in sections), when added, the newest
// episode file, the next episode, size on disk, the episodes missing or the rating; each starts the natural way (the
// newest, the biggest, the soonest first) and ↑/↓ turns it round. The choice is kept in this browser.

/** Where the browser keeps the order chosen. */
const SERIES_ORDER_KEPT = 'catasonarr.series.order';

/**
 * Each order: its name, its value for a series (null when it has none: those go last, either way), whether it starts
 * from the biggest, and what a card says of it on hover.
 *
 * @type {Object<string, {label: string, value: function(object): (string|number|null), desc: boolean,
 *   note: function(object): string}>}
 */
const SERIES_ORDERS = {
  title: {
    label: 'Title',
    value: (s) => (s.sortTitle || s.title || '').toLowerCase(),
    desc: false,
    note: () => '',
  },
  year: { label: 'Year', value: (s) => s.year || null, desc: true, note: (s) => (s.year ? `${s.year}` : '') },
  genre: {
    label: 'Genre',
    value: (s) => seriesGenre(s),
    desc: false,
    note: (s) => (s.genres || []).join(', '),
  },
  added: {
    label: 'Added to Catasonarr',
    value: (s) => s.added || null,
    desc: true,
    note: (s) => (s.added ? `Added ${date(s.added)}` : ''),
  },
  lastFile: {
    label: 'Newest episode added',
    value: (s) => s.statistics.lastFileAdded || null,
    desc: true,
    note: (s) => (s.statistics.lastFileAdded ? `Newest episode ${date(s.statistics.lastFileAdded)}` : 'No episode yet'),
  },
  nextAiring: {
    label: 'Next episode',
    value: (s) => s.nextAiring || null,
    desc: false,
    note: (s) => (s.nextAiring ? `Next episode ${date(s.nextAiring)}` : 'No episode coming'),
  },
  size: {
    label: 'Size on disk',
    value: (s) => s.statistics.sizeOnDisk || null,
    desc: true,
    note: (s) => (s.statistics.sizeOnDisk ? bytes(s.statistics.sizeOnDisk) : 'Nothing on disk'),
  },
  missing: {
    label: 'Episodes missing',
    value: (s) => seriesMissing(s),
    desc: true,
    note: (s) => {
      const missing = s.statistics.episodeCount - s.statistics.episodeFileCount;
      return missing > 0 ? `${missing} missing (${Math.round(seriesMissing(s))} %)` : 'Nothing missing';
    },
  },
  rating: {
    label: 'Rating',
    value: (s) => s.rating || null,
    desc: true,
    note: (s) => (s.rating ? `★ ${s.rating.toFixed(1)}` : 'No rating'),
  },
};

/** A series' genre for the sections: its first, or none. */
const NO_GENRE = 'No genre';

/**
 * The genre a series' section is: its first (Hugo's choice), or none.
 *
 * @param {object} s the series
 * @returns {string} e.g. Drama
 */
function seriesGenre(s) {
  return (s.genres && s.genres[0]) || NO_GENRE;
}

/**
 * How much of a series is missing: the episodes counted without a file, over those counted.
 *
 * @param {object} s the series
 * @returns {number|null} 0 to 100, or null when none is counted
 */
function seriesMissing(s) {
  const st = s.statistics;
  return st.episodeCount ? ((st.episodeCount - st.episodeFileCount) * 100) / st.episodeCount : null;
}

/**
 * The order kept in the browser, or by title.
 *
 * @returns {{key: string, desc: boolean}} the order
 */
function keptSeriesOrder() {
  try {
    const kept = JSON.parse(localStorage.getItem(SERIES_ORDER_KEPT));
    if (kept && SERIES_ORDERS[kept.key]) {
      return { key: kept.key, desc: Boolean(kept.desc) };
    }
  } catch {
    // none kept, or not readable
  }
  return { key: 'title', desc: false };
}

/**
 * Keeps the order in the browser; nothing happens when the browser refuses.
 *
 * @param {{key: string, desc: boolean}} order the order
 */
function keepSeriesOrder(order) {
  try {
    localStorage.setItem(SERIES_ORDER_KEPT, JSON.stringify(order));
  } catch {
    // private browsing or full
  }
}

/**
 * The series in order: by the value chosen, those without one last, and by title when equal.
 *
 * @param {Array<object>} list the series
 * @param {{key: string, desc: boolean}} order the order
 * @returns {Array<object>} a new list, in order
 */
function orderedSeries(list, order) {
  const how = SERIES_ORDERS[order.key] || SERIES_ORDERS.title;
  const title = SERIES_ORDERS.title.value;
  const compare = (a, b) => (typeof a === 'string' ? a.localeCompare(b) : a - b);
  return list
    .map((s) => ({ s, v: how.value(s), t: title(s) }))
    .sort((a, b) => {
      const noA = a.v === null || (order.key === 'genre' && a.v === NO_GENRE);
      const noB = b.v === null || (order.key === 'genre' && b.v === NO_GENRE);
      if (noA !== noB) {
        return noA ? 1 : -1;
      }
      const by = noA ? 0 : compare(a.v, b.v) * (order.desc ? -1 : 1);
      return by || a.t.localeCompare(b.t);
    })
    .map((x) => x.s);
}

/**
 * The order's controls: the choice and ↑/↓, which start each order the natural way.
 *
 * @param {{key: string, desc: boolean}} order the order, changed in place
 * @param {() => void} changed draws the list again
 * @returns {Array<HTMLElement>} a label, the select and the button
 */
function seriesOrderControls(order, changed) {
  const choice = el(
    'select',
    { 'aria-label': 'Order', tip: 'The order of the series', 'data-testid': 'series-order' },
    Object.entries(SERIES_ORDERS).map(([k, o]) => el('option', { value: k, textContent: o.label })),
  );
  choice.value = order.key;
  const way = el('button', { type: 'button', className: 'order-way', 'data-testid': 'series-order-way' });
  const show = () => {
    way.textContent = order.desc ? '↓' : '↑';
    way.dataset.tip = order.desc
      ? 'Biggest, newest or last first: click for the other way'
      : 'Smallest, oldest or first first: click for the other way';
    way.setAttribute('aria-label', order.desc ? 'Descending' : 'Ascending');
  };
  choice.addEventListener('change', () => {
    order.key = choice.value;
    order.desc = SERIES_ORDERS[order.key].desc;
    keepSeriesOrder(order);
    show();
    changed();
  });
  way.addEventListener('click', () => {
    order.desc = !order.desc;
    keepSeriesOrder(order);
    show();
    changed();
  });
  show();
  return [el('span', { className: 'muted order-label', textContent: 'Order' }), choice, way];
}

/**
 * The cards in order; by genre, in a section per genre, with its count.
 *
 * @param {Array<object>} shown the series shown, in order
 * @param {{key: string, desc: boolean}} order the order
 * @returns {Array<HTMLElement>} the grid's children
 */
function orderedCards(shown, order) {
  const note = (SERIES_ORDERS[order.key] || SERIES_ORDERS.title).note;
  const card = (s) => seriesCard(s, note(s));
  if (order.key !== 'genre') {
    return shown.map(card);
  }
  const out = [];
  let current = null;
  shown.forEach((s, i) => {
    const genre = seriesGenre(s);
    if (genre !== current) {
      current = genre;
      const count = shown.slice(i).findIndex((x) => seriesGenre(x) !== genre);
      out.push(
        el('h2', {
          className: 'series-group',
          textContent: `${genre} · ${count < 0 ? shown.length - i : count}`,
        }),
      );
    }
    out.push(card(s));
  });
  return out;
}
