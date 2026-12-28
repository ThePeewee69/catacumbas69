// The charts of Statistics and of the history's Summary (orch.md decisions 217 and 218), in plain HTML and SVG: columns
// over the time, bars side by side and a line. Each says its figures on the pointer and as a table.

/** Seconds in an hour. */
const HOUR = 3600;

/**
 * A round step for an axis: 1, 2 or 5 times a power of ten.
 *
 * @param {number} most the largest value
 * @param {number} steps how many steps, about
 * @returns {number} the step
 */
function niceStep(most, steps = 4) {
  const rough = most / steps;
  const power = 10 ** Math.floor(Math.log10(rough));
  return ([1, 2, 5, 10].find((n) => n * power >= rough) || 10) * power;
}

/**
 * The values an axis shows.
 *
 * @param {number} most the largest value
 * @param {number} unit what the values are told in: 1, an hour, a GB
 * @param {boolean} whole whether they are only whole numbers
 * @returns {Array<number>} from 0 to at least the largest
 */
function axisTicks(most, unit = 1, whole = false) {
  if (!most) {
    return [0, unit];
  }
  const step = Math.max(niceStep(most / unit), whole ? 1 : 0);
  const count = Math.ceil(most / unit / step - 1e-9);
  return Array.from({ length: count + 1 }, (_, i) => i * step * unit);
}

/**
 * What bytes are told in on an axis: TB, GB or MB.
 *
 * @param {number} most the largest value
 * @returns {number} the unit, in bytes
 */
function bytesUnit(most) {
  return [1024 ** 4, 1024 ** 3].find((u) => most >= u) || 1024 ** 2;
}

/**
 * A time watched, in words.
 *
 * @param {number} seconds the seconds
 * @returns {string} e.g. 12 h, 1.5 h, 40 min
 */
function hours(seconds) {
  if (seconds < HOUR) {
    return `${Math.round(seconds / 60)} min`;
  }
  const h = seconds / HOUR;
  return `${h < 10 ? Number(h.toFixed(1)) : Math.round(h).toLocaleString()} h`;
}

/**
 * The day a part of a chart starts on, in the browser's time.
 *
 * @param {string} day 2026-12-01
 * @returns {Date} its first minute
 */
function chartDay(day) {
  const [y, m, d] = day.split('-').map(Number);
  return new Date(y, m - 1, d);
}

/**
 * A part of a chart in words: under it, short; on the pointer, whole.
 *
 * @param {string} day the day it starts on
 * @param {string} bucket day, week or month
 * @param {boolean} [whole] whether to say it whole
 * @returns {string} e.g. Dec, 21 Dec, Week of 21/12/2026
 */
function chartLabel(day, bucket, whole = false) {
  const date = chartDay(day);
  if (bucket === 'month') {
    return date.toLocaleDateString(undefined, whole ? { month: 'long', year: 'numeric' } : { month: 'short' });
  }
  if (whole) {
    return `${bucket === 'week' ? 'Week of ' : ''}${date.toLocaleDateString()}`;
  }
  return date.toLocaleDateString(undefined, { day: 'numeric', month: 'short' });
}

/**
 * What is written under a chart's parts: only as many as fit, counted from the last, and the year under the first of each
 * year (orch.md decision 229). Months go in steps that fall on the same ones every year.
 *
 * @param {Array<string>} starts the day each part starts on, oldest first
 * @param {string} bucket day, week or month
 * @returns {Array<{text: string, year: string}>} for each part; empty where nothing is written
 */
function chartLabels(starts, bucket) {
  const fit = Math.ceil(starts.length / (window.innerWidth <= 768 ? 5 : 12));
  const every = bucket === 'month' ? [1, 2, 3, 6].find((n) => n >= fit) || Math.ceil(fit / 12) * 12 : fit;
  const thisYear = String(new Date().getFullYear());
  const years = starts.some((s) => s.slice(0, 4) !== thisYear);
  let told = '';
  return starts.map((start, i) => {
    if ((starts.length - 1 - i) % every) {
      return { text: '', year: '' };
    }
    const year = start.slice(0, 4);
    const tell = years && year !== told;
    told = year;
    return { text: chartLabel(start, bucket), year: tell ? year : '' };
  });
}

/**
 * The names of a chart's series, each beside its colour; none for one series, which the title names.
 *
 * @param {Array<string>} names the series
 * @returns {HTMLElement|null} the legend
 */
function chartLegend(names) {
  return names.length < 2
    ? null
    : el(
        'div',
        { className: 'chart-legend' },
        names.map((name, i) =>
          el('span', {}, [
            el('i', { className: `chart-key chart-colour-${i + 1}` }),
            el('span', { textContent: name }),
          ]),
        ),
      );
}

/**
 * The same figures as a table, closed until asked for.
 *
 * @param {Array<string>} headings its columns
 * @param {Array<Array<string>>} rows its rows
 * @returns {HTMLElement} the table
 */
function chartTable(headings, rows) {
  return el('details', { className: 'chart-table' }, [
    el('summary', { textContent: 'As a table' }),
    el('table', {}, [
      el('thead', {}, [
        el(
          'tr',
          {},
          headings.map((h) => el('th', { scope: 'col', textContent: h })),
        ),
      ]),
      el(
        'tbody',
        {},
        rows.map((r) =>
          el(
            'tr',
            {},
            r.map((v) => el('td', { textContent: v })),
          ),
        ),
      ),
    ]),
  ]);
}

/**
 * A chart's frame: its axis on the left, the lines across, the names under it.
 *
 * @param {Array<number>} ticks the axis' values
 * @param {(value: number) => string} say a value in words
 * @param {Array<{text: string, year: string}>} labels under each part
 * @param {HTMLElement} plot what is drawn, over the lines
 * @returns {HTMLElement} the frame
 */
function chartFrame(ticks, say, labels, plot) {
  const top = ticks.at(-1);
  return el('div', { className: 'chart-frame' }, [
    el(
      'div',
      { className: 'chart-axis', 'aria-hidden': 'true' },
      ticks.map((t) => {
        const tick = el('span', { textContent: say(t) });
        tick.style.bottom = `${(t / top) * 100}%`;
        return tick;
      }),
    ),
    el('div', { className: 'chart-area' }, [
      ...ticks.map((t) => {
        const line = el('i', { className: t ? 'chart-line' : 'chart-line base' });
        line.style.bottom = `${(t / top) * 100}%`;
        return line;
      }),
      plot,
    ]),
    el(
      'div',
      { className: labels.length > 12 ? 'chart-labels dense' : 'chart-labels', 'aria-hidden': 'true' },
      labels.map((l) =>
        el('span', {}, [
          el('span', { textContent: l.text }),
          l.year ? el('span', { className: 'chart-year', textContent: l.year }) : null,
        ]),
      ),
    ),
  ]);
}

/**
 * Columns over the time, one beside the other when there is more than one series.
 *
 * @param {object} chart
 * @param {string} chart.title what it is, for a screen reader
 * @param {string} chart.bucket day, week or month
 * @param {Array<{start: string, values: Array<number>}>} chart.parts the parts, oldest first
 * @param {Array<string>} chart.names each series
 * @param {(value: number) => string} chart.say a value in words
 * @param {(value: number) => string} [chart.sayTick] a value of the axis in words
 * @param {number} [chart.unit] what the axis counts in
 * @param {boolean} [chart.whole] whether the values are whole numbers
 * @param {(part: object) => string} [chart.more] more to say of a part, on the pointer
 * @param {(part: object) => void} [chart.open] what a click on a part with something in it does
 * @returns {HTMLElement} the chart
 */
function columnChart(chart) {
  const { title, bucket, parts, names, say, sayTick = say, unit = 1, whole = false, more = null, open = null } = chart;
  const ticks = axisTicks(Math.max(0, ...parts.flatMap((p) => p.values)), unit, whole);
  const top = ticks.at(-1);
  const plot = el(
    'div',
    { className: 'chart-columns' },
    parts.map((p) => {
      const opens = open && p.values.some(Boolean);
      const name = chartLabel(p.start, bucket, true);
      return el(
        opens ? 'button' : 'div',
        {
          ...(opens ? { type: 'button', 'aria-label': name, 'aria-expanded': 'false', onclick: () => open(p) } : {}),
          className: 'chart-slot',
          'data-start': p.start,
          tip: `${name}: ${p.values
            .map((v, i) => (names.length > 1 ? `${say(v)} ${names[i].toLowerCase()}` : say(v)))
            .join(', ')}${more ? `, ${more(p)}` : ''}${opens ? '. Click for what was watched' : ''}`,
        },
        p.values.map((v, i) => {
          const column = el('i', { className: `chart-column chart-colour-${i + 1}` });
          column.style.height = `${(v / top) * 100}%`;
          return column;
        }),
      );
    }),
  );
  plot.style.setProperty('--columns', names.length);
  return el('figure', { className: 'chart', 'aria-label': title }, [
    chartLegend(names),
    chartFrame(
      ticks,
      sayTick,
      chartLabels(
        parts.map((p) => p.start),
        bucket,
      ),
      plot,
    ),
    chartTable(
      ['', ...names],
      parts.map((p) => [chartLabel(p.start, bucket, true), ...p.values.map(say)]),
    ),
  ]);
}

/**
 * A line over the time, with a light fill under it. The last point says its value (orch.md decision 230).
 *
 * @param {object} chart
 * @param {string} chart.title what it is, for a screen reader
 * @param {string} chart.name what the line is, over the table
 * @param {string} chart.bucket day, week or month
 * @param {Array<{start: string, value: number}>} chart.points the points, oldest first
 * @param {(value: number) => string} chart.say a value in words
 * @param {(value: number) => string} chart.sayTick a value of the axis in words
 * @param {number} chart.unit what the axis counts in
 * @returns {HTMLElement} the chart
 */
function lineChart({ title, name, bucket, points, say, sayTick, unit }) {
  const ticks = axisTicks(Math.max(0, ...points.map((p) => p.value)), unit);
  const top = ticks.at(-1);
  const x = (i) => ((i + 0.5) / points.length) * 100;
  const y = (v) => 100 - (v / top) * 100;
  const line = points.map((p, i) => `${i ? 'L' : 'M'}${x(i)} ${y(p.value)}`).join(' ');
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  svg.setAttribute('viewBox', '0 0 100 100');
  svg.setAttribute('preserveAspectRatio', 'none');
  svg.setAttribute('aria-hidden', 'true');
  [
    ['chart-wash', `${line} L${x(points.length - 1)} 100 L${x(0)} 100 Z`],
    ['chart-stroke', line],
  ].forEach(([className, d]) => {
    const path = document.createElementNS('http://www.w3.org/2000/svg', 'path');
    path.setAttribute('class', className);
    path.setAttribute('d', d);
    svg.append(path);
  });
  const last = points.at(-1);
  // Under the point when the line comes from above it, so that the value is not over the line
  const under = points.length > 1 && points.at(-2).value > last?.value && last.value > top / 5;
  const value = last
    ? el('span', { className: under ? 'chart-last under' : 'chart-last', textContent: say(last.value) })
    : null;
  if (value) {
    value.style.bottom = `${(last.value / top) * 100}%`;
  }
  const slots = el(
    'div',
    { className: 'chart-columns' },
    points.map((p, i) => {
      const dot = el('i', { className: i === points.length - 1 ? 'chart-dot last' : 'chart-dot' });
      dot.style.bottom = `${(p.value / top) * 100}%`;
      return el('div', { className: 'chart-slot', tip: `${chartLabel(p.start, bucket, true)}: ${say(p.value)}` }, [
        dot,
      ]);
    }),
  );
  return el('figure', { className: 'chart', 'aria-label': title }, [
    chartFrame(
      ticks,
      sayTick,
      chartLabels(
        points.map((p) => p.start),
        bucket,
      ),
      el('div', { className: 'chart-over' }, [svg, value, slots]),
    ),
    chartTable(
      ['', name],
      points.map((p) => [chartLabel(p.start, bucket, true), say(p.value)]),
    ),
  ]);
}

/**
 * Bars side by side, a row for each name, the first ones shown and the others behind a button.
 *
 * @param {Array<{name: string, value: number, text: string, tip: string, href: string, open: Function}>} rows the
 *   largest first; href or open makes the name a link or a button
 * @param {number} [first] how many are shown at first
 * @returns {HTMLElement} the bars
 */
function barChart(rows, first = 10) {
  const most = Math.max(1, ...rows.map((r) => r.value));
  const list = el('div', { className: 'bars' });
  const draw = (count) => {
    list.replaceChildren(
      ...rows.slice(0, count).map((r) => {
        const bar = el('i', { className: 'bar chart-colour-1' });
        bar.style.width = `${(r.value / most) * 100}%`;
        const name = r.href
          ? el('a', { href: r.href, textContent: r.name })
          : r.open
            ? el('button', { type: 'button', className: 'text-link', textContent: r.name })
            : el('span', { textContent: r.name });
        name.classList.add('bar-name');
        // The whole row opens it; its name is the button, for the keyboard, and its click comes up to the row
        const row = el('div', { className: 'bar-row', tip: r.tip || `${r.name}: ${r.text}` }, [
          name,
          el('span', { className: 'bar-track' }, [bar]),
          el('span', { className: 'bar-value', textContent: r.text }),
        ]);
        if (r.open) {
          row.classList.add('opens');
          row.addEventListener('click', r.open);
        }
        return row;
      }),
    );
    if (count < rows.length) {
      list.append(button(`Show all ${rows.length}`, 'Show the others too', () => draw(rows.length), 'bars-more'));
    }
  };
  draw(first);
  return list;
}

/**
 * A figure with what it is.
 *
 * @param {string} label what it is
 * @param {string} value the figure
 * @returns {HTMLElement} the two
 */
function statTile(label, value) {
  return el('div', { className: 'stat' }, [
    el('span', { className: 'stat-label', textContent: label }),
    el('strong', { className: 'stat-value', textContent: value }),
  ]);
}

/**
 * A chart in its panel, under its title.
 *
 * @param {string} title the title
 * @param {Array<Node|null>} content what is inside
 * @param {string} [note] what there is to know about it
 * @returns {HTMLElement} the panel
 */
function chartPanel(title, content, note = '') {
  return el('section', { className: 'chart-panel' }, [
    el('h2', { textContent: title }),
    note ? el('p', { className: 'muted small', textContent: note }) : null,
    ...content,
  ]);
}
