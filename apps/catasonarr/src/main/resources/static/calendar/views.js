// Calendar (orch.md decision 130): the month, the week and the agenda, coloured by the episode's state.

/**
 * Where an episode stands: on the NAS, missing, on air, still to air, or not wanted.
 *
 * @param {object} e the episode, with its series
 * @param {Date} now the time now
 * @returns {string} downloaded, downloading (in the queue, orch.md decision 137), missing, airing, upcoming or
 *   unmonitored
 */
function episodeState(e, now) {
  if (e.hasFile) {
    return 'downloaded';
  }
  if (episodeQueue.has(e.id)) {
    return 'downloading';
  }
  if (!e.monitored || (e.series && !e.series.monitored)) {
    return 'unmonitored';
  }
  const air = e.airDateUtc ? new Date(e.airDateUtc) : null;
  const end = e.endTime ? new Date(e.endTime) : air;
  if (air && air > now) {
    return 'upcoming';
  }
  return end && end > now ? 'airing' : 'missing';
}

/**
 * What an episode's state says: for one in the download queue, where its download stands (e.g. Downloading 45%).
 *
 * @param {object} e the episode
 * @param {string} state its state
 * @returns {string} the text
 */
function stateText(e, state) {
  return state === 'downloading' && episodeQueue.has(e.id)
    ? queueState(episodeQueue.get(e.id)).label
    : EPISODE_STATES[state];
}

/** What each state says, for the legend and the hover card. */
const EPISODE_STATES = {
  downloaded: 'Downloaded',
  downloading: 'Downloading',
  missing: 'Missing',
  airing: 'On air',
  upcoming: 'Upcoming',
  unmonitored: 'Unmonitored',
};

/**
 * An episode's air time in local time.
 *
 * @param {object} e the episode
 * @returns {string} e.g. 21:00
 */
function airTime(e) {
  return e.airDateUtc ? new Date(e.airDateUtc).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }) : '';
}

/**
 * The calendar's episodes by day.
 *
 * @param {Array<object>} episodes the episodes, by air time
 * @returns {Map<string, Array<object>>} the episodes of each day, by dayKey
 */
function byDay(episodes) {
  const days = new Map();
  episodes
    .filter((e) => e.airDateUtc)
    .forEach((e) => {
      const key = dayKey(new Date(e.airDateUtc));
      days.set(key, [...(days.get(key) || []), e]);
    });
  return days;
}

/**
 * The series of a day's episodes, each once.
 *
 * @param {Array<object>} episodes the day's episodes
 * @returns {Array<object>} the series
 */
function seriesOf(episodes) {
  const seen = new Map();
  episodes.filter((e) => e.series).forEach((e) => seen.set(e.seriesId, e.series));
  return [...seen.values()];
}

/**
 * The posters of a day's series, side by side behind the day; on hover they light up and pass by slowly.
 *
 * @param {Array<object>} episodes the day's episodes
 * @returns {HTMLElement|null} the layer, or null when nothing airs
 */
function dayPosters(episodes) {
  const series = seriesOf(episodes).slice(0, 4);
  if (!series.length) {
    return null;
  }
  return el(
    'div',
    { className: 'cal-posters', 'aria-hidden': 'true' },
    series.map((s, i) => el('div', { className: 'cal-poster', style: `--i: ${i}` }, [seriesPoster(s)])),
  );
}

/**
 * An episode in a day of the month: its series, then its number and time, coloured by its state.
 *
 * @param {object} e the episode
 * @param {Date} now the time now
 * @returns {HTMLElement} the link to its series
 */
function monthEvent(e, now) {
  const title = e.series ? e.series.title : `Series ${e.seriesId}`;
  return el('a', { href: `#/series/${e.seriesId}`, className: `cal-event state-${episodeState(e, now)}` }, [
    el('span', { className: 'cal-event-title', textContent: title }),
    el('span', { className: 'cal-event-code', textContent: `${episodeCode(e)} · ${airTime(e)}` }),
  ]);
}

/**
 * The card that shows a day's episodes in full over the calendar while the pointer is on the day: the series'
 * posters fan out and each episode follows, one after the other.
 *
 * @param {HTMLElement} cell the day
 * @param {Date} day the day's date
 * @param {Array<object>} episodes its episodes
 * @param {Date} now the time now
 */
function showPeek(cell, day, episodes, now) {
  if (!calendarPeek || !episodes.length || calendarDayCard || window.matchMedia('(hover: none)').matches) {
    return;
  }
  const series = seriesOf(episodes).slice(0, 5);
  calendarPeek.replaceChildren(
    el(
      'div',
      { className: 'cal-peek-posters' },
      series.map((s, i) =>
        el('div', { className: 'cal-peek-poster', style: `--i: ${i}; --n: ${series.length}` }, [seriesPoster(s)]),
      ),
    ),
    el('h3', {
      className: 'cal-peek-title',
      textContent: day.toLocaleDateString(undefined, { weekday: 'long', day: 'numeric', month: 'long' }),
    }),
    el(
      'ul',
      { className: 'cal-peek-list' },
      episodes.map((e, i) => {
        const state = episodeState(e, now);
        return el('li', { className: `state-${state}`, style: `--i: ${i}` }, [
          el('strong', { textContent: e.series ? e.series.title : `Series ${e.seriesId}` }),
          el('span', { textContent: [episodeCode(e), e.title].filter(Boolean).join(' · ') }),
          el('span', {
            className: 'muted small',
            textContent: [airTime(e), e.series && e.series.network, stateText(e, state)].filter(Boolean).join(' · '),
          }),
        ]);
      }),
    ),
  );
  const box = cell.getBoundingClientRect();
  const width = 320;
  const right = box.right + 12 + width <= window.innerWidth;
  calendarPeek.style.left = `${right ? box.right + 12 : Math.max(8, box.left - 12 - width)}px`;
  calendarPeek.style.top = `${Math.max(8, Math.min(box.top - 8, window.innerHeight - 420))}px`;
  calendarPeek.classList.remove('shown');
  // Read the layout, so the animation starts again for this day
  calendarPeek.getBoundingClientRect();
  calendarPeek.classList.add('shown');
}

/** Hides the hover card. */
function hidePeek() {
  if (calendarPeek) {
    calendarPeek.classList.remove('shown');
  }
}

/**
 * Lets a day show its hover card, after a moment on it so passing over the calendar does not flash it.
 *
 * @param {HTMLElement} cell the day
 * @param {Date} day the day's date
 * @param {Array<object>} episodes its episodes
 * @param {Date} now the time now
 */
function peekOn(cell, day, episodes, now) {
  if (!episodes.length) {
    return;
  }
  let timer = null;
  cell.addEventListener('pointerenter', () => {
    timer = setTimeout(() => showPeek(cell, day, episodes, now), 140);
  });
  cell.addEventListener('pointerleave', () => {
    clearTimeout(timer);
    hidePeek();
  });
}

/**
 * The month: six weeks from a Monday, each day with its episodes over its series' posters.
 *
 * @param {Date} day a day of the month
 * @param {{start: Date}} span the days shown
 * @param {Map<string, Array<object>>} days the episodes by day
 * @param {Date} now the time now
 * @returns {HTMLElement} the month
 */
function monthView(day, span, days, now) {
  const today = dayKey(now);
  const names = Array.from({ length: 7 }, (_, i) =>
    el('div', { textContent: addDays(span.start, i).toLocaleDateString(undefined, { weekday: 'short' }) }),
  );
  const cells = Array.from({ length: 42 }, (_, i) => {
    const d = addDays(span.start, i);
    const key = dayKey(d);
    const episodes = days.get(key) || [];
    const shown = episodes.length > 3 ? episodes.slice(0, 2) : episodes;
    const classes = ['cal-day'];
    if (d.getMonth() !== day.getMonth()) {
      classes.push('other-month');
    }
    if (key === today) {
      classes.push('today');
    } else if (key < today) {
      classes.push('past');
    }
    if (episodes.length) {
      classes.push('busy');
    }
    const cell = el('div', { className: classes.join(' ') }, [
      dayPosters(episodes),
      el('div', { className: 'cal-date', textContent: String(d.getDate()) }),
      el('div', { className: 'cal-events' }, [
        ...shown.map((e) => monthEvent(e, now)),
        episodes.length > shown.length
          ? el('button', {
              type: 'button',
              className: 'cal-more',
              textContent: `+${episodes.length - shown.length} more`,
              tip: 'Show every episode of this day',
            })
          : null,
      ]),
    ]);
    peekOn(cell, d, episodes, now);
    if (episodes.length) {
      // A click on the day, away from an episode, shows all of them over the month
      cell.addEventListener('click', (e) => {
        if (!e.target.closest('a')) {
          openDayCard(cell, d, episodes, now);
        }
      });
    }
    return cell;
  });
  return el('div', { className: 'cal-month' }, [
    el('div', { className: 'cal-weekdays' }, names),
    el('div', { className: 'cal-grid' }, cells),
  ]);
}

/**
 * An episode as a card with its poster, for the week and the agenda.
 *
 * @param {object} e the episode
 * @param {Date} now the time now
 * @param {string} className cal-card or cal-row
 * @returns {HTMLElement} the link to its series
 */
function episodeCard(e, now, className) {
  const state = episodeState(e, now);
  return el('a', { href: `#/series/${e.seriesId}`, className: `${className} state-${state}` }, [
    el('div', { className: 'cal-thumb' }, [
      e.series ? seriesPoster(e.series) : el('div', { className: 'poster-missing' }),
    ]),
    el('div', { className: 'cal-card-text' }, [
      el('span', { className: 'cal-line cal-card-time', textContent: airTime(e) }),
      el('strong', { className: 'cal-line', textContent: e.series ? e.series.title : `Series ${e.seriesId}` }),
      el('span', { className: 'cal-line', textContent: [episodeCode(e), e.title].filter(Boolean).join(' · ') }),
      className === 'cal-row' && e.series && e.series.network
        ? el('span', { className: 'cal-line muted small', textContent: e.series.network })
        : null,
    ]),
    el('span', { className: `cal-state state-${state}`, textContent: stateText(e, state) }),
  ]);
}

/**
 * The week: a column a day from Monday, each episode with its poster.
 *
 * @param {{start: Date}} span the days shown
 * @param {Map<string, Array<object>>} days the episodes by day
 * @param {Date} now the time now
 * @returns {HTMLElement} the week
 */
function weekView(span, days, now) {
  const today = dayKey(now);
  return el(
    'div',
    { className: 'cal-week' },
    Array.from({ length: 7 }, (_, i) => {
      const d = addDays(span.start, i);
      const key = dayKey(d);
      const episodes = days.get(key) || [];
      const when = key === today ? ' today' : key < today ? ' past' : '';
      return el('section', { className: `cal-week-day${when}${episodes.length ? ' busy' : ''}` }, [
        el('header', {}, [
          el('span', { className: 'muted small', textContent: d.toLocaleDateString(undefined, { weekday: 'short' }) }),
          el('strong', { textContent: String(d.getDate()) }),
        ]),
        dayPosters(episodes),
        el(
          'div',
          { className: 'cal-week-list' },
          episodes.length
            ? episodes.map((e) => episodeCard(e, now, 'cal-card'))
            : [el('p', { className: 'muted small cal-empty', textContent: 'Nothing airs' })],
        ),
      ]);
    }),
  );
}

/**
 * The agenda: the days with episodes, one after the other.
 *
 * @param {Map<string, Array<object>>} days the episodes by day
 * @param {Date} now the time now
 * @returns {HTMLElement} the agenda
 */
function agendaView(days, now) {
  const today = dayKey(now);
  if (!days.size) {
    return el('p', { className: 'muted cal-empty', textContent: 'Nothing airs in these four weeks.' });
  }
  return el(
    'div',
    { className: 'cal-agenda' },
    [...days].map(([key, episodes]) => {
      const [y, m, d] = key.split('-').map(Number);
      const date = new Date(y, m - 1, d);
      return el('section', { className: `cal-agenda-day${key === today ? ' today' : key < today ? ' past' : ''}` }, [
        el('h3', {}, [
          date.toLocaleDateString(undefined, { weekday: 'long', day: 'numeric', month: 'long' }),
          key === today ? el('span', { className: 'cal-today', textContent: 'Today' }) : null,
        ]),
        ...episodes.map((e, i) => {
          const row = episodeCard(e, now, 'cal-row');
          row.style.setProperty('--i', String(i));
          return row;
        }),
      ]);
    }),
  );
}

/**
 * The colours' legend.
 *
 * @returns {HTMLElement} the legend
 */
function calendarLegend() {
  return el(
    'div',
    { className: 'cal-legend' },
    Object.entries(EPISODE_STATES).map(([state, text]) =>
      el('span', { className: `state-${state}` }, [el('i', { 'aria-hidden': 'true' }), text]),
    ),
  );
}
