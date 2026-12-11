// The backups of meloes (orch.md decision 170): each run of the backup, read from the NAS, and Backup now.

/**
 * The part of the page's Alpine component for the backups: its state and methods, joined to the others by app()
 * (main.js).
 *
 * @returns {object} the part
 */
function backupsPart() {
  return {
    backupsView: false,

    bk: {
      loading: false,
      error: '',
      available: true,
      runs: [],
      requesting: false,
    },

    /**
     * Opens the Backups panel (closing the other panels) and loads it.
     */
    openBackups() {
      if (this.bridgesView) this.closeBridges();
      if (this.auditView) this.closeAudit();
      this.consumersView = false;
      this.backupsView = true;
      this.loadBackups();
    },

    /**
     * Loads the runs, newest first.
     * @param {boolean} [quiet] no spinner, errors kept silent (auto-refresh)
     */
    async loadBackups(quiet = false) {
      if (!quiet) this.bk.loading = true;
      try {
        const listing = await this.api('/api/v1/backups');
        this.bk.available = listing.available;
        if (JSON.stringify(listing.runs) !== JSON.stringify(this.bk.runs)) this.bk.runs = listing.runs;
        this.bk.error = '';
      } catch (e) {
        if (!quiet) this.bk.error = e.message;
      } finally {
        this.bk.loading = false;
      }
    },

    /**
     * Backup now: a Job from the backup's CronJob, after asking; audited as backup.requested.
     */
    async backupNow() {
      if (!window.confirm('Back up meloes now? It copies MongoDB, the Secrets, the volumes and the host to the NAS.')) {
        return;
      }
      this.bk.requesting = true;
      try {
        const answer = await this.api('/api/v1/backups/run', { method: 'POST' });
        this.notify(`Backup started (${answer.job}); it shows here within a minute`);
        setTimeout(() => this.backupsView && this.loadBackups(true), 60000);
      } catch (e) {
        this.notify(e.message, 'error');
      } finally {
        this.bk.requesting = false;
      }
    },

    /**
     * Whether a backup is running now.
     * @returns {boolean} whether the newest run is running
     */
    backupRunning() {
      return this.bk.runs.some((r) => r.status === 'running');
    },

    /**
     * Who asked for a run, as the list shows it.
     * @param {object} r the run
     * @returns {string} e.g. "schedule", "peewee69", "ArgoCD"
     */
    backupBy(r) {
      if (r.trigger !== 'manual') return 'schedule';
      if (r.requestedBy === 'argocd') return 'ArgoCD';
      return r.requestedBy;
    },

    /**
     * How long a run took.
     * @param {object} r the run
     * @returns {string} e.g. "3 min 20 s", or "—"
     */
    backupDuration(r) {
      if (!r.started || !r.ended) return '—';
      const s = Math.round((new Date(r.ended) - new Date(r.started)) / 1000);
      return s < 60 ? `${s} s` : `${Math.floor(s / 60)} min ${s % 60} s`;
    },

    /**
     * A step as the list shows it: its name with ✓ or ✕.
     * @param {object} s the step
     * @returns {string} e.g. "✓ mongodb"
     */
    backupStep(s) {
      return `${s.status === 'ok' ? '✓' : '✕'} ${s.name}`;
    },

    /**
     * What a step says, for its tooltip.
     * @param {object} s the step
     * @returns {string} its file, size and message
     */
    backupStepTitle(s) {
      return [s.file, s.bytes ? this.fmtBytes(s.bytes) : '', s.message].filter(Boolean).join(' · ');
    },
  };
}
