import { Briefcase, Clock, Eye, Lock, Mail } from 'lucide-react';
import { useEffect, useState } from 'react';
import type { ReactNode } from 'react';
import './sign-in.css';

type Secret = { label: string; error: string | null; show: string; hide: string };

/** What the server writes into the page (SignInView.java): finished words and what the page may do. */
export type SignInView = {
  kind: 'CARD' | 'FORGOT' | 'SENT' | 'VERIFY' | 'EXPIRED' | 'REFUSED' | 'PROJECT';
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
  form: {
    action: string; label: string; placeholder: string; value: string; error: string | null; submit: string;
    password: Secret | null; forgot: { href: string; label: string } | null;
  } | null;
  google: boolean;
  back: string;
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
  verify: { token: string; submit: string; password: Secret; confirm: Secret } | null;
  refused: { email: string; copy: string; copied: string; signOut: string } | null;
  projects: { id: string; name: string }[] | null;
  foot: {
    languageLabel: string;
    languages: { code: string; name: string; href: string; current: boolean }[];
    workspace: string | null;
    version: string;
  };
  demo: string | null;
  intro: { label: string; line1: string; line2: string; lead: string; lookup: string; fix: string; history: string };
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

function Password({ name, secret, autoComplete }: { name: string; secret: Secret; autoComplete: string }) {
  const [shown, setShown] = useState(false);
  return (
    <>
      <label htmlFor={name}>{secret.label}</label>
      <span className="signin-secret">
        <input id={name} name={name} type={shown ? 'text' : 'password'} required autoComplete={autoComplete}
          aria-invalid={secret.error ? true : undefined} aria-describedby={secret.error ? `${name}-error` : undefined} />
        <button type="button" className="signin-eye" aria-label={shown ? secret.hide : secret.show} aria-pressed={shown}
          onClick={() => setShown(!shown)}><Eye aria-hidden="true" /></button>
      </span>
      {secret.error && <p className="signin-field-error" id={`${name}-error`} role="alert">{secret.error}</p>}
    </>
  );
}

function GoogleMark() {
  return (
    <svg viewBox="0 0 48 48" width="20" height="20" aria-hidden="true" focusable="false">
      <path fill="#EA4335" d="M24 9.5c3.54 0 6.71 1.22 9.21 3.6l6.85-6.85C35.9 2.38 30.47 0 24 0 14.62 0 6.51 5.38 2.56 13.22l7.98 6.19C12.43 13.72 17.74 9.5 24 9.5z" />
      <path fill="#4285F4" d="M46.98 24.55c0-1.57-.15-3.09-.38-4.55H24v9.02h12.94c-.58 2.96-2.26 5.48-4.78 7.18l7.73 6c4.51-4.18 7.09-10.36 7.09-17.65z" />
      <path fill="#FBBC05" d="M10.53 28.59c-.48-1.45-.76-2.99-.76-4.59s.27-3.14.76-4.59l-7.98-6.19C.92 16.46 0 20.12 0 24c0 3.88.92 7.54 2.56 10.78l7.97-6.19z" />
      <path fill="#34A853" d="M24 48c6.48 0 11.93-2.13 15.89-5.81l-7.73-6c-2.15 1.45-4.92 2.3-8.16 2.3-6.26 0-11.57-4.22-13.47-9.91l-7.98 6.19C6.51 42.62 14.62 48 24 48z" />
    </svg>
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
        <Post action="/login/forgot" csrf={csrf}>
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

function Point({ text, children }: { text: string; children: ReactNode }) {
  return <li><svg viewBox="0 0 24 24" width="30" height="30" aria-hidden="true" focusable="false">{children}</svg><span>{text}</span></li>;
}

/** The column beside the card. The headline is not a heading: the card keeps the only h1. */
function Intro({ intro, brand }: { intro: SignInView['intro']; brand: string }) {
  return (
    <section className="signin-intro" aria-label={intro.label}>
      <div className="signin-logo">
        <span className="signin-tile" aria-hidden="true">
          <svg viewBox="220 230 600 540" focusable="false">
            <rect className="signin-bar" x="220" y="266" width="560" height="104" rx="52" />
            <rect className="signin-bar" x="220" y="448" width="330" height="104" rx="52" />
            <rect className="signin-bar" x="220" y="630" width="450" height="104" rx="52" />
            <path className="signin-diamond" d="M700 395L805 500L700 605L595 500Z" />
          </svg>
        </span>
        <span className="signin-name">{brand}</span>
      </div>
      <div>
        <p className="signin-headline"><span>{intro.line1}</span> <span>{intro.line2}</span></p>
        <p className="signin-pitch">{intro.lead}</p>
      </div>
      <ul className="signin-points">
        <Point text={intro.lookup}><circle cx="10.5" cy="10.5" r="6.5" /><path d="M20 20l-4.6-4.6" /></Point>
        <Point text={intro.fix}>
          <path d="M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h4" /><path d="M14 3v5h5v3" /><path d="M9 9h2M9 13h5M9 17h2" /><path d="M14.5 18.5l2 2 4-4.5" />
        </Point>
        <Point text={intro.history}><path d="M3.5 12a8.5 8.5 0 1 0 2.5-6" /><path d="M3 4v4h4" /><path d="M12 8v4.5l3 2" /></Point>
      </ul>
    </section>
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
        <div className="signin-row">
          <Intro intro={view.intro} brand={view.brand} />
          <div className="signin-column">
            <div className="signin-card">
              {Icon && <span className={`signin-icon ${kind}`} aria-hidden="true"><Icon /></span>}
              <h1>{view.heading}</h1>
              {view.refused && <p className="signin-email">{view.refused.email}</p>}
              {view.lead && <p className="signin-lead">{view.lead}</p>}
              {view.message && <p className="signin-message" role="status">{view.message}</p>}
              {view.error && <p className="signin-error" role="alert">{view.error}</p>}
              {form && (
                <Post action={form.action} csrf={csrf}>
                  <label htmlFor="email">{form.label}</label>
                  <input id="email" name="email" type="email" required maxLength={254} autoComplete="username" placeholder={form.placeholder}
                    defaultValue={form.value} autoFocus
                    aria-invalid={form.error ? true : undefined} aria-describedby={form.error ? 'email-error' : undefined} />
                  {form.error && <p className="signin-field-error" id="email-error" role="alert">{form.error}</p>}
                  {form.password && <Password name="password" secret={form.password} autoComplete="current-password" />}
                  {form.forgot && <p className="signin-forgot"><a href={form.forgot.href}>{form.forgot.label}</a></p>}
                  <button type="submit" className="signin-button main block">{form.submit}</button>
                </Post>
              )}
              {view.or && <p className="signin-or"><span>{view.or}</span></p>}
              {access && (
                <a className={form ? 'signin-button block' : 'signin-button main block'} href={access.href}>
                  {view.google && <GoogleMark />}{access.label}
                </a>
              )}
              {view.verify && (
                <Post action="/login/verify" csrf={csrf}>
                  <input type="hidden" name="token" value={view.verify.token} />
                  <Password name="password" secret={view.verify.password} autoComplete="new-password" />
                  <Password name="confirm" secret={view.verify.confirm} autoComplete="new-password" />
                  <button type="submit" className="signin-button main block">{view.verify.submit}</button>
                </Post>
              )}
              {view.kind === 'FORGOT' && <p className="signin-other"><a href="/login">{view.back}</a></p>}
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
            </div>
            <div className="signin-foot" role="group" aria-label={foot.languageLabel}>
              {foot.languages.map(language => (
                <a key={language.code} href={language.href} lang={language.code} hrefLang={language.code} aria-current={language.current || undefined}>
                  {language.name}
                </a>
              ))}
            </div>
            {view.kind !== 'CARD' && <p className="signin-below">{foot.workspace && <>{foot.workspace} · </>}{foot.version}</p>}
          </div>
        </div>
      </main>
    </div>
  );
}
