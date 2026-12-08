/**
 * Pure logic of the Listing Guard Google Sheets add-on (SHEET-1, ADR-089).
 *
 * This file holds no Apps Script service (no SpreadsheetApp, UrlFetchApp or
 * PropertiesService): every function here is pure, so `node --test` runs it
 * without Apps Script. Code.gs calls these functions and does the I/O.
 *
 * The column guessing mirrors the server's BulkTargets: a header is
 * lower-cased, stripped of accents and of everything but letters and digits,
 * then looked up in the same Vietnamese and English name lists. A guess the
 * seller corrects in the sidebar is remembered by header name; the server
 * still makes the final guess from the headers it is sent.
 */

/** How many data rows one API call may hold (the API refuses more). */
var LG_MAX_ROWS = 200;

/** The three result columns the add-on writes, in order. */
var LG_RESULT_HEADERS = ['LG · Kết quả', 'LG · Chi tiết', 'LG · Kiểm lúc'];

/** Developer Metadata key that marks the columns the add-on added. */
var LG_METADATA_KEY = 'listing-guard';

/** Column targets the API knows, with the header names that name them. */
var LG_TARGETS = {
  etsy: [
    ['sku', ['sku', 'masku', 'ma', 'mahang', 'masanpham', 'id', 'sellersku'], false],
    ['title', ['title', 'tieude', 'ten', 'tensanpham', 'listingtitle', 'name'], false],
    ['description', ['description', 'mota', 'motasanpham', 'desc', 'noidung'], false],
    ['tags', ['tags', 'tag', 'thetag', 'the', 'nhan', 'tukhoa', 'keywords', 'keyword'], true],
    ['materials', ['materials', 'material', 'chatlieu'], true],
    ['price', ['price', 'gia', 'dongia', 'giaban'], false],
    ['quantity', ['quantity', 'qty', 'soluong', 'stock', 'tonkho'], false],
    ['category', ['category', 'danhmuc'], false],
    ['who_made', ['whomade', 'ailam'], false],
    ['when_made', ['whenmade', 'khinaolam'], false],
    ['parent_sku', ['parentsku', 'skucha', 'parent', 'macha'], false],
    ['attribute', ['color', 'colour', 'mau', 'mausac', 'size', 'kichco', 'kichthuoc', 'style', 'kieu'], true]
  ],
  amazon: [
    ['sku', ['sku', 'masku', 'ma', 'mahang', 'masanpham', 'id', 'sellersku', 'itemsku'], false],
    ['title', ['title', 'tieude', 'ten', 'tensanpham', 'itemname', 'productname', 'name'], false],
    ['brand', ['brand', 'thuonghieu', 'brandname'], false],
    ['bullet_points', ['bullet', 'bullets', 'bulletpoint', 'bulletpoints', 'diemnoibat', 'ychinh'], true],
    ['description', ['description', 'mota', 'motasanpham', 'desc', 'noidung', 'productdescription'], false],
    ['search_terms', ['searchterms', 'searchterm', 'tukhoatimkiem', 'generickeywords', 'tukhoa', 'keywords', 'keyword'], false],
    ['product_type', ['producttype', 'loaisanpham', 'feedproducttype'], false],
    ['price', ['price', 'gia', 'dongia', 'giaban', 'standardprice'], false],
    ['quantity', ['quantity', 'qty', 'soluong', 'stock', 'tonkho'], false],
    ['item_highlights', ['itemhighlights'], false],
    ['parent_sku', ['parentsku', 'skucha', 'parent', 'macha'], false],
    ['variation_theme', ['variationtheme', 'theme'], false],
    ['attribute', ['color', 'colour', 'mau', 'mausac', 'size', 'kichco', 'kichthuoc', 'style', 'kieu'], true]
  ]
};

/**
 * A header lower-cased, stripped of accents and of everything but letters and
 * digits: "Tiêu đề" and "tieu_de" are the same word.
 */
function lgNormalizeHeader(header) {
  return String(header || '')
    .toLowerCase()
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/đ/g, 'd')
    .replace(/[^a-z0-9]/g, '');
}

/**
 * Guess what each header is, by marketplace ('etsy' or 'amazon'). Returns one
 * target per header ('' when the header names nothing): a target that takes
 * one column goes to the first header that claims it; a target that takes
 * several columns (tags, bullet points, attributes) takes every header that
 * names it, with or without a trailing number ('Tag 3', 'bullet_point5').
 * A table of one column with no recognizable header is read as titles.
 */
function lgGuessColumns(headers, marketplace) {
  var targets = LG_TARGETS[marketplace] || LG_TARGETS.etsy;
  var claimed = {};
  var out = headers.map(function (header) {
    var name = lgNormalizeHeader(header);
    if (!name) return '';
    for (var i = 0; i < targets.length; i++) {
      var key = targets[i][0];
      var names = targets[i][1];
      var multiple = targets[i][2];
      var hit = names.indexOf(name) >= 0;
      if (!hit && multiple) {
        var base = name.replace(/[0-9]+$/, '');
        hit = names.indexOf(base) >= 0 && base !== name;
      }
      if (!hit) continue;
      if (!multiple && claimed[key]) return '';
      claimed[key] = true;
      return key;
    }
    return '';
  });
  if (headers.length === 1 && !out[0]) out[0] = 'title';
  return out;
}

/** Split rows into batches of at most LG_MAX_ROWS. */
function lgChunkRows(rows, size) {
  var batch = size > 0 ? size : LG_MAX_ROWS;
  var out = [];
  for (var i = 0; i < rows.length; i += batch) out.push(rows.slice(i, i + batch));
  return out;
}

/** The spreadsheet column letter of a 1-based column index (1 is A, 27 is AA). */
function lgColumnLetter(index) {
  var out = '';
  var n = index;
  while (n > 0) {
    var rest = (n - 1) % 26;
    out = String.fromCharCode(65 + rest) + out;
    n = Math.floor((n - 1) / 26);
  }
  return out;
}

/** Vietnamese level word of a row level from the API. */
function lgLevelText(level) {
  switch (level) {
    case 'ERROR': return 'Lỗi';
    case 'WARNING': return 'Cảnh báo';
    case 'OK': return 'Đạt';
    case 'OK_CONTENT': return 'Đạt (nội dung)';
    case 'UNREADABLE': return 'Không đọc được';
    case 'NOT_CHECKED': return 'Chưa kiểm tra';
    case 'EMPTY': return 'Dòng trống';
    default: return 'Chưa kiểm tra';
  }
}

/** Background colour of a result cell: colour only, the words always stay. */
function lgLevelColor(level) {
  switch (level) {
    case 'ERROR': return '#fde8e8';
    case 'WARNING': return '#fff4d6';
    case 'OK': return '#e6f4ea';
    case 'OK_CONTENT': return '#e6f4ea';
    case 'UNREADABLE': return '#f1f3f4';
    case 'NOT_CHECKED': return '#f1f3f4';
    case 'EMPTY': return '#ffffff';
    default: return '#ffffff';
  }
}

/**
 * The three result cells of one checked row: level, detail and when it was
 * checked (with the date of the trademark data). `checkedAt` is the ISO
 * timestamp the API returned; `trademarkCheckedAt` its trademark data date.
 */
function lgRowResultCells(row, checkedAt, trademarkCheckedAt) {
  var detail = row.summary || '';
  var when = lgFormatCheckedAt(checkedAt);
  if (trademarkCheckedAt) when += ' (dữ liệu nhãn hiệu ' + trademarkCheckedAt + ')';
  return [lgLevelText(row.level), detail, when];
}

/** '2026-12-07T09:15:30.123456Z' (or a Date) as '07/12/2026 09:15' (UTC).
 * UTC on purpose: the API returns UTC timestamps, and Apps Script runs in
 * the script's timezone, so local getters would render a different time
 * depending on where the code runs. The test pins the UTC rendering. */
function lgFormatCheckedAt(checkedAt) {
  if (!checkedAt) return '';
  var date = checkedAt instanceof Date ? checkedAt : new Date(checkedAt);
  if (isNaN(date.getTime())) return String(checkedAt);
  function two(n) { return (n < 10 ? '0' : '') + n; }
  return two(date.getUTCDate()) + '/' + two(date.getUTCMonth() + 1) + '/' + date.getUTCFullYear()
    + ' ' + two(date.getUTCHours()) + ':' + two(date.getUTCMinutes()) + ' UTC';
}

/**
 * The notes to attach to the flagged cells of one row: header name to the
 * note text ('ruleId: message (passage)'). Several findings on one cell join
 * with a line break. Findings that name no column are left out; their message
 * is already in the detail cell.
 */
function lgRowNotes(row) {
  var notes = {};
  (row.findings || []).forEach(function (finding) {
    if (!finding.column) return;
    var text = finding.ruleId + ': ' + finding.message;
    if (finding.text) text += ' (' + finding.text + ')';
    if (finding.suggestion) text += ' Gợi ý: ' + finding.suggestion;
    notes[finding.column] = notes[finding.column] ? notes[finding.column] + '\n' + text : text;
  });
  return notes;
}

/**
 * Vietnamese sentence for a failed call. `status` is the HTTP status (0 for a
 * network failure), `code` the problem code of the body, `headers` an object
 * with the response headers (Retry-After, if any) and `resetAt` the quota
 * reset time the problem carries.
 */
function lgErrorMessage(status, code, headers, resetAt) {
  headers = headers || {};
  if (status === 0) {
    return 'Không kết nối được tới máy chủ Listing Guard. Kiểm tra mạng và địa chỉ API trong Cài đặt, rồi thử lại.';
  }
  if (status === 401 || code === 'unauthorized') {
    return 'API key sai hoặc đã hết hạn. Nhập lại key trong Cài đặt (Listing Guard → Cài đặt).';
  }
  if (status === 403 && code === 'plan-not-allowed') {
    return 'Gói hiện tại không gồm pack kiểm listing. Liên hệ người quản lý client để nâng cấp gói.';
  }
  if (status === 429 && code === 'quota-exceeded') {
    var when = resetAt ? ' Quota đặt lại vào ' + lgFormatCheckedAt(resetAt) + '.' : '';
    return 'Đã dùng hết quota tháng của client này.' + when + ' Các dòng đã kiểm vẫn giữ nguyên; chạy lại sau khi quota đặt lại.';
  }
  if (status === 429) {
    var retry = headers['Retry-After'] || headers['retry-after'];
    var wait = retry ? ' Thử lại sau ' + retry + ' giây.' : ' Đợi một lát rồi thử lại.';
    return 'Máy chủ đang giới hạn số yêu cầu.' + wait;
  }
  if (status === 400 && code === 'unknown-marketplace') {
    return 'Sàn không rõ. Chọn Etsy hoặc Amazon trong Cài đặt.';
  }
  if (status === 400 && code === 'unknown-product-type') {
    return 'Loại sản phẩm (product type) không có trong ruleset nhãn hiệu. Bỏ trống hoặc chọn loại đã khai báo.';
  }
  if (status === 400) {
    return 'Yêu cầu không hợp lệ. Kiểm tra lại các cột đã chọn trong Cài đặt, rồi thử lại.';
  }
  if (status === 404) {
    return 'Không tìm thấy endpoint kiểm tra trên máy chủ này. Máy chủ chưa bật Console (cần để dùng endpoint /api/v1/sheet-checks) hoặc địa chỉ API sai.';
  }
  if (status === 413) {
    return 'Bảng quá lớn. Chia thành các lần kiểm nhỏ hơn rồi thử lại.';
  }
  if (status === 503 && code === 'trademark-not-configured') {
    return 'Máy chủ chưa nạp catalog nhãn hiệu nên phần nhãn hiệu không chạy; các kiểm khác vẫn chạy. Liên hệ người vận hành.';
  }
  if (status === 503) {
    return 'Máy chủ tạm thời không phục vụ. Đợi một lát rồi thử lại.';
  }
  return 'Máy chủ trả lỗi ' + status + '. Thử lại sau; nếu vẫn lỗi, báo cho người vận hành kèm mã này.';
}

/** True when a sheet of this many data rows needs a confirm before checking all of it. */
function lgNeedsConfirm(totalRows) {
  return totalRows > LG_MAX_ROWS;
}
