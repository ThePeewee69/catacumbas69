// The backups of meloes (orch.md decision 170): each run of the backup, read from the NAS, and Backup now; while one
// runs, what it is doing with a percentage, in its row and in the dialog Backup now opens (decision 172).

/** How often the progress is read while a backup starts or runs. */
const BACKUP_PROGRESS_MS = 2000;
/** How long Backup now waits for its Job to show before saying it did not start. */
const BACKUP_START_WAIT_MS = 180000;
/** After how long without news the progress says so. */
const BACKUP_QUIET_MS = 60000;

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
      progress: null,
      watching: false,
      dialog: null,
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
        if (this.backupRunning()) this.watchBackup();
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
        this.bk.dialog = { job: answer.job, run: null, outcome: null, asked: Date.now(), lost: false };
        this.watchBackup();
      } catch (e) {
        this.notify(e.message, 'error');
      } finally {
        this.bk.requesting = false;
      }
    },

    /**
     * Reads the progress every 2 s while a backup starts or runs and the panel or the dialog shows it; stops by
     * itself when nothing does.
     */
    watchBackup() {
      if (this.bk.watching) return;
      this.bk.watching = true;
      const tick = async () => {
        if (!this.backupsView && !this.bk.dialog) {
          this.bk.progress = null;
          this.bk.watching = false;
          return;
        }
        let again = await this.readBackupProgress();
        const d = this.bk.dialog;
        if (d && !d.outcome && !d.lost) again = true;
        if (again) setTimeout(tick, BACKUP_PROGRESS_MS);
        else this.bk.watching = false;
      };
      tick();
    },

    /**
     * Reads what the backup is doing; the dialog follows its Job, and learns how it ended.
     * @returns {Promise<boolean>} whether to read again
     */
    async readBackupProgress() {
      let p;
      try {
        p = await this.api('/api/v1/backups/progress');
      } catch {
        return true;
      }
      this.bk.progress = p.state === 'idle' ? null : p;
      const d = this.bk.dialog;
      if (d && p.job === d.job && p.run) d.run = p.run;
      if (d && !d.outcome && p.state === 'idle') {
        if (p.last && p.last.job === d.job) d.outcome = p.last;
        else if (Date.now() - d.asked > BACKUP_START_WAIT_MS) d.lost = true;
      }
      if (p.run && !this.bk.runs.some((r) => r.id === p.run)) await this.loadBackups(true);
      if (p.state === 'idle' && this.backupRunning()) await this.loadBackups(true);
      return p.state !== 'idle';
    },

    /** Closes the dialog: the backup goes on, its row shows it. */
    closeBackupDialog() {
      this.bk.dialog = null;
      if (this.backupsView) this.loadBackups(true);
    },

    /**
     * The progress of a run, when it is the one running.
     * @param {object} r the run
     * @returns {object|null} the progress, or null
     */
    backupProgressOf(r) {
      const p = this.bk.progress;
      return p && p.run === r.id ? p : null;
    },

    /**
     * The progress the dialog shows: its Job's.
     * @returns {object|null} the progress, or null before its Job shows
     */
    dialogProgress() {
      const p = this.bk.progress;
      const d = this.bk.dialog;
      return p && d && p.job === d.job ? p : null;
    },

    /**
     * Whether the progress shows above the list: a backup that starts, or runs and has no row yet.
     * @returns {boolean} whether
     */
    backupProgressAlone() {
      const p = this.bk.progress;
      return !!p && (p.state === 'starting' || !this.bk.runs.some((r) => r.id === p.run));
    },

    /**
     * What the running part has written, against the last completed run.
     * @param {object} p the progress
     * @returns {string} e.g. "312 MB of about 450 MB"
     */
    backupBytes(p) {
      if (!p.bytes) return p.expected ? `about ${this.fmtBytes(p.expected)}` : '';
      return p.expected ? `${this.fmtBytes(p.bytes)} of about ${this.fmtBytes(p.expected)}` : this.fmtBytes(p.bytes);
    },

    /**
     * A part as the progress lists it: ✓ done, ✕ failed, ▶ now, · waiting.
     * @param {object} part the part
     * @returns {string} its mark
     */
    backupPartMark(part) {
      if (part.state === 'running') return '▶';
      if (part.state === 'waiting') return '·';
      return part.status === 'failed' ? '✕' : '✓';
    },

    /**
     * What a part says, for its tooltip and its line.
     * @param {object} part the part
     * @returns {string} its size and message
     */
    backupPartNote(part) {
      const size = part.state === 'done' && part.bytes ? this.fmtBytes(part.bytes) : '';
      return [size, part.message].filter(Boolean).join(' · ');
    },

    /**
     * Whether the backup has said nothing for a minute: its pod may be stuck.
     * @param {object} p the progress
     * @returns {string} e.g. "no news for 3 min", or ""
     */
    backupQuiet(p) {
      if (!p.updated) return '';
      const ms = Date.now() - new Date(p.updated);
      return ms > BACKUP_QUIET_MS ? `no news for ${Math.round(ms / 60000)} min` : '';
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
