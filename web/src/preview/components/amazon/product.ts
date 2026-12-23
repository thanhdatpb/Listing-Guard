/** The fields that the Studio's Amazon components read (its `productData`). The Studio is JavaScript and has no such file. */
export type VariationItem = { name: string; image?: string; price?: string | number; selected?: boolean; asin?: string };
export type VariationGroup = { title: string; items: VariationItem[] };
export type VariantCombination = { dimensions?: Record<string, string>; unavailable?: boolean };

export type AmazonProduct = {
  asin?: string;
  title?: string;
  brand?: string;
  price?: string | number;
  rating?: string | number;
  reviewsCount?: string | number;
  boughtRecently?: string;
  salesStat?: string;
  badges?: string[];
  colors?: ({ name: string; image?: string; price?: string | number } | string)[];
  sizes?: string[];
  fabricType?: string;
  careInstructions?: string;
  origin?: string;
  bulletPoints?: string[];
  description?: string;
  categories?: string[];
  images?: string[];
  videos?: string[];
  aPlusSlides?: string[];
  aPlusBanners?: string[];
  searchTerms?: string;
  productType?: string;
  seller?: string;
  deliveryText?: string;
  promotion?: string;
  variationLabel?: string;
  variationGroups?: VariationGroup[];
  variantCombinations?: VariantCombination[];
};
