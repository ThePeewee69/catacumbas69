// Building the page: elements, buttons, form fields, tabs, dialogs and the messages at the bottom (toasts).

/**
 * Creates an element.
 *
 * @param {string} tag the tag
 * @param {object} [props] properties, e.g. className, textContent, href; tip is the tooltip (orch.md decision 121)
 * @param {Array<Node|string>} [children] what goes inside
 * @returns {HTMLElement} the element
 */
function el(tag, props = {}, children = []) {
  const node = document.createElement(tag);
  Object.entries(props).forEach(([key, value]) => {
    if (key === 'dataset') {
      Object.assign(node.dataset, value);
    } else if (key === 'tip') {
      node.dataset.tip = value;
    } else if (key.startsWith('on')) {
      node.addEventListener(key.slice(2), value);
    } else if (key.includes('-')) {
      node.setAttribute(key, value);
    } else {
      node[key] = value;
    }
  });
  children.filter((c) => c !== null && c !== undefined).forEach((c) => node.append(c));
  return node;
}

/**
 * How far something is (orch.md decision 172): a bar, its percentage and what it does now.
 *
 * @param {number} percent 0 to 100
 * @param {string} [text] what it does now
 * @returns {HTMLElement} the bar
 */
function progressBar(percent, text = '') {
  return el('div', { className: 'progress-line' }, [
    el('progress', { className: 'progress-bar', max: 100, value: percent, 'aria-label': `${percent} %` }),
    el('span', { className: 'progress-pct', textContent: `${percent} %` }),
    text ? el('span', { className: 'muted progress-text', textContent: text }) : null,
  ]);
}

/**
 * Shows a short message at the bottom right, above any dialog.
 *
 * @param {string} text the message
 * @param {boolean} [error] whether it is an error
 * @param {{label: string, tip: string, on: boolean, onchange: Function, link: object}} [action] a switch beside the
 *   message (orch.md decisions 198, 201: a notice's Notify), given whether it is on when changed; and, with link, a link
 *   (decision 213: its See…)
 */
function toast(text, error = false, action = null) {
  const box = document.getElementById('toast');
  box.replaceChildren(el('span', { textContent: text }));
  if (action) {
    if (action.link) {
      box.append(toastLink(action.link));
    }
    box.append(toggleSwitch(action.label, action.on, action.tip, action.onchange));
  }
  box.classList.toggle('error', error);
  // A popover, in the top layer: shown again, it comes above a dialog opened since (a test's result, say)
  if (box.matches(':popover-open')) {
    box.hidePopover();
  }
  box.showPopover();
  clearTimeout(toast.timer);
  const shown = action ? 10000 : 6000; // a button needs time to be read and pressed
  toast.timer = setTimeout(() => {
    if (box.matches(':popover-open')) {
      box.hidePopover();
    }
  }, shown);
}

/**
 * A message's link; it closes the message, and opens in another tab when a dialog is open, whose work would be left
 * behind (orch.md decision 213).
 *
 * @param {{text: string, href: string, tip: string}} link the link
 * @returns {HTMLElement} the link
 */
function toastLink(link) {
  const node = el('a', { href: link.href, textContent: link.text, tip: link.tip });
  node.addEventListener('click', () => {
    node.target = document.querySelector('dialog[open]') ? '_blank' : '';
    document.getElementById('toast').hidePopover();
  });
  return node;
}

/**
 * A click on the message closes it, and reaches nothing under it (orch.md decision 211); a click on its Notify switch
 * only sets the switch, one on its See… opens it (decision 213), and text being selected in it, to be copied, keeps it. By place, not by target: under an open
 * dialog the browser makes the message inert, and the click would go to what it covers.
 *
 * @param {MouseEvent} event a click anywhere on the page
 */
function closeToastOnClick(event) {
  const box = document.getElementById('toast');
  const on = (node) => {
    const r = node.getBoundingClientRect();
    return event.clientX >= r.left && event.clientX <= r.right && event.clientY >= r.top && event.clientY <= r.bottom;
  };
  // detail 0: the keyboard's click, or a script's
  if (!event.detail || !box?.matches(':popover-open') || !on(box)) {
    return;
  }
  const selection = window.getSelection();
  if (!selection.isCollapsed && box.contains(selection.anchorNode)) {
    return;
  }
  const control = [...box.querySelectorAll('.switch, a')].find(on);
  if (control) {
    if (!box.contains(event.target)) {
      event.preventDefault();
      event.stopPropagation();
      (control.querySelector('input') || control).click();
    }
    return;
  }
  event.preventDefault();
  event.stopPropagation();
  box.hidePopover();
}

document.addEventListener('click', closeToastOnClick, true);

/**
 * A select with options.
 *
 * @param {Array<[string|number, string]>} options value and text of each option
 * @param {string|number} [value] the one chosen
 * @param {object} [props] more properties, e.g. aria-label
 * @returns {HTMLSelectElement} the select
 */
function select(options, value, props = {}) {
  const node = el(
    'select',
    props,
    options.map(([v, t]) => el('option', { value: v, textContent: t })),
  );
  if (value !== undefined) {
    node.value = String(value);
  }
  return node;
}

/**
 * A button with its tooltip.
 *
 * @param {string} text what it says
 * @param {string} tip what it does
 * @param {() => void} onclick what happens on a click
 * @param {string} [className] e.g. primary or danger
 * @returns {HTMLElement} the button
 */
function button(text, tip, onclick, className = '') {
  return el('button', { type: 'button', textContent: text, tip, onclick, className });
}

/**
 * A label and its field, for a form's grid.
 *
 * @param {string} label the label
 * @param {HTMLElement} control the field
 * @returns {Array<HTMLElement>} the label and the field
 */
function formRow(label, control) {
  if (!control.id) {
    control.id = `f-${Math.random().toString(36).slice(2, 9)}`;
  }
  return [el('label', { htmlFor: control.id, textContent: label }), control];
}

/**
 * A text field.
 *
 * @param {string|number} value its value
 * @param {string} tip what it is for
 * @param {object} [props] more properties, e.g. type or placeholder
 * @returns {HTMLInputElement} the field
 */
function textField(value, tip, props = {}) {
  return el('input', { value: value == null ? '' : value, tip, size: 40, autocomplete: 'off', ...props });
}

/**
 * A tick box.
 *
 * @param {boolean} checked whether it is ticked
 * @param {string} tip what it does
 * @returns {HTMLInputElement} the box
 */
function tickBox(checked, tip) {
  return el('input', { type: 'checkbox', checked: Boolean(checked), tip });
}

/**
 * A button with a ▾ beside it that opens its other choices (orch.md decision 204): e.g. Refresh, and Only rescan
 * the folder. The choices close on a click elsewhere, Escape, or once one is chosen.
 *
 * @param {string} label the button's text
 * @param {string} tip its tooltip
 * @param {Function} onclick what it does
 * @param {Array<[string, string, Function]>} choices each other choice: its text, tooltip and what it does
 * @returns {HTMLElement} the button and its choices
 */
function splitButton(label, tip, onclick, choices) {
  const menu = el('div', { className: 'split-menu', hidden: true, role: 'menu' });
  const close = () => {
    menu.hidden = true;
  };
  menu.append(
    ...choices.map(([text, choiceTip, run]) =>
      el('button', {
        type: 'button',
        role: 'menuitem',
        className: 'split-choice',
        textContent: text,
        tip: choiceTip,
        onclick: () => {
          close();
          run();
        },
      }),
    ),
  );
  const more = el('button', {
    type: 'button',
    className: 'split-more',
    textContent: '▾',
    tip: choices.map(([text]) => text).join(' · '),
    'aria-label': `More: ${choices.map(([text]) => text).join(', ')}`,
    onclick: (event) => {
      event.stopPropagation();
      menu.hidden = !menu.hidden;
    },
  });
  document.addEventListener('click', (event) => !menu.contains(event.target) && close());
  document.addEventListener('keydown', (event) => event.key === 'Escape' && close());
  return el('span', { className: 'split-button' }, [button(label, tip, onclick), more, menu]);
}

/**
 * A small on/off switch with its label (orch.md decision 201).
 *
 * @param {string} label beside it
 * @param {boolean} on whether it starts on
 * @param {string} tip its tooltip
 * @param {Function} onchange given whether it is on, when changed
 * @returns {HTMLElement} the switch
 */
function toggleSwitch(label, on, tip, onchange) {
  const input = el('input', { type: 'checkbox', role: 'switch', checked: Boolean(on) });
  input.addEventListener('change', () => onchange(input.checked));
  return el('label', { className: 'switch', tip }, [input, el('span', { textContent: label })]);
}

/**
 * Tabs that are links to pages.
 *
 * @param {Array<[string, string, string, string]>} tabs key, label, address and tooltip of each
 * @param {string} current the key shown
 * @returns {HTMLElement} the tabs
 */
function tabBar(tabs, current) {
  return el(
    'nav',
    { className: 'tabs', 'aria-label': 'Sections' },
    tabs.map(([key, label, href, tip]) =>
      el('a', { href, textContent: label, tip, className: key === current ? 'tab active' : 'tab' }),
    ),
  );
}

/**
 * A modal dialog, removed when closed.
 *
 * @param {string} title its title
 * @param {Array<Node>} content what is inside
 * @param {string} [className] more classes, e.g. wide
 * @returns {HTMLDialogElement} the dialog, shown
 */
function modal(title, content, className = '') {
  const dialog = el('dialog', { className: `browser ${className}`, 'aria-label': title }, [
    el('h2', { textContent: title }),
    ...content,
  ]);
  dialog.addEventListener('close', () => dialog.remove());
  document.body.append(dialog);
  dialog.showModal();
  return dialog;
}
