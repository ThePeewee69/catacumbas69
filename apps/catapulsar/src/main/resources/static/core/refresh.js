// Auto-refresh: on or off per browser, the interval shared by everyone (catapulsar_settings, audited).

/** localStorage key of the auto-refresh on/off switch (per browser). */
const AUTO_REFRESH_KEY = 'autoRefresh';

/** Re-read the shared refresh interval from the server every this many ticks. */
const INTERVAL_RELOAD_TICKS = 6;

/**
 * Reads the per-browser auto-refresh switch; on unless explicitly turned off.
 * @returns {boolean} whether auto-refresh is on in this browser
 */
function autoRefreshStored() {
  try {
    return localStorage.getItem(AUTO_REFRESH_KEY) !== 'off';
  } catch {
    return true;
  }
}

/**
 * The part of the page's Alpine component for auto-refresh: its state and methods, joined to the others
 * by app() (main.js).
 *
 * @returns {object} the part
 */
function refreshPart() {
  return {
    // Auto-refresh: `on` is per browser; `seconds` is shared by every user (catapulsar_settings, audited).
    auto: {
      on: autoRefreshStored(),
      seconds: 10,
      defaultSeconds: 10,
      min: 2,
      max: 300,
      custom: false,
      menuOpen: false,
      draft: 10,
      saving: false,
      tick: 0,
      busy: false,
      timer: null,
    },

    /** Loads the shared interval; keeps the current one if the server cannot be reached. */
    async loadRefreshInterval() {
      try {
        const r = await this.api('/api/v1/settings/refresh-interval');
        const changed = r.seconds !== this.auto.seconds;
        Object.assign(this.auto, {
          seconds: r.seconds,
          defaultSeconds: r.defaultSeconds,
          min: r.min,
          max: r.max,
          custom: r.custom,
        });
        if (changed) this.scheduleRefresh();
      } catch {
        /* keep the current interval */
      }
    },

    /** (Re)arms the timer with the current interval; one pending timer at a time. */
    scheduleRefresh() {
      clearTimeout(this.auto.timer);
      this.auto.timer = setTimeout(async () => {
        await this.refreshVisibleView();
        this.scheduleRefresh();
      }, this.auto.seconds * 1000);
    },

    /**
     * Refreshes everything on screen that only reads: the sidebar lists, Overview statistics, the
     * subscription list, in the Bridges panel the bridge list, status and traffic counts, and in the Audit
     * panel the current page. Backlog
     * peek is never repeated automatically because each peek is written to the audit log. Nothing is
     * cleared and no spinner is shown; errors are ignored and the next tick retries. Skipped while
     * switched off, while the browser tab is hidden, or while the previous refresh is still running.
     */
    async refreshVisibleView() {
      if (!this.auto.on || document.hidden || this.auto.busy) return;
      this.auto.busy = true;
      this.auto.tick++;
      try {
        const work = [this.refreshSidebar()];
        if (this.bridgesView) {
          work.push(this.refreshBridgeList(), this.loadBridgeStatus());
        } else if (this.auditView) {
          work.push(this.loadAudit(true));
        } else if (this.consumersView) {
          work.push(this.loadConsumers(true));
          if (this.cons.tab === 'deadletters') work.push(this.loadDeadLetters(true));
          if (this.cons.tab === 'housekeeping') work.push(this.loadHousekeeping(true));
          if (this.cons.tab === 'connections') work.push(this.loadConnections(true));
        } else if (this.backupsView) {
          work.push(this.loadBackups(true));
        } else if (this.sel.topic && this.tab === 'stats' && this.stats) {
          work.push(this.refreshStats());
          if (this.auto.tick % INTERVAL_RELOAD_TICKS === 0) work.push(this.refreshBridgeList());
        } else if (this.sel.topic && this.tab === 'subs') {
          work.push(this.refreshSubs());
        } else if (this.sel.topic && this.tab === 'backlog') {
          // Statistics and the subscription list only: re-peeking would write an audit entry every tick.
          work.push(this.refreshStats(), this.refreshSubs());
        } else if (!this.sel.topic) {
          work.push(this.loadOverview(true));
        }
        if (this.auto.tick % INTERVAL_RELOAD_TICKS === 0) work.push(this.loadRefreshInterval());
        await Promise.all(work);
      } finally {
        this.auto.busy = false;
      }
    },

    /** Turns auto-refresh on or off in this browser only. */
    toggleAutoRefresh() {
      this.auto.on = !this.auto.on;
      try {
        localStorage.setItem(AUTO_REFRESH_KEY, this.auto.on ? 'on' : 'off');
      } catch {
        /* not persisted */
      }
      if (this.auto.on) this.refreshVisibleView();
    },

    /**
     * Opens or closes the auto-refresh menu, with the current interval as the draft.
     */
    openRefreshMenu() {
      this.auto.draft = this.auto.seconds;
      this.auto.menuOpen = !this.auto.menuOpen;
    },

    /**
     * Saves the interval for every user (stored in MongoDB and audited), or resets it to the default.
     * @param {'PUT'|'DELETE'} method PUT saves `auto.draft`, DELETE goes back to the default
     * @returns {Promise<boolean>} whether it was saved
     */
    async saveRefreshInterval(method = 'PUT') {
      const a = this.auto;
      a.saving = true;
      try {
        const options = { method };
        if (method === 'PUT') options.body = JSON.stringify({ seconds: Number(a.draft) });
        const r = await this.api('/api/v1/settings/refresh-interval', options);
        Object.assign(a, { seconds: r.seconds, draft: r.seconds, custom: r.custom, menuOpen: false });
        this.scheduleRefresh();
        this.notify(`Auto-refresh every ${r.seconds} s for every user`);
        return true;
      } catch (e) {
        this.notify('Refresh interval not saved: ' + e.message, 'error');
        return false;
      } finally {
        a.saving = false;
      }
    },

    /**
     * Replaces a list only when its content changed, so Alpine does not re-render it on every tick.
     * @param {string} key property of this component holding the list
     * @param {Array} value new list
     */
    replaceIfChanged(key, value) {
      if (JSON.stringify(this[key]) !== JSON.stringify(value)) this[key] = value;
    },
  };
}
