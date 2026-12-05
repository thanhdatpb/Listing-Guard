import { useState } from 'react';
import { VariantGrid, type Variant } from '../../ui/VariantGrid';
import type { Translate } from '../../api/client';

export default function VariantGridDemo({ t }: { t: Translate }) {
  const [rows, setRows] = useState<Variant[]>([
    { sku: 'DEMO-01', cells: { color: { value: 'Cobalt' }, title: { value: 'Studio Cobalt', highlights: [{ start: 7, end: 13 }] } } },
    { sku: 'DEMO-02', cells: { color: { value: 'Sand' }, title: { value: 'Studio Sand', override: true } } },
  ]);
  return <VariantGrid label="VariantGrid" columns={[{ id: 'color', label: t('app.ui.demo.color') }, { id: 'title', label: t('app.ui.demo.title') }]}
    rows={rows} overrideLabel={t('app.ui.demo.override')} onEdits={edits => setRows(current => current.map(row => ({
      ...row, cells: { ...row.cells, ...Object.fromEntries(edits.filter(edit => edit.sku === row.sku)
        .map(edit => [edit.column, { value: edit.value, override: true }])) },
    })))} />;
}
