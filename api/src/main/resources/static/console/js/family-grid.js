// The grid of an Amazon product family (ADR-069). Five small things, none of which the page needs to work (without this file it is a plain form):
//  1. a long cell (a bullet, the description, search terms) gets a button that opens its text in the drawer, and the drawer writes it back;
//  2. the cell that has the focus is the one "apply to the family" copies (it names the cell in a hidden field of the form);
//  3. a line of the summary of findings shows only the rows that have that rule (a link to the same page does the same without this script);
//  4. the row of the listing the page was opened for is scrolled to;
//  5. Ctrl/Cmd+S saves.
// It holds no sentence: the words of the page are in the markup (data-i18n-*).
const form = document.getElementById('family-form');
const grid = document.getElementById('family-grid');
const main = document.getElementById('workspace-family');

function rowOf(element) {
  return element.closest('tr[data-row]');
}

function headerOf(cell) {
  const head = grid ? grid.tHead : null;
  return head && head.rows[0] ? head.rows[0].cells[cell.cellIndex] : null;
}

if (form && grid) {
  // 1. the drawer of a long cell
  const drawer = document.getElementById('family-cell-drawer');
  const text = document.getElementById('family-cell-text');
  const label = document.getElementById('family-cell-label');
  const done = document.getElementById('family-cell-done');
  let editing = null;
  // a long cell gets its button here, not in every cell of the markup: sixty-five children make a thousand cells
  const openLabel = form.dataset.i18nOpen || '';
  grid.tBodies[0].querySelectorAll('textarea').forEach((area) => {
    const button = document.createElement('button');
    button.type = 'button';
    button.classList.add('lg-btn', 'lg-btn--small', 'lg-fam-open');
    button.dataset.cellOpen = '';
    button.textContent = openLabel;
    area.after(button);
  });
  grid.addEventListener('click', (event) => {
    const button = event.target.closest('[data-cell-open]');
    if (!button || !drawer || !text) {
      return;
    }
    const cell = button.closest('td');
    editing = cell.querySelector('textarea');
    const head = headerOf(cell);
    const row = rowOf(cell);
    label.textContent = (row ? row.querySelector('code').textContent : '') + ' / ' + (head ? head.querySelector('span').textContent : '');
    text.value = editing.value;
    if (typeof drawer.showModal === 'function' && !drawer.open) {
      drawer.showModal();
      text.focus();
    }
  });
  if (done) {
    done.addEventListener('click', () => {
      if (editing && text) {
        if (editing.value !== text.value) {
          editing.value = text.value;
          editing.dispatchEvent(new Event('input', { bubbles: true }));
        }
        editing = null;
      }
      if (drawer) {
        drawer.close();
      }
    });
  }

  // 2. the cell "apply to the family" is about
  const bar = document.getElementById('family-cellbar');
  const barLabel = document.getElementById('family-cellbar-label');
  const apply = document.getElementById('family-cell-apply');
  const acell = document.getElementById('family-acell');
  if (bar && barLabel && apply && acell) {
    bar.hidden = false;
    grid.addEventListener('focusin', (event) => {
      const input = event.target;
      if (!(input instanceof HTMLElement) || !input.name || !input.name.startsWith('v.')) {
        return;
      }
      const cell = input.closest('td');
      const row = rowOf(input);
      const head = cell ? headerOf(cell) : null;
      if (!cell || !row || !head) {
        return;
      }
      acell.value = row.dataset.row + '|' + head.dataset.key;
      apply.disabled = false;
      const pattern = barLabel.dataset.i18nSelected || '';
      barLabel.textContent = pattern.replace('{0}', row.querySelector('code').textContent).replace('{1}', head.querySelector('span').textContent);
    });
  }

  // 3. the summary of findings filters the rows
  let active = null;
  document.querySelectorAll('[data-rule-filter]').forEach((link) => {
    link.addEventListener('click', (event) => {
      event.preventDefault();
      const id = link.dataset.ruleId;
      active = active === id ? null : id;
      grid.querySelectorAll('tr[data-row]').forEach((row) => {
        row.hidden = active !== null && !(row.dataset.rules || '').split(' ').includes(active);
      });
      document.querySelectorAll('[data-rule-filter]').forEach((other) => {
        other.setAttribute('aria-pressed', String(other.dataset.ruleId === active));
      });
    });
  });

  // 4. the row of the listing that was opened
  const focus = main ? main.dataset.focus : '';
  if (focus) {
    const row = document.getElementById('row-' + focus);
    if (row) {
      row.scrollIntoView({ block: 'center' });
    }
  }

  // 5. Ctrl/Cmd+S
  document.addEventListener('keydown', (event) => {
    if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 's') {
      const save = document.getElementById('family-save');
      if (save) {
        event.preventDefault();
        form.requestSubmit(save);
      }
    }
  });
}
