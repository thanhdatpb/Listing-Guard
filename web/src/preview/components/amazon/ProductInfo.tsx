// Ported from frontend/src/components/amazon/ProductInfo.jsx of HappyC_Product_Preview_Studio at b1cec74.
import { useState } from 'react';
import { ChevronUp, ChevronDown } from 'lucide-react';
import type { ListingPreview } from '../../../api/client';
import { Price } from '../../words';
import ProductTitleBlock from './ProductTitleBlock';

// The names Amazon gives the usual variation groups; any other group keeps the name of its column.
const GROUP_TITLES: Record<string, string> = { COLOR: 'Color', SIZE: 'Size', STYLE: 'Style' };
const PAGE_SIZE = 14;

const ProductInfo = ({ product, variants }: { product: ListingPreview['product']; variants: ListingPreview['variants'] }) => {
  const { title, brand, price, attributes } = product;
  const [highlightsOpen, setHighlightsOpen] = useState(true);
  const [variantPages, setVariantPages] = useState<Record<number, number>>({});

  return (
    <div className="flex flex-col px-1 text-[13px] text-gray-900">

      {/* Title block — desktop only (mobile renders it above the gallery) */}
      <div className="hidden md:block">
        <ProductTitleBlock title={title} brand={brand} />
        <div className="border-t border-[#E7E7E7] my-2" />
      </div>

      {/* Price */}
      <div className="flex items-start mb-1">
        <Price price={price} mark="text-[13px] text-[#0F1111] relative top-1.5" whole="text-[28px] text-[#0F1111] leading-none font-medium tracking-tight" dot />
      </div>

      <div className="border-t border-[#E7E7E7] my-2" />

      {/* The variations of the set; the row that is drawn is chosen outside the page, so a button can only be read */}
      {variants.map((group, groupIndex) => {
        const { items } = group;
        const groupTitle = GROUP_TITLES[group.code] ?? group.name;
        const selectedIndex = items.findIndex((item) => item.selected);
        const page = variantPages[groupIndex] ?? Math.max(0, Math.floor(selectedIndex / PAGE_SIZE));
        const pageCount = Math.ceil(items.length / PAGE_SIZE);
        const visibleItems = items.slice(page * PAGE_SIZE, (page + 1) * PAGE_SIZE);
        const isSizeGroup = group.code === 'SKU' || /size|length/i.test(groupTitle);
        const turn = (to: number) => setVariantPages((current) => ({ ...current, [groupIndex]: to }));
        return (
          <section key={`${groupTitle}-${groupIndex}`} className="mb-3" aria-label={`${groupTitle} variations`}>
            <div className="mb-1.5"><strong>{groupTitle}:</strong>{' '}<span>{items[selectedIndex]?.name}</span></div>
            <div className={isSizeGroup ? 'flex flex-wrap gap-1.5' : 'grid grid-cols-[repeat(auto-fill,minmax(64px,1fr))] gap-1.5'}>
              {visibleItems.map((item) => (
                <button
                  key={item.name}
                  type="button"
                  disabled
                  title={item.name}
                  aria-pressed={item.selected}
                  className={`${isSizeGroup ? 'min-h-9 min-w-12 px-3 py-1.5' : 'min-w-0 overflow-hidden p-1'} rounded-md border bg-white text-left transition-colors ${item.selected ? 'border-2 border-[#2162A1] shadow-sm' : 'border-[#D5D9D9] hover:border-[#888C8C]'}`}
                >
                  {isSizeGroup ? <span className="text-[12px]">{item.name}</span> : <>
                    <span aria-hidden="true" className="block aspect-square overflow-hidden rounded-sm bg-[#F7F8F8]">
                      <span className="grid h-full place-items-center px-1 text-center text-[10px] leading-tight text-[#565959]">{item.name}</span>
                    </span>
                    <span className="mt-1 block truncate text-[10px] leading-tight text-[#565959]">{item.name}</span>
                  </>}
                </button>
              ))}
            </div>
            {pageCount > 1 && (
              <nav className="mt-2 flex items-center justify-center gap-1.5" aria-label={`${groupTitle} pages`}>
                <button type="button" onClick={() => turn(Math.max(0, page - 1))} disabled={page === 0} className="size-8 rounded-md border border-[#D5D9D9] disabled:opacity-40" aria-label="Previous variation page">‹</button>
                {Array.from({ length: pageCount }, (_, pageIndex) => (
                  <button key={pageIndex} type="button" onClick={() => turn(pageIndex)} aria-current={pageIndex === page ? 'page' : undefined} className={`size-8 rounded-md border ${pageIndex === page ? 'border-[#2162A1] bg-[#EFF6FC] text-[#0F1111]' : 'border-[#D5D9D9]'}`}>{pageIndex + 1}</button>
                ))}
                <button type="button" onClick={() => turn(Math.min(pageCount - 1, page + 1))} disabled={page === pageCount - 1} className="size-8 rounded-md border border-[#D5D9D9] disabled:opacity-40" aria-label="Next variation page">›</button>
              </nav>
            )}
          </section>
        );
      })}

      {/* Product details accordion */}
      {attributes.length > 0 && (
        <div className="mt-4">
          <h2 className="text-[18px] font-bold text-gray-900 mb-1">Product details</h2>
          <button
            onClick={() => setHighlightsOpen(o => !o)}
            aria-expanded={highlightsOpen}
            className="w-full border-t border-gray-200 py-3 flex items-center justify-between text-left hover:bg-gray-50 px-1 -mx-1 rounded-sm"
          >
            <span className="font-bold text-[15px]">Top highlights</span>
            {highlightsOpen
              ? <ChevronUp size={18} className="text-gray-500 shrink-0" />
              : <ChevronDown size={18} className="text-gray-500 shrink-0" />
            }
          </button>
          {highlightsOpen && (
            <div className="flex flex-col gap-1.5 pb-3 text-[13px]">
              {attributes.map((attribute, i) => (
                <div key={i} className="flex gap-3">
                  <span className="w-40 shrink-0 font-bold text-gray-700">{attribute.name}</span>
                  <span className="flex-1 text-gray-800">{attribute.value}</span>
                </div>
              ))}
            </div>
          )}
        </div>
      )}
    </div>
  );
};

export default ProductInfo;
