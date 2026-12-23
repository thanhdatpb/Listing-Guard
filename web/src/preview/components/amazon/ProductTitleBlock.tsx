// Ported from frontend/src/components/amazon/ProductTitleBlock.jsx of HappyC_Product_Preview_Studio at b1cec74.
import { Marked, Missing } from '../../words';

// Store link + title.
// Shared: desktop renders it inside ProductInfo; mobile renders it above the
// gallery (real Amazon mobile shows the title before the product image).
const ProductTitleBlock = ({ title, brand }: { title: string | null; brand: string | null }) => (
  <div className="text-[13px] text-gray-900">
    {/* Store link */}
    {brand && (
      <a inert href="#" className="text-[13px] text-[#007185] hover:text-[#C45500] hover:underline mb-1.5 block">
        Visit the {brand} Store
      </a>
    )}

    {/* Title */}
    <h1 className="text-[20px] md:text-[21px] leading-[1.3] font-medium text-gray-900 mb-1.5">
      {title ? <Marked field="title" text={title} /> : <Missing />}
    </h1>
  </div>
);

export default ProductTitleBlock;
