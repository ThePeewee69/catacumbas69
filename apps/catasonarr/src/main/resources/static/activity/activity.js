// Activity (orch.md decision 122): the queue, the downloads that need attention and the stalled ones (decision 197),
// the history and the blocklist.

/**
 * The activity: what is downloading, what happened, what is blocked.
 *
 * @param {string} tab queue, attention, stalled, history or blocklist
 */
async function activityPage(tab) {
  let counts = { needsAttention: 0, stalled: 0 };
  try {
    counts = await api('GET', '/api/v1/queue/attention');
  } catch {
    // the tabs go without their numbers
  }
  const tabs = tabBar(
    [
      ['queue', 'Queue', '#/activity', 'What is downloading now, and the releases held back'],
      [
        'attention',
        `Needs attention (${counts.needsAttention})`,
        '#/activity/attention',
        'Downloads that are not fine: an import blocked or failed, a warning, an unknown series; why, file by file',
      ],
      [
        'stalled',
        `Stalled (${counts.stalled})`,
        '#/activity/stalled',
        'Torrents that find no one to download from: their files, seeds, peers and trackers',
      ],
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
  } else if (tab === 'attention') {
    await attentionView(tabs);
  } else if (tab === 'stalled') {
    await stalledView(tabs);
  } else {
    await queueView(tabs);
  }
}
