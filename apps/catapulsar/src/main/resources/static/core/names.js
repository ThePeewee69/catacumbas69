// Names of Pulsar resources, bridges and areas: the characters they may have, cleaned as one types
// (x-name-chars).

/**
 * Characters each kind of name may contain, as the APIs check them: Pulsar names in Catapulsar (topics,
 * subscriptions), Cataponte names (bridges, their subscriptions, areas) and area patterns.
 */
const NAME_RULES = {
  pulsar: { allowed: /[A-Za-z0-9._=:-]/, first: /[A-Za-z0-9_]/ },
  cataponte: { allowed: /[A-Za-z0-9._-]/, first: /[A-Za-z0-9]/ },
  pattern: { allowed: /[A-Za-z0-9._=:*/\n-]/, first: null, dropSpaces: true },
};

/**
 * Replaces the characters a name cannot have (spaces included) with "-", and drops those it cannot start with.
 * In area patterns spaces are dropped instead.
 * @param {string} text typed or pasted text
 * @param {{allowed: RegExp, first: ?RegExp}} rule the name's rule
 * @param {boolean} atStart whether the text goes at the start of the field
 * @returns {string} the text to insert
 */
function cleanNameText(text, rule, atStart) {
  let input = text.replace(/\r\n?/g, '\n');
  if (rule.dropSpaces) input = input.replace(/[ \t]/g, ''); // a space around a pattern is a slip, not a "-"
  let clean = [...input].map((c) => (rule.allowed.test(c) ? c : '-')).join('');
  if (rule.first && atStart) {
    while (clean && !rule.first.test(clean[0])) clean = clean.slice(1);
  }
  return clean;
}

/*
 * x-name-chars="pulsar|cataponte|pattern": as you type or paste, characters the name cannot have become "-"
 * (a space too), and a first character it cannot start with is not written. The API still validates.
 */
document.addEventListener('alpine:init', () => {
  window.Alpine.directive('name-chars', (el, { expression }) => {
    const rule = NAME_RULES[expression] ?? NAME_RULES.pulsar;
    el.addEventListener('beforeinput', (e) => {
      if (e.isComposing || !e.inputType?.startsWith('insert')) return;
      if (e.inputType === 'insertLineBreak' || e.inputType === 'insertParagraph') {
        if (expression !== 'pattern') e.preventDefault();
        return;
      }
      const text = e.data ?? e.dataTransfer?.getData('text/plain') ?? '';
      const start = el.selectionStart ?? el.value.length,
        end = el.selectionEnd ?? start;
      const atStart = start === 0 || (expression === 'pattern' && el.value[start - 1] === '\n');
      const clean = cleanNameText(text, rule, atStart);
      if (clean === text) return;
      e.preventDefault();
      el.setRangeText(clean, start, end, 'end');
      el.dispatchEvent(new Event('input', { bubbles: true }));
    });
  });
});
