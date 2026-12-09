// Series' posters: TMDB's and TVmaze's, and those kept by Catasonarr (orch.md decision 128).

/**
 * A poster from TMDB or TVmaze (a series not in the library yet), or a grey box when there is none.
 *
 * @param {string} [url] the poster's address
 * @param {string} title the series' title, for the image's text
 * @returns {HTMLElement} the image
 */
function poster(url, title) {
  return url
    ? el('img', { src: smaller(url, 'w342'), alt: title, loading: 'lazy' })
    : el('div', { className: 'poster-missing' });
}

/**
 * TMDB's address of a smaller size of a picture, when it is TMDB's original; others as they are.
 *
 * @param {string} url the picture's address
 * @param {string} size TMDB's size, e.g. w342
 * @returns {string} the address
 */
function smaller(url, size) {
  return url.replace('image.tmdb.org/t/p/original/', `image.tmdb.org/t/p/${size}/`);
}

/**
 * The address of a series' picture kept by Catasonarr (orch.md decision 128), kept a year by the browser.
 *
 * @param {object} s the series
 * @param {string} type poster or fanart
 * @param {string} remote where the picture comes from
 * @returns {string} the address
 */
function coverUrl(s, type, remote) {
  return `/MediaCover/${s.id}/${type}.jpg?v=${mark(remote)}`;
}

/**
 * A series' poster kept by Catasonarr; TMDB's smaller one when Catasonarr has none, a grey box when there is none.
 *
 * @param {object} s the series, with remotePoster
 * @returns {HTMLElement} the image
 */
function seriesPoster(s) {
  if (!s.remotePoster) {
    return el('div', { className: 'poster-missing' });
  }
  const img = el('img', { src: coverUrl(s, 'poster', s.remotePoster), alt: s.title, loading: 'lazy' });
  img.addEventListener('error', () => img.replaceWith(poster(s.remotePoster, s.title)), { once: true });
  return img;
}
