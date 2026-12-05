import { useState, type ReactNode } from 'react';
import type { Translate } from '../api/client';
import { Dialog } from '../ui/Dialog';
import { Drawer } from '../ui/Drawer';
import { DropZone } from '../ui/DropZone';
import { Menu } from '../ui/Menu';
import { TemplateField } from '../ui/TemplateField';
import { Sample } from './styleguide-section';

export default function InteractiveExamples({ t, sku, empty, onNotice }: {
  t: Translate; sku: string; empty: ReactNode; onNotice: (message: string) => void;
}) {
  const color = t('app.ui.demo.color');
  const [template, setTemplate] = useState(`Studio {${color}}`);
  const close = t('app.web.close');
  const attention = t('app.ui.attention');
  const open = t('app.ui.demo.open');
  const add = t('app.ui.demo.add');
  return <div className="mt-4 grid min-w-0 gap-4">
    <Sample name="TemplateField"><TemplateField label={t('app.ui.demo.template')} value={template} onChange={setTemplate}
      columns={[color, 'Size']} samples={[{ [color]: 'Cobalt', Size: 'XL' }, { [color]: 'Sand', Size: 'S' }]}
      countLabel={count => t('app.ui.demo.longest').replace('{0}', String(count))} /></Sample>
    <Sample name="DropZone"><DropZone label={t('app.ui.demo.drop')} browse={t('app.ui.demo.browse')} multiple
      onFiles={files => onNotice(files.map(file => file.name).join(', '))} /></Sample>
    <Sample name="Drawer"><div><Drawer trigger={attention} title={attention} close={close}>{empty}</Drawer></div></Sample>
    <Sample name="Dialog"><div><Dialog trigger={open} title={t('app.ui.demo.dialog')} close={close}><p>{sku}</p></Dialog></div></Sample>
    <Sample name="Menu"><div><Menu label={t('app.ui.demo.actions')} actions={[
      { label: open, run: () => onNotice(open) }, { label: add, run: () => onNotice(add) },
    ]} /></div></Sample>
  </div>;
}
