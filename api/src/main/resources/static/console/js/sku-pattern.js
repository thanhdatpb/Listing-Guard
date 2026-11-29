// The chips of the SKU pattern page (ADR-070 §1): a button with data-sku-token puts its token in the field it names (data-sku-target) at the cursor, a button with
// data-sku-example fills the field with the example, and each of them fires "input" so the preview (htmx) is asked again. Without this script the fields are plain text
// inputs and the "Preview" button asks the server. It holds no sentence.
function put(field, text, replace) {
  if (!(field instanceof HTMLInputElement)) {
    return;
  }
  if (replace) {
    field.value = text;
  } else {
    const start = field.selectionStart ?? field.value.length;
    const end = field.selectionEnd ?? field.value.length;
    field.value = field.value.slice(0, start) + text + field.value.slice(end);
    const caret = start + text.length;
    field.setSelectionRange(caret, caret);
  }
  field.focus();
  field.dispatchEvent(new Event('input', { bubbles: true }));
}

document.addEventListener('click', (event) => {
  const chip = event.target.closest('[data-sku-token]');
  if (chip) {
    put(document.getElementById(chip.dataset.skuTarget), chip.dataset.skuToken, false);
    return;
  }
  const example = event.target.closest('[data-sku-example]');
  if (example) {
    put(document.getElementById(example.dataset.skuTarget), example.dataset.skuExample, true);
  }
});
