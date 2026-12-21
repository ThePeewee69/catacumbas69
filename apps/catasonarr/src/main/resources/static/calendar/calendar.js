// Calendar (orch.md decision 130): the page, its choices, the day card and the iCal feed.

/** Where the browser keeps the calendar's view and whether it shows unmonitored episodes. */
const CALENDAR_KEPT = 'catasonarr.calendar.v1';

/** The day the calendar is on (local midnight), kept while the page changes. */
let calendarDay = null;

/** The calendar's hover card, one for the page. */
let calendarPeek = null;

/** The day card opened by a click on a day, over the month (orch.md decision 133), or null. */
let calendarDayCard = null;

/** Closes the day card. */
function closeDayCard() {
  if (calendarDayCard) {
    calendarDayCard.remove();
    calendarDayCard = null;
  }
}

/**
 * Opens a card beside a day with all its episodes, without leaving the month: poster, time, network and state;
 * a click on one opens its series. Closes with a click elsewhere, Esc or a scroll.
 *
 * @param {HTMLElement} cell the day
 * @param {Date} day the day's date
 * @param {Array<object>} episodes its episodes
 * @param {Date} now the time now
 */
function openDayCard(cell, day, episodes, now) {
  closeDayCard();
  hidePeek();
  const title = day.toLocaleDateString(undefined, { weekday: 'long', day: 'numeric', month: 'long' });
  const card = el('div', { className: 'cal-day-card', role: 'dialog', 'aria-label': title }, [
    el('header', {}, [
      el('h3', { className: 'cal-day-card-title', textContent: title }),
      button('×', 'Close', closeDayCard, 'icon'),
    ]),
    el(
      'div',
      { className: 'cal-day-card-list' },
      episodes.map((e, i) => {
        const row = episodeCard(e, now, 'cal-row');
        row.style.setProperty('--i', String(i));
        return row;
      }),
    ),
  ]);
  page.append(card);
  calendarDayCard = card;
  const box = cell.getBoundingClientRect();
  const width = Math.min(400, window.innerWidth - 16);
  const right = box.right + 12 + width <= window.innerWidth;
  const left = right ? box.right + 12 : box.left - 12 - width;
  card.style.width = `${width}px`;
  card.style.left = `${Math.max(8, left)}px`;
  card.style.top = `${Math.max(8, Math.min(box.top - 8, window.innerHeight - card.offsetHeight - 8))}px`;
  card.querySelector('button').focus();
}

document.addEventListener('pointerdown', (e) => {
  if (calendarDayCard && !calendarDayCard.contains(e.target) && !e.target.closest('.cal-day.busy')) {
    closeDayCard();
  }
});

document.addEventListener('keydown', (e) => {
  if (e.key === 'Escape') {
    closeDayCard();
  }
});

/**
 * The calendar's view and unmonitored choice; a phone starts on the agenda, a computer on the month.
 *
 * @returns {{view: string, unmonitored: boolean}} the choices
 */
function calendarChoices() {
  const start = { view: window.matchMedia('(width <= 768px)').matches ? 'agenda' : 'month', unmonitored: false };
  try {
    return { ...start, ...JSON.parse(localStorage.getItem(CALENDAR_KEPT)) };
  } catch {
    return start;
  }
}

/**
 * Keeps the calendar's choices; nothing happens when the browser refuses.
 *
 * @param {{view: string, unmonitored: boolean}} choices the choices
 */
function keepCalendarChoices(choices) {
  try {
    localStorage.setItem(CALENDAR_KEPT, JSON.stringify(choices));
  } catch {
    // private browsing: the choices last until the page is closed
  }
}

/**
 * A day some days after another, at local midnight.
 *
 * @param {Date} d the day
 * @param {number} n how many days later (negative: before)
 * @returns {Date} the day
 */
function addDays(d, n) {
  return new Date(d.getFullYear(), d.getMonth(), d.getDate() + n);
}

/**
 * The Monday of a day's week.
 *
 * @param {Date} d the day
 * @returns {Date} its Monday
 */
function mondayOf(d) {
  return addDays(d, -((d.getDay() + 6) % 7));
}

/**
 * A day's key, in local time.
 *
 * @param {Date} d the day
 * @returns {string} e.g. 2026-12-01
 */
function dayKey(d) {
  const two = (n) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${two(d.getMonth() + 1)}-${two(d.getDate())}`;
}

/**
 * The days a view shows: the month's six weeks from a Monday, the week from Monday, or four weeks from the day.
 *
 * @param {string} view month, week or agenda
 * @param {Date} day the calendar's day
 * @returns {{start: Date, end: Date}} from (included) and to (excluded)
 */
function calendarSpan(view, day) {
  if (view === 'month') {
    const start = mondayOf(new Date(day.getFullYear(), day.getMonth(), 1));
    return { start, end: addDays(start, 42) };
  }
  if (view === 'week') {
    const start = mondayOf(day);
    return { start, end: addDays(start, 7) };
  }
  return { start: day, end: addDays(day, 28) };
}

/**
 * The day the arrows go to.
 *
 * @param {string} view month, week or agenda
 * @param {Date} day the calendar's day
 * @param {number} step 1 forward, -1 back
 * @returns {Date} the new day
 */
function calendarStep(view, day, step) {
  if (view === 'month') {
    return new Date(day.getFullYear(), day.getMonth() + step, 1);
  }
  return addDays(day, step * (view === 'week' ? 7 : 28));
}

/**
 * The calendar's title.
 *
 * @param {string} view month, week or agenda
 * @param {Date} day the calendar's day
 * @param {{start: Date, end: Date}} span the days shown
 * @returns {string} e.g. December 2026, or 30 Nov – 6 Dec 2026
 */
function calendarTitle(view, day, span) {
  if (view === 'month') {
    return day.toLocaleDateString(undefined, { month: 'long', year: 'numeric' });
  }
  const last = addDays(span.end, -1);
  const from = span.start.toLocaleDateString(undefined, { day: 'numeric', month: 'short' });
  const to = last.toLocaleDateString(undefined, { day: 'numeric', month: 'short', year: 'numeric' });
  return `${from} – ${to}`;
}

/**
 * The address of the calendar's feed and what to do with it: copy it, open it in the calendar app (webcal), or
 * renew it, which turns the old address off.
 */
async function feedDialog() {
  let data = await api('GET', '/api/v1/calendar/feed');
  const full = (path) => `${window.location.origin}${path}`;
  const field = el('input', {
    type: 'text',
    readOnly: true,
    value: full(data.path),
    className: 'feed-address',
    'aria-label': 'The feed’s address',
    onfocus: (e) => e.target.select(),
  });
  const open = el('a', {
    className: 'button-link',
    textContent: 'Open in calendar app',
    tip: 'Subscribe in the computer’s or phone’s calendar app (webcal)',
  });
  const show = () => {
    field.value = full(data.path);
    open.href = field.value.replace(/^https?:/, 'webcal:');
  };
  show();
  const dialog = modal(
    'Calendar feed',
    [
      el('p', {
        textContent:
          'Subscribe to this address in a calendar app (Apple Calendar, Thunderbird, Outlook): the episodes from 7 days ago to 28 days ahead, updated by the app.',
      }),
      el('p', {
        className: 'muted small',
        textContent:
          'It only works on the home network, so Google Calendar, which reads it from Google’s servers, cannot use it. The address opens the calendar without a login: keep it to yourself; Renew makes a new one and turns this one off.',
      }),
      field,
      el('div', { className: 'browser-actions' }, [
        button(
          'Renew',
          'A new address: calendars subscribed to this one stop updating',
          async () => {
            if (!window.confirm('Make a new address? Calendars subscribed to this one stop updating.')) {
              return;
            }
            try {
              data = await api('POST', '/api/v1/calendar/feed/renew');
              show();
              toast('New feed address made');
            } catch (e) {
              toast(e.message, true);
            }
          },
          'danger',
        ),
        button('Copy', 'Copy the address to the clipboard', () =>
          navigator.clipboard.writeText(field.value).then(
            () => toast('Address copied'),
            (e) => toast(e.message, true),
          ),
        ),
        open,
        button('Close', 'Close', () => dialog.close(), 'primary'),
      ]),
    ],
    'feed-dialog',
  );
}

/**
 * Search for missing, as Sonarr's (orch.md decision 199): the episodes shown that aired, have no file, are monitored
 * and are not in the download queue, after asking with how many; off when there are none.
 *
 * @param {Array<object>} episodes the episodes shown
 * @param {Date} now the time now
 * @returns {HTMLButtonElement} the button
 */
function searchMissingButton(episodes, now) {
  const ids = episodes.filter((e) => episodeState(e, now) === 'missing').map((e) => e.id);
  const what = `${ids.length} missing episode${ids.length === 1 ? '' : 's'}`;
  const search = () => {
    if (window.confirm(`Search for ${what}?`)) {
      command({ name: 'EpisodeSearch', episodeIds: ids }, `Search for ${what}`);
    }
  };
  const tip = ids.length
    ? `Search the indexers for the ${what} shown: aired, monitored, without a file and not downloading. Asks first`
    : 'No episode shown is missing';
  const b = button(`Search for missing (${ids.length})`, tip, search);
  b.disabled = !ids.length;
  return b;
}

/** The calendar: the month, the week or the agenda, with the episodes coloured by state. */
async function calendarPage() {
  const choices = calendarChoices();
  const now = new Date();
  calendarDay = calendarDay || addDays(now, 0);
  const span = calendarSpan(choices.view, calendarDay);
  const query = new URLSearchParams({
    start: span.start.toISOString(),
    end: span.end.toISOString(),
    unmonitored: String(choices.unmonitored),
    includeSeries: 'true',
  });
  const [episodes, queue] = await Promise.all([api('GET', `/api/v3/calendar?${query}`), queueByEpisode()]);
  // An episode in the download queue has its own colour (orch.md decision 137)
  episodeQueue = queue;
  const days = byDay(episodes);
  const go = (day) => {
    calendarDay = day;
    route();
  };
  const choose = (change) => {
    keepCalendarChoices({ ...choices, ...change });
    route();
  };
  const views = el(
    'div',
    { className: 'segmented', role: 'group', 'aria-label': 'View' },
    [
      ['month', 'Month', 'The month, a week a row'],
      ['week', 'Week', 'The week, a column a day'],
      ['agenda', 'Agenda', 'The next four weeks, a day after the other'],
    ].map(([view, text, tip]) =>
      el('button', {
        type: 'button',
        textContent: text,
        tip,
        className: view === choices.view ? 'segment active' : 'segment',
        'aria-pressed': String(view === choices.view),
        onclick: () => choose({ view }),
      }),
    ),
  );
  const unmonitored = el('input', { type: 'checkbox', checked: choices.unmonitored, id: 'cal-unmonitored' });
  unmonitored.addEventListener('change', () => choose({ unmonitored: unmonitored.checked }));
  const body =
    choices.view === 'month'
      ? monthView(calendarDay, span, days, now)
      : choices.view === 'week'
        ? weekView(span, days, now)
        : agendaView(days, now);
  calendarPeek = el('div', { className: 'cal-peek', 'aria-hidden': 'true' });
  onChange = (change) => {
    if (['series', 'episode', 'episodefile', 'import', 'release', 'download'].includes(change.entity)) {
      redraw(calendarPage);
    }
  };
  followQueue('', calendarPage);
  page.replaceChildren(
    el('div', { className: 'toolbar sticky cal-toolbar' }, [
      el('div', { className: 'cal-nav' }, [
        button('‹', 'Back', () => go(calendarStep(choices.view, calendarDay, -1)), 'icon'),
        button('Today', 'Go to today', () => go(addDays(new Date(), 0))),
        button('›', 'Forward', () => go(calendarStep(choices.view, calendarDay, 1)), 'icon'),
      ]),
      el('h2', { className: 'cal-title', textContent: calendarTitle(choices.view, calendarDay, span) }),
      views,
      el(
        'label',
        { className: 'cal-check', htmlFor: 'cal-unmonitored', tip: 'Also the episodes and series not monitored' },
        [unmonitored, 'Unmonitored'],
      ),
      searchMissingButton(episodes, now),
      button('iCal feed', 'The address to subscribe to in a calendar app', () =>
        feedDialog().catch((e) => toast(e.message, true)),
      ),
    ]),
    calendarLegend(),
    el('div', { className: `cal-body cal-${choices.view}-view` }, [body]),
    calendarPeek,
  );
}
