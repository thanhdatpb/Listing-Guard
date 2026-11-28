// Dialogs, drawers and toasts (ADR-065). The native <dialog> traps the focus, closes on Escape and makes the page behind it inert; this file only opens one from a button
// (data-dialog-open="<id>"), closes it from a button (data-dialog-close), closes it on a click on the dimmed backdrop, gives the focus back to the button that opened it, and removes a
// toast whose button has data-toast-dismiss. It holds no sentence.
let opener = null;

document.addEventListener('click', (event) => {
  const target = event.target;
  const open = target.closest('[data-dialog-open]');
  if (open) {
    const dialog = document.getElementById(open.dataset.dialogOpen);
    if (dialog && typeof dialog.showModal === 'function' && !dialog.open) {
      opener = open;
      dialog.showModal();
    }
    return;
  }
  const close = target.closest('[data-dialog-close]');
  if (close) {
    close.closest('dialog')?.close();
    return;
  }
  const dismiss = target.closest('[data-toast-dismiss]');
  if (dismiss) {
    dismiss.parentElement?.remove();
    return;
  }
  // the backdrop is the dialog element itself: a click that lands on it, outside its box
  if (target instanceof HTMLDialogElement && target.open) {
    const box = target.getBoundingClientRect();
    const inside = event.clientX >= box.left && event.clientX <= box.right && event.clientY >= box.top && event.clientY <= box.bottom;
    if (!inside) {
      target.close();
    }
  }
});

// "close" does not bubble: listen in the capture phase
document.addEventListener('close', (event) => {
  if (event.target instanceof HTMLDialogElement && opener) {
    opener.focus();
    opener = null;
  }
}, true);
