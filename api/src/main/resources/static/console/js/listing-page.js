// The unified page of a listing (ADR-068). Four small things, none of which the page needs to work (without this file it is a plain form):
//  1. Ctrl/Cmd+S saves (the form is submitted as the save button does it);
//  2. the scroll position and the field that had the focus survive a save (sessionStorage, by the id of the listing; where it is blocked the page just opens at the top);
//  3. a button with data-goto="<input id>" scrolls to that input, gives it the focus and, with data-start and data-end, selects those characters; the field is outlined for a moment;
//  4. leaving a field whose text changed asks the page for a test of the unsaved text (htmx listens for the event "lg-check" on the body and debounces it).
// It holds no sentence: the words of the page are in the markup.
const form = document.getElementById('listing-form');

function store() {
  try {
    return window.sessionStorage;
  } catch (e) {
    return null;
  }
}

if (form) {
  const key = 'lg-listing-' + form.dataset.listing;
  const saved = store();

  // 2. restore what the last save kept
  if (saved) {
    try {
      const raw = saved.getItem(key);
      if (raw) {
        saved.removeItem(key);
        const state = JSON.parse(raw);
        window.scrollTo(0, Number(state.y) || 0);
        const field = state.active ? document.getElementById(state.active) : null;
        if (field && form.contains(field)) {
          field.focus({ preventScroll: true });
          if (typeof field.setSelectionRange === 'function' && Number.isInteger(state.start) && Number.isInteger(state.end)) {
            field.setSelectionRange(state.start, state.end);
          }
        }
      }
    } catch (e) {
      // a storage that cannot be read leaves the page where it opens
    }
  }
  form.addEventListener('submit', (event) => {
    if (event.submitter && event.submitter.dataset.keep === 'false') {
      return;
    }
    if (saved) {
      try {
        const active = document.activeElement;
        saved.setItem(key, JSON.stringify({
          y: window.scrollY,
          active: active && form.contains(active) ? active.id : '',
          start: active && typeof active.selectionStart === 'number' ? active.selectionStart : null,
          end: active && typeof active.selectionEnd === 'number' ? active.selectionEnd : null,
        }));
      } catch (e) {
        // not kept
      }
    }
  });

  // 1. Ctrl/Cmd+S
  document.addEventListener('keydown', (event) => {
    if ((event.ctrlKey || event.metaKey) && !event.altKey && event.key.toLowerCase() === 's') {
      const save = document.getElementById('listing-save');
      if (save && !save.disabled) {
        event.preventDefault();
        form.requestSubmit(save);
      }
    }
  });

  // 4. a field left with new text asks for a test
  const before = new WeakMap();
  form.addEventListener('focusin', (event) => {
    if (event.target instanceof HTMLInputElement || event.target instanceof HTMLTextAreaElement) {
      before.set(event.target, event.target.value);
    }
  });
  form.addEventListener('focusout', (event) => {
    const field = event.target;
    if ((field instanceof HTMLInputElement || field instanceof HTMLTextAreaElement) && !field.readOnly && before.get(field) !== field.value) {
      before.set(field, field.value);
      document.body.dispatchEvent(new CustomEvent('lg-check'));
    }
  });
}

// 3. scroll to the input a finding is about
document.addEventListener('click', (event) => {
  const button = event.target instanceof Element ? event.target.closest('[data-goto]') : null;
  if (!button) {
    return;
  }
  const input = document.getElementById(button.dataset.goto);
  if (!input) {
    return;
  }
  input.scrollIntoView({ block: 'center' });
  input.focus({ preventScroll: true });
  const start = Number.parseInt(button.dataset.start, 10);
  const end = Number.parseInt(button.dataset.end, 10);
  if (Number.isInteger(start) && Number.isInteger(end) && typeof input.setSelectionRange === 'function') {
    const length = input.value.length;
    input.setSelectionRange(Math.min(start, length), Math.min(end, length));
  }
  const wrapper = input.closest('.lg-field');
  if (wrapper) {
    wrapper.classList.add('lg-field--target');
    window.setTimeout(() => wrapper.classList.remove('lg-field--target'), 2500);
  }
});
