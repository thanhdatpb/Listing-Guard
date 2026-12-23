// Ported from frontend/src/components/etsy/EtsyReviews.jsx of HappyC_Product_Preview_Studio at b1cec74.
import { Missing } from '../../words';

// The place of the reviews. The Studio fills it with sample reviews; a listing in Listing Guard has none.
const EtsyReviews = () => {
  return (
    <section id="reviews" className="border-t border-gray-200 pt-8 mt-10">
      <h2 className="text-[22px] font-semibold text-gray-900 mb-5">
        Reviews for this item
      </h2>
      <Missing />
    </section>
  );
};

export default EtsyReviews;
