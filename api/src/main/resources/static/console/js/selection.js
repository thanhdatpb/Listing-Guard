// The selection of the rows of a table (ADR-065): "select all on this page", the half-checked state, the count, the bar of bulk actions and "select all that match the filter".
// The markup is components/data.html: a [data-select-all] checkbox in the header, a [data-select-row] checkbox in each row, a [data-selection-bar] with its count, and a form around them.
// The sentences are in data-i18n-* attributes of the bar ({n} stands for the number); this file holds none. Without it the checkboxes and the buttons still work as a plain form.
const scopeOf = (element) => element.closest('form') || element.closest('[data-selection-scope]') || document;

const fill = (template, n) => (template || '').replace('{n}', String(n));

function update(scope) {
  const rows = [...scope.querySelectorAll('[data-select-row]')];
  const checked = rows.filter((row) => row.checked).length;
  const all = scope.querySelector('[data-select-all]');
  const bar = scope.querySelector('[data-selection-bar]');
  const filterInput = scope.querySelector('[data-select-filter-input]');
  const inFilter = Boolean(filterInput) && !filterInput.disabled;
  if (all) {
    all.checked = rows.length > 0 && checked === rows.length;
    all.indeterminate = checked > 0 && checked < rows.length;
  }
  for (const row of rows) {
    const line = row.closest('tr');
    if (line) {
      line.setAttribute('aria-selected', String(row.checked));
    }
  }
  if (!bar) {
    return;
  }
  const total = Number(bar.dataset.total || rows.length);
  const count = bar.querySelector('[data-selection-count]');
  if (count) {
    count.textContent = inFilter ? fill(bar.dataset.i18nFilter, total)
      : checked === 0 ? bar.dataset.i18nNone : fill(bar.dataset.i18nCount, checked);
  }
  bar.classList.toggle('lg-bulkbar--active', checked > 0);
  const more = bar.querySelector('[data-selection-more]');
  if (more) {
    more.hidden = inFilter || !(bar.dataset.filterAllowed === 'true' && rows.length > 0 && checked === rows.length && total > rows.length);
  }
  const clear = bar.querySelector('[data-select-clear]');
  if (clear) {
    clear.hidden = checked === 0;
  }
}

document.addEventListener('change', (event) => {
  const target = event.target;
  if (!(target instanceof HTMLInputElement)) {
    return;
  }
  const scope = scopeOf(target);
  if (target.matches('[data-select-all]')) {
    for (const row of scope.querySelectorAll('[data-select-row]')) {
      row.checked = target.checked;
    }
  } else if (!target.matches('[data-select-row]')) {
    return;
  }
  const filterInput = scope.querySelector('[data-select-filter-input]');
  if (filterInput) {
    filterInput.disabled = true;
  }
  update(scope);
});

document.addEventListener('click', (event) => {
  const button = event.target.closest('[data-select-filter],[data-select-clear]');
  if (!button) {
    return;
  }
  const scope = scopeOf(button);
  const filterInput = scope.querySelector('[data-select-filter-input]');
  if (button.matches('[data-select-filter]') && filterInput) {
    filterInput.disabled = false;
  } else {
    for (const row of scope.querySelectorAll('[data-select-row]')) {
      row.checked = false;
    }
    if (filterInput) {
      filterInput.disabled = true;
    }
  }
  update(scope);
});

// a table that htmx replaced, or the page restored by the back button, shows its rows unchecked or as the browser kept them: count them again
const refresh = () => { for (const bar of document.querySelectorAll('[data-selection-bar]')) { update(scopeOf(bar)); } };
document.addEventListener('htmx:afterSwap', refresh);
window.addEventListener('pageshow', refresh);
refresh();
