// Ported from frontend/src/components/amazon/cases/HomeKitchenHorizontalGallery.jsx of HappyC_Product_Preview_Studio at b1cec74.
import { useState, useRef, useCallback } from 'react';
import type { MouseEvent } from 'react';
import { useWords } from '../../../words';

const ZOOM = 2.6;
const PANEL_W = 520;
const PANEL_H = 420;

const HomeKitchenHorizontalGallery = ({ images = [], videos = [] }: { images?: string[]; videos?: string[] }) => {
  const { labels } = useWords();
  const [brokenSet, setBrokenSet] = useState(new Set<number>());
  const [activeIdx, setActiveIdx] = useState(0);
  const [lens, setLens] = useState<{ l: number; t: number; w: number; h: number } | null>(null);
  const [bg, setBg] = useState<{ size: string; pos: string } | null>(null);
  const mainRef = useRef<HTMLDivElement>(null);

  // Render đầy đủ theo productData — KHÔNG cắt cứng số lượng. Trước đây có
  // .slice(0, 7) khiến 7 ảnh + video thì video bị cắt mất hoàn toàn. Hạn mức
  // media Case 3 vẫn là Open Issue #1, chốt xong mới enforce ở tầng upload.
  const allMedia: { src: string; type: 'image' | 'video' }[] = [
    ...images.map(src => ({ src, type: 'image' as const })),
    ...(videos || []).map(src => ({ src, type: 'video' as const })),
  ];

  const validMedia = allMedia.filter((_, idx) => !brokenSet.has(idx));
  const safeActiveIdx = Math.min(activeIdx, Math.max(validMedia.length - 1, 0));
  const active = validMedia[safeActiveIdx];
  const canZoom = active?.type === 'image';

  const handleError = useCallback((originalIdx: number) => {
    setBrokenSet(prev => new Set([...prev, originalIdx]));
    setActiveIdx(0);
  }, []);

  function handleMouseMove(e: MouseEvent<HTMLDivElement>) {
    if (!mainRef.current || !canZoom) return;
    const r = mainRef.current.getBoundingClientRect();
    const x = e.clientX - r.left;
    const y = e.clientY - r.top;
    const lw = r.width / ZOOM;
    const lh = r.height / ZOOM;
    const lx = Math.max(0, Math.min(x - lw / 2, r.width - lw));
    const ly = Math.max(0, Math.min(y - lh / 2, r.height - lh));
    setLens({ l: lx, t: ly, w: lw, h: lh });
    setBg({
      size: `${r.width * ZOOM}px ${r.height * ZOOM}px`,
      pos: `-${lx * ZOOM}px -${ly * ZOOM}px`,
    });
  }

  function handleMouseLeave() {
    setLens(null);
    setBg(null);
  }

  if (validMedia.length === 0) {
    return (
      <div className="flex items-center justify-center h-96 bg-gray-100 rounded-sm text-gray-400 text-sm">
        {labels.noPicture}
      </div>
    );
  }

  return (
    <div className="sticky top-5 relative" style={{ zIndex: 10 }}>
      {/* Main image — top */}
      <div
        ref={mainRef}
        className="flex items-center justify-center mb-3 bg-white relative overflow-hidden"
        style={{ minHeight: 480, cursor: canZoom ? 'crosshair' : 'default' }}
        onMouseMove={handleMouseMove}
        onMouseLeave={handleMouseLeave}
      >
        {active.type === 'video' ? (
          <video
            src={active.src}
            controls
            className="max-h-[480px] w-full object-contain"
          />
        ) : (
          <img
            src={active.src}
            alt="Main product view"
            className="max-h-[480px] w-full object-contain select-none"
            draggable={false}
            onError={() => {
              const originalIdx = allMedia.indexOf(active);
              handleError(originalIdx);
            }}
          />
        )}

        {/* Lens overlay */}
        {lens && canZoom && (
          <div
            className="absolute pointer-events-none border border-gray-400"
            style={{
              left: lens.l, top: lens.t,
              width: lens.w, height: lens.h,
              background: 'rgba(90,140,200,0.2)',
            }}
          />
        )}
      </div>

      {/* Horizontal thumbnail strip — bottom */}
      <div className="flex flex-row space-x-2 overflow-x-auto pb-1">
        {validMedia.map((media, idx) => {
          const originalIdx = allMedia.indexOf(media);
          return (
            <div
              key={idx}
              onMouseEnter={() => setActiveIdx(idx)}
              onClick={() => setActiveIdx(idx)}
              className={`shrink-0 cursor-pointer rounded-sm overflow-hidden flex items-center justify-center border
                ${safeActiveIdx === idx
                  ? 'border-[#007185] ring-[1.5px] ring-[#007185]'
                  : 'border-gray-300 hover:border-[#007185]'}`}
              style={{ width: 64, height: 64 }}
            >
              {media.type === 'video' ? (
                <div className="w-full h-full bg-black flex items-center justify-center">
                  <span className="text-white text-[9px] font-bold">▶ VIDEO</span>
                </div>
              ) : (
                <img
                  src={media.src}
                  alt=""
                  className="w-full h-full object-cover p-0.5"
                  onError={() => handleError(originalIdx)}
                />
              )}
            </div>
          );
        })}
      </div>

      {/* Zoom panel */}
      {bg && canZoom && (
        <div
          data-testid="zoom-panel"
          className="absolute top-0 border border-gray-200 bg-white shadow-xl rounded-sm"
          style={{
            left: 'calc(100% + 8px)',
            width: PANEL_W, height: PANEL_H,
            backgroundImage: `url(${active.src})`,
            backgroundRepeat: 'no-repeat',
            backgroundSize: bg.size,
            backgroundPosition: bg.pos,
            zIndex: 50,
          }}
        />
      )}

      {canZoom && !bg && (
        <p className="mt-2 text-center text-xs text-gray-500">
          {labels.zoom}
        </p>
      )}
    </div>
  );
};

export default HomeKitchenHorizontalGallery;
