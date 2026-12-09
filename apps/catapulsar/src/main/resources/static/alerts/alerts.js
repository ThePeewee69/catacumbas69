// The alerts badge: the alerts firing in Alertmanager, opened in Grafana (orch.md decision 154).

/** The badge asks Catapulsar (which asks Alertmanager) this often, whatever the auto-refresh, while the tab is visible. */
const ALERT_BADGE_MS = 30000;

/**
 * The part of the page's Alpine component for the alerts badge: its state and methods, joined to the others
 * by app() (main.js).
 *
 * @returns {object} the part
 */
function alertsPart() {
  return {
    alertBadge: {
      firing: 0,
      critical: 0,
      warning: 0,
      worst: null,
      names: [],
      grafanaUrl: '',
      error: '',
      loaded: false,
    },

    /**
     * Starts the badge: asks now and every 30 s while this browser tab is visible, whatever the auto-refresh, and
     * again as soon as the tab becomes visible.
     */
    startAlertBadge() {
      this.loadAlertSummary();
      setInterval(() => {
        if (!document.hidden) this.loadAlertSummary();
      }, ALERT_BADGE_MS);
      document.addEventListener('visibilitychange', () => {
        if (!document.hidden) this.loadAlertSummary();
      });
    },

    /** Reads the alerts firing in Alertmanager, by severity; an unreachable Alertmanager greys the badge. */
    async loadAlertSummary() {
      try {
        const r = await this.api('/api/v1/alerts/summary');
        Object.assign(this.alertBadge, {
          firing: r.firing,
          critical: r.critical,
          warning: r.warning,
          worst: r.worst,
          names: r.names ?? [],
          grafanaUrl: r.grafanaUrl,
          error: '',
          loaded: true,
        });
      } catch (e) {
        Object.assign(this.alertBadge, { error: e.message, loaded: true });
      }
    },

    /**
     * Gives the number on the Alerts badge.
     * @returns {string} the alerts firing, "?" when Alertmanager does not answer, "" when none
     */
    alertBadgeText() {
      const b = this.alertBadge;
      if (b.error) return '?';
      return b.firing > 0 ? String(b.firing) : '';
    },

    /**
     * Gives the colour of the Alerts badge.
     * @returns {string} CSS class: critical, warning or unknown
     */
    alertBadgeClass() {
      const b = this.alertBadge;
      if (b.error) return 'alert-badge-unknown';
      return b.critical > 0 ? 'alert-badge-critical' : 'alert-badge-warning';
    },

    /**
     * Gives the tooltip of the Alerts button.
     * @returns {string} what fires, or why it is unknown
     */
    alertBadgeTitle() {
      const b = this.alertBadge;
      if (b.error) return 'Alertmanager does not answer: ' + b.error;
      if (!b.loaded) return 'Alerts';
      if (b.firing === 0) return 'No alert firing · opens the alerts in Grafana';
      const names = [...new Set(b.names)].join(', ');
      return `${b.firing} firing (${b.critical} critical, ${b.warning} warning): ${names} · opens them in Grafana`;
    },

    /** Opens the alerts in Grafana, in a new tab (Prometheus' rules, orch.md decision 154). */
    openAlerts() {
      const url = this.alertBadge.grafanaUrl || (this.grafana.url ? `${this.grafana.url}/alerting/list` : '');
      if (!url) {
        this.notify("Grafana's address is not known: see ⚙️ Settings → Connections", 'error');
        return;
      }
      window.open(url, '_blank', 'noopener');
    },
  };
}
