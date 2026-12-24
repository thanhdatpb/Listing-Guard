import { useState } from 'react';
import type { FormEvent } from 'react';
import type { SettingsField, SettingsForm, Translate } from '../../api/client';
import { ConfirmDialog } from '../../ui/ConfirmDialog';
import { button, field } from '../shared';

/** What a form starts with: the value of each field the server gave, a checkbox as "true" or "false". */
const initial = (form: SettingsForm) => Object.fromEntries(form.fields.map(item => [item.name, item.value ?? '']));

/** The bytes of a file the person chose. */
const bytes = (file: File) => new Promise<ArrayBuffer>((resolve, reject) => {
  const reader = new FileReader();
  reader.onload = () => resolve(reader.result as ArrayBuffer);
  reader.onerror = () => reject(reader.error);
  reader.readAsArrayBuffer(file);
});

/** A text area, and for the type that says so a file that fills it: its bytes are read as UTF-8 here, and a file that is not says so. */
function TextBox({ item, id, value, change, t, hint }: { item: SettingsField; id: string; value: string; change: (value: string) => void; t: Translate; hint?: string }) {
  const [problem, setProblem] = useState(false);
  const load = async (file: File | undefined) => {
    if (!file) return;
    try {
      change(new TextDecoder('utf-8', { fatal: true }).decode(await bytes(file)));
      setProblem(false);
    } catch {
      setProblem(true);
    }
  };
  return <div className="settings-field">
    <label htmlFor={id}>{item.label}</label>
    <textarea id={id} className={field} rows={8} value={value} required={item.required} aria-describedby={hint} spellCheck={false}
      onChange={event => change(event.target.value)} />
    {item.hint && <p id={hint} className="files-note">{item.hint}</p>}
    {item.type === 'textfile' && <label className="settings-file">{t('app.settings.file')}{' '}
      <input type="file" accept=".csv,.tsv,.txt,text/plain,text/csv,text/tab-separated-values" onChange={event => { void load(event.target.files?.[0]); event.target.value = ''; }} />
    </label>}
    {problem && <p className="files-error" role="alert">{t('app.settings.file.encoding')}</p>}
  </div>;
}

/** A value shown once: read-only, selected on focus, with a button that copies it; where the browser will not copy, the person is told to select it. */
function Secret({ item, id, t, hint }: { item: SettingsField; id: string; t: Translate; hint?: string }) {
  const [state, setState] = useState<'' | 'copied' | 'failed'>('');
  const copy = async () => {
    try {
      await navigator.clipboard.writeText(item.value ?? '');
      setState('copied');
    } catch {
      setState('failed');
    }
  };
  return <div className="settings-field">
    <label htmlFor={id}>{item.label}</label>
    <div className="settings-secret">
      <input id={id} className={field} type="text" value={item.value ?? ''} readOnly autoComplete="off" spellCheck={false} aria-describedby={hint}
        onFocus={event => event.target.select()} />
      <button type="button" className={button} onClick={() => { void copy(); }}>{t('app.settings.copy')}</button>
    </div>
    {item.hint && <p id={hint} className="files-note">{item.hint}</p>}
    <p className="files-note" role="status" aria-live="polite">{state === 'copied' ? t('app.settings.copied') : state === 'failed' ? t('app.settings.copy.failed') : ''}</p>
  </div>;
}

function Control({ item, id, value, change, t }: { item: SettingsField; id: string; value: string; change: (value: string) => void; t: Translate }) {
  if (item.type === 'hidden') return null;
  // what the chosen option means, where the options say so; else the line of the field
  const said = item.options.find(option => option.value === value)?.hint ?? item.hint;
  const hint = said ? id + '-hint' : undefined;
  if (item.type === 'checkbox') {
    return <div className="settings-field">
      <label><input type="checkbox" checked={value === 'true'} aria-describedby={hint} onChange={event => change(String(event.target.checked))} /> {item.label}</label>
      {item.hint && <p id={hint} className="files-note">{item.hint}</p>}
    </div>;
  }
  if (item.type === 'secret') return <Secret item={item} id={id} t={t} hint={hint} />;
  if (item.type === 'textarea' || item.type === 'textfile') {
    return <TextBox item={item} id={id} value={value} change={change} t={t} hint={hint} />;
  }
  return <div className="settings-field">
    <label htmlFor={id}>{item.label}</label>
    {item.type === 'select'
      ? <select id={id} className={field} value={value} required={item.required} aria-describedby={hint} onChange={event => change(event.target.value)}>
        {item.options.map(option => <option key={option.value} value={option.value}>{option.label}</option>)}
      </select>
      : <input id={id} className={field} type="text" value={value} maxLength={item.max || undefined} required={item.required} aria-describedby={hint}
        autoComplete="off" onChange={event => change(event.target.value)} />}
    {said && <p id={hint} className="files-note" aria-live={said === item.hint ? undefined : 'polite'}>{said}</p>}
  </div>;
}

/**
 * A form the server describes: its fields, what it sends and the button. A thing that cannot be taken back asks first; the question is the server's sentence. The
 * form starts again from the new values when the page is read again, so what is shown is what is stored.
 */
export function SettingsFormView({ form, busy, send, t }: { form: SettingsForm; busy: boolean; send: (form: SettingsForm, values: Record<string, string>) => void; t: Translate }) {
  const [values, setValues] = useState<Record<string, string>>(() => initial(form));
  const [asking, setAsking] = useState(false);
  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (form.confirm) setAsking(true);
    else send(form, values);
  };
  return <form className="settings-form" data-form={form.id} onSubmit={submit} aria-label={form.title ?? (form.submit || form.fields[0]?.label)}>
    {form.title && form.fields.some(item => item.type !== 'hidden') && <h3>{form.title}</h3>}
    {form.fields.map(item => <Control key={item.name} item={item} id={form.id + '-' + item.name} value={values[item.name] ?? ''}
      change={value => setValues(current => ({ ...current, [item.name]: value }))} t={t} />)}
    {(form.submit || form.alt) && <div className="settings-actions">
      {form.submit && <button type="submit" className={button} disabled={busy}>{form.submit}</button>}
      {form.alt && <button type="button" className={button} disabled={busy} onClick={() => send({ ...form, action: form.alt ?? form.action }, values)}>{form.altLabel}</button>}
    </div>}
    {asking && <ConfirmDialog title={form.submit} detail={form.confirm ?? ''} confirm={form.submit} cancel={t('app.settings.cancel')}
      onConfirm={() => { setAsking(false); send(form, values); }} onCancel={() => setAsking(false)} danger />}
  </form>;
}
