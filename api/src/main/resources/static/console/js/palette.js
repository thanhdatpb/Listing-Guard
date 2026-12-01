// The quick search of the workspace console (ADR-075). Ctrl+K or Cmd+K (also while typing) or the button of the bar opens the dialog; the arrows choose, Enter opens,
// Escape closes (the native dialog) and the focus goes back where it was. The pages offered are the links of the menu of this document, so nobody is offered a page their
// menu does not have; the commands are in the template of the dialog; the listings come from the server, which keeps them to the projects the person may see.
// No sentence is written here: the dialog gives them in data- attributes.
const dialog = document.getElementById('console-palette');
if (dialog) {
  const input = dialog.querySelector('[role="combobox"]');
  const list = dialog.querySelector('[role="listbox"]');
  const status = dialog.querySelector('[data-palette-status]');
  let chosen = 0;
  let timer = 0;
  let request = null;
  let returnTo = null;

  const plain = (text) => text.normalize('NFD').replace(/\p{M}/gu, '').replace(/đ/gi, 'd').toLowerCase().trim();

  function localEntries() {
    const links = [...document.querySelectorAll('a.app-nav__link')].map((link) => {
      const copy = link.cloneNode(true);
      copy.querySelectorAll('.lg-chip').forEach((chip) => chip.remove());
      return { href: link.getAttribute('href'), text: copy.textContent.trim(), words: '' };
    });
    const commands = [...dialog.querySelector('[data-palette-commands]').content.querySelectorAll('a')]
      .map((link) => ({ href: link.getAttribute('href'), text: link.textContent.trim(), words: link.dataset.words || '' }));
    return [...commands, ...links];
  }

  function option(href, main, note, title) {
    const item = document.createElement('li');
    item.setAttribute('role', 'option');
    item.classList.add('lg-palette__option');
    item.dataset.href = href;
    if (title) {
      item.title = title;
    }
    const first = document.createElement('span');
    first.classList.add('lg-palette__main');
    first.textContent = main;
    item.append(first);
    if (note) {
      const second = document.createElement('span');
      second.classList.add('lg-palette__note');
      second.textContent = note;
      item.append(second);
    }
    return item;
  }

  function choose(index) {
    const options = [...list.children];
    chosen = options.length ? (index + options.length) % options.length : 0;
    options.forEach((item, i) => {
      item.id = `console-palette-option-${i}`;
      item.setAttribute('aria-selected', String(i === chosen));
    });
    if (options.length) {
      input.setAttribute('aria-activedescendant', options[chosen].id);
      options[chosen].scrollIntoView({ block: 'nearest' });
    } else {
      input.removeAttribute('aria-activedescendant');
    }
  }

  function render(listings, note) {
    const query = plain(input.value);
    const words = query.split(/\s+/).filter(Boolean);
    const local = localEntries().filter((entry) => words.every((word) => plain(`${entry.text} ${entry.words}`).includes(word)));
    const shown = [...listings.map((hit) => option(hit.href, hit.main, hit.note, hit.title)),
      ...local.slice(0, query ? 6 : 12).map((entry) => option(entry.href, entry.text, '', ''))];
    list.replaceChildren(...shown);
    status.textContent = note || (shown.length ? status.dataset.count.replace('{n}', String(shown.length)) : status.dataset.none);
    choose(0);
  }

  function search() {
    window.clearTimeout(timer);
    request?.abort();
    const text = input.value.trim();
    if (text.length < 2) {
      render([], '');
      return;
    }
    render([], status.dataset.loading);
    timer = window.setTimeout(() => {
      request = new AbortController();
      const url = new URL(dialog.dataset.search, window.location.origin);
      url.searchParams.set('q', text);
      const project = new URLSearchParams(window.location.search).get('project');
      if (project) {
        url.searchParams.set('project', project);
      }
      fetch(url, { credentials: 'same-origin', signal: request.signal })
        .then((response) => (response.ok && !response.redirected ? response.text() : Promise.reject(new Error('refused'))))
        .then((html) => {
          const answer = new DOMParser().parseFromString(html, 'text/html');
          render([...answer.querySelectorAll('a')].map((link) => ({
            href: link.getAttribute('href'),
            title: link.getAttribute('title') || '',
            main: link.querySelector('.lg-palette__main')?.textContent || '',
            note: link.querySelector('.lg-palette__note')?.textContent || '',
          })), '');
        })
        .catch((error) => {
          if (error.name !== 'AbortError') {
            render([], dialog.dataset.failed);
          }
        });
    }, 150);
  }

  function open() {
    if (dialog.open || document.querySelector('dialog[open]')) {
      return;
    }
    returnTo = document.activeElement;
    input.value = '';
    render([], '');
    dialog.showModal();
    input.focus();
  }

  const go = (item) => {
    if (item?.dataset.href) {
      dialog.close();
      window.location.assign(item.dataset.href);
    }
  };

  document.addEventListener('keydown', (event) => {
    if ((event.ctrlKey || event.metaKey) && !event.altKey && !event.shiftKey && event.key.toLowerCase() === 'k') {
      event.preventDefault();
      if (dialog.open) {
        dialog.close();
      } else {
        open();
      }
    }
  });
  document.querySelector('[data-palette-open]')?.addEventListener('click', open);
  input.addEventListener('input', search);
  input.addEventListener('keydown', (event) => {
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault();
      choose(chosen + (event.key === 'ArrowDown' ? 1 : -1));
    } else if (event.key === 'Enter') {
      event.preventDefault();
      go(list.children[chosen]);
    } else if (event.key === 'Escape') {
      // a search field would only clear itself on the first press
      event.preventDefault();
      dialog.close();
    }
  });
  list.addEventListener('click', (event) => go(event.target.closest('[role="option"]')));
  dialog.addEventListener('click', (event) => {
    if (event.target === dialog) {
      dialog.close();
    }
  });
  dialog.addEventListener('close', () => {
    window.clearTimeout(timer);
    request?.abort();
    returnTo?.focus?.();
  });
}
