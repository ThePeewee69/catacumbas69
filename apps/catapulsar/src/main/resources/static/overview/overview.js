// The overview: the cluster's tenants, a tenant's namespaces or a namespace's topics, read from Pulsar, with
// Grafana's history (orch.md decision 154).

/** Grafana's Pulsar dashboards (microshift/apps/monitoring/dashboards/), by uid: the history of the overviews. */
const GRAFANA_DASHBOARDS = { messaging: '/d/_XatBc6Zz', topic: '/d/p0LQ5r7Mz' };

/**
 * The part of the page's Alpine component for the overview: its state and methods, joined to the others
 * by app() (main.js).
 *
 * @returns {object} the part
 */
function overviewPart() {
  return {
    // Cluster / tenant / namespace overview: the state now, read from Pulsar (orch.md decision 154).
    overview: { data: null, dataKey: null, loading: false, error: '' },

    /**
     * Tells what the overview shows for the current selection.
     * @returns {'cluster'|'tenant'|'namespace'} the scope
     */
    overviewScope() {
      return this.sel.namespace ? 'namespace' : this.sel.tenant ? 'tenant' : 'cluster';
    },

    /**
     * Identifies the current overview, so that answers arriving after the selection changed are dropped.
     * @returns {string} the scope, e.g. "home|media"
     */
    overviewKey() {
      return [this.sel.tenant ?? '', this.sel.namespace ?? ''].join('|');
    },

    /**
     * Loads the overview of the current selection: the state now, read from Pulsar by Catapulsar.
     * @param {boolean} silent true for auto-refresh: no spinner, errors keep the last data
     */
    async loadOverview(silent = false) {
      const key = this.overviewKey();
      const parts = [this.sel.tenant, this.sel.namespace].filter(Boolean).map(encodeURIComponent);
      const url = ['/api/v1/overview', ...parts].join('/');
      if (!silent) {
        this.overview.loading = this.overview.dataKey !== key;
        this.overview.error = '';
      }
      try {
        const data = await this.api(url);
        if (key !== this.overviewKey() || this.sel.topic) return; // selection changed meanwhile
        this.overview.data = data;
        this.overview.dataKey = key;
        this.overview.error = '';
      } catch (e) {
        if (!silent && key === this.overviewKey()) this.overview.error = e.message;
      } finally {
        if (!silent && key === this.overviewKey()) this.overview.loading = false;
      }
    },

    /** Shows the whole-cluster overview (logo and first breadcrumb). */
    showCluster() {
      this.closePanels();
      this.sel = { tenant: null, namespace: null, topic: null, persistent: true };
      this.namespaces = [];
      this.topics = [];
      this.stats = null;
      this.subscriptions = [];
      this.loadOverview();
    },

    /**
     * Gives the heading of the overview.
     * @returns {string} e.g. "Cluster", "Tenant home", "Namespace home/media"
     */
    overviewTitle() {
      const s = this.overviewScope();
      if (s === 'cluster') return 'Cluster';
      return s === 'tenant' ? `Tenant ${this.sel.tenant}` : `Namespace ${this.sel.tenant}/${this.sel.namespace}`;
    },

    /**
     * Names what the rows of the overview table are.
     * @returns {string} Tenants, Namespaces or Topics
     */
    overviewRowLabel() {
      return { cluster: 'Tenants', tenant: 'Namespaces', namespace: 'Topics' }[this.overviewScope()];
    },

    /**
     * Tells when Pulsar was read.
     * @returns {string} e.g. "Read from Pulsar at 19:04:12 · the history is in Grafana"
     */
    overviewFreshness() {
      const d = this.overview.data;
      if (!d) return '';
      const at = new Date(d.readAt).toLocaleTimeString('en-GB');
      return `Read from Pulsar at ${at} · the history is in Grafana (📈)`;
    },

    /**
     * Gives the link to a row's history in Grafana: the messaging dashboard for a tenant or a namespace, the topic
     * dashboard for a topic, with their variables (orch.md decision 154).
     * @param {?object} row overview row or the summary
     * @returns {string} the URL, or '' when Grafana's address is unknown or the row has no namespace
     */
    grafanaLink(row) {
      if (!this.grafana.url || !row || !row.namespaces?.length) return '';
      const params = new URLSearchParams();
      row.namespaces.forEach((n) => params.append('var-namespace', n));
      if (row.topics?.length) {
        row.topics.forEach((t) => params.append('var-topic', t));
        return `${this.grafana.url}${GRAFANA_DASHBOARDS.topic}?${params}`;
      }
      return `${this.grafana.url}${GRAFANA_DASHBOARDS.messaging}?${params}`;
    },

    /**
     * Gives the link to the open topic's history in Grafana's topic dashboard.
     * @returns {string} the URL, or '' when Grafana's address is unknown
     */
    grafanaTopicLink() {
      const { tenant, namespace, topic } = this.sel;
      if (!topic) return '';
      return this.grafanaLink({
        namespaces: [`${tenant}/${namespace}`],
        topics: [this.currentTopicName()],
      });
    },

    /**
     * Tells whether clicking an overview row opens it.
     * @param {object} row overview row
     * @returns {boolean} true for every tenant and namespace, and for a topic of the list, partitioned or not
     *     (orch.md decision 189)
     */
    canDrill(row) {
      if (this.overviewScope() !== 'namespace') return true;
      const persistent = row.kind ? row.kind.persistent : true;
      return this.topics.some((t) => t.name === row.name && t.persistent === persistent);
    },

    /**
     * Opens an overview row: a tenant shows its namespaces, a namespace its topics, a topic the topic view.
     * @param {object} row overview row
     */
    drill(row) {
      if (!this.canDrill(row)) return;
      const scope = this.overviewScope();
      if (scope === 'cluster') this.selectTenant(row.name);
      else if (scope === 'tenant') this.selectNamespace(row.name);
      else this.selectTopic(row.name, row.kind ? row.kind.persistent : true);
    },

    /** Reloads tenants, the open tenant's namespaces and the open namespace's topics, silently. */
    async refreshSidebar() {
      const { tenant, namespace } = this.sel;
      try {
        const [tenants, namespaces, topics] = await Promise.all([
          this.api('/api/v1/tenants'),
          tenant ? this.api(`/api/v1/namespaces/${tenant}`) : null,
          tenant && namespace ? this.api(`/api/v1/topics/${tenant}/${namespace}`) : null,
        ]);
        this.replaceIfChanged('tenants', tenants);
        if (namespaces && this.sel.tenant === tenant) {
          this.replaceIfChanged('namespaces', namespaces);
          this.tree.namespaces[tenant] = this.namespaces;
        }
        if (topics && this.sel.tenant === tenant && this.sel.namespace === namespace) {
          this.replaceIfChanged('topics', topics);
          this.tree.topics[`${tenant}/${namespace}`] = this.topics;
        }
      } catch {
        /* keep the current lists */
      }
    },

    /**
     * Reloads whatever is selected: the topic, the namespace, the tenant or the tenant list.
     */
    async reload() {
      if (this.sel.topic) await this.selectTopic(this.sel.topic, this.sel.persistent);
      else if (this.sel.namespace) await this.selectNamespace(this.sel.namespace);
      else if (this.sel.tenant) await this.selectTenant(this.sel.tenant);
      else await this.loadTenants();
    },
  };
}
