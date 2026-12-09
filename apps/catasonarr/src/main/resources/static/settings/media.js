// Settings → Media management: naming, folders, importing and files.

/**
 * Media management: the naming of episode files and folders, importing, and the quality profiles, each in its
 * sub-tab (orch.md decision 150).
 *
 * @param {HTMLElement} tabs the settings' tabs
 * @param {string} sub the sub-tab shown: naming, importing or quality
 */
async function mediaSettings(tabs, sub) {
  const open = (key) => {
    keepSubTab('media', key);
    mediaSettings(tabs, key);
  };
  const subTabs = subTabBar(MEDIA_SUBTABS, sub, open, 'Media management');
  onChange = null; // the forms are not drawn again while they are being changed
  if (sub === 'quality') {
    await qualityProfilesSettings(tabs, subTabs, () => mediaSettings(tabs, sub));
    return;
  }
  if (sub === 'formats') {
    await customFormatsSettings(tabs, subTabs, () => mediaSettings(tabs, sub));
    return;
  }
  if (sub === 'qualities') {
    await qualitiesSettings(tabs, subTabs);
    return;
  }
  const forms = {
    naming: () =>
      settingsForm(
        'Episode naming',
        'Sonarr’s tokens, e.g. {Series Title} - S{season:00}E{episode:00} - {Episode Title} {Quality Full}.',
        '/api/v3/config/naming',
        [
          {
            key: 'renameEpisodes',
            label: 'Rename episodes',
            type: 'bool',
            tip: 'Name imported files with the formats below; off keeps the release’s name',
          },
          {
            key: 'standardEpisodeFormat',
            label: 'Standard episode format',
            type: 'text',
            tip: 'The name of a standard series’ episode file',
          },
          {
            key: 'dailyEpisodeFormat',
            label: 'Daily episode format',
            type: 'text',
            tip: 'The name of a daily series’ episode file',
          },
          {
            key: 'animeEpisodeFormat',
            label: 'Anime episode format',
            type: 'text',
            tip: 'The name of an anime episode file',
          },
          {
            key: 'multiEpisodeStyle',
            label: 'Multi-episode style',
            type: 'select',
            tip: 'How a file of several episodes is numbered',
            options: [
              [0, 'Extend: S01E01-02-03'],
              [1, 'Duplicate: S01E01.S01E02'],
              [2, 'Repeat: S01E01E02E03'],
              [3, 'Scene: S01E01-E02-E03'],
              [4, 'Range: S01E01-03'],
              [5, 'Prefixed range: S01E01-E03'],
            ],
          },
          {
            key: 'seriesFolderFormat',
            label: 'Series folder format',
            type: 'text',
            tip: 'The name of a new series’ folder',
          },
          {
            key: 'seasonFolderFormat',
            label: 'Season folder format',
            type: 'text',
            tip: 'The name of a season’s folder',
          },
          {
            key: 'specialsFolderFormat',
            label: 'Specials folder format',
            type: 'text',
            tip: 'The name of the specials’ folder',
          },
          {
            key: 'replaceIllegalCharacters',
            label: 'Replace illegal characters',
            type: 'bool',
            tip: 'Replace characters a file name cannot hold; off deletes them',
          },
          {
            key: 'colonReplacementFormat',
            label: 'Colon replacement',
            type: 'select',
            tip: 'What a colon in a title becomes',
            options: [
              [0, 'Delete'],
              [1, 'Dash'],
              [2, 'Space dash'],
              [3, 'Space dash space'],
              [4, 'Smart'],
              [5, 'Custom'],
            ],
          },
          {
            key: 'customColonReplacementFormat',
            label: 'Custom colon replacement',
            type: 'text',
            tip: 'With Custom, what a colon becomes',
          },
        ],
        // A new naming renames nothing by itself: it offers to show what a rename would change (decision 147)
        (before, after) => {
          const formats = [
            'renameEpisodes',
            'standardEpisodeFormat',
            'dailyEpisodeFormat',
            'animeEpisodeFormat',
            'multiEpisodeStyle',
            'replaceIllegalCharacters',
            'colonReplacementFormat',
          ];
          const folders = ['seriesFolderFormat', 'seasonFolderFormat', 'specialsFolderFormat'];
          if ([...formats, ...folders].some((k) => before[k] !== after[k])) {
            Object.assign(before, after);
            namingChanged();
          }
        },
      ),
    importing: () =>
      settingsForm(
        'Importing',
        'What happens when files are imported, replaced or go missing.',
        '/api/v3/config/mediamanagement',
        [
          {
            key: 'recycleBin',
            label: 'Recycle bin',
            type: 'text',
            tip: 'Where replaced and deleted files go (/data/.recycle); empty deletes them at once',
          },
          {
            key: 'recycleBinCleanupDays',
            label: 'Recycle bin days',
            type: 'number',
            tip: 'Days a file stays in the recycle bin; 0 keeps it for ever',
          },
          {
            key: 'downloadPropersAndRepacks',
            label: 'Propers and repacks',
            type: 'select',
            tip: 'Whether a proper or repack replaces the file',
            options: [
              ['preferAndUpgrade', 'Prefer and upgrade'],
              ['doNotUpgrade', 'Do not upgrade automatically'],
              ['doNotPrefer', 'Do not prefer'],
            ],
          },
          {
            key: 'episodeTitleRequired',
            label: 'Episode title required',
            type: 'select',
            tip: 'Wait for the episode’s title before importing (for 48 h after it airs)',
            options: [
              ['always', 'Always'],
              ['bulkSeasonReleases', 'Only for bulk season releases'],
              ['never', 'Never'],
            ],
          },
          {
            key: 'importExtraFiles',
            label: 'Import extra files',
            type: 'bool',
            tip: 'Import the subtitles and other files next to the episode',
          },
          {
            key: 'extraFileExtensions',
            label: 'Extra file extensions',
            type: 'text',
            tip: 'Which extras, separated by commas, e.g. srt,ass,nfo',
          },
          {
            key: 'skipFreeSpaceCheckWhenImporting',
            label: 'Skip the free space check',
            type: 'bool',
            tip: 'Import even when the disk looks full',
          },
          {
            key: 'minimumFreeSpaceWhenImporting',
            label: 'Minimum free space (MB)',
            type: 'number',
            tip: 'Do not import when less than this would be left',
          },
          {
            key: 'autoUnmonitorPreviouslyDownloadedEpisodes',
            label: 'Unmonitor deleted episodes',
            type: 'bool',
            tip: 'Stop looking for an episode whose file was deleted outside Catasonarr',
          },
          {
            key: 'createEmptySeriesFolders',
            label: 'Create empty series folders',
            type: 'bool',
            tip: 'Create a series’ folder at the rescan, even with no files',
          },
          {
            key: 'deleteEmptyFolders',
            label: 'Delete empty folders',
            type: 'bool',
            tip: 'Delete empty season folders at the rescan',
          },
        ],
      ),
  };
  settingsView(tabs, subTabs, await forms[sub]());
}
