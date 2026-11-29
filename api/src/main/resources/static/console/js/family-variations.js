// The page of a set with variations (ADR-070): counts the children that were chosen to stop (a checkbox with data-stop-child) and says so in the confirmation, keeps its two
// buttons off while none is chosen, and scrolls the row of a child that was just added into view. Without this script the buttons work and the server says when none was chosen.
// It holds no sentence: the text of the count is the one of its element (data-template, with {n}).
const boxes = () => Array.from(document.querySelectorAll('input[data-stop-child]'));

function update() {
  const count = boxes().filter((box) => box.checked).length;
  const label = document.getElementById('family-stop-count');
  if (label && label.dataset.template) {
    label.textContent = label.dataset.template.replace('{n}', String(count));
  }
  for (const id of ['family-stop-confirm', 'family-resume-confirm']) {
    const button = document.getElementById(id);
    if (button) {
      button.disabled = count === 0;
    }
  }
}

document.addEventListener('change', (event) => {
  if (event.target instanceof HTMLInputElement && event.target.matches('input[data-stop-child]')) {
    update();
  }
});
document.addEventListener('click', (event) => {
  if (event.target.closest('#family-stop-open')) {
    update();
  }
});

// the row of the first child that was added: the page was opened with ?focus=<id>
const params = new URLSearchParams(window.location.search);
if (params.get('added')) {
  const row = document.getElementById(`row-${params.get('focus')}`);
  if (row) {
    row.scrollIntoView({ block: 'center' });
  }
}
update();
