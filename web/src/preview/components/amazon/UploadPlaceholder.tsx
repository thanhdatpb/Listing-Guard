// Ported from frontend/src/components/amazon/UploadPlaceholder.jsx of HappyC_Product_Preview_Studio at b1cec74.
import { Image, Video } from 'lucide-react';
import { useWords } from '../../words';

// Neutral placeholder that fills its parent: the empty slot of the Studio, which says that there is nothing yet and offers no upload.
type Props = { zone?: 'IMAGE' | 'VIDEO'; label?: string; compact?: boolean; radius?: number; className?: string };

const UploadPlaceholder = ({ zone = 'IMAGE', label, compact = false, radius = 8, className = '' }: Props) => {
  const { labels } = useWords();
  const Icon = zone === 'VIDEO' ? Video : Image;
  const text = label || (zone === 'VIDEO' ? labels.noVideo : labels.noPicture);
  return (
    <div
      data-zone={zone}
      className={`w-full h-full flex flex-col items-center justify-center text-center select-none ${className}`}
      style={{ background: 'rgba(15,23,42,0.025)', border: '1px dashed #cbd2dc', borderRadius: radius, color: '#7b8493' }}
      title={text}
    >
      <Icon size={compact ? 15 : 22} strokeWidth={1.75} />
      {!compact && (
        <span className="mt-1 text-[11px] font-semibold leading-tight px-1.5">{text}</span>
      )}
    </div>
  );
};

export default UploadPlaceholder;
