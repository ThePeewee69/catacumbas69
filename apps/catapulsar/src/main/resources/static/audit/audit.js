// The audit trail of every app, read from Cataudit (ADR 0009).

/** Audit trail API, served by Catapulsar and forwarded to Cataudit (ADR 0009). */
const AUDIT_API = '/api/v1/audit';

/** Audit period choices: label → milliseconds back from now (null = everything). */
const AUDIT_PERIODS = { '1h': 3600e3, '24h': 86400e3, '7d': 7 * 86400e3, '30d': 30 * 86400e3, all: null };

/** Audit entries per page. */
const AUDIT_PAGE_SIZE = 50;

/**
 * The part of the page's Alpine component for the audit trail: its state and methods, joined to the others
 * by app() (main.js).
 *
 * @returns {object} the part
 */
function auditPart() {
  return {
    auditView: false,

    audit: {
      items: [],
      total: 0,
      page: 0,
      loading: false,
      error: '',
      expanded: null,
      settings: { url: '', defaultUrl: '', custom: false, draft: '', saving: false, healthState: null, healthMsg: '' },
      facets: { apps: [], entities: [], actions: [] },
      filters: {
        app: '',
        entity: '',
        action: '',
        subject: '',
        actor: '',
        trackingId: '',
        period: storedChoice('auditPeriod', '24h', Object.keys(AUDIT_PERIODS)),
      },
      // Sorted by Cataudit, over every page: the column and its direction (newest first by default)
      sort: { column: 'time', ascending: false },
    },

    // The audit table's columns: the sort key Cataudit takes, and the heading
    auditColumns: [
      ['time', 'When'],
      ['app', 'App'],
      ['event', 'Event'],
      ['subject', 'Subject'],
      ['actor', 'Actor'],
      ['trackingId', 'Tracking id'],
    ],

    /**
     * Opens the Audit panel (closing the other panels) on its first page.
     */
    openAudit() {
      if (this.bridgesView) this.closeBridges();
      this.consumersView = false;
      this.backupsView = false;
      this.auditView = true;
      this.loadCatauditSettings();
      this.audit.page = 0;
      this.audit.expanded = null;
      this.loadAuditFacets();
      this.loadAudit();
    },

    /**
     * Reads Cataudit's URL setting.
     */
    async loadCatauditSettings() {
      try {
        Object.assign(this.audit.settings, await this.api('/api/v1/settings/cataudit'));
      } catch (e) {
        this.notify('Settings: ' + e.message, 'error');
      }
    },

    /**
     * Goes back to the default Cataudit URL, after a confirmation.
     */
    async resetCatauditUrl() {
      if (!confirm(`Go back to the default Cataudit URL ${this.audit.settings.defaultUrl}?`)) return;
      if (await this.changeCatauditUrl('DELETE')) this.audit.settings.draft = this.audit.settings.url;
    },

    /**
     * Saves or resets the Cataudit URL, then reloads the audit trail from the new address.
     * @param {'PUT'|'DELETE'} method PUT saves `body.url`, DELETE goes back to the default
     * @param {{url: string}} [body] new URL
     * @returns {Promise<boolean>} whether the change was saved
     */
    async changeCatauditUrl(method, body) {
      const s = this.audit.settings;
      s.saving = true;
      try {
        const options = { method };
        if (body) options.body = JSON.stringify(body);
        Object.assign(s, await this.api('/api/v1/settings/cataudit', options));
        s.healthState = null;
        this.notify(`Cataudit URL set to ${s.url}`);
        if (this.auditView) await Promise.all([this.loadAuditFacets(), this.loadAudit()]);
        return true;
      } catch (e) {
        this.notify('Cataudit URL not saved: ' + e.message, 'error');
        return false;
      } finally {
        s.saving = false;
      }
    },

    /**
     * Closes the Audit panel.
     */
    closeAudit() {
      this.auditView = false;
      this.audit.expanded = null;
    },

    /** Loads the apps, entities and actions in use for the filter lists; failures are ignored. */
    async loadAuditFacets() {
      try {
        this.audit.facets = await this.api(`${AUDIT_API}/facets`);
      } catch {
        /* lists stay as they are */
      }
    },

    /**
     * Query string of the current filters and page.
     * @returns {string} e.g. `app=catapulsar&from=…&page=0&size=50`
     */
    auditQuery() {
      const f = this.audit.filters;
      const q = new URLSearchParams();
      for (const k of ['app', 'entity', 'action', 'actor', 'trackingId']) if (f[k]) q.set(k, f[k]);
      if (f.subject.trim()) q.set('subject', f.subject.trim());
      const back = AUDIT_PERIODS[f.period];
      if (back) q.set('from', new Date(Date.now() - back).toISOString());
      q.set('page', String(this.audit.page));
      q.set('size', String(AUDIT_PAGE_SIZE));
      q.set('sort', this.audit.sort.column);
      q.set('direction', this.audit.sort.ascending ? 'asc' : 'desc');
      return q.toString();
    },

    /**
     * Loads the current page. Silent loads (auto-refresh) show no spinner and keep the list on errors.
     * @param {boolean} silent true for auto-refresh
     */
    async loadAudit(silent = false) {
      const a = this.audit;
      const key = JSON.stringify([a.filters, a.page, a.sort]);
      if (!silent) a.loading = true;
      try {
        const r = await this.api(`${AUDIT_API}?${this.auditQuery()}`);
        if (key !== JSON.stringify([a.filters, a.page, a.sort])) return; // filters, page or sort changed meanwhile
        if (JSON.stringify(r.items) !== JSON.stringify(a.items)) a.items = r.items;
        a.total = r.total;
        a.error = '';
      } catch (e) {
        if (!silent) a.error = e.message;
      } finally {
        if (!silent) a.loading = false;
      }
    },

    /** Applies the filters from the first page and remembers the period in this browser. */
    applyAuditFilters() {
      this.audit.page = 0;
      this.audit.expanded = null;
      try {
        localStorage.setItem('auditPeriod', this.audit.filters.period);
      } catch {
        /* not persisted */
      }
      this.loadAudit();
    },

    /**
     * Clears the audit trail's filters (the period stays) and searches again.
     */
    clearAuditFilters() {
      Object.assign(this.audit.filters, { app: '', entity: '', action: '', subject: '', actor: '', trackingId: '' });
      this.applyAuditFilters();
    },

    /**
     * Shows the entries about one subject (click on a subject in the list).
     * @param {string} subject topic, bridge id, setting key…
     */
    filterAuditSubject(subject) {
      this.audit.filters.subject = subject;
      this.applyAuditFilters();
    },

    /**
     * Shows every event of one flow (click on a tracking id in the list, orch.md EVT-9), oldest first.
     * @param {string} trackingId the flow's UUID
     */
    filterAuditTracking(trackingId) {
      this.audit.filters.trackingId = trackingId;
      this.audit.sort = { column: 'time', ascending: true };
      this.applyAuditFilters();
    },

    /**
     * Sorts the audit trail by a column, over every page; the same column again reverses it.
     * @param {string} column time, app, event, subject, actor or trackingId
     */
    sortAudit(column) {
      const s = this.audit.sort;
      this.audit.sort =
        s.column === column ? { column, ascending: !s.ascending } : { column, ascending: column !== 'time' };
      this.audit.page = 0;
      this.loadAudit();
    },

    /**
     * The sort mark of a heading.
     * @param {string} column the column
     * @returns {string} asc, desc or empty
     */
    auditSortMark(column) {
      if (this.audit.sort.column !== column) return '';
      return this.audit.sort.ascending ? 'asc' : 'desc';
    },

    /**
     * Keeps the height of the filters in a CSS variable, so the table's headings stay right under them while the
     * list scrolls.
     * @param {HTMLElement} form the filters
     */
    watchAuditFilters(form) {
      const set = () => document.documentElement.style.setProperty('--audit-filters-h', `${form.offsetHeight}px`);
      set();
      if (typeof ResizeObserver === 'function') new ResizeObserver(set).observe(form);
    },

    /**
     * Counts the audit trail's pages for the current filters.
     * @returns {number} pages, at least 1
     */
    auditPages() {
      return Math.max(1, Math.ceil(this.audit.total / AUDIT_PAGE_SIZE));
    },

    /**
     * Moves to another page.
     * @param {number} delta -1 for newer, +1 for older
     */
    auditGo(delta) {
      const page = this.audit.page + delta;
      if (page < 0 || page >= this.auditPages()) return;
      this.audit.page = page;
      this.audit.expanded = null;
      this.loadAudit();
    },

    /**
     * Expands or collapses an audit entry.
     * @param {string} id entry id
     */
    toggleAuditEntry(id) {
      this.audit.expanded = this.audit.expanded === id ? null : id;
    },

    /**
     * Formats an instant of the audit trail.
     * @param {string} iso ISO-8601 instant
     * @returns {string} local date and time, to the second
     */
    auditTime(iso) {
      if (!iso) return '';
      const d = new Date(iso);
      return d.toLocaleDateString() + ' ' + d.toLocaleTimeString();
    },

    /**
     * Rows of a before/after/details map, sorted by key.
     * @param {Object<string, string>|null} values the map
     * @returns {Array<[string, string]>} key/value pairs
     */
    auditPairs(values) {
      return values ? Object.entries(values).sort(([a], [b]) => a.localeCompare(b)) : [];
    },

    /**
     * Lists the keys an audit entry has before or after the change.
     * @param {object} entry audit entry
     * @returns {string[]} sorted keys
     */
    auditChangedKeys(entry) {
      const keys = new Set([...Object.keys(entry.before || {}), ...Object.keys(entry.after || {})]);
      return [...keys].sort();
    },
  };
}
