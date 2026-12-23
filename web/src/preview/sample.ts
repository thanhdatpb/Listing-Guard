import type { ListingPreview } from '../api/client';

/** Made-up listings for the tests of the preview: no shop, product or picture of anybody. */
const picture = (number: number) => ({ id: `p${number}`, url: `/app-api/listings/red-s/images/p${number}/file`, width: 1200, height: 1200 });
export const pictures = (count: number) => Array.from({ length: count }, (_, at) => picture(at + 1));

const labels: ListingPreview['labels'] = {
  missing: 'Not given', noPicture: 'No picture yet', noVideo: 'No video yet', noAplus: 'No A+ content yet', picture: 'Picture {0}', morePictures: '+{0} more pictures',
  zoom: 'Hover to zoom', tapZoom: 'Tap to zoom', hiddenFields: 'Fields buyers do not see', searchTerms: 'Search terms', itemHighlights: 'Item highlights', productType: 'Product type',
  category: 'Category', quantity: 'Quantity', details: 'Etsy listing details',
};

export const nothing: ListingPreview['product'] = {
  seller: 'Kestrel Lane', marketplaceId: null, title: null, brand: null, price: null, quantity: null, bullets: [], description: null, tags: [], materials: [],
  whoMade: null, whenMade: null, place: [], productType: null, searchTerms: null, itemHighlights: null, personalization: null, customized: null, attributes: [],
};

export const amazon: ListingPreview = {
  id: 'set', marketplace: 'AMAZON', layout: 'CLOTHING',
  layouts: [{ code: 'CLOTHING', label: 'Clothing' }, { code: 'HOME_VERTICAL', label: 'Home, vertical' }, { code: 'HOME_HORIZONTAL', label: 'Home, horizontal' }],
  row: 'red-s',
  rows: [{ id: 'set', sku: 'JRS-1', parent: true, name: '' }, { id: 'red-s', sku: 'JRS-1-RS', parent: false, name: 'Red / S' },
    { id: 'red-m', sku: 'JRS-1-RM', parent: false, name: 'Red / M' }],
  product: {
    ...nothing, title: 'Quiet Harbor jersey for game day', brand: 'Kestrel Lane', price: '24.5', bullets: ['SOFT FABRIC – light and easy to wash', 'Made for slow mornings'],
    description: 'A jersey 🎽 for people who love quiet harbors.', place: ['SHIRT'], productType: 'SHIRT', searchTerms: 'harbor jersey',
    itemHighlights: 'Breathable knit', customized: true,
    attributes: [{ name: 'Color', value: 'Red' }, { name: 'Size', value: 'S' }],
  },
  pictures: pictures(3), pictureNote: null, buttonNote: null,
  variants: [{ code: 'COLOR', name: 'Color', items: [{ name: 'Red', selected: true }] },
    { code: 'SIZE', name: 'Size', items: [{ name: 'S', selected: true }, { name: 'M', selected: false }] }],
  check: { state: 'CURRENT', level: { code: 'FIX', label: 'Fix now' }, line: 'Checked 12/22/2026 9:00 AM.', sharedLine: null },
  issues: [
    { number: 1, zone: 'TEXT', level: 'FIX', levelLabel: 'Fix now', field: 'Title', message: 'Quiet Harbor is a registered mark.', suggestion: 'Leave the name out.', marked: true, tab: 'CONTENT', row: 'red-s' },
    { number: 2, zone: 'TEXT', level: 'WATCH', levelLabel: 'Have a look', field: 'Bullet 1', message: 'Capital letters in a bullet.', suggestion: null, marked: true, tab: 'CONTENT', row: 'red-s' },
    { number: 3, zone: 'TEXT', level: 'WATCH', levelLabel: 'Have a look', field: 'Search terms', message: 'A word is repeated.', suggestion: null, marked: false, tab: 'CONTENT', row: 'red-s' },
    { number: 4, zone: 'IMAGE', level: 'FIX', levelLabel: 'Fix now', field: 'Picture 2', message: 'A name is printed on the picture.', suggestion: null, marked: false, tab: 'IMAGES', row: 'red-s' },
  ],
  marks: [{ issue: 1, field: 'title', index: 0, start: 0, end: 12, level: 'FIX' }, { issue: 2, field: 'bullets', index: 0, start: 0, end: 11, level: 'WATCH' }],
  missing: [], labels,
};

export const etsy: ListingPreview = {
  ...amazon, marketplace: 'ETSY', layout: null, layouts: [], id: 'mug', row: 'mug', rows: [{ id: 'mug', sku: 'MUG-1', parent: false, name: '' }], variants: [],
  product: {
    ...nothing, title: 'Slow morning mug', price: '18', description: 'A mug for slow mornings.', tags: ['slow morning', 'harbor mug'], materials: ['Stoneware'],
    whoMade: 'i_did', whenMade: '2020_2026', place: ['Home & Living', 'Kitchen & Dining', 'Drinkware', 'Mugs'], quantity: '12',
    personalization: 'Type the name to print,\nup to 12 letters.',
  },
  issues: [{ ...amazon.issues[0], field: 'Tag 2', message: 'Harbor is a registered mark.', row: 'mug' }],
  marks: [{ issue: 1, field: 'tags', index: 1, start: 0, end: 6, level: 'FIX' }],
};
