// A form with data-unsaved-guard asks the browser to confirm when the person leaves the page with changes that were not sent (ADR-065). The browser writes the question itself, so this
// file holds no sentence. A field with data-unsaved-ignore (a search box next to the form) does not count. The form has data-dirty="true" while it holds a change, for a style or a test.
const forms = document.querySelectorAll('form[data-unsaved-guard]');

for (const form of forms) {
  let sending = false;
  const touched = (event) => {
    if (event.target instanceof Element && event.target.closest('[data-unsaved-ignore]')) {
      return;
    }
    form.dataset.dirty = 'true';
  };
  form.addEventListener('input', touched);
  form.addEventListener('change', touched);
  form.addEventListener('submit', () => { sending = true; });
  form.addEventListener('reset', () => { delete form.dataset.dirty; });
  window.addEventListener('beforeunload', (event) => {
    if (form.dataset.dirty === 'true' && !sending) {
      event.preventDefault();
      event.returnValue = '';
    }
  });
  // a page restored from the back-forward cache starts clean
  window.addEventListener('pageshow', () => { sending = false; });
}
