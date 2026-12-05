import { Construction } from 'lucide-react';
import type { Translate } from '../api/client';

export default function Waiting({ title, classicHref, t }: { title: string; classicHref: string; t: Translate }) {
  return (
    <>
      <h1>{title}</h1>
      <section className="state">
        <Construction aria-hidden="true" />
        <p>{t('app.web.wait')}</p>
        <a className="primary" data-primary="true" href={classicHref}>{t('app.web.back')}</a>
      </section>
    </>
  );
}
