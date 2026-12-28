// Live updates (orch.md decision 118): what the application says changed, told in notices and drawn again.

/** Changes waiting to be told in one notice; told every 2 s. */
const pendingNotices = [];

/**
 * What the application's pages follow in every change, whatever page is shown, such as a badge in the menu (orch.md
 * decision 208): each is called with the change.
 */
const liveWatchers = [];

/** When the page is drawn again after a change: once the burst is over, at most every 2 s. */
let redrawTimer = null;

/**
 * Draws the page shown again after a change, keeping where it was scrolled; a burst of changes (the 12-hourly
 * refresh) draws it once.
 *
 * @param {() => Promise<void>} draw the page's own drawing
 */
function redraw(draw) {
  clearTimeout(redrawTimer);
  const mine = generation;
  redrawTimer = setTimeout(async () => {
    if (mine !== generation) {
      return; // another page by now
    }
    const y = window.scrollY;
    try {
      await draw();
      window.scrollTo(0, y);
    } catch (e) {
      toast(`Not updated: ${e.message}`, true);
    }
  }, 500);
}

/**
 * Who made a change, as a person reads it.
 *
 * @param {string} [actor] a user, api-key@<address>, an address, or the application's id (APP.id)
 * @returns {string} e.g. "API key (10.0.0.5)", or Recyclarr, which has a path of its own (orch.md decision 223)
 */
function actorName(actor) {
  if (!actor) {
    return 'someone';
  }
  if (actor === APP.id) {
    return APP.name;
  }
  if (actor === 'api-key@recyclarr') {
    return 'Recyclarr';
  }
  const key = actor.match(/^api-key@(.+)$/);
  return key ? `API key (${key[1]})` : actor;
}

/** The kinds of change not told, `<entity>.<action>@<who>` (orch.md decision 198); none until read. */
let hiddenNotices = new Set();

/** Reads which changes are not told (Settings → General → Notices); kept as it was when it cannot. */
async function loadNoticeRules() {
  try {
    hiddenNotices = new Set((await api('GET', '/api/v1/notices')).hidden);
  } catch {
    // the notices go by the rules read last
  }
}

/**
 * Who made a change, as the notices' rules say it.
 *
 * @param {string} [actor] a user, api-key@<address> or the application's id
 * @returns {string} user, apiKey or app
 */
function noticeWho(actor) {
  if (actor === APP.id) {
    return 'app';
  }
  return actor && actor.startsWith('api-key@') ? 'apiKey' : 'user';
}

/**
 * A change's kind, as the notices' rules name it.
 *
 * @param {object} c the change
 * @returns {string} e.g. command.received@apiKey
 */
function noticeKind(c) {
  return `${c.entity}.${c.action}@${noticeWho(c.actor)}`;
}

/**
 * Tells these kinds of change again, or stops telling them (Settings → General → Notices shows the same).
 *
 * @param {Array<string>} kinds e.g. command.received@apiKey
 * @param {boolean} notify whether to tell them
 */
async function notifyNotices(kinds, notify) {
  const hidden = new Set(hiddenNotices);
  kinds.forEach((k) => (notify ? hidden.delete(k) : hidden.add(k)));
  try {
    const rules = await api('PUT', '/api/v1/notices', { hidden: [...hidden] });
    hiddenNotices = new Set(rules.hidden);
  } catch (e) {
    toast(e.message, true);
  }
}

/**
 * A notice's See… (orch.md decision 213): the application's list of changes on the ones it tells, by their kinds and
 * their times. APP.changes, given {kind, from, to}, says its address; without it there is no See….
 *
 * @param {Array<object>} changes the changes told
 * @param {Array<string>} kinds their kinds, e.g. episodefile.added@app
 * @returns {object|null} text, href and tip, or null when the application has no such list
 */
function seeLink(changes, kinds) {
  const times = changes.map((c) => Date.parse(c.time)).filter(Number.isFinite);
  if (!APP.changes || !times.length) {
    return null;
  }
  return {
    text: 'See…',
    href: APP.changes({
      kind: kinds,
      from: new Date(Math.min(...times)).toISOString(),
      to: new Date(Math.max(...times) + 1).toISOString(), // not included
    }),
    tip: 'See these changes, with all they say',
  };
}

/** Tells the changes of the last 2 s in one notice: one by one when few, counted when many. */
function tellChanges() {
  if (!pendingNotices.length) {
    return;
  }
  const changes = pendingNotices
    .splice(0)
    // The background runs have their badge: no notice for each (orch.md decision 153); a change of the notices'
    // rules is told by the button that made it
    .filter((c) => !['task', 'notices'].includes(c.entity))
    .filter((c) => !(c.actor === APP.id && ['rss', 'recyclebin', 'command', 'statistics'].includes(c.entity)))
    .filter((c) => !(c.entity === 'tautulli' && c.action === 'synced'))
    // Nor the kinds chosen not to be told (orch.md decision 198)
    .filter((c) => !hiddenNotices.has(noticeKind(c)));
  if (!changes.length) {
    return;
  }
  const kinds = [...new Set(changes.map(noticeKind))];
  const again = {
    link: seeLink(changes, kinds),
    label: 'Notify',
    on: true,
    tip: `Off: never tell ${kinds.map((k) => k.replace('@', ' by ')).join(', ')} again (Settings → General → Notices)`,
    onchange: (on) => notifyNotices(kinds, on),
  };
  if (changes.length <= 3) {
    const told = changes.map((c) => `${c.subject || c.entity} ${c.action} by ${actorName(c.actor)}`);
    toast(told.join(' · '), false, again);
    return;
  }
  const counts = new Map();
  changes.forEach((c) => {
    const key = `${c.entity} ${c.action}`;
    counts.set(key, (counts.get(key) || 0) + 1);
  });
  toast(`${changes.length} changes: ${[...counts].map(([k, n]) => `${n} ${k}`).join(', ')}`, false, again);
}

/**
 * Listens to the application's changes through the WebSocket /api/v1/updates, and connects again when it closes,
 * waiting a little longer each time; after a reconnection the page is drawn again, for what it missed.
 *
 * @param {number} [wait] seconds before the next attempt
 * @param {boolean} [missed] whether changes may have been missed
 */
function listen(wait = 1, missed = false) {
  if (!missed) {
    loadNoticeRules(); // and again on each reconnection: they may have changed meanwhile
  }
  const scheme = window.location.protocol === 'https:' ? 'wss' : 'ws';
  const socket = new WebSocket(`${scheme}://${window.location.host}/api/v1/updates`);
  socket.addEventListener('open', () => {
    if (missed) {
      loadNoticeRules();
      route();
    }
  });
  socket.addEventListener('message', (message) => {
    let change;
    try {
      change = JSON.parse(message.data);
    } catch {
      return;
    }
    pendingNotices.push(change);
    if (change.entity === 'notices') {
      loadNoticeRules(); // changed in another browser, or in Settings
    }
    if (['task', 'command'].includes(change.entity)) {
      tasksBadgeSoon(); // the badge of what runs (orch.md decision 153)
    }
    liveWatchers.forEach((watch) => watch(change));
    if (onChange) {
      onChange(change);
    }
  });
  socket.addEventListener('close', () => {
    setTimeout(() => listen(Math.min(wait * 2, 30), true), wait * 1000);
  });
}
