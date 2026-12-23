/// <reference types="vite/client" />
import { cleanup, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { ListingPreview } from '../api/client';
import AmazonPreviewPage from './pages/AmazonPreviewPage';
import EtsyPreviewPage from './pages/EtsyPreviewPage';
import { amazon, etsy, nothing, pictures } from './sample';
import { pieces, PreviewWords, priceParts } from './words';

/** A screen of a phone or of a desktop, as the page asks for it. */
const device = (phone: boolean) => {
  vi.stubGlobal('matchMedia', (query: string) => ({ matches: phone && query.includes('max-width'), addEventListener: () => {}, removeEventListener: () => {} }));
  vi.stubGlobal('IntersectionObserver', class { observe() {} disconnect() {} });
  Element.prototype.scrollTo = () => {};
};
beforeEach(() => device(false));
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

function draw(preview: ListingPreview, caseType = 1, videos: string[] = []) {
  const { product, variants } = preview;
  const images = preview.pictures.map(picture => picture.url);
  const value = { labels: preview.labels, marks: preview.marks, messages: Object.fromEntries(preview.issues.map(issue => [issue.number, issue.message])), focus: null };
  return render(<PreviewWords value={value}>{preview.marketplace === 'ETSY'
    ? <EtsyPreviewPage product={product} images={images} variants={variants} videos={videos} />
    : <AmazonPreviewPage product={product} images={images} variants={variants} videos={videos} caseType={caseType} />}</PreviewWords>).container;
}
const marked = (container: HTMLElement) => [...container.querySelectorAll('mark')].map(mark => [mark.textContent, mark.dataset.issues, mark.dataset.level]);
const thumbs = () => screen.getAllByRole('button', { name: /^Picture \d+$/ });

describe('pictures', () => {
  it('shows seven pictures when there is no video, and six with the video when there is one', () => {
    draw({ ...amazon, pictures: pictures(7) });
    expect(thumbs()).toHaveLength(7);
    expect(screen.queryByRole('button', { name: /video/i })).toBeNull();
    cleanup();
    draw({ ...amazon, pictures: pictures(7) }, 1, ['/video.mp4']);
    expect(thumbs()).toHaveLength(6);
    expect(screen.getByRole('button', { name: 'Video' })).toBeDefined();
    // the seventh is not lost without a word
    expect(screen.getByText('+1 more pictures')).toBeDefined();
  });

  it('keeps the empty slots of the Studio when there is no picture, without an offer to upload', () => {
    const container = draw({ ...amazon, pictures: [] });
    expect(thumbs()).toHaveLength(6);
    expect(screen.getByRole('button', { name: 'No video yet' })).toBeDefined();
    expect(container.querySelector('img')).toBeNull();
    expect(container.textContent).not.toMatch(/upload/i);
    cleanup();
    draw({ ...etsy, pictures: [] });
    expect(screen.getByText('No picture yet')).toBeDefined();
  });

  it('loads a picture from the application only', () => {
    for (const phone of [false, true]) {
      device(phone);
      for (const preview of [amazon, etsy]) {
        for (const image of draw(preview).querySelectorAll('img')) expect(image.getAttribute('src')).toMatch(/^\/app-api\/listings\/red-s\/images\/p\d\/file$/);
        cleanup();
      }
    }
  });
});

describe('variants', () => {
  it('draws the values the children have, with the ones of the row selected', () => {
    draw(amazon);
    const sizes = screen.getByRole('region', { name: 'Size variations' });
    expect(within(sizes).getAllByRole('button').map(button => [button.textContent, button.getAttribute('aria-pressed')])).toEqual([['S', 'true'], ['M', 'false']]);
    expect(within(screen.getByRole('region', { name: 'Color variations' })).getAllByRole('button')).toHaveLength(1);
  });

  it('names the children by SKU when their columns do not tell them apart, and draws none for a listing without any', () => {
    draw({ ...amazon, variants: [{ code: 'SKU', name: 'SKU', items: [{ name: 'JRS-1-A', selected: true }, { name: 'JRS-1-B', selected: false }] }] });
    expect(within(screen.getByRole('region', { name: 'SKU variations' })).getAllByRole('button').map(button => button.textContent)).toEqual(['JRS-1-A', 'JRS-1-B']);
    cleanup();
    draw({ ...amazon, variants: [] });
    expect(screen.queryByRole('region', { name: /variations$/ })).toBeNull();
    cleanup();
    // the quantity is the only choice of an Etsy page without variants
    const page = draw(etsy);
    expect([...page.querySelectorAll('main select')].map(select => select.parentElement?.textContent)).toEqual(['Quantity12345']);
  });
});

describe('what the page says of the listing', () => {
  it('has "Add to Cart" only for a listing that is known not to be customized', () => {
    const buttons = (customized: boolean | null) => {
      const container = draw({ ...amazon, product: { ...amazon.product, customized } });
      const found = [...container.querySelectorAll('button')].map(button => button.textContent).filter(text => /^(Customize now|Add to Cart)$/.test(text ?? ''));
      const terms = /Terms and Conditions/.test(container.textContent ?? '');
      cleanup();
      return [...found, terms];
    };
    // in the box and on the bar of a phone
    expect(buttons(true)).toEqual(['Customize now', 'Customize now', true]);
    expect(buttons(false)).toEqual(['Add to Cart', 'Add to Cart', false]);
    expect(buttons(null)).toEqual(['Customize now', 'Customize now', true]);
  });

  it('keeps the highlights of the item with the fields buyers do not see', () => {
    draw(amazon);
    expect(within(screen.getByRole('region', { name: 'Fields buyers do not see' })).getByText('Breathable knit')).toBeDefined();
  });

  it('draws every level of an Etsy category, and what the buyer is asked to write under the choices', () => {
    const container = draw(etsy);
    expect(container.querySelector('main nav')?.textContent).toBe('Homepage/Home & Living/Kitchen & Dining/Drinkware/Mugs');
    expect(container.textContent).toContain('Type the name to print,\nup to 12 letters.');
    cleanup();
    expect(draw({ ...etsy, product: { ...etsy.product, personalization: null } }).textContent).not.toContain('Personalization');
  });

  it('comes on a phone before the reviews and the shop: the order of the page is the order of the code', () => {
    const text = draw(etsy).querySelector('main')?.textContent ?? '';
    const places = ['$18.00', 'Slow morning mug', 'Personalization', 'Add to cart', 'reviews'].map(part => text.toLowerCase().indexOf(part.toLowerCase()));
    expect(places.every(place => place >= 0)).toBe(true);
    expect(places).toEqual([...places].sort((a, b) => a - b));
  });
});

describe('what the listing does not have', () => {
  it('is said to be missing, never filled in', () => {
    const container = draw({ ...amazon, product: nothing, variants: [], pictures: [], marks: [], issues: [] });
    const heading = container.querySelector('h1');
    expect(heading?.textContent).toBe('Not given');
    expect(container.textContent).not.toContain('$');
    expect(container.textContent).not.toMatch(/Visit the|ASIN|Department|Product details|null|undefined/);
    // title twice, price twice and on the bar of a phone, bullets, description, brand, reviews
    expect(container.querySelectorAll('[data-missing]')).toHaveLength(9);
    cleanup();
    const shop = draw({ ...etsy, product: nothing, pictures: [], marks: [], issues: [] });
    expect(shop.querySelector('main')?.textContent).not.toMatch(/\$|null|undefined|related searches/);
    // price, title, materials, reviews, description, tags
    expect(shop.querySelectorAll('[data-missing]')).toHaveLength(6);
  });

  it('is not replaced by a sample of the Studio, in the page or in its code', () => {
    const samples = new RegExp(['Amazon.s\\s*Choice', 'Best ?sellers?', 'coupon', 'Save \\d+%', 'In demand', 'bought this', 'Customers say', 'summarized by AI', 'Klarna', 'interest-free',
      'Closure type', 'Cotton', 'HappyCreative', 'Hawaiian', '\\bB0[A-Z0-9]{8}\\b', '\\bratings?\\b', 'out of 5', 'Verified Purchase', 'Date First Available', 'ships within', 'get by',
      'Returns', 'non-returnable', 'Ships from', '\\$\\d', '24\\.99\\b', '8,512', 'bundle', 'You may also like', 'similar', 'More from this shop', 'sales\\b', 'Speedy replies', 'Rave reviews',
      "'XXL'", "'Navy'", 'wikimedia', 'Upload \\p{L}'].join('|'), 'iu');
    for (const phone of [false, true]) {
      device(phone);
      for (const layout of [1, 2, 3, 0]) {
        const page = layout ? draw({ ...amazon, product: nothing, variants: [], marks: [], issues: [] }, layout) : draw({ ...etsy, product: nothing, marks: [], issues: [] });
        // the header and the footer are scenery: their "Returns & Orders" and "Best Sellers" are links of the marketplace, not claims about this listing
        page.querySelectorAll('[inert]').forEach(scenery => scenery.remove());
        expect(page.textContent).not.toMatch(samples);
        cleanup();
      }
    }
    // a sample behind a condition is not drawn above, but it would be in the code; the comments may name what was left out
    const code = import.meta.glob<string>(['./pages/*Page.tsx', './components/**/*.tsx', '!./components/**/*{Header,Footer}*.tsx'], { query: '?raw', import: 'default', eager: true });
    expect(Object.keys(code).length).toBeGreaterThan(15);
    for (const [file, text] of Object.entries(code)) {
      const drawn = text.replace(/\/\*[\s\S]*?\*\//g, '').replace(/^\s*\/\/.*$/gm, '').split('<footer')[0];
      expect(samples.exec(drawn)?.[0], file).toBeUndefined();
    }
  });

  it('draws the price as it was written when it is not a plain number', () => {
    expect(priceParts('24.5')).toEqual({ whole: '24', cents: '50' });
    expect(priceParts('$ 18')).toEqual({ whole: '18', cents: '00' });
    expect(priceParts('from 12')).toBeNull();
    draw({ ...etsy, product: { ...etsy.product, price: '12,50 EUR' } });
    expect(screen.getByText('12,50 EUR')).toBeDefined();
  });
});

describe('marks', () => {
  it('stand on the letters the check found, in every text that is drawn', () => {
    const container = draw({ ...amazon, marks: [
      { issue: 1, field: 'title', index: 0, start: 0, end: 12, level: 'FIX' },
      // over the end of the bold lead of a bullet, and in the second bullet
      { issue: 2, field: 'bullets', index: 0, start: 5, end: 19, level: 'WATCH' },
      { issue: 3, field: 'bullets', index: 1, start: 9, end: 13, level: 'WATCH' },
      // after a sign of two UTF-16 units, as the server counts
      { issue: 4, field: 'description', index: 0, start: 12, end: 22, level: 'WATCH' },
    ] });
    expect(marked(container)).toEqual([
      ['Quiet Harbor', '1', 'FIX'], ['Quiet Harbor', '1', 'FIX'], ['FABRIC –', '2', 'WATCH'], [' light', '2', 'WATCH'], ['slow', '3', 'WATCH'], ['for people', '4', 'WATCH']]);
    // nothing of the text is lost or doubled around a mark
    expect([...container.querySelectorAll('li')].map(line => line.textContent)).toContain('SOFT FABRIC –  light and easy to wash');
    expect(container.querySelector('mark')?.title).toBe('Quiet Harbor is a registered mark.');
    cleanup();
    expect(marked(draw(etsy))).toEqual([['harbor', '1', 'FIX']]);
  });

  it('share the letters two issues are about', () => {
    const over = [{ issue: 1, field: 'title', index: 0, start: 0, end: 5, level: 'WATCH' }, { issue: 2, field: 'title', index: 0, start: 3, end: 8, level: 'FIX' }] as ListingPreview['marks'];
    expect(pieces('abcdefghij', over).map(piece => [piece.text, piece.marks.map(mark => mark.issue)])).toEqual([['abc', [1]], ['de', [1, 2]], ['fgh', [2]], ['ij', []]]);
    const container = draw({ ...amazon, marks: over });
    expect([...container.querySelectorAll('.hidden mark')].map(mark => [(mark as HTMLElement).dataset.issues, (mark as HTMLElement).dataset.level]))
      .toEqual([['1', 'WATCH'], ['1 2', 'FIX'], ['2', 'FIX']]);
  });
});
