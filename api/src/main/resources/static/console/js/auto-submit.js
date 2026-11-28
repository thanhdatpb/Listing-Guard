// A select or a field with data-autosubmit sends its form when the person changes it (ADR-065): the scope switcher, a page size. The form is a plain GET form that works without this
// file (the page puts a button in a noscript element). It holds no sentence.
document.addEventListener('change', (event) => {
  const field = event.target;
  if (field instanceof Element && field.matches('[data-autosubmit]') && field.form) {
    field.form.requestSubmit();
  }
});
