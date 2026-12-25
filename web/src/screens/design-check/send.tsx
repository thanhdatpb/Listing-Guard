import { useEffect, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { Link } from 'react-router';
import { ApiError, request } from '../../api/client';
import type { DesignCheckAnswer, DesignCheckList, Translate } from '../../api/client';
import { fill } from '../shared';
import type { Envelope } from '../shared';

type Design = { key: number; file: File; name: string; text: string; state: 'WAITING' | 'SENDING' | 'SENT' | 'FAILED'; reason: string; id: string };

/**
 * The form of "Kiểm thiết kế": up to twenty designs, each with its own name and printed text, sent one after another by a request of its own. The name of a file
 * is shown here, so that the person knows which one they name, and never sent. Pictures may be dropped anywhere on the form. What the server refused stays in the
 * list with the reason and can be sent again; a design that arrived is not sent twice. {@code done} hears when the sending ended, with the check when the person
 * sent just one.
 */
export function SendDesigns({ t, csrf, list, done }: { t: Translate; csrf: string; list: DesignCheckList; done: (only: string | null) => void }) {
  const [designs, setDesigns] = useState<Design[]>([]);
  const [busy, setBusy] = useState(false);
  const [said, setSaid] = useState('');
  const [over, setOver] = useState(false);
  const number = useRef(0);
  const keys = useRef(0);
  const open = list.projects.filter(project => project.enabled);
  const left = designs.filter(design => design.state !== 'SENT');
  const failed = designs.filter(design => design.state === 'FAILED').length;
  const change = (key: number, now: Partial<Design>) => setDesigns(all => all.map(design => design.key === key ? { ...design, ...now } : design));

  useEffect(() => {
    if (!busy) return undefined;
    const ask = (event: BeforeUnloadEvent) => event.preventDefault();
    window.addEventListener('beforeunload', ask);
    return () => window.removeEventListener('beforeunload', ask);
  }, [busy]);

  const choose = (files: File[]) => {
    if (files.length === 0) return;
    const room = list.batchMax - left.length;
    // the numbers start again with a new list: they are only a name to begin with
    if (left.length === 0) number.current = 0;
    const added = files.slice(0, room).map(file => {
      number.current += 1;
      keys.current += 1;
      return { key: keys.current, file, name: fill(t('app.designcheck.batch.name'), number.current), text: '', state: 'WAITING' as const, reason: '', id: '' };
    });
    setDesigns([...left, ...added]);
    setSaid(files.length > room ? fill(t('app.designcheck.batch.left_out'), list.batchMax, files.length - room) : '');
  };

  /** Sends one design; the answer is the check made, or why there is none. */
  const sendOne = async (design: Design, project: string, marketplace: string, products: string[]): Promise<Partial<Design>> => {
    if (design.file.size === 0) return { state: 'FAILED', reason: t('app.designcheck.error.empty') };
    if (design.file.size > list.maxMegabytes * 1024 * 1024) return { state: 'FAILED', reason: fill(t('app.designcheck.error.too_large'), list.maxMegabytes) };
    const data = new FormData();
    data.set('project', project);
    data.set('marketplace', marketplace);
    data.set('name', design.name);
    data.set('text', design.text);
    for (const product of products) data.append('product', product);
    // the third value stands where a browser would write the name of the file
    data.set('file', design.file, 'design');
    const answer = (await request<Envelope<DesignCheckAnswer>>('/design-checks', { method: 'POST', body: data }, csrf)).data;
    return answer.outcome === 'DONE' && answer.id ? { state: 'SENT', reason: '', id: answer.id } : { state: 'FAILED', reason: answer.notice };
  };

  const send = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (busy) return;
    if (left.length === 0) {
      setSaid(t('app.designcheck.pick'));
      return;
    }
    const form = new FormData(event.currentTarget);
    const [project, marketplace] = [String(form.get('project') ?? ''), String(form.get('marketplace') ?? '')];
    const products = form.getAll('product').map(String);
    setSaid('');
    setBusy(true);
    let only: string | null = null;
    for (const design of left) {
      change(design.key, { state: 'SENDING', reason: '' });
      let now: Partial<Design>;
      let stop = false;
      try {
        now = await sendOne(design, project, marketplace, products);
      } catch (error) {
        now = { state: 'FAILED', reason: t('app.designcheck.failed') };
        // signed out, or the project is no longer theirs: the others would fail as well
        stop = error instanceof ApiError && [401, 403, 404].includes(error.status);
      }
      change(design.key, now);
      if (designs.length === 1 && now.id) only = now.id;
      if (stop) break;
    }
    setBusy(false);
    done(only);
  };

  const sent = designs.length - left.length;
  const status = busy ? fill(t('app.designcheck.batch.progress'), Math.min(designs.length, designs.findIndex(design => design.state === 'SENDING') + 1), designs.length)
    : failed > 0 ? fill(t('app.designcheck.batch.failed'), left.length, designs.length)
      : designs.length > 1 && sent === designs.length ? fill(t('app.designcheck.batch.finished'), sent) : '';
  const states = { WAITING: t('app.designcheck.batch.waiting'), SENDING: t('app.designcheck.batch.sending'), SENT: t('app.designcheck.batch.sent') };

  return <form className="files-card" onSubmit={event => { void send(event); }} aria-labelledby="design-check-upload"
    onDragOver={event => {
      if (!event.dataTransfer.types.includes('Files')) return;
      event.preventDefault();
      setOver(!busy);
    }}
    onDragLeave={event => { if (!event.currentTarget.contains(event.relatedTarget as Node | null)) setOver(false); }}
    onDrop={event => {
      const files = [...event.dataTransfer.files];
      if (files.length === 0) return;
      event.preventDefault();
      setOver(false);
      if (!busy) choose(files);
    }}>
    <h2 id="design-check-upload">{t('app.designcheck.upload.heading')}</h2>
    <label className="files-field design-drop" data-over={over || undefined}>{t('app.designcheck.upload.file')}
      <input type="file" multiple accept="image/png,image/jpeg" disabled={busy} aria-describedby="design-check-limits" onChange={event => {
        choose([...event.target.files ?? []]);
        event.target.value = '';
      }} />
      <span id="design-check-limits" className="files-note">{fill(t('app.designcheck.upload.limits'), list.maxMegabytes, list.maxMegapixels)}
        {' '}{fill(t('app.designcheck.batch.note'), list.batchMax)}</span>
    </label>
    <div className="files-fields">
      {open.length > 1 ? <label className="files-field">{t('app.designcheck.upload.project')}
        <select name="project" required defaultValue="">
          <option value="" disabled>—</option>
          {open.map(project => <option key={project.id} value={project.id}>{project.name}</option>)}
        </select>
      </label> : <input type="hidden" name="project" value={open[0]?.id ?? ''} />}
      <label className="files-field">{t('app.designcheck.upload.marketplace')}
        <select name="marketplace" defaultValue="AMAZON">
          <option value="AMAZON">Amazon</option>
          <option value="ETSY">Etsy</option>
        </select>
      </label>
    </div>
    {list.products.length > 0 && <fieldset className="design-products" aria-describedby="design-products-hint" disabled={busy}>
      <legend>{t('app.designcheck.products.label')}</legend>
      {list.products.map(product => <label key={product.code} className="files-check">
        <input type="checkbox" name="product" value={product.code} />{product.label}</label>)}
      <p id="design-products-hint" className="files-note">{t('app.designcheck.products.hint')}</p>
    </fieldset>}

    {designs.length > 0 && <ol className="design-batch">{designs.map((design, at) => <li key={design.key} data-state={design.state}>
      <p className="design-batch-file">{at + 1}. {design.file.name} · {Math.max(1, Math.round(design.file.size / 1024))} KB</p>
      {design.state === 'SENT' ? <p><strong>{design.name}</strong></p> : <div className="files-fields">
        <label className="files-field">{t('app.designcheck.upload.name')} {at + 1}
          <input type="text" required maxLength={list.nameMax} autoComplete="off" disabled={busy} value={design.name}
            onChange={event => change(design.key, { name: event.target.value })} />
        </label>
        <label className="files-field">{t('app.designcheck.upload.text')} {at + 1}
          <textarea rows={2} maxLength={list.textMax} disabled={busy} aria-describedby="design-check-hint" value={design.text}
            onChange={event => change(design.key, { text: event.target.value })} />
        </label>
      </div>}
      <p className={design.state === 'FAILED' ? 'files-error' : 'files-note'}>{design.state === 'FAILED' ? design.reason : states[design.state]}
        {design.state === 'SENT' && !busy && <> · <Link to={'/design-check/' + encodeURIComponent(design.id)}
          aria-label={t('app.designcheck.batch.open') + ': ' + design.name}>{t('app.designcheck.batch.open')}</Link></>}</p>
      {design.state !== 'SENT' && <button type="button" className="btn btn-small" disabled={busy} aria-label={t('app.designcheck.batch.remove') + ': ' + design.name}
        onClick={() => setDesigns(designs.filter(other => other.key !== design.key))}>{t('app.designcheck.batch.remove')}</button>}
    </li>)}</ol>}
    {left.length > 0 && <p id="design-check-hint" className="files-note">{fill(t('app.designcheck.upload.text_hint'), list.textMax)}</p>}

    {said && <p role="alert" className="files-error">{said}</p>}
    <p role="status" className={failed > 0 && !busy ? 'files-error' : 'files-note'}>{status}</p>
    <div className="files-actions">
      <button type="submit" className="primary" data-primary="true" disabled={busy}>
        {failed > 0 && !busy ? fill(t('app.designcheck.batch.retry'), left.length) : t('app.designcheck.upload.submit')}</button>
    </div>
  </form>;
}
