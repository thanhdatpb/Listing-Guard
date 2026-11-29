// The tab "Yêu cầu của template" (ADR-071): the one drawer in which a column is marked is filled from the button of the row that opened it, and a form that was sent locks its
// buttons so a second click cannot send it twice. dialog.js opens and closes the drawer and gives the focus back. This file holds no sentence: every word is in the page.
document.addEventListener('click', (event) => {
  const button = event.target.closest('[data-req-edit]');
  if (!button) {
    return;
  }
  const form = document.getElementById('req-form');
  if (!form) {
    return;
  }
  const data = button.dataset;
  form.elements.column.value = data.key || '';
  const level = data.level && data.level !== 'NONE' ? data.level : 'REQUIRED';
  form.elements.level.value = level;
  form.elements.parent.checked = data.parent === 'true';
  form.elements.reason.value = '';
  form.querySelector('[data-req-header]').textContent = data.header || '';
  const file = form.querySelector('[data-req-file]');
  file.hidden = !data.raw;
  file.querySelector('[data-req-raw]').textContent = data.raw || '';
  form.querySelector('[data-req-clear]').hidden = data.manual !== 'true';
  const note = form.querySelector('[data-req-mark]');
  note.hidden = data.manual !== 'true';
  note.querySelector('[data-req-mark-reason]').textContent = data.reason || '';
});

document.addEventListener('submit', (event) => {
  const form = event.target;
  if (!(form instanceof HTMLFormElement) || !form.hasAttribute('data-req-form')) {
    return;
  }
  // after the browser has taken the submitter (its formaction and value), so the clear button still sends what it means
  setTimeout(() => {
    form.setAttribute('aria-busy', 'true');
    form.querySelectorAll('button[type=submit]').forEach((button) => {
      button.disabled = true;
    });
  }, 0);
});
