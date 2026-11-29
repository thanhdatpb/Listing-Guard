// The lists of valid values of a template (ADR-071): a column that has a list is an input with a datalist, so the person can pick a value, and still type or paste any
// text. A value that is not in the list is said at once (the same comparison the audit makes: the text without the spaces at its ends, case as written), by a note under
// the input that has a shape and a word and by aria-invalid on the input. The word is in a data-i18n-invalid attribute of the datalist; this file holds no sentence.
function check(input) {
  const list = input.list;
  if (!list) {
    return;
  }
  const value = input.value.trim();
  const bad = value !== '' && !Array.from(list.options, (option) => option.value).includes(value);
  let note = input.nextElementSibling;
  if (note && !note.classList.contains('lg-fam-invalid')) {
    note = null;
  }
  if (!bad) {
    input.removeAttribute('aria-invalid');
    note?.remove();
    return;
  }
  input.setAttribute('aria-invalid', 'true');
  if (!note) {
    note = document.createElement('span');
    note.className = 'lg-fam-invalid';
    note.setAttribute('role', 'status');
    const icon = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    icon.setAttribute('class', 'lg-icon');
    icon.setAttribute('width', '16');
    icon.setAttribute('height', '16');
    icon.setAttribute('aria-hidden', 'true');
    icon.setAttribute('focusable', 'false');
    const use = document.createElementNS('http://www.w3.org/2000/svg', 'use');
    use.setAttribute('href', '#lg-i-warn');
    icon.appendChild(use);
    const text = document.createElement('span');
    text.textContent = list.dataset.i18nInvalid || '';
    note.append(icon, text);
    input.insertAdjacentElement('afterend', note);
  }
}

document.addEventListener('change', (event) => {
  if (event.target instanceof HTMLInputElement) {
    check(event.target);
  }
}, true);

document.addEventListener('input', (event) => {
  // a paste or a pick lands as an input event; the note follows without waiting for the field to be left
  if (event.target instanceof HTMLInputElement && event.target.getAttribute('aria-invalid') === 'true') {
    check(event.target);
  }
});

function checkAll() {
  document.querySelectorAll('input[list]').forEach(check);
}

if (document.readyState === 'loading') {
  document.addEventListener('DOMContentLoaded', checkAll);
} else {
  checkAll();
}
