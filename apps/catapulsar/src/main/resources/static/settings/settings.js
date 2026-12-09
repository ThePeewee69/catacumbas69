// Settings: Pulsar, Cataponte, Cataudit, Alertmanager and Grafana, each checked; stored in MongoDB and audited.

/**
 * The part of the page's Alpine component for settings: its state and methods, joined to the others
 * by app() (main.js).
 *
 * @returns {object} the part
 */
function settingsPart() {
  return {
    // Alertmanager and Grafana URLs (orch.md decision 154), edited in ⚙️ Settings → Connections (audited)
    alertmanager: {
      api: '/api/v1/settings/alertmanager',
      url: '',
      defaultUrl: '',
      custom: false,
      draft: '',
      saving: false,
      healthState: null,
      healthMsg: '',
    },

    grafana: {
      api: '/api/v1/settings/grafana',
      url: '',
      defaultUrl: '',
      custom: false,
      draft: '',
      saving: false,
      healthState: null,
      healthMsg: '',
    },

    settings: {
      open: false,
      tab: 'connections', // connections | refresh | alerts
      pulsarUrl: localStorage.getItem('pulsarUrl') || 'http://192.168.86.35:31080',
      healthState: null, // null | 'checking' | 'ok' | 'error'
      healthMsg: '',
    },

    /**
     * Opens the Settings dialog on a tab and loads the current values.
     * @param {'connections'|'refresh'|'deadletters'} [tab] tab to show first
     */
    async openSettings(tab = 'connections') {
      this.settings.tab = tab;
      this.settings.open = true;
      this.auto.draft = this.auto.seconds;
      this.bridges.settings.healthState = null;
      this.audit.settings.healthState = null;
      this.alertmanager.healthState = null;
      this.grafana.healthState = null;
      await Promise.all([
        this.loadCataponteSettings(),
        this.loadCatauditSettings(),
        this.loadUrlSetting(this.alertmanager),
        this.loadUrlSetting(this.grafana),
        this.loadDlqSetting(),
      ]);
      this.bridges.settings.draft = this.bridges.settings.url;
      this.audit.settings.draft = this.audit.settings.url;
      this.alertmanager.draft = this.alertmanager.url;
      this.grafana.draft = this.grafana.url;
    },

    /**
     * Saves the Pulsar label (this browser) and whatever changed on the server (Cataponte, Cataudit, Alertmanager and
     * Grafana URLs, the refresh interval, deliveries before the DLQ; all audited). The dialog stays open if a server
     * change is refused.
     */
    async saveSettings() {
      try {
        localStorage.setItem('pulsarUrl', this.settings.pulsarUrl);
      } catch {
        /* label not remembered */
      }
      const s = this.bridges.settings;
      let changed = false;
      if (s.draft && s.draft !== s.url) {
        if (!(await this.changeCataponteUrl('PUT', { url: s.draft }))) return;
        changed = true;
      }
      const a = this.audit.settings;
      if (a.draft && a.draft !== a.url) {
        if (!(await this.changeCatauditUrl('PUT', { url: a.draft }))) return;
        changed = true;
      }
      for (const [setting, label] of [
        [this.alertmanager, 'Alertmanager URL'],
        [this.grafana, 'Grafana URL'],
      ]) {
        if (setting.draft && setting.draft !== setting.url) {
          if (!(await this.changeUrlSetting(setting, label, 'PUT', { url: setting.draft }))) return;
          changed = true;
        }
      }
      if (Number(this.auto.draft) !== this.auto.seconds) {
        if (!(await this.saveRefreshInterval('PUT'))) return;
        changed = true;
      }
      if (Number(this.dlqSetting.draft) !== this.dlqSetting.value) {
        if (!(await this.saveDlqSetting('PUT'))) return;
        changed = true;
      }
      if (!changed) this.notify('Settings saved');
      this.settings.open = false;
    },

    /** Calls Cataponte through Catapulsar at the URL in use (save first to test a new one). */
    async checkCataponte() {
      const s = this.bridges.settings;
      s.healthState = 'checking';
      s.healthMsg = '';
      try {
        const status = await this.bridgesApi(`${BRIDGES_API}/status`);
        s.healthState = 'ok';
        s.healthMsg = `${s.url} · ${status.activeCount ?? 0} bridge(s) running`;
      } catch (e) {
        s.healthState = 'error';
        s.healthMsg = e.message;
      }
    },

    /** Asks Alertmanager, through Catapulsar, for the alerts firing (save first to test a new URL). */
    async checkAlertmanager() {
      const s = this.alertmanager;
      s.healthState = 'checking';
      s.healthMsg = '';
      try {
        const r = await this.api('/api/v1/alerts/summary');
        s.healthState = 'ok';
        s.healthMsg = `${s.url} · ${r.firing} alert(s) firing`;
      } catch (e) {
        s.healthState = 'error';
        s.healthMsg = e.message;
      }
    },

    /** Asks Grafana, through Catapulsar, whether it answers (save first to test a new URL). */
    async checkGrafana() {
      const s = this.grafana;
      s.healthState = 'checking';
      s.healthMsg = '';
      try {
        const r = await this.api('/api/v1/grafana/health');
        s.healthState = 'ok';
        s.healthMsg = `${s.url} · Grafana ${r.version ?? '?'} · database ${r.database ?? '?'}`;
      } catch (e) {
        s.healthState = 'error';
        s.healthMsg = e.message;
      }
    },

    /**
     * Reads a URL setting: its current URL, its default and whether it was changed.
     * @param {object} setting this.alertmanager or this.grafana (its `api` is the setting's address)
     */
    async loadUrlSetting(setting) {
      try {
        Object.assign(setting, await this.api(setting.api));
      } catch (e) {
        this.notify('Settings: ' + e.message, 'error');
      }
    },

    /**
     * Goes back to a URL setting's default, after a confirmation.
     * @param {object} setting this.alertmanager or this.grafana
     * @param {string} label e.g. "Grafana URL"
     */
    async resetUrlSetting(setting, label) {
      if (!confirm(`Go back to the default ${label} ${setting.defaultUrl}?`)) return;
      if (await this.changeUrlSetting(setting, label, 'DELETE')) setting.draft = setting.url;
    },

    /**
     * Saves or resets a URL setting; the badge is read again from the new address.
     * @param {object} setting this.alertmanager or this.grafana
     * @param {string} label e.g. "Grafana URL"
     * @param {'PUT'|'DELETE'} method PUT saves `body.url`, DELETE goes back to the default
     * @param {{url: string}} [body] new URL
     * @returns {Promise<boolean>} whether the change was saved
     */
    async changeUrlSetting(setting, label, method, body) {
      setting.saving = true;
      try {
        const options = { method };
        if (body) options.body = JSON.stringify(body);
        Object.assign(setting, await this.api(setting.api, options));
        setting.healthState = null;
        this.notify(`${label} set to ${setting.url}`);
        this.loadAlertSummary();
        return true;
      } catch (e) {
        this.notify(`${label} not saved: ` + e.message, 'error');
        return false;
      } finally {
        setting.saving = false;
      }
    },

    /** Calls Cataudit through Catapulsar at the URL in use (save first to test a new one). */
    async checkCataudit() {
      const s = this.audit.settings;
      s.healthState = 'checking';
      s.healthMsg = '';
      try {
        const facets = await this.api(`${AUDIT_API}/facets`);
        s.healthState = 'ok';
        s.healthMsg = `${s.url} · apps: ${(facets.apps || []).join(', ') || 'none yet'}`;
      } catch (e) {
        s.healthState = 'error';
        s.healthMsg = e.message;
      }
    },

    /**
     * Checks that Catapulsar reaches Pulsar's admin API and shows the result in Settings.
     */
    async checkHealth() {
      this.settings.healthState = 'checking';
      this.settings.healthMsg = '';
      try {
        const tenants = await this.api('/api/v1/tenants');
        this.settings.healthState = 'ok';
        this.settings.healthMsg =
          tenants.length + ' tenant(s): ' + tenants.slice(0, 3).join(', ') + (tenants.length > 3 ? '…' : '');
      } catch (e) {
        this.settings.healthState = 'error';
        this.settings.healthMsg = e.message;
      }
    },

    /**
     * Gives the text of the connection pill in the top bar.
     * @returns {string} the Pulsar host, with the check result when there is one
     */
    connLabel() {
      const host = (() => {
        try {
          return new URL(this.settings.pulsarUrl).host;
        } catch {
          return '?';
        }
      })();
      if (this.settings.healthState === 'ok') return host + ' ✓';
      if (this.settings.healthState === 'error') return host + ' ✕';
      return host;
    },
  };
}
