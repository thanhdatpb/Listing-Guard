// The work queue and the bulk fix (ADR-073). It only improves pages that work without it: the count of open groups beside the menu entry, the buttons that open
// a panel of a card (htmx loads it; a second press closes it), the count of the sets chosen to give to someone, the fields of the chosen bulk operation and the
// list of valid values of the chosen column. No sentence is written here: the templates give the sentences with {n}.

const badge = document.querySelector('[data-queue-badge]');
for (const badge of document.querySelectorAll('[data-queue-badge]')) {
  fetch(badge.dataset.queueBadge, { credentials: 'same-origin', headers: { Accept: 'text/plain' } })
    .then((response) => (response.ok ? response.text() : '0'))
    .then((text) => {
      const count = Number.parseInt(text, 10);
      if (Number.isFinite(count) && count > 0) {
        badge.textContent = badge.dataset.template.replace('{n}', String(count));
        badge.hidden = false;
      }
    })
    .catch(() => { badge.hidden = true; });
}

// a part of the queue that htmx could not load says so where the answer was expected; the button that asked for it stays, to try again
function failed(event) {
  const target = event.detail.target;
  const text = badge?.dataset.failed;
  if (!text || !target?.matches?.('[data-queue-region]')) {
    return;
  }
  const banner = document.createElement('div');
  banner.classList.add('lg-banner', 'lg-banner--error');
  banner.setAttribute('role', 'alert');
  const line = document.createElement('p');
  line.textContent = text;
  banner.append(line);
  target.replaceChildren(banner);
}
document.addEventListener('htmx:responseError', failed);
document.addEventListener('htmx:sendError', failed);
// the console lets htmx show the answer of a refused request; in a part of the queue a refusal is an error page, which has no place inside another page
document.addEventListener('htmx:beforeSwap', (event) => {
  if (event.detail.xhr.status >= 400 && event.detail.target?.matches?.('[data-queue-region]')) {
    event.detail.shouldSwap = false;
    failed(event);
  }
});

// the figures of one rule at a time: asking about another one empties the first, so the page never holds two of them
document.addEventListener('htmx:beforeRequest', (event) => {
  if (event.target.closest?.('[data-rule-impact]')) {
    document.querySelectorAll('[data-impact-slot]').forEach((slot) => { slot.textContent = ''; });
  }
});

// a button that opens a panel of a card: htmx fills the panel; pressed again it empties it, without asking the server
document.addEventListener('htmx:beforeRequest', (event) => {
  const button = event.target.closest?.('[data-queue-toggle]');
  if (!button) {
    return;
  }
  const panel = document.getElementById(button.getAttribute('aria-controls'));
  if (button.getAttribute('aria-expanded') === 'true') {
    event.preventDefault();
    button.setAttribute('aria-expanded', 'false');
    if (panel) {
      panel.textContent = '';
    }
  }
});
document.addEventListener('htmx:afterRequest', (event) => {
  const button = event.target.closest?.('[data-queue-toggle]');
  if (button && event.detail.successful) {
    button.setAttribute('aria-expanded', 'true');
  }
});

function assignCount(form) {
  const rows = [...form.querySelectorAll('input[name="root"]')];
  const chosen = rows.filter((box) => box.checked).length;
  form.querySelectorAll('[data-assign-count]').forEach((label) => {
    label.textContent = label.dataset.template.replace('{n}', String(chosen));
  });
}

document.addEventListener('change', (event) => {
  const target = event.target;
  const assign = target.closest('form[id^="assign-"]');
  if (assign) {
    if (target.matches('[data-select-all]')) {
      assign.querySelectorAll('input[name="root"]').forEach((box) => { box.checked = target.checked; });
    }
    assignCount(assign);
  }
  if (target.matches('input[name="operation"]') && target.closest('#bulk-operations')) {
    showOperation(target.form);
  }
  if (target.matches('[data-fill-column]')) {
    showValues(target);
  }
});

function showOperation(form) {
  const chosen = form.querySelector('input[name="operation"]:checked')?.value;
  form.querySelectorAll('[data-operation-fields]').forEach((block) => {
    block.hidden = !block.dataset.operationFields.split(' ').includes(chosen);
  });
}

function showValues(select) {
  const list = [...document.querySelectorAll('datalist[data-column]')].find((item) => item.dataset.column === select.value);
  const input = document.getElementById('bulk-fill-value');
  if (input && list) {
    input.setAttribute('list', list.id);
  }
}

const bulkForm = document.getElementById('bulk-form');
if (bulkForm) {
  showOperation(bulkForm);
  const column = bulkForm.querySelector('[data-fill-column]');
  if (column) {
    showValues(column);
  }
}

// a button that sends something long: pressed once, it waits
document.addEventListener('submit', (event) => {
  const button = event.submitter;
  if (button?.matches('[data-busy]')) {
    setTimeout(() => { button.disabled = true; button.setAttribute('aria-busy', 'true'); }, 0);
  }
});
