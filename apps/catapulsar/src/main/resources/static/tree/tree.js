// The sidebar tree: tenants → namespaces → topics, several nodes open at once.

/** localStorage key of the sidebar nodes left open: tenant names and tenant/namespace keys. */
const TREE_OPEN_KEY = 'treeOpen';

/**
 * Reads the sidebar nodes left open in this browser.
 * @returns {Object<string, boolean>} open node keys (tenant or tenant/namespace) → true; empty when nothing is stored
 */
function storedTreeOpen() {
  try {
    const keys = JSON.parse(localStorage.getItem(TREE_OPEN_KEY) || '[]');
    return Array.isArray(keys)
      ? Object.fromEntries(keys.filter((k) => typeof k === 'string').map((k) => [k, true]))
      : {};
  } catch {
    return {};
  }
}

/**
 * The part of the page's Alpine component for the sidebar tree: its state and methods, joined to the others
 * by app() (main.js).
 *
 * @returns {object} the part
 */
function treePart() {
  return {
    // subscription name → consumer list shown (topic view)
    // Sidebar: nodes left open (remembered per browser) and the lists of the open nodes that are not selected.
    tree: { open: storedTreeOpen(), namespaces: {}, topics: {} },

    /**
     * Loads the tenant list.
     */
    async loadTenants() {
      this.loading.tenants = true;
      try {
        this.tenants = await this.api('/api/v1/tenants');
      } catch (e) {
        this.notify('Error loading tenants: ' + e.message, 'error');
      } finally {
        this.loading.tenants = false;
      }
    },

    /**
     * Selects a tenant: opens its tree node, shows its overview and loads its namespaces.
     * @param {string} t tenant name
     */
    async selectTenant(t) {
      this.closePanels();
      this.setTreeOpen(t, true);
      this.sel = { tenant: t, namespace: null, topic: null, persistent: true };
      this.loadOverview();
      this.namespaces = [];
      this.topics = [];
      this.stats = null;
      this.subscriptions = [];
      this.loading.namespaces = true;
      try {
        this.namespaces = await this.api(`/api/v1/namespaces/${t}`);
        this.tree.namespaces = { ...this.tree.namespaces, [t]: this.namespaces };
      } catch (e) {
        this.notify('Error loading namespaces: ' + e.message, 'error');
      } finally {
        this.loading.namespaces = false;
      }
    },

    /**
     * Selects a namespace of the selected tenant: opens its tree node, shows its overview and loads its topics.
     * @param {string} ns namespace name
     */
    async selectNamespace(ns) {
      this.closePanels();
      this.setTreeOpen(`${this.sel.tenant}/${ns}`, true);
      this.sel = { ...this.sel, namespace: ns, topic: null, persistent: true };
      this.loadOverview();
      this.topics = [];
      this.stats = null;
      this.subscriptions = [];
      this.loading.topics = true;
      try {
        this.topics = await this.api(`/api/v1/topics/${this.sel.tenant}/${ns}`);
        this.tree.topics = { ...this.tree.topics, [`${this.sel.tenant}/${ns}`]: this.topics };
      } catch (e) {
        this.notify('Error loading topics: ' + e.message, 'error');
      } finally {
        this.loading.topics = false;
      }
    },

    /**
     * Tells whether a sidebar node is open.
     * @param {string} key tenant name or tenant/namespace
     * @returns {boolean} whether the node is open
     */
    isTreeOpen(key) {
      return Boolean(this.tree.open[key]);
    },

    /**
     * Opens or closes a node and remembers it in this browser.
     * @param {string} key tenant name or tenant/namespace
     * @param {boolean} open new state
     */
    setTreeOpen(key, open) {
      if (this.isTreeOpen(key) === open) return;
      const next = { ...this.tree.open };
      if (open) next[key] = true;
      else delete next[key];
      this.tree.open = next;
      try {
        localStorage.setItem(TREE_OPEN_KEY, JSON.stringify(Object.keys(next)));
      } catch {
        /* not remembered */
      }
    },

    /** Closes every node except the path to the selection. */
    collapseTree() {
      const keep = {};
      if (this.sel.tenant) keep[this.sel.tenant] = true;
      if (this.sel.tenant && this.sel.namespace) keep[`${this.sel.tenant}/${this.sel.namespace}`] = true;
      this.tree.open = keep;
      try {
        localStorage.setItem(TREE_OPEN_KEY, JSON.stringify(Object.keys(keep)));
      } catch {
        /* not remembered */
      }
    },

    /** Loads the lists of the nodes left open last time (after a reload); failures leave them empty. */
    loadOpenTreeNodes() {
      Object.keys(this.tree.open).forEach((key) => {
        const [tenant, ns] = key.split('/');
        if (!this.tenants.includes(tenant)) return;
        if (ns) this.loadTreeTopics(tenant, ns);
        else this.loadTreeNamespaces(tenant);
      });
    },

    /**
     * Loads the namespaces of a tenant into the sidebar tree; on failure the node stays empty.
     * @param {string} tenant tenant name
     */
    async loadTreeNamespaces(tenant) {
      try {
        const list = await this.api(`/api/v1/namespaces/${tenant}`);
        this.tree.namespaces = { ...this.tree.namespaces, [tenant]: list };
      } catch {
        /* shown empty */
      }
    },

    /**
     * Loads the topics of a namespace into the sidebar tree; on failure the node stays empty.
     * @param {string} tenant tenant name
     * @param {string} ns namespace name
     */
    async loadTreeTopics(tenant, ns) {
      try {
        const list = await this.api(`/api/v1/topics/${tenant}/${ns}`);
        this.tree.topics = { ...this.tree.topics, [`${tenant}/${ns}`]: list };
      } catch {
        /* shown empty */
      }
    },

    /**
     * Gives the namespaces the tree shows under a tenant.
     * @param {string} tenant tenant name
     * @returns {string[]} the live list when the tenant is selected, else the last one loaded
     */
    treeNamespaces(tenant) {
      return tenant === this.sel.tenant ? this.namespaces : (this.tree.namespaces[tenant] ?? []);
    },

    /**
     * Gives the topics the tree shows under a namespace, each partitioned topic followed by its partitions.
     * @param {string} tenant tenant name
     * @param {string} ns namespace name
     * @returns {object[]} what each topic is (TopicInfo, orch.md decision 189): the live list when the namespace is
     *     selected, else the last one loaded
     */
    treeTopics(tenant, ns) {
      return tenant === this.sel.tenant && ns === this.sel.namespace
        ? this.topics
        : (this.tree.topics[`${tenant}/${ns}`] ?? []);
    },

    /**
     * Click on a tenant: selects it (and opens it); clicking the selected tenant opens or closes it.
     * Selecting closes the drawer on phones.
     * @param {string} tenant tenant
     */
    clickTreeTenant(tenant) {
      if (this.sel.tenant === tenant && !this.sel.namespace && !this.panelOpen()) {
        this.setTreeOpen(tenant, !this.isTreeOpen(tenant));
        return;
      }
      this.drawerOpen = false;
      this.selectTenant(tenant);
    },

    /**
     * Click on a namespace: selects it (and opens it); clicking the selected namespace opens or closes it.
     * Selecting closes the drawer on phones.
     * @param {string} tenant its tenant
     * @param {string} ns namespace
     */
    async clickTreeNamespace(tenant, ns) {
      const key = `${tenant}/${ns}`;
      if (this.sel.tenant === tenant && this.sel.namespace === ns && !this.sel.topic && !this.panelOpen()) {
        this.setTreeOpen(key, !this.isTreeOpen(key));
        return;
      }
      this.drawerOpen = false;
      if (this.sel.tenant !== tenant) await this.selectTenant(tenant);
      await this.selectNamespace(ns);
    },

    /**
     * Tells whether a topic of the tree is the one selected.
     * @param {string} tenant its tenant
     * @param {string} ns its namespace
     * @param {object} topic what the topic is (TopicInfo)
     * @returns {boolean} whether it is selected
     */
    isTreeTopicSelected(tenant, ns, topic) {
      return (
        this.sel.tenant === tenant &&
        this.sel.namespace === ns &&
        this.sel.topic === topic.name &&
        this.sel.persistent === topic.persistent
      );
    },

    /**
     * Click on a topic of any open namespace; closes the drawer on phones.
     * @param {string} tenant its tenant
     * @param {string} ns its namespace
     * @param {object} topic what the topic is (TopicInfo)
     */
    async clickTreeTopic(tenant, ns, topic) {
      this.drawerOpen = false;
      if (this.sel.tenant !== tenant) await this.selectTenant(tenant);
      if (this.sel.namespace !== ns) await this.selectNamespace(ns);
      await this.selectTopic(topic.name, topic.persistent);
    },

    /**
     * Deletes a topic of any open namespace (a partitioned topic with its partitions), after a confirmation.
     * @param {string} tenant its tenant
     * @param {string} ns its namespace
     * @param {object} topic what the topic is (TopicInfo)
     * @returns {Promise<void>} settles when the topic is deleted or the user cancels
     */
    async deleteTreeTopic(tenant, ns, topic) {
      if (tenant === this.sel.tenant && ns === this.sel.namespace)
        return this.deleteTopic(topic.name, topic.persistent);
      const parts = topic.partitions > 0 ? ` and its ${topic.partitions} partitions` : '';
      if (!confirm(`Delete topic "${topic.name}"${parts}?\nAll messages and subscriptions will be removed.`)) return;
      try {
        await this.api(this.topicUrl({ tenant, namespace: ns, topic: topic.name, persistent: topic.persistent }), {
          method: 'DELETE',
        });
        this.notify(`Topic "${topic.name}" deleted`);
        await this.loadTreeTopics(tenant, ns);
      } catch (e) {
        this.notify('Error: ' + e.message, 'error');
      }
    },
  };
}
