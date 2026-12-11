import { Briefcase, Clock, Lock, Mail } from 'lucide-react';
import { useEffect, useState } from 'react';
import type { ReactNode } from 'react';
import './sign-in.css';

/** What the server writes into the page (SignInView.java): finished words and what the page may do. */
export type SignInView = {
  kind: 'CARD' | 'SENT' | 'VERIFY' | 'EXPIRED' | 'REFUSED' | 'PROJECT';
  title: string;
  brand: string;
  heading: string;
  lead: string | null;
  message: string | null;
  error: string | null;
  help: string | null;
  csrf: { name: string; token: string };
  access: { href: string; label: string } | null;
  or: string | null;
  form: { label: string; placeholder: string; value: string; error: string | null; submit: string } | null;
  sent: {
    before: string;
    email: string;
    after: string;
    notes: string[];
    gmail: string | null;
    resend: string;
    resendSeconds: number;
    limitReached: boolean;
    waitLabel: string;
    limit: string;
    other: { href: string; label: string };
  } | null;
  verify: { token: string; submit: string } | null;
  refused: { email: string; copy: string; copied: string; signOut: string } | null;
  projects: { id: string; name: string }[] | null;
  foot: {
    languageLabel: string;
    languages: { code: string; name: string; href: string; current: boolean }[];
    workspace: string | null;
    version: string;
  };
  demo: string | null;
};

const icons = { SENT: ['info', Mail], EXPIRED: ['warning', Clock], REFUSED: ['neutral', Lock], PROJECT: ['info', Briefcase] } as const;

function Post({ action, csrf, children, className }: { action: string; csrf: SignInView['csrf']; children: ReactNode; className?: string }) {
  return (
    <form method="post" action={action} className={className}>
      <input type="hidden" name={csrf.name} value={csrf.token} />
      {children}
    </form>
  );
}

function clock(seconds: number) {
  return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`;
}

function Sent({ sent, csrf }: { sent: NonNullable<SignInView['sent']>; csrf: SignInView['csrf'] }) {
  const [left, setLeft] = useState(sent.resendSeconds);
  useEffect(() => {
    // the end is fixed once, so a tab in the background counts the same seconds
    const end = Date.now() + sent.resendSeconds * 1000;
    const timer = setInterval(() => {
      const remaining = Math.max(0, Math.ceil((end - Date.now()) / 1000));
      setLeft(remaining);
      if (remaining === 0) clearInterval(timer);
    }, 1000);
    return () => clearInterval(timer);
  }, [sent.resendSeconds]);
  const waiting = sent.limitReached && left > 0;
  return (
    <>
      <p className="signin-answer" role="status">{sent.before} <strong>{sent.email}</strong> {sent.after}</p>
      <ul className="signin-notes">{sent.notes.map(note => <li key={note}>{note}</li>)}</ul>
      <div className="signin-pair">
        {sent.gmail && <a className="signin-button main" href="https://mail.google.com/" rel="noopener noreferrer">{sent.gmail}</a>}
        <Post action="/login" csrf={csrf}>
          <input type="hidden" name="email" value={sent.email} />
          <button type="submit" className={sent.gmail ? 'signin-button' : 'signin-button main'} disabled={waiting} aria-describedby="resend-note">
            {sent.resend}
          </button>
        </Post>
      </div>
      <p className="signin-note" id="resend-note">
        {waiting && <span>{sent.waitLabel} {clock(left)} · </span>}
        {sent.limit}
      </p>
      <p className="signin-other"><a href={sent.other.href}>{sent.other.label}</a></p>
    </>
  );
}

function Refused({ refused, csrf }: { refused: NonNullable<SignInView['refused']>; csrf: SignInView['csrf'] }) {
  const [copied, setCopied] = useState(false);
  return (
    <>
      <div className="signin-pair">
        {'clipboard' in navigator && (
          <button type="button" className="signin-button" onClick={() => void navigator.clipboard.writeText(refused.email).then(() => setCopied(true))}>
            {refused.copy}
          </button>
        )}
        <Post action="/logout" csrf={csrf}><button type="submit" className="signin-button main">{refused.signOut}</button></Post>
      </div>
      <p className="signin-note" role="status">{copied ? refused.copied : ''}</p>
    </>
  );
}

/** The pages on the way in: the sign-in card, "check your inbox", the link that was opened, no access, and the first project. */
export default function SignIn({ view }: { view: SignInView }) {
  const { csrf, form, access, foot } = view;
  const [kind, Icon] = view.kind in icons ? icons[view.kind as keyof typeof icons] : [null, null];
  return (
    <div className="signin">
      {view.demo && <p className="signin-demo" role="note">{view.demo}</p>}
      <main>
        <picture className="signin-logo">
          <source media="(prefers-color-scheme: dark)" srcSet="/brand/logo/lockup-horizontal-reverse.svg" />
          <img src="/brand/logo/lockup-horizontal.svg" alt={view.brand} />
        </picture>
        <div className="signin-card">
          {Icon && <span className={`signin-icon ${kind}`} aria-hidden="true"><Icon /></span>}
          <h1>{view.heading}</h1>
          {view.refused && <p className="signin-email">{view.refused.email}</p>}
          {view.lead && <p className="signin-lead">{view.lead}</p>}
          {view.message && <p className="signin-message" role="status">{view.message}</p>}
          {view.error && <p className="signin-error" role="alert">{view.error}</p>}
          {access && <a className="signin-button main block" href={access.href}>{access.label}</a>}
          {view.or && <p className="signin-or"><span>{view.or}</span></p>}
          {form && (
            <Post action="/login" csrf={csrf}>
              <label htmlFor="email">{form.label}</label>
              <input id="email" name="email" type="email" required maxLength={254} autoComplete="email" placeholder={form.placeholder}
                defaultValue={form.value} autoFocus={!access || !!form.error}
                aria-invalid={form.error ? true : undefined} aria-describedby={form.error ? 'email-error' : undefined} />
              {form.error && <p className="signin-field-error" id="email-error" role="alert">{form.error}</p>}
              <button type="submit" className={access ? 'signin-button block' : 'signin-button main block'}>{form.submit}</button>
            </Post>
          )}
          {view.verify && (
            <Post action="/login/verify" csrf={csrf}>
              <input type="hidden" name="token" value={view.verify.token} />
              <button type="submit" className="signin-button main block" autoFocus>{view.verify.submit}</button>
            </Post>
          )}
          {view.sent && <Sent sent={view.sent} csrf={csrf} />}
          {view.refused && <Refused refused={view.refused} csrf={csrf} />}
          {view.projects && (
            <Post action="/console/start" csrf={csrf} className="signin-projects">
              {view.projects.map((project, index) => (
                <button key={project.id} type="submit" name="project" value={project.id} className={index === 0 ? 'signin-button main' : 'signin-button'}>
                  {project.name}
                </button>
              ))}
            </Post>
          )}
          {view.help && <p className="signin-help">{view.help}</p>}
          <div className="signin-foot">
            <span>{foot.languageLabel}</span>
            <span role="group" aria-label={foot.languageLabel}>
              {foot.languages.map(language => (
                <a key={language.code} href={language.href} lang={language.code} hrefLang={language.code} aria-current={language.current || undefined}>
                  {language.name}
                </a>
              ))}
            </span>
          </div>
        </div>
        <p className="signin-below">{foot.workspace && <>{foot.workspace} · </>}{foot.version}</p>
      </main>
    </div>
  );
}
