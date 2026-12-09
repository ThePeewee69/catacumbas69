// Activity (orch.md decision 122): the queue, the history and the blocklist.

/**
 * The activity: what is downloading, what happened, what is blocked.
 *
 * @param {string} tab queue, history or blocklist
 */
async function activityPage(tab) {
  const tabs = tabBar(
    [
      ['queue', 'Queue', '#/activity', 'What is downloading now, and the releases held back'],
      ['history', 'History', '#/activity/history', 'Grabs, imports, failures and deleted files'],
      ['blocklist', 'Blocklist', '#/activity/blocklist', 'Releases that failed: never grabbed again'],
    ],
    tab,
  );
  if (tab === 'history') {
    historyAll = null; // read again each time the page is opened
    await historyView(tabs);
  } else if (tab === 'blocklist') {
    await blocklistView(tabs);
  } else {
    await queueView(tabs);
  }
}
