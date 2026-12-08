/**
 * Tests of integrations/google-sheets/pure.gs with `node --test` (no
 * dependency, no Apps Script service). The file is loaded as plain JavaScript
 * in a vm context, the way Apps Script runs it.
 */
'use strict';

const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');

const pure = vm.createContext({ console });
vm.runInContext(fs.readFileSync(path.join(__dirname, '..', 'pure.gs'), 'utf8'), pure);

function call(name, ...args) {
  // Values cross the vm boundary, so stringify inside the context and parse
  // back here: plain JSON in, plain JSON out.
  const json = vm.runInContext(
    `JSON.stringify(${name}(${args.map((a) => JSON.stringify(a)).join(', ')}))`, pure);
  return JSON.parse(json);
}

test('guessColumns: Vietnamese and English headers, both marketplaces', () => {
  assert.deepEqual(
    call('lgGuessColumns', ['SKU', 'Tiêu đề', 'Mô tả', 'Tag 1', 'Tag 2', 'Giá', 'Số lượng', 'Ghi chú'], 'etsy'),
    ['sku', 'title', 'description', 'tags', 'tags', 'price', 'quantity', '']);
  assert.deepEqual(
    call('lgGuessColumns', ['item_sku', 'Item Name', 'Brand', 'Bullet Point 1', 'Bullet Point 2', 'standard_price'], 'amazon'),
    ['sku', 'title', 'brand', 'bullet_points', 'bullet_points', 'price']);
});

test('guessColumns: a single-column target goes to the first claimant only', () => {
  assert.deepEqual(
    call('lgGuessColumns', ['Title', 'Tên sản phẩm'], 'etsy'),
    ['title', '']);
});

test('guessColumns: one unknown column reads as titles', () => {
  assert.deepEqual(call('lgGuessColumns', ['Ghi chú'], 'etsy'), ['title']);
  assert.deepEqual(call('lgGuessColumns', [''], 'etsy'), ['title']);
});

test('chunkRows: batches of at most 200', () => {
  const rows = Array.from({ length: 450 }, (_, i) => [String(i)]);
  const batches = call('lgChunkRows', rows, 200);
  assert.equal(batches.length, 3);
  assert.deepEqual(batches.map((b) => b.length), [200, 200, 50]);
  assert.equal(batches[2][0][0], '400');
});

test('columnLetter: A, Z, AA', () => {
  assert.equal(call('lgColumnLetter', 1), 'A');
  assert.equal(call('lgColumnLetter', 26), 'Z');
  assert.equal(call('lgColumnLetter', 27), 'AA');
  assert.equal(call('lgColumnLetter', 28), 'AB');
});

test('levelText and levelColor: words stay with the colour', () => {
  assert.equal(call('lgLevelText', 'ERROR'), 'Lỗi');
  assert.equal(call('lgLevelText', 'OK_CONTENT'), 'Đạt (nội dung)');
  assert.equal(call('lgLevelText', 'UNREADABLE'), 'Không đọc được');
  assert.equal(call('lgLevelText', 'SOMETHING_ELSE'), 'Chưa kiểm tra');
  assert.equal(call('lgLevelColor', 'ERROR'), '#fde8e8');
  assert.notEqual(call('lgLevelColor', 'OK'), '#ffffff');
});

test('rowResultCells: level, detail and when, with the trademark data date', () => {
  const row = { level: 'ERROR', summary: '1 phát hiện. Tiêu đề dài quá.' };
  const cells = call('lgRowResultCells', row, '2026-12-07T09:15:30.123456Z', '2026-11-11');
  assert.equal(cells[0], 'Lỗi');
  assert.equal(cells[1], '1 phát hiện. Tiêu đề dài quá.');
  assert.equal(cells[2], '07/12/2026 09:15 UTC (dữ liệu nhãn hiệu 2026-11-11)');
  const clean = call('lgRowResultCells', { level: 'OK_CONTENT', summary: 'Không có phát hiện.' }, '2026-12-07T09:15:30Z', null);
  assert.equal(clean[0], 'Đạt (nội dung)');
  assert.equal(clean[2], '07/12/2026 09:15 UTC');
});

test('rowNotes: findings group by column, with rule, message and passage', () => {
  const row = {
    findings: [
      { ruleId: 'title_length', level: 'error', field: 'title', column: 'Title', text: 'Dài quá', message: 'Tiêu đề dài.', suggestion: 'Rút ngắn.' },
      { ruleId: 'catalog_exact', level: 'high', field: 'title', column: 'Title', text: 'Zorvex', message: 'Trùng nhãn hiệu.', suggestion: null },
      { ruleId: 'duplicate_tags', level: 'warning', field: 'tags[1]', column: 'Tags', text: 'Mug', message: 'Tag trùng.', suggestion: null },
      { ruleId: 'title_word_count', level: 'info', field: 'title', column: null, text: null, message: 'Nhiều từ.', suggestion: null }
    ]
  };
  const notes = call('lgRowNotes', row);
  assert.equal(Object.keys(notes).length, 2);
  assert.match(notes.Title, /title_length: Tiêu đề dài\. \(Dài quá\) Gợi ý: Rút ngắn\./);
  assert.match(notes.Title, /catalog_exact: Trùng nhãn hiệu\. \(Zorvex\)/);
  assert.match(notes.Tags, /duplicate_tags: Tag trùng\. \(Mug\)/);
});

test('errorMessage: 401, quota 429, rate-limit 429, network, 404, 503', () => {
  assert.match(call('lgErrorMessage', 401, 'unauthorized', {}, null), /API key sai/);
  assert.match(
    call('lgErrorMessage', 429, 'quota-exceeded', {}, '2027-01-01T00:00:00Z'),
    /hết quota tháng/);
  assert.match(
    call('lgErrorMessage', 429, 'rate-limited', { 'Retry-After': '30' }, null),
    /sau 30 giây/);
  assert.match(call('lgErrorMessage', 0, '', {}, null), /Không kết nối được/);
  assert.match(call('lgErrorMessage', 404, 'not-found', {}, null), /chưa bật Console/);
  assert.match(
    call('lgErrorMessage', 503, 'trademark-not-configured', {}, null),
    /chưa nạp catalog nhãn hiệu/);
  assert.match(call('lgErrorMessage', 400, 'unknown-marketplace', {}, null), /Sàn không rõ/);
});

test('needsConfirm: over 200 rows asks first', () => {
  assert.equal(call('lgNeedsConfirm', 200), false);
  assert.equal(call('lgNeedsConfirm', 201), true);
});
