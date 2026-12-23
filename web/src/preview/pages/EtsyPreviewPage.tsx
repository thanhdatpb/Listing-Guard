// Ported from frontend/src/pages/EtsyPreviewPage.jsx of HappyC_Product_Preview_Studio at b1cec74.
import { Fragment } from 'react';
import type { ListingPreview } from '../../api/client';
import { Marked, Missing, useWords } from '../words';
import EtsyHeader from '../components/etsy/EtsyHeader';
import EtsyGallery from '../components/etsy/EtsyGallery';
import EtsyBuyBox from '../components/etsy/EtsyBuyBox';
import EtsyReviews from '../components/etsy/EtsyReviews';
import EtsyShopCard from '../components/etsy/EtsyShopCard';
import EtsyRecommendations from '../components/etsy/EtsyRecommendations';
import EtsyFooter from '../components/etsy/EtsyFooter';
import EditableZone from '../components/shared/EditableZone';

type Props = { product: ListingPreview['product']; images: string[]; videos?: string[]; variants: ListingPreview['variants'] };

const EtsyPreviewPage = ({ product: pd, images, videos = [], variants }: Props) => {
  const { labels } = useWords();

  return (
    <div className="font-etsy min-h-screen bg-white text-gray-900 relative">
      {/* The header and the footer are scenery: nobody can reach them */}
      <div inert className="contents"><EtsyHeader /></div>

      <main className="max-w-[1200px] mx-auto pt-4 px-4 pb-16">
        {/* Breadcrumb */}
        <nav className="text-[13px] text-gray-500 mb-4 flex flex-wrap items-center gap-1.5">
          <a inert href="#" className="hover:underline">Homepage</a>
          {pd.place.map((crumb, i) => <Fragment key={i}><span>/</span><span className="text-gray-700">{crumb}</span></Fragment>)}
        </nav>

        {/* ── Two columns: gallery, reviews and shop (left) + buy box (right). On a phone the buy box comes right after the gallery ── */}
        <div className="grid grid-cols-1 lg:grid-cols-12 lg:grid-rows-[auto_1fr] gap-8 lg:gap-y-0">

          {/* Gallery */}
          <div className="lg:col-span-7">
            {videos.length > 0 ? (
              <EditableZone zone="VIDEO">
                <EditableZone zone="IMAGE">
                  <EtsyGallery images={images} videos={videos} />
                </EditableZone>
              </EditableZone>
            ) : (
              <EditableZone zone="IMAGE">
                <EtsyGallery images={images} videos={videos} />
              </EditableZone>
            )}
          </div>

          {/* Right column — sticky buy box */}
          <div className="lg:col-span-5 lg:col-start-8 lg:row-start-1 lg:row-span-2">
            <div className="lg:sticky lg:top-4">
              <EditableZone zone="TEXT">
                <EtsyBuyBox product={pd} variants={variants} />
              </EditableZone>
              <EditableZone zone="TEXT">
                <section className="mt-5 space-y-2 rounded-xl border p-4 text-sm break-words" aria-label={labels.details}>
                  <p className="whitespace-pre-wrap">{pd.description ? <Marked field="description" text={pd.description} /> : <Missing />}</p>
                  {pd.materials.length > 0 && <p><strong>Materials:</strong> {pd.materials.join(', ')}</p>}
                  <p><strong>Tags:</strong> {pd.tags.length === 0 ? <Missing /> : pd.tags.map((tag, i) => (
                    <Fragment key={i}>{i > 0 && ', '}<Marked field="tags" index={i} text={tag} /></Fragment>
                  ))}</p>
                  {pd.whoMade && <p><strong>Who made:</strong> {pd.whoMade}</p>}
                  {pd.whenMade && <p><strong>When made:</strong> {pd.whenMade}</p>}
                  {pd.place.length > 0 && <p><strong>{labels.category}:</strong> {pd.place.join(' > ')}</p>}
                  {pd.quantity && <p><strong>{labels.quantity}:</strong> {pd.quantity}</p>}
                </section>
              </EditableZone>
            </div>
          </div>

          {/* Under the gallery — reviews and shop */}
          <div className="lg:col-span-7 lg:col-start-1 lg:row-start-2">
            <EtsyReviews />
            <EtsyShopCard shopName={pd.seller} />
          </div>
        </div>

        {/* ── Full-width recommendations ── */}
        <EtsyRecommendations tags={pd.tags} />
      </main>

      <div inert className="contents"><EtsyFooter /></div>
    </div>
  );
};

export default EtsyPreviewPage;
