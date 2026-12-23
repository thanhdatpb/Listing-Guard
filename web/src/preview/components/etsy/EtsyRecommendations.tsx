// Ported from frontend/src/components/etsy/EtsyRecommendations.jsx of HappyC_Product_Preview_Studio at b1cec74.
const INTEREST_CARDS = [
  { label: 'Handmade gifts', bg: 'from-emerald-100 to-emerald-200' },
  { label: 'Personalized finds', bg: 'from-amber-100 to-amber-200' },
  { label: 'Gifts for family', bg: 'from-rose-100 to-rose-200' },
  { label: 'Home favorites', bg: 'from-sky-100 to-sky-200' },
  { label: 'Everyday keepsakes', bg: 'from-violet-100 to-violet-200' },
];

const EtsyRecommendations = ({ tags }: { tags: string[] }) => {
  const searchChips = tags.slice(0, 12);

  return (
    <div className="space-y-12 mt-12">
      {/* Browse by interest */}
      <section>
        <div className="flex items-end justify-between mb-4">
          <div>
            <p className="text-xs font-bold tracking-wider text-gray-400 uppercase mb-1">Gifts</p>
            <h2 className="text-xl font-semibold text-gray-900">Browse by interest for the best gifts</h2>
          </div>
          <button inert className="bg-gray-900 text-white text-sm font-semibold px-5 py-2.5 rounded-full hover:bg-black">Shop now</button>
        </div>
        <div className="grid grid-cols-2 sm:grid-cols-5 gap-4">
          {INTEREST_CARDS.map((c) => (
            <div key={c.label} className={`rounded-xl bg-linear-to-br ${c.bg} aspect-square flex items-end p-4 cursor-pointer hover:opacity-90 transition-opacity`}>
              <span className="text-sm font-bold text-gray-800">{c.label}</span>
            </div>
          ))}
        </div>
      </section>

      {/* Explore related searches: the tags of the listing */}
      {searchChips.length > 0 && <section>
        <h2 className="text-xl font-semibold text-gray-900 mb-4">Explore related searches</h2>
        <div className="flex flex-wrap gap-2.5">
          {searchChips.map((s, i) => (
            <span key={i} className="rounded-full border border-gray-300 px-4 py-2 text-[13px] text-gray-700 hover:bg-gray-50 cursor-pointer">
              {s}
            </span>
          ))}
        </div>
      </section>}
    </div>
  );
};

export default EtsyRecommendations;
