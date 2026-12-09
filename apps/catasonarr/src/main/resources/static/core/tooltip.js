// Tooltips (orch.md decision 121): one for the page, shown over what has a data-tip.

/** The one tooltip of the page, in the top layer (a popover), so it also shows over the folder browser. */
const tooltip = document.getElementById('tooltip');

/** What the tooltip describes now, and the timer that shows it. */
let tipped = null;

let tipTimer = null;

/**
 * The control a tooltip describes, for aria-describedby: the element itself, or the field inside its label.
 *
 * @param {HTMLElement} node the element with data-tip
 * @returns {HTMLElement} the control
 */
function tipControl(node) {
  return node.matches('label') ? node.querySelector('input, select') || node : node;
}

/** Hides the tooltip, and forgets a pending one. */
function hideTip() {
  clearTimeout(tipTimer);
  if (tipped) {
    tipControl(tipped).removeAttribute('aria-describedby');
    tipped = null;
  }
  if (tooltip.matches(':popover-open')) {
    tooltip.hidePopover();
  }
}

/**
 * Shows the tooltip of an element after half a second: above it, or below when there is no room above.
 *
 * @param {HTMLElement} node the element with data-tip
 */
function showTip(node) {
  if (node === tipped) {
    return;
  }
  hideTip();
  tipped = node;
  tipTimer = setTimeout(() => {
    if (!node.isConnected || !node.dataset.tip) {
      return;
    }
    tooltip.textContent = node.dataset.tip;
    tooltip.showPopover();
    const box = node.getBoundingClientRect();
    const tip = tooltip.getBoundingClientRect();
    const gap = 8;
    const below = box.top - tip.height - gap < 4;
    const left = Math.min(Math.max(4, box.left + box.width / 2 - tip.width / 2), window.innerWidth - tip.width - 4);
    tooltip.style.left = `${left}px`;
    tooltip.style.top = `${below ? box.bottom + gap : box.top - tip.height - gap}px`;
    tooltip.style.setProperty('--arrow-x', `${box.left + box.width / 2 - left}px`);
    tooltip.dataset.side = below ? 'below' : 'above';
    tipControl(node).setAttribute('aria-describedby', 'tooltip');
  }, 500);
}

document.addEventListener('pointerover', (e) => {
  const node = e.target.closest('[data-tip]');
  if (node) {
    showTip(node);
  } else if (tipped && !tipped.contains(e.target)) {
    hideTip();
  }
});

document.addEventListener('pointerout', (e) => {
  if (tipped && !tipped.contains(e.relatedTarget)) {
    hideTip();
  }
});

document.addEventListener('focusin', (e) => {
  const node = e.target.closest('[data-tip]');
  if (node && e.target.matches(':focus-visible')) {
    showTip(node);
  }
});

document.addEventListener('focusout', hideTip);

document.addEventListener('pointerdown', hideTip);

document.addEventListener('keydown', (e) => {
  if (e.key === 'Escape') {
    hideTip();
  }
});

window.addEventListener('scroll', hideTip, true);

window.addEventListener(
  'scroll',
  (e) => {
    hidePeek();
    if (calendarDayCard && !calendarDayCard.contains(e.target)) {
      closeDayCard();
    }
  },
  true,
);
