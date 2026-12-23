// Ported from frontend/src/components/amazon/Header.jsx of HappyC_Product_Preview_Studio at b1cec74.
import useIsMobile from '../../hooks/useIsMobile';
import HeaderDesktop from './desktop/HeaderDesktop';
import HeaderMobile from './mobile/HeaderMobile';
import type { HeaderProps } from './desktop/HeaderDesktop';

// Breakpoint selector — renders only the mobile OR desktop header (one DOM tree).
const Header = (props: HeaderProps) => {
  const isMobile = useIsMobile();
  return isMobile ? <HeaderMobile {...props} /> : <HeaderDesktop {...props} />;
};

export default Header;
