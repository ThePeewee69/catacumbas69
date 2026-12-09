// Housekeeping of the subscriptions left behind (orch.md decision 162).

/**
 * The part of the page's Alpine component for housekeeping: its state and methods, joined to the others
 * by app() (main.js).
 *
 * @returns {object} the part
 */
function housekeepingPart() {
  return {
    hk: {
      loading: false,
      error: '',
      abandoned: [], // { topic, subscription, backlog, lastActive, automatic }
      settings: { inactiveDays: 7, patterns: [], lastRun: null, lastDeleted: 0 },
      draftDays: 7,
      draftPatterns: '',
      chosen: [], // keys topic|subscription
      busy: false,
    },

    /**
     * Loads the subscriptions left behind and the housekeeping's settings (orch.md decision 162).
     * @param {boolean} [quiet] no spinner, errors kept silent (auto-refresh)
     */
    async loadHousekeeping(quiet = false) {
      if (!quiet) this.hk.loading = true;
      try {
        const r = await this.api('/api/v1/housekeeping/subscriptions');
        this.hk.abandoned = r.abandoned;
        const changed = JSON.stringify(r.settings) !== JSON.stringify(this.hk.settings);
        this.hk.settings = r.settings;
        if (changed || !quiet) {
          this.hk.draftDays = r.settings.inactiveDays;
          this.hk.draftPatterns = r.settings.patterns.join('\n');
        }
        const keys = new Set(r.abandoned.map((a) => this.hkKey(a)));
        this.hk.chosen = this.hk.chosen.filter((k) => keys.has(k));
        this.hk.error = '';
      } catch (e) {
        if (!quiet) this.hk.error = e.message;
      } finally {
        this.hk.loading = false;
      }
    },

    /**
     * A subscription's key in the housekeeping's list.
     * @param {{topic: string, subscription: string}} a the subscription
     * @returns {string} topic|subscription
     */
    hkKey(a) {
      return `${a.topic}|${a.subscription}`;
    },

    /**
     * Ticks or unticks every subscription left behind.
     * @param {boolean} on tick them all
     */
    hkChooseAll(on) {
      this.hk.chosen = on ? this.hk.abandoned.map((a) => this.hkKey(a)) : [];
    },

    /** Saves the days without activity and the names the hourly run deletes; each change is audited. */
    async saveHousekeeping() {
      const patterns = this.hk.draftPatterns
        .split('\n')
        .map((p) => p.trim())
        .filter(Boolean);
      this.hk.busy = true;
      try {
        this.hk.settings = await this.api('/api/v1/housekeeping/subscriptions/settings', {
          method: 'PUT',
          body: JSON.stringify({ inactiveDays: Number(this.hk.draftDays), patterns }),
        });
        this.notify('Housekeeping saved');
        await this.loadHousekeeping(true);
      } catch (e) {
        this.notify(e.message, 'error');
      } finally {
        this.hk.busy = false;
      }
    },

    /** Deletes the subscriptions ticked, after asking; each deletion is audited. */
    async deleteAbandoned() {
      const items = this.hk.abandoned
        .filter((a) => this.hk.chosen.includes(this.hkKey(a)))
        .map((a) => ({ topic: a.topic, subscription: a.subscription }));
      if (!items.length) return;
      const backlog = this.hk.abandoned
        .filter((a) => this.hk.chosen.includes(this.hkKey(a)))
        .reduce((n, a) => n + (a.backlog || 0), 0);
      if (
        !confirm(
          `Delete ${items.length} subscription(s) left behind, with the ${backlog} message(s) waiting in them?\nThis is irreversible.`,
        )
      )
        return;
      await this.hkDone(
        this.api('/api/v1/housekeeping/subscriptions/delete', { method: 'POST', body: JSON.stringify({ items }) }),
      );
    },

    /** Runs the hourly housekeeping now: the abandoned subscriptions whose name matches a pattern are deleted. */
    async runHousekeeping() {
      const n = this.hk.abandoned.filter((a) => a.automatic).length;
      if (!confirm(`Delete now the ${n} subscription(s) left behind whose name matches a pattern?`)) return;
      await this.hkDone(this.api('/api/v1/housekeeping/subscriptions/run', { method: 'POST' }));
    },

    /**
     * Waits for a deletion, says how it went and loads the list again.
     * @param {Promise<Array<{deleted: boolean, reason: ?string}>>} call the deletion
     */
    async hkDone(call) {
      this.hk.busy = true;
      try {
        const out = await call;
        const deleted = out.filter((o) => o.deleted).length;
        const kept = out.filter((o) => !o.deleted);
        this.notify(
          kept.length
            ? `${deleted} deleted, ${kept.length} kept: ${kept.map((o) => o.reason).join('; ')}`
            : `${deleted} subscription(s) deleted`,
          kept.length ? 'error' : 'success',
        );
        this.hk.chosen = [];
        await this.loadHousekeeping(true);
      } catch (e) {
        this.notify(e.message, 'error');
      } finally {
        this.hk.busy = false;
      }
    },
  };
}
