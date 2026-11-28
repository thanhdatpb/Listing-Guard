// Keyboard shortcuts (ADR-065): an element with data-shortcut="<key>" is focused (a field) or clicked (a link, a button) when the person presses that key outside a field.
// "/" for the search box, "?" for the list of shortcuts, "n" for new... the page chooses by writing the attribute. A shortcut never fires while a field has the focus, with
// Ctrl, Alt or Meta held, or on a page whose element is hidden or disabled; Escape leaves a field. The attribute's own element carries the visible hint (a kbd).
document.addEventListener('keydown', (event) => {
  if (event.defaultPrevented || event.ctrlKey || event.metaKey || event.altKey) {
    return;
  }
  const target = event.target;
  const typing = target instanceof HTMLElement && (target.isContentEditable || /^(INPUT|TEXTAREA|SELECT)$/.test(target.tagName));
  if (typing) {
    if (event.key === 'Escape' && target.matches('input,textarea,select')) {
      target.blur();
    }
    return;
  }
  const open = document.querySelector('dialog[open]');
  const element = [...document.querySelectorAll('[data-shortcut]')].find((candidate) => candidate.dataset.shortcut === event.key);
  if (!element || element.disabled || element.hidden || (open && !open.contains(element))) {
    return;
  }
  event.preventDefault();
  if (element.matches('input,textarea,select')) {
    element.focus();
    if (typeof element.select === 'function') {
      element.select();
    }
  } else {
    element.click();
  }
});
