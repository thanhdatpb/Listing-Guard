// Ported from frontend/src/pages/EtsyPreviewPage.jsx of HappyC_Product_Preview_Studio at b1cec74.
import EtsyHeader from '../components/etsy/EtsyHeader';
import EtsyGallery from '../components/etsy/EtsyGallery';
import EtsyBuyBox from '../components/etsy/EtsyBuyBox';
import EtsyReviews from '../components/etsy/EtsyReviews';
import EtsyShopCard from '../components/etsy/EtsyShopCard';
import EtsyRecommendations from '../components/etsy/EtsyRecommendations';
import EtsyFooter from '../components/etsy/EtsyFooter';
import EditableZone from '../components/shared/EditableZone';

export type EtsyProduct = {
  title?: string;
  brand?: string;
  taxonomyPath?: string;
  images?: string[];
  videos?: string[];
  bulletPoints?: string[];
  rating?: string | number;
  reviewsCount?: string | number;
  price?: string | number;
  oldPrice?: string | number;
  description?: string;
  materials?: string[];
  tags?: string[];
  whoMade?: string;
  whenMade?: string;
  quantity?: string | number | null;
};

const EtsyPreviewPage = ({ product: pd }: { product: EtsyProduct }) => {
  const shopName     = pd.brand || 'HappyCreative';
  const categoryCrumbs = String(pd.taxonomyPath || 'Home & Living').split('>').slice(0, 2).map((crumb) => crumb.trim());
  const images       = pd.images || [];
  const videos       = pd.videos || [];
  const bulletPoints = pd.bulletPoints || [];
  const rating       = pd.rating || '4.9';
  const reviewCount  = pd.reviewsCount || '8,512';

  return (
    <div className="font-etsy min-h-screen bg-white text-gray-900 relative">
      <EtsyHeader />

      <main className="max-w-[1200px] mx-auto pt-4 px-4 pb-16">
        {/* Breadcrumb */}
        <nav className="text-[13px] text-gray-500 mb-4 flex items-center gap-1.5">
          <a href="#" className="hover:underline">Homepage</a>
          <span>/</span>
          {categoryCrumbs.map((crumb) => <span key={crumb} className="text-gray-700">{crumb}</span>)}
        </nav>

        {/* ── Two-column: gallery (left) + buy box (right) ── */}
        <div className="grid grid-cols-1 lg:grid-cols-12 gap-8">

          {/* Left column */}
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

            <EtsyReviews rating={rating} reviewCount={reviewCount} photos={images} />
            <EtsyShopCard shopName={shopName} products={images} />
          </div>

          {/* Right column — sticky buy box */}
          <div className="lg:col-span-5">
            <div className="lg:sticky lg:top-4">
              <EditableZone zone="TEXT">
                <EtsyBuyBox
                  title={pd.title}
                  shopName={shopName}
                  rating={rating}
                  reviewCount={reviewCount}
                  price={Number(pd.price || 0)}
                  listPrice={Number(pd.oldPrice || 0)}
                  bulletPoints={bulletPoints}
                  materials={pd.materials || []}
                  images={images}
                />
              </EditableZone>
              {(pd.description || pd.materials?.length || pd.tags?.length || pd.whoMade || pd.whenMade || pd.taxonomyPath || pd.quantity != null) && (
                <EditableZone zone="TEXT">
                  <section className="mt-5 space-y-2 rounded-xl border p-4 text-sm" aria-label="Chi tiết listing Etsy">
                    {pd.description && <p className="whitespace-pre-wrap">{pd.description}</p>}
                    {pd.materials && pd.materials.length > 0 && <p><strong>Materials:</strong> {pd.materials.join(', ')}</p>}
                    {pd.tags && pd.tags.length > 0 && <p><strong>Tags:</strong> {pd.tags.join(', ')}</p>}
                    {pd.whoMade && <p><strong>Who made:</strong> {pd.whoMade}</p>}
                    {pd.whenMade && <p><strong>When made:</strong> {pd.whenMade}</p>}
                    {pd.taxonomyPath && <p><strong>Danh mục:</strong> {pd.taxonomyPath}</p>}
                    {pd.quantity != null && <p><strong>Số lượng:</strong> {pd.quantity}</p>}
                  </section>
                </EditableZone>
              )}
            </div>
          </div>
        </div>

        {/* ── Full-width recommendations ── */}
        <EtsyRecommendations images={images} tags={pd.tags || []} productTitle={pd.title} />
      </main>

      <EtsyFooter />
    </div>
  );
};

export default EtsyPreviewPage;
