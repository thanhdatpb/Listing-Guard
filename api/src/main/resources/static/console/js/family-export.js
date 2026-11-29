// The export of whole sets (ADR-070 §4). Without this script the export button is a plain form: it answers with the file, or with the page of what was done. With it the
// dialog stays where it is: the export is asked for as JSON (Accept: application/json), the file starts to download, and a toast says how many rows left with a link to fetch
// the file again. The sentences are the ones the form carries (data-i18n-done with {n}, data-i18n-redo, data-i18n-failed); this file holds none.
document.addEventListener('submit', async (event) => {
  const form = event.target;
  if (!(form instanceof HTMLFormElement) || form.id !== 'fexport-form') {
    return;
  }
  const submitter = event.submitter;
  if (!submitter || submitter.value !== 'export') {
    return;
  }
  event.preventDefault();
  const data = new FormData(form);
  data.set('step', 'export');
  submitter.disabled = true;
  try {
    const response = await fetch(form.action, {
      method: 'POST',
      body: new URLSearchParams(data),
      headers: { Accept: 'application/json', 'HX-Request': 'true' },
      credentials: 'same-origin',
    });
    const type = response.headers.get('content-type') || '';
    if (response.ok && type.includes('application/json')) {
      const result = await response.json();
      if (result.clipboard) {
        window.location.assign(result.done);
        return;
      }
      form.closest('dialog')?.close();
      toast(form.dataset.i18nDone.replace('{n}', String(result.rows)), result.download, form.dataset.i18nRedo);
      const link = document.createElement('a');
      link.href = result.download;
      link.hidden = true;
      document.body.appendChild(link);
      link.click();
      link.remove();
      return;
    }
    // the answer is the dialog again, with what is wrong
    const html = await response.text();
    const body = document.getElementById('family-export-body');
    if (body && html.includes('id="family-export-body"')) {
      body.outerHTML = html;
    } else {
      toast(form.dataset.i18nFailed, null, null);
    }
  } catch (error) {
    toast(form.dataset.i18nFailed, null, null);
  } finally {
    submitter.disabled = false;
  }
});

function toast(text, href, linkText) {
  const region = document.getElementById('toast-region');
  if (!region) {
    return;
  }
  const box = document.createElement('div');
  box.classList.add('lg-banner', 'lg-banner--success', 'lg-toast');
  const span = document.createElement('span');
  span.textContent = text;
  box.appendChild(span);
  if (href) {
    const link = document.createElement('a');
    link.href = href;
    link.classList.add('lg-btn', 'lg-btn--link');
    link.textContent = linkText;
    box.appendChild(link);
  }
  region.appendChild(box);
}
