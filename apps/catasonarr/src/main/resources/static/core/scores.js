// Profiles' cutoffs and custom formats' scores of files and series (orch.md decision 151).

/**
 * The name of a quality profile's cutoff: its quality's, or its group's (orch.md decision 150).
 *
 * @param {object} p the profile
 * @returns {string} e.g. WEBDL-1080p, or WEB 1080p for a group
 */
function cutoffName(p) {
  for (const i of p.items || []) {
    if ((i.quality && i.quality.id === p.cutoff) || (!i.quality && i.id === p.cutoff)) {
      return i.quality ? i.quality.name : i.name;
    }
    const inGroup = (i.items || []).find((q) => q.quality && q.quality.id === p.cutoff);
    if (inGroup) {
      return inGroup.quality.name;
    }
  }
  return String(p.cutoff);
}

/**
 * A quality profile with its cutoff, as the series page shows it (orch.md decision 150).
 *
 * @param {object} p the profile
 * @returns {string} e.g. HD-1080p · until WEBDL-1080p, or HD-1080p · no upgrades
 */
function profileSummary(p) {
  return p.upgradeAllowed ? `${p.name} · until ${cutoffName(p)}` : `${p.name} · no upgrades`;
}

/**
 * A score with its sign, as Sonarr shows it.
 *
 * @param {number} n the score
 * @returns {string} e.g. +50, 0 or −100
 */
function signed(n) {
  if (n > 0) {
    return `+${n}`;
  }
  return n < 0 ? `−${Math.abs(n)}` : '0';
}

/**
 * A score's look: above 0, 0, or below.
 *
 * @param {number} n the score
 * @returns {string} the class
 */
function scoreClass(n) {
  if (n > 0) {
    return 'on';
  }
  return n < 0 ? 'off' : '';
}

/**
 * The points a profile gives each custom format, those that are not 0.
 *
 * @param {object} [profile] the profile
 * @returns {Map<number, {name: string, score: number}>} by format id
 */
function formatPoints(profile) {
  return new Map(
    ((profile && profile.formatItems) || [])
      .filter((f) => f.score !== 0)
      .map((f) => [f.format, { name: f.name, score: f.score }]),
  );
}

/**
 * How a file's score comes about: each of its custom formats with its points in the series' profile.
 *
 * @param {object} f Sonarr's episode file
 * @param {object} [profile] the series' profile
 * @returns {string} the tooltip
 */
function fileScoreTip(f, profile) {
  const points = formatPoints(profile);
  const formats = f.customFormats || [];
  if (!formats.length) {
    return 'No custom format matches this file: its score is 0.';
  }
  const lines = formats.map((c) => `${c.name}: ${signed((points.get(c.id) || { score: 0 }).score)}`);
  return `Score ${signed(f.customFormatScore || 0)}: the points of its custom formats in ${
    profile ? profile.name : 'its profile'
  }\n${lines.join('\n')}`;
}

/**
 * What a file's score is made of (orch.md decision 152): its quality against the profile's cutoff, its score
 * against the score the profile aims for, the custom formats it has with their points and the conditions that
 * matched, the ones with points it lacks and why, and the most in theory.
 *
 * @param {number} id the file
 * @param {string} what the episode, for the title
 */
async function fileScoreDialog(id, what) {
  let sc;
  let formats;
  try {
    [sc, formats] = await Promise.all([
      api('GET', `/api/v1/episodefile/${id}/score`),
      api('GET', '/api/v3/customformat'),
    ]);
  } catch (e) {
    toast(e.message, true);
    return;
  }
  const byId = new Map(formats.map((f) => [f.id, f]));
  const mark = (ok) => el('span', { className: ok ? 'check yes' : 'check no', textContent: ok ? '✓' : '✗' });
  const conditions = (part) => {
    const specs = (byId.get(part.id) || { specifications: [] }).specifications;
    return el(
      'ul',
      { className: 'score-conditions' },
      part.conditions.map((c, i) =>
        el('li', {}, [
          mark(c.satisfied),
          ' ',
          el('span', { textContent: c.name }),
          el('span', { className: 'muted', textContent: specs[i] ? ` — ${conditionText(specs[i])}` : '' }),
        ]),
      ),
    );
  };
  const row = (part) =>
    el('tr', {}, [
      el('td', { className: 'part mark-cell' }, [mark(part.matched)]),
      el('td', { className: 'part' }, [el('div', { textContent: part.name }), conditions(part)]),
      el('td', { className: `part points ${scoreClass(part.points)}`, textContent: signed(part.points) }),
    ]);
  const table = (rows, empty) =>
    rows.length
      ? el('table', { className: 'score-parts' }, [el('tbody', {}, rows.map(row))])
      : el('p', { className: 'muted small', textContent: empty });
  const have = sc.formats.filter((p) => p.matched);
  const lack = sc.formats.filter((p) => !p.matched && p.points > 0).sort((a, b) => b.points - a.points);
  const avoided = sc.formats.filter((p) => !p.matched && p.points < 0);
  const line = (label, ok, text, tip) =>
    el('div', { className: 'score-line', tip }, [mark(ok), ' ', el('strong', { textContent: `${label}: ` }), text]);
  const dialog = modal(
    `Score of ${what}`,
    [
      el('p', { className: 'muted small', textContent: `${sc.relativePath} · profile ${sc.profileName}` }),
      line(
        'Quality',
        sc.qualityMet,
        `${sc.quality}${sc.qualityAllowed ? '' : ' (not allowed in the profile)'} · cutoff ${sc.cutoff}`,
        sc.upgradeAllowed
          ? 'With upgrades, the file is replaced until its quality reaches the cutoff'
          : 'Without upgrades: the cutoff is the worst quality the profile allows',
      ),
      line(
        'Score',
        sc.scoreMet,
        `${signed(sc.score)} of ${signed(sc.untilScore)} aimed for${sc.missingPoints ? ` · ${sc.missingPoints} points short` : ''} · ${signed(sc.maxScore)} at most in theory`,
        `Aimed for: ${sc.upgradeAllowed ? 'the profile’s Upgrade until score' : 'the profile’s minimum score'}. At most: every custom format with points above 0, though not all can come together (e.g. WEB and Bluray)`,
      ),
      el('p', {
        className: sc.cutoffMet ? 'score-verdict met' : 'score-verdict',
        textContent: sc.cutoffMet
          ? 'Cutoff met: no release replaces it unless asked.'
          : sc.upgradable
            ? 'Below the cutoff: a better release replaces it (Wanted → Cutoff unmet).'
            : 'Below the cutoff, but the profile allows no upgrades.',
      }),
      el('h3', { textContent: `Its custom formats (${signed(sc.score)})` }),
      table(have, 'None: no custom format matches this file.'),
      el('h3', { textContent: 'With points, not matched' }),
      table(lack, 'None: every custom format with points above 0 is here, or the profile has none.'),
      avoided.length
        ? el('details', {}, [
            el('summary', { textContent: `Penalties avoided (${avoided.length})` }),
            table(avoided, ''),
          ])
        : null,
      el('p', {
        className: 'muted small',
        textContent: `Release titles are checked against: ${sc.checkedName}${sc.releaseGroup ? ` · group ${sc.releaseGroup}` : ''}`,
      }),
      el('div', { className: 'browser-actions' }, [button('Close', 'Close', () => dialog.close(), 'primary')]),
    ],
    'quality-profile',
  );
}

/**
 * A series' files summed up as Catasonarr's /api/v1/series/scores does: the lowest and the average score, the files
 * by score and by quality, and how many are below the cutoff.
 *
 * @param {object} s the series
 * @param {Array<object>} files its files
 * @returns {object} the summary
 */
function fileSummary(s, files) {
  const byScore = new Map();
  const byQuality = new Map();
  let total = 0;
  files.forEach((f) => {
    const score = f.customFormatScore || 0;
    byScore.set(score, (byScore.get(score) || 0) + 1);
    const name = qualityName(f.quality);
    byQuality.set(name, (byQuality.get(name) || 0) + 1);
    total += score;
  });
  const scores = [...byScore].sort((a, b) => b[0] - a[0]).map(([score, n]) => ({ score, files: n }));
  return {
    seriesId: s.id,
    title: s.title,
    qualityProfileId: s.qualityProfileId,
    files: files.length,
    minScore: scores.length ? scores[scores.length - 1].score : null,
    averageScore: files.length ? Math.round((total * 10) / files.length) / 10 : null,
    cutoffUnmet: files.filter((f) => f.qualityCutoffNotMet).length,
    scores,
    qualities: [...byQuality].sort((a, b) => b[1] - a[1]).map(([name, n]) => ({ name, files: n })),
  };
}

/**
 * How a series' score comes about: its lowest and average file score, its files by score, and the points its
 * profile gives each custom format.
 *
 * @param {object} sum the series' summary (fileSummary, or /api/v1/series/scores)
 * @param {object} [profile] its profile
 * @returns {string} the tooltip
 */
function seriesScoreTip(sum, profile) {
  if (!sum.files) {
    return 'No files yet: no score.';
  }
  const plural = (n) => (n === 1 ? '1 file' : `${n} files`);
  const points = [...formatPoints(profile).values()];
  return [
    `Lowest ${signed(sum.minScore)}, average ${signed(sum.averageScore)} over ${plural(sum.files)}.`,
    sum.scores.map((x) => `${signed(x.score)}: ${plural(x.files)}`).join(' · '),
    profile && points.length
      ? `A file's score is the sum of the points its custom formats have in ${profile.name}: ${points
          .map((x) => `${x.name} ${signed(x.score)}`)
          .join(', ')}.`
      : `${profile ? profile.name : 'Its profile'} gives no custom format any points, so every score is 0.`,
  ].join('\n');
}

/**
 * A series' score: lowest and average, with how it comes about in its tooltip.
 *
 * @param {object} sum the series' summary
 * @param {object} [profile] its profile
 * @returns {HTMLElement} the badge
 */
function seriesScoreBadge(sum, profile) {
  if (!sum.files) {
    return el('span', { className: 'muted', textContent: 'no files', title: seriesScoreTip(sum, profile) });
  }
  return el('span', {
    className: `badge score ${scoreClass(sum.minScore)}`,
    textContent: `${signed(sum.minScore)} · avg ${signed(sum.averageScore)}`,
    title: seriesScoreTip(sum, profile),
  });
}

/**
 * A series' files by quality: e.g. WEBDL-1080p ×10, HDTV-720p ×2.
 *
 * @param {object} sum the series' summary
 * @returns {Array<HTMLElement>} one badge per quality
 */
function qualityBadges(sum) {
  return sum.qualities.map((q) =>
    el('span', {
      className: 'badge',
      textContent: `${q.name} ×${q.files}`,
      title: `${q.files === 1 ? '1 file' : `${q.files} files`} in ${q.name}`,
    }),
  );
}

/**
 * What a series has on disk, on its page: its score and its files by quality, and how many are below the cutoff.
 *
 * @param {object} sum the series' summary
 * @param {object} [profile] its profile
 * @returns {HTMLElement} the line
 */
function onDisk(sum, profile) {
  return el('div', { className: 'on-disk' }, [
    'On disk: ',
    seriesScoreBadge(sum, profile),
    ' ',
    ...qualityBadges(sum),
    sum.cutoffUnmet
      ? el('span', {
          className: 'muted',
          textContent: ` ${sum.cutoffUnmet} below the cutoff`,
          title: 'Files Wanted → Cutoff unmet lists: below the quality or the score the profile upgrades to',
        })
      : null,
  ]);
}
