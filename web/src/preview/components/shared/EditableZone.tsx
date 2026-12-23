// Ported from frontend/src/components/shared/EditableZone.jsx of HappyC_Product_Preview_Studio at b1cec74.
import type { ReactNode } from 'react';

// Layout wrapper for editable preview content. Role boundaries are handled by
// the editor controls; the simulated storefront itself stays visually neutral.
type Props = { zone?: string; className?: string; children?: ReactNode; id?: string; group?: string };

const EditableZone = ({ zone = 'GENERAL', className = '', children, id, group }: Props) => (
  <div
    id={id}
    data-zone={zone}
    data-group={group}
    className={`relative rounded-lg ${className}`}
    tabIndex={-1}
  >
    {children}
  </div>
);

export default EditableZone;
