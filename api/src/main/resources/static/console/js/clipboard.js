// Copies the text of an element to the clipboard (ADR-065; the module form of copy.js). The button names it: data-copy-from="<id>", and says what happened in data-copied and
// data-failed, in the language of the page (ADR-028: this file holds no sentence). The sentence goes to the element with the id copy-status (role="status"). Without a script the
// text is in a read-only field the person can select.
const say = (text) => {
  const status = document.getElementById('copy-status');
  if (status) {
    status.textContent = text;
  }
};

document.addEventListener('click', async (event) => {
  const button = event.target.closest('[data-copy-from]');
  if (!button) {
    return;
  }
  const source = document.getElementById(button.dataset.copyFrom);
  if (!source) {
    return;
  }
  const text = 'value' in source ? source.value : source.textContent;
  try {
    await navigator.clipboard.writeText(text);
    say(button.dataset.copied);
  } catch (error) {
    try {
      source.focus();
      source.select();
      say(document.execCommand('copy') ? button.dataset.copied : button.dataset.failed);
    } catch (second) {
      say(button.dataset.failed);
    }
  }
});
