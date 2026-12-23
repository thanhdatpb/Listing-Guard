// Ported from frontend/src/components/etsy/EtsyShopCard.jsx of HappyC_Product_Preview_Studio at b1cec74.
// The shop, by the one thing known of it: its name.
const EtsyShopCard = ({ shopName }: { shopName: string }) => {
  return (
    <section className="border border-gray-200 rounded-lg p-6 mt-10">
      {/* Shop header */}
      <div className="flex flex-wrap items-start gap-4">
        <div className="w-14 h-14 rounded-lg bg-linear-to-br from-orange-400 to-amber-500 flex items-center justify-center text-white font-black text-xl shrink-0">
          {shopName.charAt(0)}
        </div>
        <div className="grow min-w-0">
          <h3 className="text-lg font-semibold text-gray-900">{shopName}</h3>
        </div>
        <div inert className="flex gap-2 shrink-0">
          <button className="border border-gray-900 text-gray-900 font-semibold px-4 py-2 rounded-full hover:bg-gray-50 text-sm">
            Follow shop
          </button>
          <button className="border border-gray-300 text-gray-800 font-semibold px-4 py-2 rounded-full hover:bg-gray-50 text-sm">
            Message seller
          </button>
        </div>
      </div>
    </section>
  );
};

export default EtsyShopCard;
