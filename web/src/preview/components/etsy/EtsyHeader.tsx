// Ported from frontend/src/components/etsy/EtsyHeader.jsx of HappyC_Product_Preview_Studio at b1cec74.
import useIsMobile from '../../hooks/useIsMobile';
import EtsyHeaderDesktop from './desktop/EtsyHeaderDesktop';
import EtsyHeaderMobile from './mobile/EtsyHeaderMobile';

// Breakpoint selector — renders only the mobile OR desktop Etsy header.
const EtsyHeader = () => {
  const isMobile = useIsMobile();
  return isMobile ? <EtsyHeaderMobile /> : <EtsyHeaderDesktop />;
};

export default EtsyHeader;
