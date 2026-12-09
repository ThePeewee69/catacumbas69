// Live updates (orch.md decision 118): what Catasonarr says changed, told in notices and drawn again.

/** Changes waiting to be told in one notice; told every 2 s. */
const pendingNotices = [];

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
 * @param {string} [actor] a user, api-key@<address>, an address, or catasonarr
 * @returns {string} e.g. "API key (10.0.0.5)"
 */
function actorName(actor) {
  if (!actor) {
    return 'someone';
  }
  if (actor === 'catasonarr') {
    return 'Catasonarr';
  }
  const key = actor.match(/^api-key@(.+)$/);
  return key ? `API key (${key[1]})` : actor;
}

/** Tells the changes of the last 2 s in one notice: one by one when few, counted when many. */
function tellChanges() {
  if (!pendingNotices.length) {
    return;
  }
  const changes = pendingNotices
    .splice(0)
    // The background runs have their badge: no notice for each (orch.md decision 153)
    .filter(
      (c) => c.entity !== 'task' && !(c.actor === 'catasonarr' && ['rss', 'recyclebin', 'command'].includes(c.entity)),
    );
  if (!changes.length) {
    return;
  }
  if (changes.length <= 3) {
    toast(changes.map((c) => `${c.subject || c.entity} ${c.action} by ${actorName(c.actor)}`).join(' · '));
    return;
  }
  const counts = new Map();
  changes.forEach((c) => {
    const key = `${c.entity} ${c.action}`;
    counts.set(key, (counts.get(key) || 0) + 1);
  });
  toast(`${changes.length} changes: ${[...counts].map(([k, n]) => `${n} ${k}`).join(', ')}`);
}

/**
 * Listens to Catasonarr's changes through the WebSocket /api/v1/updates, and connects again when it closes,
 * waiting a little longer each time; after a reconnection the page is drawn again, for what it missed.
 *
 * @param {number} [wait] seconds before the next attempt
 * @param {boolean} [missed] whether changes may have been missed
 */
function listen(wait = 1, missed = false) {
  const scheme = window.location.protocol === 'https:' ? 'wss' : 'ws';
  const socket = new WebSocket(`${scheme}://${window.location.host}/api/v1/updates`);
  socket.addEventListener('open', () => {
    if (missed) {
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
    if (['task', 'command'].includes(change.entity)) {
      tasksBadgeSoon(); // the badge of what runs (orch.md decision 153)
    }
    if (onChange) {
      onChange(change);
    }
  });
  socket.addEventListener('close', () => {
    setTimeout(() => listen(Math.min(wait * 2, 30), true), wait * 1000);
  });
}
