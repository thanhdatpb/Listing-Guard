// Ported from frontend/src/components/etsy/EtsyBuyBox.jsx of HappyC_Product_Preview_Studio at b1cec74.
import { useState } from 'react';
import { ChevronDown, ChevronUp, Heart, ShieldCheck, Leaf } from 'lucide-react';
import type { ListingPreview } from '../../../api/client';
import { Marked, Missing, priceParts } from '../../words';

// The names Etsy gives the usual options; any other keeps the name of its column.
const OPTIONS: Record<string, string> = { COLOR: 'Color', SIZE: 'Size', STYLE: 'Style' };

// EtsyBuyBox — the right-hand purchase column of an Etsy listing.
// The <title> and <item details> blocks are the TEXT-zone editable content.
const EtsyBuyBox = ({ product, variants }: { product: ListingPreview['product']; variants: ListingPreview['variants'] }) => {
  const { title, seller, price, materials, personalization } = product;
  const [qty, setQty] = useState(1);
  const [showItemDetails, setShowItemDetails] = useState(true);
  const parts = price ? priceParts(price) : null;

  return (
    <div className="flex flex-col">
      {/* ── Price ── */}
      <div className="mb-1">
        <div className="flex items-baseline gap-2">
          <span className="text-[22px] font-semibold text-[#c1441e]">{parts ? `$${parts.whole}.${parts.cents}` : price ?? <Missing />}</span>
        </div>
      </div>

      {/* ── Title (TEXT zone) ── */}
      <h1 className="text-[15px] leading-snug text-gray-900 mb-2">
        {title ? <Marked field="title" text={title} /> : <Missing />}
      </h1>

      {/* ── Shop ── */}
      <div className="flex items-center gap-1.5 mb-2 text-[13px]">
        <span className="font-semibold text-gray-900 hover:underline cursor-pointer">{seller}</span>
      </div>

      {/* ── The options the listing has, and none when it has none ── */}
      {variants.map((group, i) => (
        <div key={i} className="mb-3">
          <label className="text-[13px] font-semibold text-gray-800 block mb-1">
            {OPTIONS[group.code] ?? group.name}
            <select
              defaultValue={group.items.find((item) => item.selected)?.name ?? ''}
              className="mt-1 w-full border border-gray-400 rounded-md px-3 py-2.5 text-sm font-normal text-gray-700 bg-white focus:outline-hidden focus:border-gray-900"
            >
              <option value="">Select an option</option>
              {group.items.map((item) => <option key={item.name}>{item.name}</option>)}
            </select>
          </label>
        </div>
      ))}

      {/* ── What the shop asks the buyer to write, when the listing asks for it ── */}
      {personalization && (
        <div className="mb-3 text-[13px]">
          <p className="font-semibold text-gray-800 mb-1">Personalization</p>
          <p className="whitespace-pre-wrap break-words text-gray-700">{personalization}</p>
        </div>
      )}

      <button inert className="text-[13px] text-gray-700 underline underline-offset-2 self-start mb-4 hover:text-gray-900">
        + Create your option
      </button>

      {/* ── Quantity ── */}
      <div inert className="mb-4">
        <label className="text-[13px] font-semibold text-gray-800 block mb-1">Quantity</label>
        <select
          value={qty}
          onChange={(e) => setQty(Number(e.target.value))}
          className="w-24 border border-gray-400 rounded-md px-3 py-2.5 text-sm bg-white focus:outline-hidden focus:border-gray-900"
        >
          {[1, 2, 3, 4, 5].map((n) => <option key={n}>{n}</option>)}
        </select>
      </div>

      {/* ── Add to cart ── */}
      <button inert className="w-full bg-[#1c1c1c] hover:bg-black text-white font-semibold py-3.5 rounded-full transition-colors text-[15px] mb-2">
        Add to cart
      </button>
      <button inert className="w-full border border-gray-400 text-gray-900 font-semibold py-3 rounded-full hover:bg-gray-50 transition-colors text-sm flex items-center justify-center gap-2 mb-5">
        <Heart size={16} /> Add to favorites
      </button>

      {/* ── Item details (TEXT zone) ── */}
      <div className="border-t border-gray-200 pt-4">
        <button
          className="flex items-center justify-between w-full text-left"
          onClick={() => setShowItemDetails((v) => !v)}
          aria-expanded={showItemDetails}
        >
          <span className="text-base font-semibold text-gray-900">Item details</span>
          {showItemDetails ? <ChevronUp size={18} className="text-gray-500" /> : <ChevronDown size={18} className="text-gray-500" />}
        </button>

        {showItemDetails && (
          <div className="mt-3">
            <p className="text-sm font-semibold text-gray-900 mb-2">Highlights</p>
            <ul className="space-y-1.5 mb-3">
              <li className="flex items-start gap-2 text-[13px] text-gray-700">
                <span className="mt-1.5 w-1 h-1 rounded-full bg-gray-500 shrink-0" />
                Materials: {materials.length > 0 ? materials.join(', ') : <Missing />}
              </li>
            </ul>
            <button inert className="text-[13px] text-gray-700 underline underline-offset-2 hover:text-gray-900">
              Learn more about this item
            </button>
          </div>
        )}
      </div>

      {/* ── Did you know? ── */}
      <div className="border-t border-gray-200 pt-4 mt-4">
        <p className="text-base font-semibold text-gray-900 mb-3">Did you know?</p>
        <div className="flex items-start gap-2.5 mb-3">
          <ShieldCheck size={18} className="text-gray-500 shrink-0 mt-0.5" />
          <p className="text-[13px] text-gray-700 leading-relaxed">
            <strong className="font-semibold">Etsy Purchase Protection:</strong> Shop confidently on Etsy
            knowing if something goes wrong with an order, we've got your back for all eligible purchases.
          </p>
        </div>
        <div className="flex items-start gap-2.5">
          <Leaf size={18} className="text-green-600 shrink-0 mt-0.5" />
          <p className="text-[13px] text-gray-700 leading-relaxed bg-green-50 rounded-md px-3 py-2">
            Etsy invests in climate solutions like electric trucks and carbon offsets for every delivery.
          </p>
        </div>
        <button inert className="mt-3 w-full border border-gray-900 text-gray-900 font-semibold py-2.5 rounded-full hover:bg-gray-50 transition-colors text-sm">
          View additional shop policies
        </button>
      </div>

      {/* ── Footer accordions ── */}
      <div inert className="mt-4 divide-y divide-gray-200 border-t border-gray-200">
        {['FAQs', 'Meet your sellers'].map((label) => (
          <button key={label} className="flex items-center justify-between w-full py-3.5 text-sm font-semibold text-gray-900">
            {label}
            <ChevronDown size={18} className="text-gray-500" />
          </button>
        ))}
        <button className="text-[13px] text-gray-500 hover:underline py-3.5 text-left w-full">
          View shop registration details
        </button>
      </div>
    </div>
  );
};

export default EtsyBuyBox;
