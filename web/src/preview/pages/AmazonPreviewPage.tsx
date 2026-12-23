// Ported from frontend/src/pages/AmazonPreviewPage.jsx of HappyC_Product_Preview_Studio at b1cec74.
import { Fragment, useState } from 'react';
import type { ListingPreview } from '../../api/client';
import Header from '../components/amazon/Header';
import AmazonLogo from '../components/amazon/AmazonLogo';
import MobileSectionNav from '../components/amazon/mobile/MobileSectionNav';
import ProductTitleBlock from '../components/amazon/ProductTitleBlock';
import MobileStickyCTA from '../components/amazon/mobile/MobileStickyCTA';
import UploadPlaceholder from '../components/amazon/UploadPlaceholder';
import AplusCarousel from '../components/amazon/AplusCarousel';
import AplusContent from '../components/amazon/AplusContent';
import ProductGallery from '../components/amazon/ProductGallery';
import ProductInfo from '../components/amazon/ProductInfo';
import BuyBox from '../components/amazon/BuyBox';
import EditableZone from '../components/shared/EditableZone';
import { Marked, Missing, useWords } from '../words';
import { Play, ChevronDown, Flag, Share2 } from 'lucide-react';

/** A bullet with its lead in bold, as the Studio draws it. Both parts are cut out of the bullet as it is written, so a mark keeps its place. */
const Bullet = ({ text, index }: { text: string; index: number }) => {
  const lead = /^[^–—:]{3,60}[–—:]/.exec(text)?.[0].length ?? 0;
  if (!lead) return <Marked field="bullets" index={index} text={text} />;
  return (
    <>
      <strong><Marked field="bullets" index={index} text={text} to={lead} /></strong>{' '}
      <Marked field="bullets" index={index} text={text} from={lead} />
    </>
  );
};

/* ══════════════════════════════════════════════════════════════
   MAIN PAGE
   ══════════════════════════════════════════════════════════════ */
type Props = { product: ListingPreview['product']; images: string[]; videos?: string[]; variants: ListingPreview['variants']; caseType: number };

const AmazonPreviewPage = ({ product, images, videos = [], variants, caseType }: Props) => {
  const { labels } = useWords();
  const [activeVideo, setActiveVideo] = useState(0);
  const breadcrumb = product.place;
  // what the page says of the product, each line only when the listing has it
  const information: [string, string | null][] = [
    ['Brand', product.brand],
    ...product.attributes.map((attribute): [string, string] => [attribute.name, attribute.value]),
    ['Department', product.productType],
    ['ASIN', product.marketplaceId],
  ];

  return (
    <div className="font-amazon min-h-screen bg-[#EAEDED] text-[#111] text-[13px] relative">
      {/* The header, the footer and every button that does nothing here are scenery: nobody can reach them */}
      <div inert className="contents"><Header caseType={caseType} /></div>
      <main className="contents">
      {/* ── Breadcrumb ── */}
      {breadcrumb.length > 0 && <div className="bg-white border-b border-gray-200">
        <div className="max-w-[1500px] mx-auto px-4 py-1.5 text-xs text-[#565959] flex gap-1.5 flex-wrap">
          {breadcrumb.map((crumb, i) => (
            <Fragment key={i}>
              {i > 0 && <span className="text-gray-400">›</span>}
              <span className={i === breadcrumb.length - 1 ? 'text-gray-800' : 'text-[#007185] cursor-pointer hover:text-orange-600 hover:underline'}>
                {crumb}
              </span>
            </Fragment>
          ))}
        </div>
      </div>}

      {/* ══════════════════════════════════════════════════
          [1] MAIN PRODUCT — Gallery | Info | BuyBox
          🔴 IMAGE zone   🟢 TEXT zone
         ══════════════════════════════════════════════════ */}
      <div className="bg-white">
        <div className="max-w-[1500px] mx-auto px-4 py-5">
          {/* Mobile: title / store above the gallery (real Amazon mobile order) */}
          <div className="md:hidden mb-3">
            <EditableZone zone="TEXT">
              <ProductTitleBlock title={product.title} brand={product.brand} />
            </EditableZone>
          </div>

          <div className="grid grid-cols-1 md:grid-cols-12 gap-5 lg:gap-7 relative overflow-visible">

            {/* Gallery — 🔴 IMAGE zone (sticky). Under the mouse it lies above the columns beside it, for its zoom panel opens over them in every layout */}
            <div data-amazon-gallery-column className="md:col-span-5 overflow-visible md:sticky md:top-2 self-start hover:z-40">
              <EditableZone zone="IMAGE">
                <ProductGallery images={images} videos={videos} caseType={caseType} />
              </EditableZone>
            </div>

            {/* Info — 🟢 TEXT zone (title + details) + About this item */}
            <div className="md:col-span-4 space-y-4">
              <EditableZone zone="TEXT">
                <ProductInfo product={product} variants={variants} />
              </EditableZone>

              {/* About this item — 🟢 separate TEXT zone */}
                <EditableZone zone="TEXT">
                  <div className="px-1 pt-2 border-t border-gray-200">
                    <h3 className="text-base font-bold mb-2">About this item</h3>
                    {product.bullets.length === 0 && <Missing />}
                    <ul className="list-disc pl-5 space-y-2 text-[13px] text-gray-900">
                      {product.bullets.map((point, idx) => (
                        <li key={idx} className="leading-relaxed"><Bullet text={point} index={idx} /></li>
                      ))}
                    </ul>
                    <a inert href="#" className="text-[13px] text-[#007185] hover:text-[#c45500] hover:underline inline-block mt-2">˅ See more</a>
                  </div>
                </EditableZone>

              {/* Collapsible rows — static chrome (matches reference) */}
              <div className="px-1">
                {['Style', 'Item details'].map((label) => (
                  <div key={label} className="border-t border-gray-200 py-3.5 flex items-center justify-between cursor-pointer">
                    <span className="text-base font-bold">{label}</span>
                    <ChevronDown size={18} className="text-gray-500" />
                  </div>
                ))}
                <div className="border-t border-gray-200 pt-3.5">
                  <span className="inline-block border border-[#d5d9d9] rounded-lg px-3.5 py-2 text-[13px] cursor-pointer shadow-xs hover:bg-gray-50">
                    See all product specifications
                  </span>
                </div>
              </div>
            </div>

            {/* BuyBox — sticky */}
            <div className="md:col-span-3 flex md:justify-end md:sticky md:top-2 self-start">
              <BuyBox price={product.price} seller={product.seller} customized={product.customized} />
            </div>
          </div>
        </div>
      </div>

      {/* Sticky in-page section tabs — mobile only (Top / Details / Explore / Reviews) */}
      <MobileSectionNav />

      {/* ══════════════════════════════════════════════════
          [2] PRODUCT DESCRIPTION — A+ content  (anchor: Details)
          Featured-content carousel (measured 1293×530) + stacked static
          banners. Both data-driven & placeholder-scaffolded — no hardcoded art.
         ══════════════════════════════════════════════════ */}
      <div id="amz-details" className="bg-white mt-3 scroll-mt-12">
        <div className="max-w-[1500px] mx-auto px-4 py-5">
          <h2 className="text-xl font-bold text-gray-900 mb-4 pb-2 border-b border-gray-200">Product description</h2>
          <EditableZone zone="TEXT">
            <p className="mb-5 whitespace-pre-wrap text-sm leading-relaxed text-gray-900">
              {product.description ? <Marked field="description" text={product.description} /> : <Missing />}
            </p>
          </EditableZone>
          <AplusCarousel />
          <AplusContent />
        </div>
      </div>

      {(product.searchTerms || product.itemHighlights || product.productType) && (
        <section className="mx-auto mt-3 max-w-[1500px] bg-white px-4 py-5" aria-label={labels.hiddenFields}>
          <h2 className="mb-2 text-sm font-bold">{labels.hiddenFields}</h2>
          {product.searchTerms && <p className="text-sm break-words"><strong>{labels.searchTerms}:</strong> {product.searchTerms}</p>}
          {product.itemHighlights && <p className="text-sm break-words"><strong>{labels.itemHighlights}:</strong> {product.itemHighlights}</p>}
          {product.productType && <p className="text-sm break-words"><strong>{labels.productType}:</strong> {product.productType}</p>}
        </section>
      )}

      {/* ══════════════════════════════════════════════════
          [4] PRODUCT INFORMATION TABLE
         ══════════════════════════════════════════════════ */}
      <div className="bg-white mt-3">
        <div className="max-w-[1500px] mx-auto px-4 py-5">
          <h2 className="text-xl font-bold text-gray-900 mb-4 pb-2 border-b border-gray-200">Product information</h2>
          <div className="max-w-4xl">
            {information.filter(([k, v]) => v || k === 'Brand').map(([k, v], i) => (
              <div key={i} className={`flex flex-col gap-1 py-2 px-4 text-sm sm:flex-row sm:gap-0 ${i % 2 === 0 ? 'bg-[#F7F7F7]' : 'bg-white'}`}>
                <span className="w-full shrink-0 font-bold text-gray-700 sm:w-56">{k}</span>
                <span className="text-gray-800">{v ?? <Missing />}</span>
              </div>
            ))}
          </div>
        </div>
      </div>

      {/* ══════════════════════════════════════════════════
          [6] PRODUCT VIDEOS — 🟣 VIDEO zone
         ══════════════════════════════════════════════════ */}
      {/* Always shown as a scaffold — video slot or empty slot (VIDEO zone) */}
      <div className="bg-white mt-3">
          <div className="max-w-[1500px] mx-auto px-4 py-5">
            <EditableZone zone="VIDEO">
              <h2 className="text-xl font-bold text-gray-900 mb-4">Product Videos</h2>

              {/* Large 16:9 player — video or empty slot */}
              <div className="relative bg-black rounded-md overflow-hidden mx-auto"
                style={{ maxWidth: 1000, aspectRatio: '16/9' }}>
                {videos.length > 0 ? (
                  <>
                    <video
                      key={videos[activeVideo]}
                      src={videos[activeVideo]}
                      controls
                      className="w-full h-full object-contain"
                    />
                    <div className="absolute top-3 left-4 text-white pointer-events-none drop-shadow-sm">
                      <div className="text-sm font-bold leading-tight">{product.brand}</div>
                      <div className="text-xs opacity-90 leading-tight line-clamp-1 max-w-[240px]">
                        {product.title}
                      </div>
                    </div>
                    <button inert className="absolute top-3 right-4 text-white/90 hover:text-white" aria-label="Report">
                      <Flag size={18} />
                    </button>
                    <button inert className="absolute bottom-14 right-4 w-10 h-10 rounded-full bg-black/40 hover:bg-black/60 text-white flex items-center justify-center" aria-label="Share">
                      <Share2 size={16} />
                    </button>
                  </>
                ) : (
                  <UploadPlaceholder zone="VIDEO" radius={6} />
                )}
              </div>

              {/* Multi-video selector */}
              {videos.length > 1 && (
                <div className="flex gap-3 mt-4 overflow-x-auto pb-1">
                  {videos.map((_, idx) => (
                    <button
                      key={idx}
                      onClick={() => setActiveVideo(idx)}
                      className={`relative shrink-0 rounded-sm overflow-hidden bg-gray-900 transition-all
                        ${activeVideo === idx ? 'ring-2 ring-[#007185]' : 'opacity-60 hover:opacity-100'}`}
                      style={{ width: 120, height: 68 }}
                    >
                      <div className="absolute inset-0 flex items-center justify-center">
                        <div className="w-8 h-8 rounded-full bg-white/80 flex items-center justify-center">
                          <Play size={14} className="text-gray-900 ml-0.5" />
                        </div>
                      </div>
                      <span className="absolute bottom-1 right-1.5 text-white text-[10px]">{idx + 1}/{videos.length}</span>
                    </button>
                  ))}
                </div>
              )}
            </EditableZone>
          </div>
        </div>

      {/* ══════════════════════════════════════════════════
          [7] PRODUCT DETAILS — the ASIN, when the listing has one
         ══════════════════════════════════════════════════ */}
      {product.marketplaceId && (
        <div className="bg-white mt-3">
          <div className="max-w-[1500px] mx-auto px-4 py-5">
            <h2 className="text-xl font-bold text-gray-900 mb-4">Product details</h2>
            <div className="text-sm space-y-2">
              <div className="flex gap-2">
                <span className="font-bold text-gray-800 shrink-0">ASIN</span>
                <span className="text-gray-500">:</span>
                <span className="text-gray-700">{product.marketplaceId}</span>
              </div>
            </div>
          </div>
        </div>
      )}

      {/* The anchor of the tab Explore; the Studio's similar brands are other people's products */}
      <div id="amz-explore" className="scroll-mt-12" />

      {/* ══════════════════════════════════════════════════
          [8] CUSTOMER REVIEWS — none are known  (anchor: Reviews)
         ══════════════════════════════════════════════════ */}
      <div id="amz-reviews" className="bg-white mt-3 scroll-mt-12">
        <div className="max-w-[1500px] mx-auto px-4 py-6">
          <h2 className="text-xl font-bold text-gray-900 mb-5 pb-2 border-b border-gray-200">Customer reviews</h2>

          <div className="grid grid-cols-1 lg:grid-cols-3 gap-8">
            <div>
              <p className="mb-4"><Missing /></p>

              {/* Review this product */}
              <div className="border-t border-gray-200 pt-4">
                <p className="font-bold text-sm mb-1">Review this product</p>
                <p className="text-xs text-gray-500 mb-3">Share your thoughts with other customers</p>
                <button inert className="w-full border border-[#D5D9D9] rounded-full px-5 py-2 text-sm bg-white hover:bg-gray-50 transition-colors shadow-xs">
                  Write a customer review
                </button>
              </div>
            </div>

          </div>
        </div>
      </div>

      </main>
      {/* ══════════════════════════════════════════════════
          FOOTER
         ══════════════════════════════════════════════════ */}
      <footer inert className="mt-6">
        {/* Back to top */}
        <div className="bg-[#37475A] text-white text-xs py-3.5 text-center cursor-pointer hover:bg-[#485769] select-none">
          Back to top
        </div>

        {/* Main footer columns */}
        <div className="bg-[#232F3E] text-white py-10">
          <div className="max-w-[1500px] mx-auto px-8 grid grid-cols-2 md:grid-cols-4 gap-8 text-xs">
            {[
              {
                heading: 'Get to Know Us',
                links: [
                  'Careers', 'Amazon Newsletter', 'About Amazon', 'Accessibility',
                  'Sustainability', 'Press Center', 'Investor Relations',
                  'Amazon Devices', 'Amazon Science',
                ],
              },
              {
                heading: 'Make Money with Us',
                links: [
                  'Sell on Amazon', 'Sell apps on Amazon', 'Supply to Amazon',
                  'Protect & Build Your Brand', 'Become an Affiliate',
                  'Become a Delivery Driver', 'Start a Package Delivery Business',
                  'Advertise Your Products', 'Self-Publish with Us',
                  'Become an Amazon Hub Partner', '› See More Ways to Make Money',
                ],
              },
              {
                heading: 'Amazon Payment Products',
                links: [
                  'Amazon Visa', 'Amazon Store Card', 'Amazon Secured Card',
                  'Amazon Business Card', 'Shop with Points',
                  'Credit Card Marketplace', 'Reload Your Balance',
                  'Gift Cards', 'Amazon Currency Converter',
                ],
              },
              {
                heading: 'Let Us Help You',
                links: [
                  'Your Account', 'Your Orders', 'Shipping Rates & Policies',
                  'Amazon Prime', 'Returns & Replacements',
                  'Manage Your Content and Devices',
                  'Recalls and Product Safety Alerts',
                  'Registry & Gift List', 'Help',
                ],
              },
            ].map((col, i) => (
              <div key={i}>
                <h3 className="font-bold text-[13px] mb-3 text-white">{col.heading}</h3>
                <ul className="space-y-2">
                  {col.links.map((link, j) => (
                    <li key={j} className="text-[#DDD] hover:text-white hover:underline cursor-pointer leading-snug">
                      {link}
                    </li>
                  ))}
                </ul>
              </div>
            ))}
          </div>
        </div>

        {/* Bottom bar — logo + language + country */}
        <div className="bg-[#131A22] text-gray-400 py-8">
          <div className="max-w-[1500px] mx-auto px-4 flex flex-col items-center gap-5">
            {/* Logo */}
            <AmazonLogo className="h-8 w-auto" />

            {/* Language & Country selectors */}
            <div className="flex flex-wrap justify-center gap-3">
              {/* Language */}
              <div className="flex items-center gap-1.5 border border-gray-500 rounded-sm px-3 py-1.5 cursor-pointer hover:border-gray-300 text-white text-[13px] select-none">
                <span className="text-[14px]">🌐</span>
                <span>English</span>
                <svg className="w-3 h-3 ml-1 text-gray-400" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth={2}>
                  <path strokeLinecap="round" strokeLinejoin="round" d="M19 9l-7 7-7-7" />
                </svg>
              </div>
              {/* Country */}
              <div className="flex items-center gap-1.5 border border-gray-500 rounded-sm px-3 py-1.5 cursor-pointer hover:border-gray-300 text-white text-[13px] select-none">
                <span className="text-[14px]">🇺🇸</span>
                <span>United States</span>
                <svg className="w-3 h-3 ml-1 text-gray-400" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth={2}>
                  <path strokeLinecap="round" strokeLinejoin="round" d="M19 9l-7 7-7-7" />
                </svg>
              </div>
            </div>

            {/* Legal links */}
            <div className="flex gap-5 flex-wrap justify-center text-xs">
              {['Conditions of Use', 'Privacy Notice', 'Consumer Health Data Privacy', 'Your Ads Privacy Choices'].map(l => (
                <span key={l} className="cursor-pointer hover:text-white hover:underline">{l}</span>
              ))}
            </div>
            <p className="text-xs">©2026 Happy Creative LLC — Internal Preview Tool</p>
          </div>
        </div>
      </footer>

      {/* Spacer so the sticky CTA never covers the footer bottom (mobile) */}
      <div className="h-16 md:hidden bg-[#131A22]" />

      {/* ── Sticky bottom CTA — mobile only ── */}
      <MobileStickyCTA price={product.price} customized={product.customized} />
    </div>
  );
};

export default AmazonPreviewPage;
