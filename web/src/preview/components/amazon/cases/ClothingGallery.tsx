// Ported from frontend/src/components/amazon/cases/ClothingGallery.jsx of HappyC_Product_Preview_Studio at b1cec74.
import { useState } from 'react';
import type { ReactNode } from 'react';
import { Play, Share2 } from 'lucide-react';
import EditableZone from '../../shared/EditableZone';
import UploadPlaceholder from '../UploadPlaceholder';
import { put, useWords } from '../../../words';

// Case 1 desktop gallery — 7 media slots, the most the real page shows: 6 images
// and the video, or 7 images when there is no video (the Studio keeps the last
// slot for a video and loses the seventh image). Empty slots render a placeholder
// at the exact measured size so real media never shifts the layout.
const MAX_MEDIA = 7;
const MAIN_W = 369;          // measured main image box
const THUMB_SIZE = 48;    // square Amazon-style thumbnail

const ClothingGallery = ({ images = [], videos = [] }: { images?: string[]; videos?: string[] }) => {
  const { labels } = useWords();
  const videoSlot = videos[0] || null;
  const hasVideoSlot = videoSlot !== null || images.length < MAX_MEDIA;
  const imageSlots: (string | null)[] = Array.from({ length: hasVideoSlot ? MAX_MEDIA - 1 : MAX_MEDIA }, (_, i) => images[i] || null);
  const more = images.length - imageSlots.length;
  const videoIndex = imageSlots.length;
  const [activeIdx, setActiveIdx] = useState(0);

  const itemCount = imageSlots.length + (hasVideoSlot ? 1 : 0);
  const currentIdx = itemCount > 0 ? Math.min(activeIdx, itemCount - 1) : 0;
  const isVideoActive = hasVideoSlot && currentIdx === videoIndex;
  const activeSrc = isVideoActive ? videoSlot : imageSlots[currentIdx] || null;
  const thumbStyle = { width: THUMB_SIZE, height: THUMB_SIZE };

  return (
    <div className="flex items-start gap-2.5">
      <div className="flex max-h-[420px] shrink-0 flex-col gap-2 overflow-y-auto pr-1">
        {imageSlots.map((src, i) => {
          const selected = !isVideoActive && currentIdx === i;
          return (
            <button
              key={i}
              type="button"
              onClick={() => setActiveIdx(i)}
              onMouseEnter={() => setActiveIdx(i)}
              aria-label={put(labels.picture, i + 1)}
              aria-pressed={selected}
              className={`overflow-hidden rounded-lg border bg-white transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[#E77600] ${
                selected
                  ? 'border-[#2162A1] ring-1 ring-[#2162A1]'
                  : 'border-[#D5D9D9] hover:border-[#007185]'
              }`}
              style={thumbStyle}
            >
              {src
                ? <img src={src} alt="" className="h-full w-full object-cover" />
                : <UploadPlaceholder zone="IMAGE" compact radius={8} />}
            </button>
          );
        })}

        {hasVideoSlot && (
          <EditableZone zone="VIDEO">
            <button
              type="button"
              onClick={() => setActiveIdx(videoIndex)}
              onMouseEnter={() => setActiveIdx(videoIndex)}
              aria-label={videoSlot ? 'Video' : labels.noVideo}
              aria-pressed={isVideoActive}
              className={`relative block shrink-0 overflow-hidden rounded-lg border transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[#E77600] ${
                isVideoActive
                  ? 'border-[#2162A1] ring-1 ring-[#2162A1]'
                  : 'border-[#D5D9D9] hover:border-[#007185]'
              }`}
              style={thumbStyle}
            >
              {videoSlot
                ? <video src={videoSlot} muted className="h-full w-full object-cover" />
                : <UploadPlaceholder zone="VIDEO" compact radius={8} />}
              {videoSlot && (
                <span className="pointer-events-none absolute inset-0 grid place-items-center">
                  <span className="grid size-6 place-items-center rounded-full bg-black/60">
                    <Play size={11} className="ml-0.5 fill-white text-white" />
                  </span>
                </span>
              )}
            </button>
          </EditableZone>
        )}
      </div>

      <div className="min-w-0 grow">
        {isVideoActive ? (
          <EditableZone zone="VIDEO">
            <MainFrame>
              {activeSrc
                ? <video src={activeSrc} controls className="h-full w-full object-contain" />
                : <UploadPlaceholder zone="VIDEO" radius={8} />}
              <ShareBtn />
            </MainFrame>
          </EditableZone>
        ) : (
          <MainFrame>
            {activeSrc ? (
              <img src={activeSrc} alt="Main product view" className="h-full w-full object-contain" />
            ) : (
              <UploadPlaceholder zone="IMAGE" radius={8} />
            )}
            <ShareBtn />
          </MainFrame>
        )}
        {more > 0 && <p className="mt-2 text-xs text-gray-500">{put(labels.morePictures, more)}</p>}
      </div>
    </div>
  );
};

// Fixed measured main-image box (369×362) — keeps aspect so upload doesn't jump.
const MainFrame = ({ children }: { children: ReactNode }) => (
  <div
    className="relative overflow-hidden bg-white rounded-sm"
    style={{ width: MAIN_W, maxWidth: '100%', aspectRatio: '1 / 1' }}
  >
    {children}
  </div>
);

const ShareBtn = () => (
  <button
    inert
    className="absolute top-2 right-2 w-9 h-9 rounded-full bg-white border border-[#D5D9D9] shadow-xs flex items-center justify-center text-gray-500 hover:text-gray-800 hover:shadow-md transition-all z-10"
    aria-label="Share product"
  >
    <Share2 size={15} />
  </button>
);

export default ClothingGallery;
