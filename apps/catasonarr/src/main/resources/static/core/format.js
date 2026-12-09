// Sizes, dates, time spans, episode codes and quality names as the pages show them.

/**
 * A short, stable mark of a text, so a picture's address changes when its source does.
 *
 * @param {string} text e.g. the picture's source
 * @returns {string} the mark
 */
function mark(text) {
  let h = 0;
  for (const c of text) {
    h = (Math.imul(31, h) + c.codePointAt(0)) | 0;
  }
  return (h >>> 0).toString(36);
}

/**
 * Bytes as GB or TB.
 *
 * @param {number} bytes the bytes
 * @returns {string} e.g. 1.2 TB
 */
function size(bytes) {
  if (bytes === null || bytes === undefined) {
    return '?';
  }
  const tb = bytes / 1024 ** 4;
  return tb >= 1 ? `${tb.toFixed(1)} TB` : `${(bytes / 1024 ** 3).toFixed(1)} GB`;
}

/**
 * A date in the user's format.
 *
 * @param {string} [iso] the date
 * @returns {string} the date, or a dash
 */
function date(iso) {
  return iso ? new Date(iso).toLocaleDateString() : '—';
}

/**
 * A quality's name.
 *
 * @param {object} [q] Sonarr's quality ({quality, revision})
 * @returns {string} e.g. WEBDL-1080p, or WEBDL-1080p v2
 */
function qualityName(q) {
  if (!q || !q.quality) {
    return '—';
  }
  const v = q.revision && q.revision.version > 1 ? ` v${q.revision.version}` : '';
  return `${q.quality.name}${v}`;
}

/**
 * An episode's number.
 *
 * @param {object} [e] the episode
 * @returns {string} e.g. S01E02
 */
function episodeCode(e) {
  if (!e) {
    return '';
  }
  const two = (n) => String(n).padStart(2, '0');
  return `S${two(e.seasonNumber)}E${two(e.episodeNumber)}`;
}

/**
 * Bytes as MB, GB or TB.
 *
 * @param {number} bytes the bytes
 * @returns {string} e.g. 850 MB
 */
function bytes(bytes) {
  if (bytes == null) {
    return '?';
  }
  return bytes < 1024 ** 3 ? `${Math.round(bytes / 1024 ** 2)} MB` : size(bytes);
}

/**
 * A date and time in the user's format.
 *
 * @param {string} [iso] the time
 * @returns {string} the time, or a dash
 */
function dateTime(iso) {
  return iso ? new Date(iso).toLocaleString() : '—';
}

/**
 * A time span in words.
 *
 * @param {number} ms milliseconds
 * @returns {string} e.g. 85 ms, 3.2 s, 4 min 10 s, 2 h 5 min
 */
function span(ms) {
  if (ms == null) {
    return '—';
  }
  if (ms < 1000) {
    return `${Math.round(ms)} ms`;
  }
  const s = ms / 1000;
  if (s < 60) {
    return `${s.toFixed(s < 10 ? 1 : 0)} s`;
  }
  const m = Math.floor(s / 60);
  if (m < 60) {
    return `${m} min ${Math.round(s % 60)} s`;
  }
  return `${Math.floor(m / 60)} h ${m % 60} min`;
}

/**
 * When something happens or happened, from now.
 *
 * @param {string} iso the time
 * @returns {string} e.g. in 3 min, 5 s ago
 */
function fromNow(iso) {
  if (!iso) {
    return '—';
  }
  const ms = new Date(iso).getTime() - Date.now();
  return ms >= 0 ? `in ${span(ms)}` : `${span(-ms)} ago`;
}

/**
 * Saves a text as a file in the browser's downloads.
 *
 * @param {string} name the file's name
 * @param {string} text its content
 */
function download(name, text) {
  const url = URL.createObjectURL(new Blob([text], { type: 'application/yaml' }));
  const a = el('a', { href: url, download: name });
  document.body.append(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
