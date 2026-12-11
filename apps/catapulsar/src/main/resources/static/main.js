// Catapulsar's page (orch.md decision 167): the Alpine component joined from each area's part, and the start. This
// file is listed last in index.html: the others only declare; it puts the page's pieces in place and starts Alpine.

/* exported app */
/**
 * The Alpine component of the whole page (`<body x-data="app()">`): each area's part (state and methods) joined in
 * one object, as it was written in one before.
 *
 * @returns {object} the component
 */
function app() {
  return joinParts([
    startPart(),
    statePart(),
    overviewPart(),
    settingsPart(),
    refreshPart(),
    bridgesPart(),
    topicsPart(),
    treePart(),
    auditPart(),
    consumersPart(),
    housekeepingPart(),
    backupsPart(),
    alertsPart(),
    sessionPart(),
    messagesPart(),
    apiPart(),
    areasPart(),
    bridgeFormPart(),
    formatPart(),
  ]);
}

/**
 * Joins the parts of the component into one object; a name in two parts is a mistake, so it stops the page.
 *
 * @param {object[]} parts the areas' parts
 * @returns {object} the component
 */
function joinParts(parts) {
  const joined = {};
  for (const part of parts) {
    for (const name of Object.keys(part)) {
      if (name in joined) {
        throw new Error(`${name} is in two parts of the page`);
      }
    }
    Object.defineProperties(joined, Object.getOwnPropertyDescriptors(part));
  }
  return joined;
}

/**
 * The part that starts the page: Alpine calls its init() once.
 *
 * @returns {object} the part
 */
function startPart() {
  return {
    /**
     * Starts the page: alert badge, shared refresh interval and timer, tenants, the tree nodes left open and the overview. Alpine calls it once.
     */
    async init() {
      this.loadSession();
      this.startAlertBadge();
      await this.loadRefreshInterval();
      this.scheduleRefresh();
      this.loadUrlSetting(this.grafana); // the links to Grafana
      await this.loadTenants();
      this.loadOpenTreeNodes();
      await this.loadOverview();
    },
  };
}

includePieces();
