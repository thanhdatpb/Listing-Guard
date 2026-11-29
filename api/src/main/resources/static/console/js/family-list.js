// The list by family (ADR-069 §2): a button on a family row opens and closes the rows of its children. The children are fetched by htmx the first time (the button asks for
// them with the event "family-expand") and kept in the table after that; without a script the SKU of the family is a link to its page. It holds no sentence.
document.addEventListener('click', (event) => {
  const button = event.target.closest('[data-family-toggle]');
  if (!button) {
    return;
  }
  const root = button.dataset.root;
  const children = document.querySelectorAll('tr[data-child-of="' + root + '"]');
  if (children.length > 0) {
    const open = button.getAttribute('aria-expanded') === 'true';
    children.forEach((row) => {
      row.hidden = open;
    });
    button.setAttribute('aria-expanded', String(!open));
    return;
  }
  if (window.htmx) {
    button.setAttribute('aria-expanded', 'true');
    window.htmx.trigger(button, 'family-expand');
  }
});
