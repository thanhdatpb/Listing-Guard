// The split-pane Workbench (ADR-081 §2): the state of the interface and nothing else. The server decides what is found, how bad it is and where; this file asks,
// draws the places it is given behind the inputs, and keeps typed text from being lost. It holds no sentence and keeps no listing text in the browser.
const PAUSE = 600;
const LONGEST = 20000;
const HEADER = 'X-Workbench-Listing';

function workbench() {
  return {
    dirty: false,
    drawer: false,
    tab: 'findings', // the tab of the right column
    get onFindings() {
      return this.tab === 'findings';
    },
    get onDuplicates() {
      return this.tab === 'duplicates';
    },
    showFindings() {
      this.tab = 'findings';
    },
    showDuplicates() {
      this.tab = 'duplicates';
    },
    toggle() {
      this.drawer = !this.drawer;
    },
    init() {
      start(this, this.$el);
    },
  };
}

function start(state, root) {
  const marks = new Map(); // input id -> { text, places }
  let baseline = '';
  let checked = '';
  let timer = 0;
  let search = 0;
  let pausedUntil = 0;
  let composing = false;
  let sent = new Map(); // input id -> the text of the last check that was sent
  let leaving = null; // the address of the listing a person asked for while text was unsaved

  const openSku = () => document.getElementById('wb-top')?.getElementsByTagName('h1')[0]?.textContent.trim() ?? '';
  let shown = openSku(); // the SKU in the title of the window
  const form = () => document.getElementById('wb-form');
  const fields = () => (form() ? [...form().querySelectorAll('.hl-textarea')] : []);
  const snapshot = () => JSON.stringify(fields().map((field) => field.value));
  const status = (text) => {
    const line = document.getElementById('wb-status');
    if (line) {
      line.textContent = text;
    }
  };

  function draw(field) {
    const layer = field.previousElementSibling;
    if (!layer) {
      return;
    }
    const known = marks.get(field.id);
    const text = field.value;
    layer.replaceChildren();
    if (!known || text.length > LONGEST) {
      return;
    }
    // while the person types, a place stays only when all the text up to its end is the text that was checked
    let same = 0;
    while (same < text.length && same < known.text.length && text[same] === known.text[same]) {
      same += 1;
    }
    const style = window.getComputedStyle(field);
    for (const name of ['font', 'letterSpacing', 'padding', 'borderWidth', 'textIndent']) {
      layer.style[name] = style[name];
    }
    layer.style.whiteSpace = field instanceof HTMLInputElement ? 'pre' : 'pre-wrap';
    let at = 0;
    for (const [from, to, tone] of known.places) {
      if (to > same || from < at) {
        continue;
      }
      const mark = document.createElement('mark');
      mark.className = tone === 'high' ? 'mark-high' : 'mark-warn';
      mark.textContent = text.slice(from, to);
      layer.append(text.slice(at, from), mark);
      at = to;
    }
    layer.append(`${text.slice(at)}​`);
    layer.scrollTop = field.scrollTop;
    layer.scrollLeft = field.scrollLeft;
  }

  // the places the server gave, for the text it gave them for
  function readMarks(texts) {
    marks.clear();
    for (const item of document.getElementById('wb-marks')?.children ?? []) {
      const field = document.getElementById(item.dataset.input);
      if (field) {
        try {
          marks.set(field.id, { text: texts.get(field.id) ?? field.value, places: JSON.parse(item.dataset.marks) });
        } catch (e) {
          // a place that cannot be read is not drawn
        }
      }
    }
    fields().forEach(draw);
  }

  function count(counter) {
    const field = document.getElementById(counter.dataset.counterFor);
    const mode = counter.dataset.mode;
    if (!field || !form() || (mode !== 'chars' && mode !== 'bytes')) {
      return;
    }
    const used = mode === 'bytes' ? new TextEncoder().encode(field.value.trim()).length : Array.from(field.value.trim()).length;
    const limit = Number.parseInt(counter.dataset.limit, 10);
    const known = Number.isInteger(limit);
    const pattern = form().getAttribute(`data-i18n-${mode}${known ? '' : '-nolimit'}`) || '{0}';
    let text = pattern.replace('{0}', used).replace('{1}', known ? limit : '');
    const over = known && used > limit;
    if (over) {
      text = (form().getAttribute('data-i18n-over') || '{0}').replace('{0}', text);
    }
    counter.textContent = text;
    counter.classList.toggle('wb-over', over);
  }

  // a new pane: what is in its inputs is what is stored, unless the server kept what was typed
  function opened() {
    clearTimeout(timer);
    const kept = form()?.dataset.kept === 'true';
    baseline = kept ? null : snapshot();
    checked = snapshot();
    state.dirty = kept;
    sent = new Map();
    readMarks(new Map());
    root.querySelectorAll('[data-counter-for]').forEach(count);
  }

  function check(forced) {
    clearTimeout(timer);
    if (composing || !document.getElementById('wb-checker')) {
      return;
    }
    const wait = pausedUntil - Date.now();
    if (wait > 0) {
      timer = setTimeout(() => check(forced), wait);
      return;
    }
    const now = snapshot();
    if (!forced && now === checked) {
      return;
    }
    checked = now;
    sent = new Map(fields().map((field) => [field.id, field.value]));
    status('');
    document.body.dispatchEvent(new CustomEvent('wb-check'));
  }

  function later() {
    clearTimeout(timer);
    timer = setTimeout(() => check(false), PAUSE);
  }

  function changed(field) {
    state.dirty = baseline === null || snapshot() !== baseline;
    draw(field);
    root.querySelectorAll(`[data-counter-for="${CSS.escape(field.id)}"]`).forEach(count);
    later();
  }

  function open(address) {
    const url = new URL(address, window.location.href);
    clearTimeout(timer);
    leaving = null;
    state.dirty = false;
    baseline = snapshot();
    window.htmx.ajax('GET', `${url.pathname.replace(/\/$/, '')}/panes${url.search}`, { swap: 'none' });
  }

  function current(id) {
    const sku = openSku();
    if (sku) {
      document.title = document.title.replace(shown, sku);
      shown = sku;
    }
    root.querySelectorAll('.wb-sku').forEach((row) => {
      if (row.dataset.listing === id) {
        row.setAttribute('aria-current', 'page');
      } else {
        row.removeAttribute('aria-current');
      }
    });
    for (const link of document.getElementsByClassName('lang')[0]?.getElementsByTagName('a') ?? []) {
      link.href = link.href.replace(/\/console\/workbench\/[0-9a-f-]{36}(\/panes)?/, `/console/workbench/${id}`);
    }
  }

  // the left column around the open listing, under what is typed in its search box
  function listAgain() {
    const box = document.getElementById('wb-q');
    if (!box || !form()) {
      return;
    }
    const query = new URLSearchParams(new FormData(box.form));
    query.set('listing', form().dataset.listing);
    window.htmx.ajax('GET', `${box.dataset.sidebar}?${query}`, { target: '#wb-skus', swap: 'outerHTML' });
  }

  const isField = (target) => target.classList?.contains('hl-textarea');

  root.addEventListener('input', (event) => {
    if (isField(event.target)) {
      changed(event.target);
    } else if (event.target.id === 'wb-q') {
      clearTimeout(search);
      search = setTimeout(listAgain, 300);
    }
  });
  for (const name of ['keyup', 'paste', 'cut', 'change']) {
    root.addEventListener(name, (event) => {
      if (isField(event.target)) {
        later();
      }
    });
  }
  root.addEventListener('compositionstart', () => {
    composing = true;
  });
  root.addEventListener('compositionend', () => {
    composing = false;
    later();
  });
  root.addEventListener('scroll', (event) => {
    if (isField(event.target)) {
      draw(event.target);
    }
  }, true);

  root.addEventListener('click', (event) => {
    const row = event.target.closest('[data-switch]');
    if (row && event.button === 0 && !event.ctrlKey && !event.metaKey && !event.shiftKey && window.htmx) {
      event.preventDefault();
      state.drawer = false;
      if (state.dirty) {
        leaving = row.href;
        document.getElementById('wb-leave').showModal();
      } else {
        open(row.href);
      }
      return;
    }
    if (event.target.closest('[data-check]')) {
      check(true);
      return;
    }
    const fix = event.target.closest('[data-fix]');
    const target = fix && document.getElementById(fix.dataset.fix);
    if (target && !target.readOnly) {
      target.value = fix.dataset.value;
      target.focus();
      changed(target);
      return;
    }
    const goto = event.target.closest('[data-goto]');
    const field = goto && document.getElementById(goto.dataset.goto);
    if (field) {
      field.scrollIntoView({ block: 'center' });
      field.focus({ preventScroll: true });
      const from = Number.parseInt(goto.dataset.start, 10);
      const to = Number.parseInt(goto.dataset.end, 10);
      if (Number.isInteger(from) && Number.isInteger(to)) {
        field.setSelectionRange(from, to);
      }
    }
  });
  document.getElementById('wb-discard')?.addEventListener('click', () => {
    document.getElementById('wb-leave').close();
    if (leaving) {
      open(leaving);
    }
  });

  document.addEventListener('keydown', (event) => {
    if ((event.ctrlKey || event.metaKey) && !event.altKey && event.key.toLowerCase() === 's') {
      const save = document.getElementById('wb-save');
      if (save && form()) {
        event.preventDefault();
        form().requestSubmit(save);
      }
    }
  });
  window.addEventListener('beforeunload', (event) => {
    if (state.dirty) {
      event.preventDefault();
    }
  });

  document.body.addEventListener('htmx:beforeSwap', (event) => {
    const { xhr, requestConfig } = event.detail;
    const path = requestConfig.path.split('?')[0];
    const about = xhr.getResponseHeader(HEADER);
    if (!about) {
      // a sign-in page or an error: load the whole page; the browser asks first when text is unsaved
      event.detail.shouldSwap = false;
      window.location.assign(path.endsWith('/panes') ? path.slice(0, -'/panes'.length) : window.location.href);
      return;
    }
    if ((path.endsWith('/duplicates') || path.endsWith('/ocr') || path.includes('/feedback/')) && about !== form()?.dataset.listing) {
      event.detail.shouldSwap = false;
    } else if (path.endsWith('/live-check')) {
      if (about !== form()?.dataset.listing) {
        event.detail.shouldSwap = false;
      } else if (xhr.status === 429) {
        pausedUntil = Date.now() + 1000 * (Number.parseInt(xhr.getResponseHeader('Retry-After'), 10) || 1);
        checked = '';
        later();
      }
    }
  });
  document.body.addEventListener('htmx:afterRequest', (event) => {
    const { xhr, requestConfig } = event.detail;
    const path = requestConfig.path.split('?')[0];
    const about = xhr.getResponseHeader(HEADER);
    if (!about) {
      return;
    }
    // htmx swaps the parts out of band before it says the request is over
    queueMicrotask(() => {
      if (path.endsWith('/live-check')) {
        if (about === form()?.dataset.listing && xhr.status === 200) {
          readMarks(sent);
        }
      } else if (path.endsWith('/panes') || path.endsWith('/save')) {
        opened();
        current(about);
        // the right column is new: an open tab of near duplicates asks again, of the listing that is open now
        const tab = document.getElementById('wb-dup-open');
        if (state.tab === 'duplicates' && tab) {
          // (the default of htmx puts the answer inside the target)
          window.htmx.ajax('GET', tab.getAttribute('hx-get'), { target: '#wb-duplicates' });
        }
        // a save changes the title and the risk the list shows
        if (path.endsWith('/save') && xhr.status === 200) {
          listAgain();
        }
      }
    });
  });

  opened();
}

document.addEventListener('alpine:init', () => window.Alpine.data('workbench', workbench));
