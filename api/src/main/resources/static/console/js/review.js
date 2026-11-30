// The review (ADR-072). None of it is needed to use the pages: without this file a cell's link loads the page with the box to write about that cell filled in, the
// forms are plain forms, and the bulk button submits. With it: a cell opens a box to write about it; a kept sentence is put into the box; the list of rows is
// filtered as one types; j and k go to the next and the previous row, c writes about the cell that has the focus; "go to the cell" scrolls there and outlines it;
// "next comment" walks the cells that have open comments; a form that was sent cannot be sent twice. It holds no sentence: the words of the pages are in the markup.
const grid = document.getElementById('review-grid');
const dialog = document.getElementById('review-cell-dialog');
let focusedNote = null;
let outlined = null;

function outline(element) {
  if (outlined) {
    outlined.classList.remove('lg-cell-target');
  }
  outlined = element ? element.closest('td') || element.closest('.lg-field') || element : null;
  if (outlined) {
    outlined.classList.add('lg-cell-target');
  }
}

function openCell(note) {
  if (!dialog || typeof dialog.showModal !== 'function') {
    return false;
  }
  dialog.querySelector('[data-cell-listing]').value = note.dataset.noteRow || '';
  dialog.querySelector('[data-cell-column]').value = note.dataset.noteColumn || '';
  dialog.querySelector('[data-cell-place]').textContent = note.dataset.noteLabel || '';
  dialog.showModal();
  dialog.querySelector('textarea').focus();
  dialog.addEventListener('close', () => note.focus(), { once: true });
  return true;
}

document.addEventListener('click', (event) => {
  const note = event.target.closest('a[data-note-row]');
  // on the page of a review a cell's mark writes about the cell; elsewhere it leads to the comments about it
  if (note && dialog && openCell(note)) {
    event.preventDefault();
    return;
  }
  const go = event.target.closest('a[data-goto-cell]');
  if (go) {
    const hash = go.getAttribute('href') || '';
    const target = hash.startsWith('#') ? document.getElementById(hash.slice(1)) : null;
    if (target) {
      event.preventDefault();
      target.scrollIntoView({ block: 'center', inline: 'center' });
      const field = target.closest('td') ? target.closest('td').querySelector('input,textarea,a') : target;
      (field || target).focus({ preventScroll: true });
      outline(target);
    }
  }
});

document.addEventListener('focusin', (event) => {
  const cell = event.target.closest ? event.target.closest('td') : null;
  const note = cell ? cell.querySelector('a[data-note-row]') : null;
  if (note) {
    focusedNote = note;
  }
});

document.addEventListener('change', (event) => {
  const select = event.target.closest ? event.target.closest('select[data-sentence-for]') : null;
  if (!select) {
    return;
  }
  const option = select.options[select.selectedIndex];
  const box = document.getElementById(select.dataset.sentenceFor);
  if (box && option && option.dataset.body) {
    box.value = box.value.trim() ? box.value.trimEnd() + '\n' + option.dataset.body : option.dataset.body;
    box.focus();
  }
});

const filter = document.querySelector('[data-row-filter]');
if (filter) {
  filter.addEventListener('input', () => {
    const wanted = filter.value.trim().toLowerCase();
    document.querySelectorAll('[data-row-item]').forEach((item) => {
      item.hidden = wanted !== '' && !item.dataset.rowItem.toLowerCase().includes(wanted);
    });
  });
}

// j, k, c: the keys shortcuts.js does not carry, because they move in the grid and do not press a button. Never while somebody types, never over a dialog.
document.addEventListener('keydown', (event) => {
  if (!grid || event.defaultPrevented || event.ctrlKey || event.metaKey || event.altKey || document.querySelector('dialog[open]')) {
    return;
  }
  const target = event.target;
  if (target instanceof HTMLElement && (target.isContentEditable || /^(INPUT|TEXTAREA|SELECT)$/.test(target.tagName))) {
    return;
  }
  if (event.key === 'j' || event.key === 'k') {
    const rows = [...grid.querySelectorAll('tr[data-row]')];
    if (!rows.length) {
      return;
    }
    const current = rows.findIndex((row) => row.contains(document.activeElement));
    const next = current < 0 ? 0 : Math.min(rows.length - 1, Math.max(0, current + (event.key === 'j' ? 1 : -1)));
    event.preventDefault();
    rows[next].focus({ preventScroll: true });
    rows[next].scrollIntoView({ block: 'nearest' });
    document.querySelectorAll('[data-row-link]').forEach((link) => {
      if (link.dataset.rowLink === rows[next].dataset.row) {
        link.setAttribute('aria-current', 'true');
      } else {
        link.removeAttribute('aria-current');
      }
    });
    focusedNote = rows[next].querySelector('a[data-note-row]');
  } else if (event.key === 'c' && focusedNote && openCell(focusedNote)) {
    event.preventDefault();
  }
});

// "next comment" on the page of a set or of a listing: the cells (or fields) that have an open comment, one after the other
const nextComment = document.getElementById('review-next-comment');
if (nextComment) {
  const places = () => [...(document.getElementById('family-review')?.querySelectorAll('.lg-threads__item[data-resolved="false"]') || [])]
    .flatMap((thread) => [...thread.querySelectorAll('a[data-goto-cell]')]);
  if (places().length) {
    nextComment.hidden = false;
    let at = -1;
    nextComment.addEventListener('click', () => {
      const found = places();
      at = (at + 1) % found.length;
      found[at].click();
    });
  }
}

// what a confirmation names, filled in as the button that opens it is pressed: how many boxes are ticked in the form it sends (in the sentence and on its button),
// or the text it is about to delete and the form its button sends
document.addEventListener('click', (event) => {
  const opener = event.target.closest ? event.target.closest('[data-dialog-open]') : null;
  const confirmation = opener ? document.getElementById(opener.dataset.dialogOpen) : null;
  if (!confirmation) {
    return;
  }
  const counted = confirmation.querySelector('[data-checked-count]');
  if (counted) {
    const boxes = document.getElementById(counted.dataset.checkedForm)?.querySelectorAll('input[type="checkbox"]:checked') || [];
    const chosen = [...boxes].filter((box) => box.name === counted.dataset.checkedCount).length;
    confirmation.querySelectorAll('[data-template]').forEach((element) => {
      element.textContent = element.dataset.template.replace('{n}', String(chosen));
    });
    confirmation.querySelectorAll('[data-checked-confirm]').forEach((button) => {
      button.disabled = chosen === 0;
    });
  }
  const confirm = confirmation.querySelector('[data-confirm-submit]');
  if (confirm && opener.dataset.confirmForm) {
    confirm.setAttribute('form', opener.dataset.confirmForm);
    const text = confirmation.querySelector('[data-confirm-text]');
    if (text) {
      text.textContent = opener.dataset.confirmDetail || '';
    }
  }
});

// a form that was sent cannot be sent twice: its buttons are locked once the browser has taken what they send. A button marked data-busy in a form that is not
// (the list's one form sends many things) locks only itself.
document.addEventListener('submit', (event) => {
  const form = event.target;
  const pressed = event.submitter && event.submitter.hasAttribute('data-busy') ? event.submitter : null;
  if (!(form instanceof HTMLFormElement) || (!form.hasAttribute('data-busy') && !pressed) || event.defaultPrevented) {
    return;
  }
  window.setTimeout(() => {
    const buttons = !form.hasAttribute('data-busy') ? [pressed]
      : [...form.querySelectorAll('button[type="submit"]'), ...(form.id ? document.querySelectorAll('button[form="' + form.id + '"]') : [])];
    buttons.forEach((button) => {
      button.disabled = true;
      button.setAttribute('aria-busy', 'true');
    });
  }, 0);
});
