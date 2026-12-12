import { useState } from 'react';
import type { FormEvent } from 'react';
import type { SettingsField, SettingsForm, Translate } from '../../api/client';
import { ConfirmDialog } from '../../ui/ConfirmDialog';
import { button, field } from '../shared';

/** What a form starts with: the value of each field the server gave, a checkbox as "true" or "false". */
const initial = (form: SettingsForm) => Object.fromEntries(form.fields.map(item => [item.name, item.value ?? '']));

function Control({ item, id, value, change }: { item: SettingsField; id: string; value: string; change: (value: string) => void }) {
  if (item.type === 'hidden') return null;
  const hint = item.hint ? id + '-hint' : undefined;
  if (item.type === 'checkbox') {
    return <div className="settings-field">
      <label><input type="checkbox" checked={value === 'true'} aria-describedby={hint} onChange={event => change(String(event.target.checked))} /> {item.label}</label>
      {item.hint && <p id={hint} className="files-note">{item.hint}</p>}
    </div>;
  }
  return <div className="settings-field">
    <label htmlFor={id}>{item.label}</label>
    {item.type === 'select'
      ? <select id={id} className={field} value={value} aria-describedby={hint} onChange={event => change(event.target.value)}>
        {item.options.map(option => <option key={option.value} value={option.value}>{option.label}</option>)}
      </select>
      : <input id={id} className={field} type="text" value={value} maxLength={item.max || undefined} required={item.required} aria-describedby={hint}
        autoComplete="off" onChange={event => change(event.target.value)} />}
    {item.hint && <p id={hint} className="files-note">{item.hint}</p>}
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
  return <form className="settings-form" onSubmit={submit} aria-label={form.title ?? form.submit}>
    {form.title && form.fields.some(item => item.type !== 'hidden') && <h3>{form.title}</h3>}
    {form.fields.map(item => <Control key={item.name} item={item} id={form.id + '-' + item.name} value={values[item.name] ?? ''}
      change={value => setValues(current => ({ ...current, [item.name]: value }))} />)}
    <div className="settings-actions">
      <button type="submit" className={button} disabled={busy}>{form.submit}</button>
      {form.alt && <button type="button" className={button} disabled={busy} onClick={() => send({ ...form, action: form.alt ?? form.action }, values)}>{form.altLabel}</button>}
    </div>
    {asking && <ConfirmDialog title={form.submit} detail={form.confirm ?? ''} confirm={form.submit} cancel={t('app.settings.cancel')}
      onConfirm={() => { setAsking(false); send(form, values); }} onCancel={() => setAsking(false)} danger />}
  </form>;
}
