/**
 * Made-up answers of /app-api for the layout checks: the data of the v3 sketches (docs/design/sketches/v3), which is itself synthetic. The words that the
 * server would send come from the Vietnamese bundle where the screen reads them as messages. The sentences of a view model are written here in the
 * form the server builds them (messages_vi.properties and the rulesets), not in the words of the sketches, so the pictures show what a person reads.
 */
export type Role = 'seller' | 'lead' | 'owner' | 'trademark-reviewer';

export const checkHistory = {
  rows: [{ pack: 'listing-rules', id: 'synthetic-run', when: '18/12/2026 10:30', checker: 'Lan', marketplace: 'Amazon', sku: 'SYNTHETIC-001',
    status: 'COMPLETE', rows: 4, errors: 1, trademarks: 0, feedbackGiven: 0, feedbackTotal: 0 }],
  total: 1, page: 0, pages: 1, first: 1, last: 1, checkers: ['Lan'],
  filters: { period: 'all', status: '', marketplace: '', checker: '', sku: '', active: false },
};

const coded = (code: string, label: string) => ({ code, label });
const project = 'b0000000-0000-4000-8000-000000000001';
const link = (code: string, label: string, href: string, counts: number[] = []) => ({ item: coded(code, label), tabs: [{ item: coded(code, label), href }], counts });

export const trademarkProjects = [
  { id: project, name: 'Project Alpha', code: 'ALPHA', enabled: true, role: coded('REVIEWER', 'Người duyệt') },
  { id: 'b0000000-0000-4000-8000-000000000003', name: 'Project Gamma', code: 'GAMMA', enabled: true, role: coded('REVIEWER', 'Người duyệt') },
];

/** The pages of the administration in the order of the server (ADR-126): their heading, code, address and the keys of their words. */
export const adminPages: [string | null, string, string, string][] = [
  [null, 'ADMIN_HOME', '/app/admin', 'admin.nav.home'], [null, 'QUALITY', '/app/projects/quality', 'admin.nav.quality'],
  ['admin.group.people', 'PEOPLE', '/app/admin/people', 'admin.nav.people'], ['admin.group.people', 'PROJECT_MEMBERS', '/app/projects/members', 'nav.project.members'],
  ['admin.group.project', 'PROJECTS', '/app/projects', 'admin.nav.projects'], ['admin.group.project', 'PROJECT_BRANDS', '/app/projects/brands', 'nav.project.brands'],
  ['admin.group.project', 'ACCOUNTS', '/app/projects/accounts', 'nav.ws.accounts'], ['admin.group.project', 'IMPORT', '/app/import', 'app.nav.import'],
  ['admin.group.rules', 'RULE_PROFILE', '/app/projects/rules', 'admin.nav.rules'], ['admin.group.rules', 'WATCHLIST', '/app/projects/watchlist', 'nav.watchlist'],
  ['admin.group.rules', 'ERROR_HINTS', '/app/projects/hints', 'app.nav.hints'], ['admin.group.rules', 'QUICK_CHECK', '/app/check', 'nav.ws.quick'],
  ['admin.group.system', 'TRADEMARK_DATA', '/app/admin/trademark-data', 'admin.nav.trademark'], ['admin.group.system', 'AUDIT', '/app/projects/audit', 'workspace.nav.audit'],
  ['admin.group.system', 'API_KEYS', '/app/projects/keys', 'nav.keys'],
];

export function frame(role: Role, locale: 'vi' | 'en' = 'vi') {
  const english = locale === 'en';
  if (role === 'trademark-reviewer') {
    const roleLabel = english ? 'Trademark reviewer' : 'Rà soát nhãn hiệu';
    return {
      csrfToken: 'synthetic',
      nav: {
        home: '/app/trademark', project: 'all', locale, clientDisplayName: 'Demo', screens: {}, roleLabel, displayName: 'Minh',
        groups: [
          link('TRADEMARK', 'Trademark', '/app/trademark'),
          link('LISTINGS', english ? 'Listings' : 'Listing', '/app/listings'),
          link('REVIEW', english ? 'Review' : 'Duyệt', '/app/review'),
          link('AUDIT', english ? 'Audit history' : 'Lịch sử rà nền', '/app/projects/audit'),
        ],
        viewer: { accountId: 'investigator', email: 'minh@example.test', clientRole: coded('TRADEMARK_REVIEWER', roleLabel), projects: trademarkProjects },
      },
    };
  }
  const listings = english ? 'Listings' : 'Listing';
  const roleLabel = role === 'seller' ? (english ? 'Seller' : 'Người bán')
    : role === 'owner' ? (english ? 'Owner' : 'Chủ công ty') : (english ? 'Project lead' : 'Quản lý project');
  const groups = role === 'seller'
    ? [link('LISTINGS', listings, '/app/listings', [4]), link('TRADEMARK', 'Trademark', '/app/trademark', [3]),
      link('PHRASES', english ? 'Keyword check' : 'Kiểm từ khóa', '/app/check/keywords'), link('EXPORT', english ? 'Export' : 'Xuất file', '/app/export')]
    : role === 'owner' ? [{ ...link('PROJECT_STATUS', english ? 'Overview' : 'Tổng quan', '/app/overview'), under: ['/app/listings', '/app/export'] },
      link('TRADEMARK', 'Trademark', '/app/trademark', [5]), link('REPORT', english ? 'Reports' : 'Báo cáo', '/app/overview/report'),
      { ...link('ADMIN', english ? 'Administration' : 'Quản trị', '/app/admin'), tabs: adminPages.map(([, code, href]) => ({ item: coded(code, code), href })) }]
    : [link('PROJECT_STATUS', english ? 'Overview' : 'Tổng quan', '/app/overview'), link('REVIEW', english ? 'Review' : 'Duyệt', '/app/review', [5]), link('LISTINGS', listings, '/app/listings'),
      link('TRADEMARK', 'Trademark', '/app/trademark', [5]), link('SETTINGS', english ? 'Settings' : 'Cài đặt', '/app/projects/accounts')];
  return {
    csrfToken: 'synthetic',
    nav: {
      home: role === 'seller' ? '/app/listings' : '/app/review', groups, project, locale, clientDisplayName: 'Demo', screens: {},
      roleLabel, displayName: role === 'seller' ? 'Lan' : 'Huy',
      viewer: { accountId: 'a', email: role === 'seller' ? 'lan@example.test' : 'huy@example.test',
        clientRole: role === 'owner' ? coded('OWNER', roleLabel) : coded('MEMBER', english ? 'Member' : 'Thành viên'),
        projects: [{ id: project, name: 'Project Global', code: 'GLOBAL', enabled: true, role: coded(role === 'seller' ? 'SELLER' : 'LEAD', roleLabel) }] },
    },
  };
}

const account = (name: string) => ({ id: name, name, marketplace: 'Amazon US' });
const listingRow = (id: string, sku: string, title: string, variants: number, shop: string, severity: string, issue: string, more: number,
  status: [string, string], updated: string, action: string) => ({
  id, sku, title, variants, account: account(shop), issue: { code: severity, label: issue, severity }, moreIssues: more,
  status: coded(status[0], status[1]), updatedAt: '2026-12-02T02:15:00Z', updatedLabel: updated, action: { code: 'EDIT', label: action, href: '/app/listings/' + id },
  level: severity === 'NOW' ? coded('FIX', 'Cần sửa ngay') : severity === 'WATCH' ? coded('UNCHECKED', 'Chưa kiểm') : coded('WATCH', 'Nên xem'),
});

export const listings = {
  project, header: { subline: '3 tài khoản bạn phụ trách · dữ liệu trademark tới 02/12' },
  strip: { text: 'JRS-0412 đang bán, dính nhãn SUNVALE. Có trong title và hình ảnh của 1 listing.', action: { label: 'Sửa ngay', href: '/app/listings/jrs' } },
  tab: 'ATTENTION',
  tabs: [{ code: 'ATTENTION', label: 'Cần xử lý', count: 4 }, { code: 'DRAFT', label: 'Đang soạn', count: 6 }, { code: 'REVIEW', label: 'Chờ duyệt', count: 2 },
    { code: 'READY', label: 'Sẵn sàng xuất', count: 4 }, { code: 'LIVE', label: 'Đang bán', count: 128 }, { code: 'ALL', label: 'Tất cả', count: 144 }],
  filters: { q: '', account: '', owner: 'me', issue: 'all', accounts: [{ code: '', label: 'Mọi tài khoản' }], owners: [{ code: 'me', label: 'Tôi phụ trách' }],
    issues: [{ code: 'all', label: 'Mọi vấn đề' }], brand: '', store: '', brands: [{ code: '', label: 'Mọi brand' }, { code: 'Kestrel Lane', label: 'Kestrel Lane' }],
    stores: [{ code: '', label: 'Mọi store' }, { code: 'Kestrel US', label: 'Kestrel US' }],
    groups: [{ code: '', label: 'Không nhóm' }, { code: 'account', label: 'Nhóm theo tài khoản' }, { code: 'brand', label: 'Nhóm theo brand' }] },
  group: 'brand', groups: [{ filter: 'Kestrel Lane', label: 'Kestrel Lane', listings: 92, fix: 1, watch: 3, unchecked: 2 }, { filter: '', label: 'Không có brand', listings: 52, fix: 1, watch: 0, unchecked: 4 }],
  rows: [
    listingRow('jrs', 'JRS-0412', 'Áo jersey crop top nữ', 6, 'Kestrel Lane', 'NOW', 'Cần sửa ngay: trademark SUNVALE', 1, ['LIVE', 'Đang bán'], 'hôm nay 09:15', 'Xem chỗ cần sửa'),
    listingRow('mug', 'MUG-1180', 'Cốc sứ in tên theo yêu cầu', 2, 'Northwind Tees', 'NOW', 'Cần sửa ngay: trademark Northpeak', 0, ['LIVE', 'Đang bán'], 'hôm qua', 'Xem chỗ cần sửa'),
    listingRow('tee', 'TEE-0907', 'Áo thun cotton cổ tròn', 8, 'Kestrel Lane', 'FEEDBACK', 'Người duyệt góp ý 2 chỗ', 0, ['CHANGES_REQUESTED', 'Cần sửa theo góp ý'], 'hôm qua', 'Xem góp ý'),
    listingRow('hat', 'HAT-0315', 'Mũ lưỡi trai thêu chữ', 3, 'Northwind Tees', 'WATCH', 'Thiếu cột bắt buộc (1 dòng)', 0, ['DRAFT', 'Đang soạn'], '2 ngày trước', 'Điền cột thiếu'),
  ],
  page: { number: 1, size: 50, totalItems: 4, totalPages: 1 },
  bulk: { send: true, assign: false, export: true, copy: true, fix: true, assignees: [], recheck: true },
  links: { create: '/app/listings/new', importFile: '/app/import', export: '/app/export/sets', sheet: '/app-api/listings/export' },
  empty: { code: 'NONE' }, view: 'listing', views: [{ code: 'listing', label: 'Theo listing' }, { code: 'cause', label: 'Theo nguyên nhân' }], causes: [] as object[],
};

const risk = (code: string, label: string) => ({ code, label });
const title = (color: string, size: string) => `Women's Crop Top Football Jersey, Sunvale Style Mesh Tee - ${color}, Size ${size}`;
const pageRow = (sku: string, color: string, size: string, price: string, parent = false) => ({
  id: sku, sku, parent, name: parent ? '' : `${color} / ${size}`, title: title(color, size), status: coded('LIVE', 'Đang bán'), risk: risk('FIX', 'Cần sửa ngay'), version: 1, editable: true, divergent: false,
  stale: false, otherTemplate: false, needsExport: false, errors: 1, warnings: 0, hasFindings: true, added: false, stopped: false, designText: '',
  cells: [['item_name', title(color, size)], ['color', color], ['size', size], ['price', price]].map(([name, value]) => ({ name, value, mark: null, markLabel: null, editable: true })),
});
const column = (key: string, label: string, multiline = false) => ({ key, label, target: label, multiline, extra: false, required: key === 'item_name', requiredTip: null,
  options: null, mode: key === 'item_name' ? 'chars' : null, limit: key === 'item_name' ? 200 : null });

export const listingPage = {
  id: 'jrs', kind: 'SET', sku: 'JRS-0412', title: 'Áo jersey crop top nữ',
  header: { account: 'Kestrel Lane', marketplace: 'Amazon US', project: 'Project Global', brand: 'Kestrel Lane', status: coded('LIVE', 'Đang bán'), owner: 'lan@example.test',
    ownerId: 'a', updatedLabel: '10:42', lastChange: null, divergent: false },
  risk: risk('FIX', 'Cần sửa ngay'), gate: { active: true, lines: [{ id: 'JRS-0412-S-RD', sku: 'JRS-0412-S-RD', reasons: ['Còn mục cần sửa ngay'], opened: false, openedReason: null }], reasonMax: 500 },
  head: { children: 6, ok: 0, watch: 0, fix: 6, unchecked: 0, pending: 0 },
  columns: [column('item_name', 'Title', true), column('color', 'Màu'), column('size', 'Size'), column('price', 'Giá')],
  rows: [{ ...pageRow('JRS-0412', '', '', '', true), id: 'jrs' }, pageRow('JRS-0412-S-RD', 'Red', 'S', '$24.99'), pageRow('JRS-0412-M-RD', 'Red', 'M', '$24.99'), pageRow('JRS-0412-L-RD', 'Red', 'L', '$26.99'),
    pageRow('JRS-0412-S-BK', 'Black', 'S', '$24.99'), pageRow('JRS-0412-M-BK', 'Black', 'M', '$24.99'), pageRow('JRS-0412-L-BK', 'Black', 'L', '$26.99')],
  can: { edit: true, status: false, owner: false, openGate: false, copy: true, export: true, check: true, customize: true, add: true, stop: false, images: true, delete: false, preview: true, copilot: true },
  focus: null, links: { back: '/app/listings', export: '/app/export/sets', changes: '/app/export/changes' }, marketplace: null, owners: [], choices: [], titleColumn: 'item_name',
};

// the Copilot of a row (ADR-149): made-up questions, one explanation and one rewrite preview, worded as the server words them
export function copilot(locale: 'vi' | 'en') {
  const w = (vi: string, en: string) => locale === 'vi' ? vi : en;
  const level = risk('FIX', w('Cần sửa ngay', 'Fix now'));
  const disclaimer = w('Nội dung này đọc lại kết quả lần rà gần nhất. Đây không phải tư vấn pháp lý và không phê duyệt việc đăng bán.',
    'This reads what the last check found. It is not legal advice and it approves nothing for publication.');
  const panel = {
    risk: level, checkedAt: '02/12 09:15', disclaimer,
    questions: [
      { action: 'WHY_REVIEW', topic: null, label: w('Vì sao dòng này có nhãn đó?', 'Why does this row carry its label?') },
      { action: 'TRADEMARK_SUMMARY', topic: null, label: w('Tóm tắt các phát hiện nhãn hiệu', 'Summarize the trademark findings') },
      { action: 'NEXT_ACTIONS', topic: null, label: w('Nên làm gì tiếp?', 'What should I do next?') },
      { action: 'REWRITE_PREVIEW', topic: null, label: w('Xem thử cách viết khác', 'Preview another wording') },
      { action: 'POLICY_QUESTION', topic: 'BRAND_REFERENCE', label: w('Chữ này có thể bị hiểu là nhắc đến thương hiệu không?', 'Could the text point to a brand?') },
      { action: 'POLICY_QUESTION', topic: 'EVIDENCE_GAP', label: w('Còn phải kiểm chứng bằng chứng nào?', 'Which evidence still has to be checked?') },
    ],
  };
  const why = {
    action: 'WHY_REVIEW', state: 'ANSWERED', note: null, risk: level, ai: 'ASSISTED',
    aiNote: w('Mô hình AI chỉ chọn lời giải thích phù hợp trong số câu có sẵn, không tự viết câu nào. Mức và nhãn lấy từ lần rà đã lưu.',
      'An AI model chose which of the fixed explanations fit; it wrote none of them. Levels and labels come from the stored check.'),
    sections: [
      { title: w('Lần rà đã lưu tìm thấy gì', 'What the stored check found'), references: [], advisory: [],
        lines: [w('Phát hiện cần sửa ngay: 1. Phát hiện nên xem: 1.', 'Findings to fix now: 1. Findings worth a look: 1.')],
        findings: [
          { severity: 'severe', levelLabel: w('Cần sửa ngay', 'Fix now'), where: w('Tiêu đề', 'Title'), term: 'Sunvale', mark: 'SUNVALE', match: 'EXACT',
            matchLabel: w('Trùng nguyên chữ với nhãn hiệu', 'Same words as the mark'), detail: "Từ 'Sunvale' ở title trùng với nhãn hiệu 'SUNVALE' trong danh mục tham chiếu.", references: ['F1'] },
          { severity: 'caution', levelLabel: w('Nên xem', 'Worth a look'), where: 'Bullet point 3', term: 'Summit Tee', mark: 'SUMMIT TEE', match: 'SIMILAR',
            matchLabel: w('Viết gần giống', 'Similar spelling'), detail: "Cụm 'Summit Tee' ở bullet_points giống nhãn hiệu 'SUMMIT TEES' với độ tương đồng 91%.", references: ['F2'] },
        ] },
      { title: w('SUNVALE trong Tiêu đề', 'SUNVALE in Title'), findings: [], references: ['F1'],
        lines: [w('Chữ trong listing trùng với một nhãn hiệu đã đăng ký trong catalog.', 'The words of the listing match a registered mark of the catalog.')],
        advisory: [w('Cần người xem cách dùng chữ này trên sản phẩm trước khi đăng.', 'A person should look at how the words are used on the product before it is listed.')] },
      { title: w('Hướng dẫn đã duyệt của công ty', 'Reviewed guidance of your company'), findings: [], advisory: [], references: ['K1'],
        lines: [w('Chữ này có thể bị hiểu là nhắc đến thương hiệu không? Kiểm bằng chứng sử dụng trước khi giữ chữ.', 'Could the text point to a brand? Check how it is used before you keep it.')] },
    ],
    evidence: [
      { id: 'F1', kind: 'FINDING', label: w('Cần sửa ngay · Tiêu đề · SUNVALE · Danh mục nhãn hiệu · số serial 00000001', 'Fix now · Title · SUNVALE · Trademark catalog · serial 00000001'),
        url: 'https://tsdr.uspto.gov/#caseNumber=00000001' },
      { id: 'F2', kind: 'FINDING', label: w('Nên xem · Bullet point 3 · SUMMIT TEES · Danh mục nhãn hiệu · số serial 00000002', 'Worth a look · Bullet point 3 · SUMMIT TEES · Trademark catalog · serial 00000002'),
        url: 'https://tsdr.uspto.gov/#caseNumber=00000002' },
      { id: 'K1', kind: 'KNOWLEDGE', label: w('Hướng dẫn đã duyệt brand-notes, bản 2 (hướng dẫn nhãn hiệu)', 'Reviewed guidance brand-notes, version 2 (brand guidance)'), url: null },
      { id: 'P1', kind: 'POLICY_PAGE', label: w('Trang chính sách chính thức (bản đã đọc 2026-12-01)', 'Official policy page (read as version 2026-12-01)'),
        url: 'https://example.test/seller-policy/intellectual-property-of-others-and-counterfeit-listings' },
    ],
    missingEvidence: [w('Phạm vi sử dụng của nhãn hiệu cần người có thẩm quyền xem.', 'The scope of use of the mark needs a person with authority to look at it.')],
    uncertainty: [w('Hướng dẫn đã duyệt là tài liệu của chính công ty, không phải chính sách của sàn và không phải kết quả tra nhãn hiệu.',
      'Reviewed guidance is the material of your company itself. It is not the policy of the marketplace and not a trademark result.')],
    nextActions: [w('Đọc chính sách chính thức của sàn cho sản phẩm này.', 'Read the official policy of the marketplace for this product.'), w('Rà lại.', 'Run the check again.')],
    rewrites: [], disclaimer,
  };
  const gone = w('Không còn chữ trùng nhãn hiệu "SUNVALE".', 'No longer holds the mark "SUNVALE".');
  const rewrite = {
    action: 'REWRITE_PREVIEW', state: 'ANSWERED', note: null, risk: level, ai: 'ASSISTED',
    aiNote: w('Gợi ý do mô hình AI viết và đã qua các kiểm tra tự động.', 'Suggestions come from an AI model and passed the automatic checks.'),
    sections: [], evidence: [], missingEvidence: [],
    uncertainty: [w('Gợi ý chỉ mới qua các kiểm tra tự động; điều đó không loại trừ rủi ro nhãn hiệu.', 'A suggestion passed the automatic checks only; they do not clear a trademark.')],
    nextActions: [w('Đọc kỹ từng từ mới trước khi dùng gợi ý.', 'Read every new word before you use a suggestion.')],
    rewrites: [{ titleBefore: 'Sunvale Rustic Summit Tee Shirt for Women Supercalifragilisticexpialidocious', title: 'Rustic Mountain Graphic Tee Shirt for Women', titleReasons: [gone],
      tags: [{ from: 'sunvale tee', to: 'mountain tee', reasons: [gone] }], newWords: ['Mountain', 'Graphic'],
      remaining: [w('Nên xem · Bullet point 3: Cụm \'Summit Tee\' giống nhãn hiệu \'SUMMIT TEES\'.', 'Worth a look · Bullet point 3: Cụm \'Summit Tee\' giống nhãn hiệu \'SUMMIT TEES\'.')] }],
    disclaimer,
  };
  return { panel, why, rewrite };
}

// the drawer of the first row of the list: the same page, with the row of that listing
export const peekPage = { ...listingPage, rows: [{ ...pageRow('JRS-0412', 'Red', 'S', '$24.99', true), id: 'jrs' }] };
export const peekFindings = { risk: risk('FIX', 'Cần sửa ngay'), checkedAt: '02/12 09:15', stale: false, trademarkRan: true, total: 1, newRisk: false,
  groups: [{ field: 'title', label: 'Title', column: 'item_name', template: false, findings: [{ severity: 'severe', level: 'Cần sửa ngay',
    message: "Từ 'Sunvale' trùng với nhãn hiệu 'SUNVALE' trong danh mục tham chiếu.", suggestion: '', mark: 'SUNVALE', source: '', rule: 'AMAZON:trademark', start: 0, end: 7, merged: false }] }] };
export const peekHistory = { versions: [{ version: 2, kind: 'Sửa', status: 'Đang bán', by: 'lan@example.test', when: '02/12 09:00', current: true, restorable: false, run: '' },
  { version: 1, kind: 'Nhập', status: 'Đang soạn', by: 'lan@example.test', when: '01/12 14:00', current: false, restorable: true, run: '' }] };

export const listingImages = {
  id: 'jrs', sku: 'JRS-0412', canEdit: true, canAdd: true, max: 12, maxMegabytes: 10, maxMegapixels: 40,
  items: Array.from({ length: 7 }, (_, index) => ({ id: 'img' + (index + 1), kind: 'MOCKUP', kindLabel: 'Mockup', mime: 'image/png', width: 2000, height: 2000, kilobytes: 420,
    marks: [] as object[] })).map((image, index) => index !== 1 ? image : { ...image,
    // a mark in the text of the second picture, with its place (ADR-123)
    marks: [{ number: 1, level: 'FIX', label: '1: Zorvex Quilt, Cần sửa ngay', left: 400, top: 900, right: 1600, bottom: 1100 }],
    text: { status: 'DONE', statusLabel: 'Đã đọc chữ trên ảnh', canReread: true, lines: [{ text: 'ZORVEX QUILT', unsure: false }], checked: true, unplaced: null,
      findings: [{ severity: 'severe', level: 'Cần sửa ngay', message: 'Chữ trên ảnh có nhãn hiệu trong danh sách theo dõi.', source: 'Danh sách theo dõi', mark: 'Zorvex Quilt', number: 1 }] },
  }),
};

// the same pictures for a lead who may say that they were taken down (ADR-119): none is a design, two are also in other listings
export const listingImagesTakedown = {
  ...listingImages,
  items: listingImages.items.map((image, index) => ({ ...image, elsewhere: index < 2 ? `Ảnh này đang có ở ${index === 0 ? 1204 : 2} listing khác` : null })),
  takedowns: {
    canRecord: true, marketplace: 'AMAZON', today: '2026-12-04', noteMax: 300,
    reasons: [coded('TRADEMARK', 'Nhãn hiệu'), coded('COPYRIGHT', 'Bản quyền'), coded('LIKENESS', 'Hình ảnh hoặc tên của người thật'), coded('OTHER', 'Lý do khác')],
    entries: [{ id: 'gone', facts: 'Amazon · 01/12/2026 · Nhãn hiệu', note: null, compared: 'Hình mới được so với 1 hình của lần gỡ này',
      recorded: 'Ghi lúc 02/12/2026 09:15, bởi huy@example.test', undone: null }],
  },
};

const markRow = (sku: string, place: string, hint: string, live = true) => ({
  alertId: sku + place, listingId: sku, sku, title: '', place, image: false, status: coded(live ? 'LIVE' : 'DRAFT', live ? 'Đang bán' : 'Đang soạn'), live, hint,
  owner: null, ownerId: null, rootId: sku, href: '/app/listings/jrs', asked: false, canReport: true, closedNote: null,
});
const mark = (id: string, heading: string, detail: string, list: ReturnType<typeof markRow>[], fix: boolean) => ({
  id, projectId: project, projectName: 'Project Global', label: id, kind: 'GRANTED', title: heading, detail,
  usptoUrl: fix ? 'https://tsdr.uspto.gov/#caseNumber=98765432' : null, rows: list.length, listings: 1, live: true, list, moreRows: 0,
  fix: fix ? { label: 'Xem trước và sửa 7 dòng', href: '/app/listings/bulk-fix?kind=MARK', impact: '/app/listings/bulk-fix/impact?kind=MARK', rows: 7 } : null,
  alertIds: [id], canReport: true, assignees: [],
});

export const trademark = {
  project: 'all', tab: 'NOW',
  header: { subline: 'Chỉ báo nhãn đã được cấp và từ trong watchlist của project · dữ liệu tới 02/12/2026 · 128 listing đang bán được kiểm lại mỗi tuần',
    dataDate: '02/12/2026', liveListings: 128, emailDigest: false },
  catalogReady: true,
  tabs: [{ code: 'NOW', label: 'Cần sửa ngay', count: 3 }, { code: 'WATCH', label: 'Nên xem', count: 2 }, { code: 'HANDLED', label: 'Đã xử lý', count: 12 },
    { code: 'REPORTED', label: 'Báo nhầm', count: 1 }],
  marks: [
    mark('SUNVALE', 'SUNVALE · vừa được cấp, ảnh hưởng 7 dòng của 1 listing đang bán', 'Nhóm 25 · Cấp ngày 12/11/2026 · Số đơn 98765432',
      [markRow('JRS-0412', 'Tiêu đề', 'Bỏ hoặc đổi "SUNVALE" trong Tiêu đề'), markRow('JRS-0412-S-RD', 'Hình ảnh', 'Bỏ hoặc đổi "SUNVALE" trong Hình ảnh')], true),
    mark('Northpeak', 'Northpeak · trong watchlist, ảnh hưởng 1 dòng của 1 listing đang bán', 'Từ trong watchlist của project', [markRow('MUG-1180', 'Tiêu đề', 'Bỏ hoặc đổi "Northpeak" trong Tiêu đề')], false),
    mark('KICKOFF KINGS', 'KICKOFF KINGS · có trong dữ liệu trademark, ảnh hưởng 1 dòng của 1 listing đang soạn', 'Nhóm 25', [markRow('TEE-0915', 'Bullet 2', 'Bỏ hoặc đổi "KICKOFF KINGS" trong Bullet 2', false)], false),
  ],
  moreMarks: 0, empty: null, can: { lead: false, toggleEmail: true },
  links: { sheet: '/app-api/trademark/export', assign: '/app-api/listings/assign', report: '/app-api/trademark/report', email: '/app-api/trademark/email' },
};

export const keywordContext = {
  state: 'READY', maxPhrases: 2000, productTypes: [{ code: 'apparel', label: 'Quần áo (class 25)' }], productType: 'apparel',
  marketplaces: [{ code: 'AMAZON', label: 'Amazon' }], marketplace: 'AMAZON', runLink: '/app-api/check/keywords',
};

const phrase = (text: string, volume: number, match: string, reason: string, finding: number) =>
  ({ phrase: text, volume, match, reason, url: 'https://tsdr.uspto.gov/#caseNumber=98765432', finding, unchecked: false, row: finding });

export const keywordResult = {
  id: 'k', marketplace: 'AMAZON', catalogDate: '02/12/2026', complete: true, disclaimer: 'Kết quả nhãn hiệu chỉ để tham khảo, không phải kết luận pháp lý.',
  summary: { phrases: 2000, duplicates: 0, dropped: 0, fuzzySkipped: 0 },
  groups: [
    { code: 'BLOCK', label: 'Cần sửa ngay', count: 12, rows: [phrase('sunvale jersey women', 2400, 'SUNVALE · nhãn đã đăng ký', 'Trùng nguyên từ; nhóm Nice 25', 0),
      phrase('northpeak hiking mug', 880, 'Northpeak · watchlist', 'Từ trong watchlist của project', 1), phrase('kickoff kings tee', 590, 'KICKOFF KINGS · nhãn đã đăng ký', 'Trùng cụm 2 từ; nhóm Nice 25', 2),
      phrase('gridiron gals shirt', 410, 'GRIDIRON GALS · nhãn đã đăng ký', 'Trùng cụm 2 từ; nhóm Nice 25', 3), phrase('sunvale retro top', 120, 'SUNVALE · nhãn đã đăng ký', 'Viết khác đi: gần giống SUNVALE', 4),
      phrase('touchdown queen hoodie', 95, 'TOUCHDOWN QUEEN · nhãn đã đăng ký', 'Trùng cụm 2 từ; nhóm Nice 25', 5)] },
    { code: 'REVIEW', label: 'Nên xem', count: 37, rows: [] },
    { code: 'CLEAR', label: 'Ổn', count: 1951, rows: [] },
    { code: 'UNCHECKED', label: 'Chưa kiểm', count: 0, rows: [] },
  ],
  sheet: '/app-api/check/keywords/k/sheet', report: '/app-api/check/keywords/k/report',
};

export const keywordDetail = {
  phrase: 'sunvale jersey women', level: coded('FIX', 'Cần sửa ngay'), catalogDate: '02/12/2026',
  marks: [{ mark: 'SUNVALE', serial: '98765432', owner: 'Example Apparel Co.', classes: '25', live: true, status: 'Đã đăng ký', url: 'https://tsdr.uspto.gov/#caseNumber=98765432' },
    { mark: 'SUNVALE SPORT', serial: '87654321', classes: '25', live: false, status: 'Hết hiệu lực' }],
  reasons: [{ code: 'TM_EXACT', text: 'Trùng nguyên từ; nhóm Nice 25' }],
  listings: [{ id: 'jrs', sku: 'JRS-0412', title: 'Áo jersey crop top nữ', account: 'Kestrel Lane', status: 'Đang bán', level: coded('FIX', 'Cần sửa ngay'), places: 'Title, Gạch đầu dòng', href: '/app/listings/jrs' }],
  moreListings: false,
};
export const keywordPast = {
  rows: [{ phrase: 'sunvale jersey women', level: coded('FIX', 'Cần sửa ngay'), marketplace: 'AMAZON', catalogDate: '02/12/2026', checker: 'lan@example.test', checkedAt: '02/12 09:15' },
    { phrase: 'retro football tee', level: coded('OK', 'Ổn'), marketplace: 'AMAZON', catalogDate: '02/12/2026', checker: 'lan@example.test', checkedAt: '01/12 16:40' }],
  total: 2, page: 0, pages: 1, retentionDays: 90,
};

const queueLine = (id: string, sku: string, title: string, sentBy: string, age: string, why: string | null, warnings = 0) => ({
  root: id, round: id, fingerprint: id, sku, title, account: 'Kestrel Lane', marketplace: 'Amazon', brand: 'Kestrel Lane', children: 8, fresh: 0, changed: 2,
  errors: 0, warnings, comments: 0, age, sentAt: '02/12/2026 07:00', sentBy, why,
});

export const reviewQueue = {
  accounts: [], brands: [], sellers: [], account: '', brand: '', seller: '', page: 1, pages: 1, total: 3,
  rows: [queueLine('1', 'TEE-0907', 'Áo thun cotton cổ tròn', 'lan@example.test', '3 giờ', null),
    queueLine('2', 'BAG-0221', 'Túi tote canvas', 'minh@example.test', '1 ngày', 'Có phát hiện hoặc góp ý: mở để duyệt', 1),
    queueLine('3', 'MUG-1180', 'Cốc sứ in tên theo yêu cầu', 'tu@example.test', '3 ngày', null)],
};

// the accounts page as the server builds it: the form that adds one, then one block per account
const cell = (text: string, chip: string | null = null) => ({ text, href: null, number: false, chip });
const field = (name: string, type: string, label: string, value = '', hint: string | null = null, options: string[] = []) =>
  ({ name, type, label, value, hint, max: 0, required: type === 'text', options: options.map(option => ({ value: option, label: option })) });
const block = (id: string, title: string) => ({ id, title, note: null, figures: [], tables: [], forms: [], items: [], links: [] });
const figure = (code: string, label: string, value: string) => ({ code, label, value, href: null, severity: null, note: null });
const accountBlock = (name: string, market: string, brand: string, count: string, versions: string[]) => ({
  ...block('account-' + name, name + ' · ' + market),
  figures: [figure('listings', 'Listing đang dùng', count), figure('project', 'Project', 'Project Global'), figure('brand', 'Brand', brand),
    figure('format', 'Định dạng xuất mặc định', 'Excel (.xlsm)')],
  tables: [{ id: 'templates-' + name, caption: 'Template', empty: '',
    columns: ['Loại', 'Phiên bản', 'Định dạng', 'Tệp', 'Số cột', 'Tạo lúc'].map((label, index) => ({ label, number: index === 4 })),
    rows: versions.map((version, index) => [cell('Amazon bulk'), cell(version, index === 0 ? 'success' : null), cell('XLSM'), cell('shirt-' + version + '.xlsm'),
      { ...cell('214'), number: true }, cell('20/11/2026 09:15')]) }],
});

export const settingsAccounts = {
  title: 'Tài khoản và template', intro: 'Mỗi tài khoản Amazon có template riêng, lưu theo phiên bản.', project: null, refresh: 0, projects: [], links: [],
  tabs: [['Project', '/app/projects'], ['Thành viên project', '/app/projects/members'], ['Brand', '/app/projects/brands'],
    ['Tài khoản & template', '/app/projects/accounts'], ['Quy tắc', '/app/projects/rules'], ['Watchlist', '/app/projects/watchlist'],
    ['Rà nền', '/app/projects/audit'], ['Khóa API', '/app/projects/keys']]
    .map(([label, href]) => ({ label, href, current: href === '/app/projects/accounts' })),
  blocks: [
    { ...block('create', 'Thêm tài khoản bán'), forms: [{ id: 'account-create', action: 'accounts/create', title: null, submit: 'Thêm tài khoản', confirm: null,
      alt: null, altLabel: null, fields: [field('name', 'text', 'Tên tài khoản hoặc shop', '', 'Tên cả nhóm nhận ra, không trùng trong nhóm.'),
        field('marketplace', 'select', 'Sàn', 'Amazon', null, ['Amazon', 'Etsy']), field('project', 'select', 'Project', 'Project Global', null, ['Project Global'])] }] },
    accountBlock('Kestrel Lane', 'Amazon US', 'Kestrel Lane', '486', ['v3', 'v2']),
    accountBlock('Northwind Tees', 'Amazon US', 'Northwind', '312', ['v2']),
  ],
};

/** The trademark data in use, as the server builds it. */
export function trademarkData(locale: 'vi' | 'en') {
  const en = locale === 'en';
  const title = en ? 'Trademark catalog operations' : 'Vận hành catalog nhãn hiệu';
  const operations = [
    [en ? 'Serving state' : 'Trạng thái phục vụ', en ? 'Serving' : 'Đang phục vụ'],
    [en ? 'Selection mode' : 'Chế độ chọn bản', en ? 'Follow activation' : 'Theo nhật ký kích hoạt'],
    [en ? 'Currently served' : 'Đang phục vụ', 'fixture-a-0123456789ab'],
    [en ? 'Latest imported version' : 'Bản nạp mới nhất', 'fixture-b-a0123456789b'],
    [en ? 'Latest activated version' : 'Bản kích hoạt mới nhất', 'fixture-a-0123456789ab'],
    [en ? 'Declared source date' : 'Ngày nguồn khai báo', '2026-12-02'],
    [en ? 'Source age in days (UTC)' : 'Tuổi dữ liệu nguồn theo ngày (UTC)', '2'],
    [en ? 'Eligible entries at import (live or pending)' : 'Bản ghi đủ điều kiện khi nạp (đang hiệu lực hoặc chờ)', '312'],
    [en ? 'Last successful catalog sync' : 'Lần đồng bộ catalog thành công gần nhất', en ? 'Imported · 04/12/2026' : 'Đã nạp · 04/12/2026'],
    [en ? 'Last failed or blocked sync' : 'Lần đồng bộ lỗi hoặc bị giữ gần nhất', en ? 'Unavailable' : 'Chưa có thông tin'],
    [en ? 'Local audit worker available' : 'Worker audit tại instance sẵn sàng', en ? 'Available' : 'Có'],
    [en ? 'Project alerts configured' : 'Đã cấu hình cảnh báo theo project', en ? 'Available' : 'Có'],
    [en ? 'Optional email configured' : 'Đã cấu hình email tùy chọn', en ? 'Unavailable' : 'Chưa có thông tin'],
    [en ? 'Listings checked against this catalog' : 'Listing đã kiểm với catalog này', '63'],
    [en ? 'Listings awaiting a complete check on this catalog' : 'Listing chờ kiểm tra đầy đủ với catalog này', '4'],
    [en ? 'Accounts with latest job running' : 'Tài khoản có job mới nhất đang chạy', '1'],
    [en ? 'Accounts with latest job failed or with row failures' : 'Tài khoản có job mới nhất lỗi hoặc có dòng lỗi', '0'],
  ];
  return {
    title: en ? 'Trademark data' : 'Dữ liệu trademark',
    intro: en ? 'The trademark data in use, and the recheck of listings after each update.' : 'Bản dữ liệu nhãn hiệu đang dùng và việc kiểm lại listing sau mỗi lần cập nhật.',
    tabs: [], project: null, refresh: 0, projects: [], links: [],
    blocks: [{ ...block('catalog-operations', title),
      links: [{ label: en ? 'Open audit history' : 'Mở lịch sử audit', href: '/app/projects/audit', current: false }],
      tables: [{ id: 'catalog-operations', caption: en ? 'Catalog and re-audit status' : 'Trạng thái catalog và rà lại',
        columns: [{ label: en ? 'Metric' : 'Chỉ số', number: false }, { label: en ? 'Value' : 'Giá trị', number: false }],
        rows: operations.map(row => row.map(text => cell(text))) }] }],
  };
}
