// Ported from frontend/src/components/amazon/BuyBox.jsx of HappyC_Product_Preview_Studio at b1cec74.
import { MapPin } from 'lucide-react';
import { Price } from '../../words';

// Right-hand purchase column — matches the real Amazon "Customize now" flow
// for made-to-order / personalized products (reference: image 2). Scenery: nothing in it can be reached.
// The button is "Add to Cart" only when the listing is known not to be customized (null: nobody can tell).
const BuyBox = ({ price, seller, customized }: { price: string | null; seller: string; customized: boolean | null }) => {
  return (
    <div inert className="w-full md:max-w-[300px] text-[13px] text-[#0F1111]">
      {/* ── Main purchase box ── */}
      <div className="border border-[#D5D9D9] rounded-lg p-4 bg-white">

        {/* Price (black) */}
        <div className="flex items-start mb-2">
          <Price price={price} mark="text-[13px] relative top-0.5" whole="text-[28px] leading-none font-medium tracking-tight" />
        </div>

        {/* Deliver to */}
        <div className="flex items-start gap-1 text-[#007185] mt-3 mb-3 text-[12px] cursor-pointer leading-tight">
          <MapPin size={14} className="text-black shrink-0 mt-px" />
          <span className="hover:underline">Deliver to New York<br />10001</span>
        </div>

        {/* Customize now, or Add to Cart */}
        <button className="w-full min-h-[44px] py-2.5 bg-[#FFD814] hover:bg-[#F7CA00] active:bg-[#DDB100] border border-[#FCD200] rounded-full text-[13px] shadow-[0_1px_2px_rgba(15,17,17,0.15)] transition-colors cursor-pointer mb-2">
          {customized === false ? 'Add to Cart' : 'Customize now'}
        </button>
        {customized !== false && <div className="text-[12px] text-[#565959] leading-snug mb-4">
          By clicking "Customize now", you agree to these{' '}
          <a href="#" className="text-[#007185] hover:text-[#C45500] hover:underline">Terms and Conditions.</a>
        </div>}

        {/* Seller info grid */}
        <div className="grid grid-cols-[86px_1fr] gap-y-2 text-[12px] text-[#565959]">
          <span>Shipper / Seller</span>
          <a href="#" className="text-[#007185] hover:text-[#C45500] hover:underline">{seller}</a>
          <span>Payment</span>
          <a href="#" className="text-[#007185] hover:text-[#C45500] hover:underline">Secure transaction</a>
        </div>

        {/* Divider + Add to List */}
        <div className="border-t border-[#E7E7E7] mt-4 pt-4">
          <button className="w-full min-h-[40px] bg-white hover:bg-[#F7FAFA] border border-[#D5D9D9] py-2 rounded-lg shadow-xs text-[13px] transition-colors cursor-pointer">
            Add to List
          </button>
        </div>
      </div>
    </div>
  );
};

export default BuyBox;
