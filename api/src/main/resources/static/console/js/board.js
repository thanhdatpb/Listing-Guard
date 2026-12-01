// The boards (ADR-074). It only improves pages that work without it: the print button of the report, and, when htmx swaps the board after a change of period or
// project, the focus put back on the control that asked and a sentence when the answer did not come. No sentence is written here: the templates hold them.

const print = document.querySelector('[data-print]');
if (print) {
  print.hidden = false;
  print.addEventListener('click', () => window.print());
}

const failedBanner = document.getElementById('board-request-failed');
// where the focus was before a swap: the link of a period, or the project picker
let asked = null;

document.body.addEventListener('htmx:beforeRequest', (event) => {
  if (!event.detail.elt?.closest?.('#board')) {
    return;
  }
  const active = document.activeElement;
  asked = { href: active?.getAttribute?.('href'), name: active?.getAttribute?.('name') };
  if (failedBanner) {
    failedBanner.hidden = true;
  }
});

document.body.addEventListener('htmx:afterSettle', () => {
  if (!asked) {
    return;
  }
  const board = document.getElementById('board');
  let target = null;
  if (board && asked.name) {
    target = board.querySelector(`select[name="${CSS.escape(asked.name)}"]`);
  }
  if (board && !target && asked.href) {
    target = board.querySelector(`.lg-board__bar a[href="${CSS.escape(asked.href)}"]`);
  }
  target?.focus();
  asked = null;
});

function failed(event) {
  if (!failedBanner || !asked) {
    return;
  }
  const path = event.detail.pathInfo?.finalRequestPath;
  if (path) {
    failedBanner.querySelector('[data-board-retry]')?.setAttribute('href', path);
  }
  failedBanner.hidden = false;
  asked = null;
}

document.body.addEventListener('htmx:responseError', failed);
document.body.addEventListener('htmx:sendError', failed);

// A table that scrolls is reached with the keyboard: the shared script of the console decides that when the page loads and when the window changes. A table of a
// board gets wider once the font has arrived, and the table under a chart has no size until it is opened, so it is asked again then.
const measureTables = () => window.dispatchEvent(new Event('resize'));
document.fonts?.ready.then(measureTables);
document.addEventListener('toggle', measureTables, true);
