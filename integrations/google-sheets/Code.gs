/**
 * Listing Guard add-on for Google Sheets (SHEET-1, ADR-089).
 *
 * The seller checks listings in the Sheet they already use. The add-on sends
 * the table (headers + cell values) to POST /api/v1/sheet-checks and writes
 * three result columns next to it. It never changes a value, a format or a
 * formula the seller wrote: only the three result columns and notes on flagged
 * cells are the add-on's, marked with Developer Metadata so "Xoá kết quả"
 * removes exactly those.
 *
 * The API key lives in the UserProperties of each person, never in the Sheet
 * and never in a log. The key belongs to a client, so whoever holds it spends
 * that client's quota (see docs/google-sheets-addon.md).
 *
 * Pure logic (column guessing, batching, result cells, notes, error sentences)
 * lives in pure.gs and is tested with `node --test`.
 */

/** Stop starting new batches after this many milliseconds (Apps Script stops a run at 6 minutes). */
var LG_TIME_BUDGET_MS = 270000;

/** UserProperties keys of the per-person settings. */
var LG_PROP_URL = 'lg.apiUrl';
var LG_PROP_KEY = 'lg.apiKey';
var LG_PROP_MARKETPLACE = 'lg.marketplace';
var LG_PROP_SCOPE = 'lg.scope';

/** DocumentProperties keys: the column mapping remembered by header name, and the flagged cells of the last run. */
var LG_PROP_MAPPING = 'lg.mapping';
var LG_PROP_NOTES_PREFIX = 'lg.notes.';
var LG_PROP_NOTES_COUNT = 'lg.notes.count';

/** The menu of the add-on. */
function onOpen() {
  SpreadsheetApp.getUi()
    .createMenu('Listing Guard')
    .addItem('Kiểm các dòng đang chọn', 'lgCheckSelection')
    .addItem('Kiểm cả trang tính', 'lgCheckSheet')
    .addItem('Xoá kết quả Listing Guard', 'lgClearResults')
    .addSeparator()
    .addItem('Cài đặt', 'lgShowSettings')
    .addToUi();
}

/** The settings sidebar. */
function lgShowSettings() {
  var html = HtmlService.createHtmlOutputFromFile('Sidebar')
    .setTitle('Listing Guard — Cài đặt')
    .setWidth(360);
  SpreadsheetApp.getUi().showSidebar(html);
}

/** Check the rows the seller selected (row 1 is always the header row). */
function lgCheckSelection() {
  var sheet = SpreadsheetApp.getActiveSheet();
  var range = sheet.getActiveRange();
  if (!range) {
    SpreadsheetApp.getUi().alert('Chọn vài dòng trong bảng rồi thử lại.');
    return;
  }
  var first = range.getRow();
  var last = range.getLastRow();
  var dataFirst = first <= 1 ? 2 : first;
  if (last < dataFirst) {
    SpreadsheetApp.getUi().alert('Chọn ít nhất một dòng dữ liệu (dòng 1 là dòng tiêu đề).');
    return;
  }
  lgRun(sheet, 1, dataFirst, last);
}

/** Check the whole sheet, in batches of 200 rows; a run that runs out of time saves where it stopped. */
function lgCheckSheet() {
  var sheet = SpreadsheetApp.getActiveSheet();
  var last = sheet.getLastRow();
  if (last < 2) {
    SpreadsheetApp.getUi().alert('Bảng chưa có dòng dữ liệu nào (dòng 1 là dòng tiêu đề).');
    return;
  }
  if (lgNeedsConfirm(last - 1)) {
    var answer = SpreadsheetApp.getUi().alert(
      'Kiểm ' + (last - 1) + ' dòng?',
      'Bảng có hơn 200 dòng nên sẽ kiểm thành nhiều lô 200 dòng. Quá 6 phút thì lần chạy dừng lại và bạn chạy lại để kiểm tiếp.',
      SpreadsheetApp.getUi().ButtonSet.YES_NO);
    if (answer !== SpreadsheetApp.getUi().Button.YES) return;
  }
  lgRun(sheet, 1, 2, last);
}

/**
 * Run the check of rows [firstRow, lastRow] of `sheet` (row `headerRow` holds
 * the headers). A saved resume state continues a run that stopped for time.
 */
function lgRun(sheet, headerRow, firstRow, lastRow) {
  var started = Date.now();
  var settings = lgSettings();
  if (!settings.apiUrl || !settings.apiKey) {
    SpreadsheetApp.getUi().alert('Chưa có địa chỉ API hoặc API key. Mở Listing Guard → Cài đặt để nhập.');
    lgShowSettings();
    return;
  }
  var values = sheet.getDataRange().getDisplayValues();
  var resultCols = lgEnsureResultColumns(sheet);
  // the result columns are the add-on's own: they are never sent back to the API
  var dataWidth = resultCols[0] - 1;
  var headers = (values[headerRow - 1] || []).slice(0, dataWidth);
  if (lgIsBlankRow(headers)) {
    SpreadsheetApp.getUi().alert('Dòng tiêu đề trống. Viết tên cột ở dòng 1 rồi thử lại.');
    return;
  }
  var mapping = lgEffectiveMapping(headers, settings.marketplace);
  var resume = lgReadResume(sheet);
  var nextRow = firstRow;
  if (resume && resume.sheet === sheet.getName() && resume.lastRow === lastRow && resume.nextRow > firstRow) {
    nextRow = resume.nextRow;
  }
  var flagged = [];
  var checked = 0;
  var stopped = false;
  while (nextRow <= lastRow) {
    var batchEnd = Math.min(nextRow + LG_MAX_ROWS - 1, lastRow);
    var rows = [];
    for (var r = nextRow; r <= batchEnd; r++) rows.push(lgRowValues(values, r, dataWidth));
    var result = lgCallSheetChecks(settings, headers, rows, mapping);
    if (result.error) {
      SpreadsheetApp.getUi().alert(result.error);
      return;
    }
    lgWriteBatch(sheet, resultCols, nextRow, result, flagged);
    checked += rows.length;
    nextRow = batchEnd + 1;
    if (nextRow <= lastRow && Date.now() - started > LG_TIME_BUDGET_MS) {
      lgSaveResume(sheet, headerRow, nextRow, lastRow);
      stopped = true;
      break;
    }
  }
  if (!stopped) lgClearResume(sheet);
  lgStoreFlaggedCells(sheet, flagged);
  SpreadsheetApp.getUi().alert(stopped
    ? 'Đã kiểm ' + checked + ' dòng. Hết thời gian chạy, chạy lại "Kiểm cả trang tính" để kiểm tiếp.'
    : 'Đã kiểm xong ' + checked + ' dòng. Kết quả ở ba cột ' + resultCols.map(lgColumnLetter).join(', ') + '.');
}

/** One batch call to POST /api/v1/sheet-checks. Returns the parsed result, or {error}. */
function lgCallSheetChecks(settings, headers, rows, mapping) {
  var body = {
    marketplace: settings.marketplace,
    scope: settings.scope,
    columns: headers,
    rows: rows,
    mapping: mapping
  };
  var response;
  try {
    response = UrlFetchApp.fetch(settings.apiUrl + '/api/v1/sheet-checks', {
      method: 'post',
      contentType: 'application/json',
      payload: JSON.stringify(body),
      headers: { 'X-API-Key': settings.apiKey },
      muteHttpExceptions: true
    });
  } catch (e) {
    return { error: lgErrorMessage(0, '', {}, null) };
  }
  var status = response.getResponseCode();
  var text = response.getContentText();
  if (status !== 200) {
    var code = '';
    var resetAt = null;
    try {
      var problem = JSON.parse(text);
      code = problem.code || '';
      resetAt = problem.resetAt || null;
    } catch (ignored) { /* the body is not a problem document; the status is enough */ }
    var headersOut = {};
    try {
      var all = response.getAllHeaders() || {};
      if (all['Retry-After']) headersOut['Retry-After'] = all['Retry-After'];
    } catch (ignored) { /* headers are best-effort */ }
    return { error: lgErrorMessage(status, code, headersOut, resetAt) };
  }
  return JSON.parse(text);
}

/** Write one batch of results: the three cells per row, the colour of the result cell, notes on flagged cells. */
function lgWriteBatch(sheet, resultCols, firstRow, result, flagged) {
  var values = [];
  var colors = [];
  result.rows.forEach(function (row) {
    var cells = lgRowResultCells(row, result.checkedAt, result.trademarkCheckedAt);
    values.push(cells);
    colors.push([lgLevelColor(row.level), '#ffffff', '#ffffff']);
  });
  var range = sheet.getRange(firstRow, resultCols[0], values.length, 3);
  range.setValues(values);
  range.setBackgrounds(colors);
  result.rows.forEach(function (row) {
    var notes = lgRowNotes(row);
    Object.keys(notes).forEach(function (header) {
      var column = lgColumnIndexOf(result.mapping, header);
      if (column < 0) return;
      var cell = sheet.getRange(row.line, column + 1);
      cell.setNote(notes[header]);
      flagged.push(cell.getA1Notation());
    });
  });
}

/** The 1-based column index of a header in the mapping the server used, or -1. */
function lgColumnIndexOf(mapping, header) {
  for (var i = 0; i < mapping.length; i++) {
    if (mapping[i].header === header) return i;
  }
  return -1;
}

/** The values of one data row, as strings, padded to the number of headers. */
function lgRowValues(values, rowNumber, width) {
  var row = values[rowNumber - 1] || [];
  var out = [];
  for (var i = 0; i < width; i++) out.push(row[i] == null ? '' : String(row[i]));
  return out;
}

function lgIsBlankRow(row) {
  return row.every(function (cell) { return cell == null || String(cell).trim() === ''; });
}

/**
 * The result columns of this sheet: the three columns the Developer Metadata
 * marks, or three new columns appended at the end. A re-run reuses them, so
 * the columns are never doubled.
 */
function lgEnsureResultColumns(sheet) {
  var marked = lgReadResultMetadata(sheet);
  if (marked && marked.columns && marked.columns.length === 3) {
    var cols = marked.columns.map(function (letter) { return lgColumnIndex(letter); });
    if (cols.every(function (c) { return c > 0; })
      && LG_RESULT_HEADERS.every(function (header, i) {
        return sheet.getRange(1, cols[i]).getDisplayValue() === header;
      })) {
      return cols;
    }
  }
  var first = sheet.getLastColumn() + 1;
  var cols = [first, first + 1, first + 2];
  sheet.getRange(1, first, 1, 3).setValues([LG_RESULT_HEADERS]);
  sheet.addDeveloperMetadata(LG_METADATA_KEY, JSON.stringify({
    columns: cols.map(lgColumnLetter), checkedAt: new Date().toISOString(), scope: lgSettings().scope
  }));
  return cols;
}

/** The metadata value that marks the result columns, or null. */
function lgReadResultMetadata(sheet) {
  try {
    var all = sheet.getDeveloperMetadata();
    for (var i = 0; i < all.length; i++) {
      if (all[i].getKey() === LG_METADATA_KEY) return JSON.parse(all[i].getValue());
    }
  } catch (ignored) { /* metadata is best-effort; without it new columns are appended */ }
  return null;
}

/** Remove the result columns' content, their notes and their colour, and the metadata that marks them. */
function lgClearResults() {
  var sheet = SpreadsheetApp.getActiveSheet();
  var marked = lgReadResultMetadata(sheet);
  if (!marked || !marked.columns) {
    SpreadsheetApp.getUi().alert('Bảng này không có kết quả Listing Guard.');
    return;
  }
  var cols = marked.columns.map(function (letter) { return lgColumnIndex(letter); });
  var last = sheet.getLastRow();
  cols.forEach(function (column) {
    // the whole column is the add-on's own, so clearing its format is safe
    sheet.getRange(1, column, last, 1).clearContent().clearNote().clearFormat();
  });
  try {
    sheet.getDeveloperMetadata().forEach(function (metadata) {
      if (metadata.getKey() === LG_METADATA_KEY) metadata.remove();
    });
  } catch (ignored) { /* the columns are already cleared; the metadata is best-effort */ }
  lgClearFlaggedCells(sheet);
  SpreadsheetApp.getUi().alert('Đã xoá kết quả Listing Guard. Nội dung của bạn không đổi.');
}

/** The column index (1-based) of a letter ('A' is 1, 'AA' is 27). */
function lgColumnIndex(letter) {
  var out = 0;
  for (var i = 0; i < letter.length; i++) out = out * 26 + (letter.charCodeAt(i) - 64);
  return out;
}

/** The mapping the run uses: the remembered correction wins, else the guess. */
function lgEffectiveMapping(headers, marketplace) {
  var guessed = lgGuessColumns(headers, marketplace);
  var remembered = lgReadMapping();
  var mapping = {};
  headers.forEach(function (header, i) {
    var target = remembered[header] || guessed[i];
    if (target) mapping[header] = target;
  });
  return mapping;
}

function lgReadMapping() {
  try {
    return JSON.parse(PropertiesService.getDocumentProperties().getProperty(LG_PROP_MAPPING) || '{}');
  } catch (ignored) {
    return {};
  }
}

/** The flagged cells of the last run, kept in DocumentProperties in chunks. A resumed run keeps the earlier cells. */
function lgStoreFlaggedCells(sheet, cells) {
  var props = PropertiesService.getDocumentProperties();
  var seen = {};
  var all = [];
  lgReadFlaggedCells().concat(cells).forEach(function (cell) {
    if (cell && !seen[cell]) {
      seen[cell] = true;
      all.push(cell);
    }
  });
  var chunks = [];
  var current = '';
  all.forEach(function (cell) {
    var next = current ? current + ',' + cell : cell;
    if (next.length > 8000) {
      chunks.push(current);
      current = cell;
    } else {
      current = next;
    }
  });
  if (current) chunks.push(current);
  var count = Number(props.getProperty(LG_PROP_NOTES_COUNT) || '0');
  for (var i = 0; i < count; i++) props.deleteProperty(LG_PROP_NOTES_PREFIX + i);
  chunks.forEach(function (chunk, i) { props.setProperty(LG_PROP_NOTES_PREFIX + i, chunk); });
  props.setProperty(LG_PROP_NOTES_COUNT, String(chunks.length));
}

function lgReadFlaggedCells() {
  var props = PropertiesService.getDocumentProperties();
  var count = Number(props.getProperty(LG_PROP_NOTES_COUNT) || '0');
  var out = [];
  for (var i = 0; i < count; i++) {
    (props.getProperty(LG_PROP_NOTES_PREFIX + i) || '').split(',').forEach(function (a1) {
      if (a1) out.push(a1);
    });
  }
  return out;
}

function lgClearFlaggedCells(sheet) {
  var props = PropertiesService.getDocumentProperties();
  var count = Number(props.getProperty(LG_PROP_NOTES_COUNT) || '0');
  for (var i = 0; i < count; i++) {
    (props.getProperty(LG_PROP_NOTES_PREFIX + i) || '').split(',').forEach(function (a1) {
      if (a1) {
        try { sheet.getRange(a1).clearNote(); } catch (ignored) { /* the cell may be gone */ }
      }
    });
    props.deleteProperty(LG_PROP_NOTES_PREFIX + i);
  }
  props.deleteProperty(LG_PROP_NOTES_COUNT);
}

function lgSaveResume(sheet, headerRow, nextRow, lastRow) {
  PropertiesService.getDocumentProperties().setProperty('lg.resume', JSON.stringify({
    sheet: sheet.getName(), headerRow: headerRow, nextRow: nextRow, lastRow: lastRow
  }));
}

function lgReadResume(sheet) {
  try {
    var resume = JSON.parse(PropertiesService.getDocumentProperties().getProperty('lg.resume') || 'null');
    return resume && resume.sheet === sheet.getName() ? resume : null;
  } catch (ignored) {
    return null;
  }
}

function lgClearResume(sheet) {
  PropertiesService.getDocumentProperties().deleteProperty('lg.resume');
}

/** The per-person settings (the key is never written anywhere else). */
function lgSettings() {
  var props = PropertiesService.getUserProperties();
  return {
    apiUrl: (props.getProperty(LG_PROP_URL) || '').replace(/\/+$/, ''),
    apiKey: props.getProperty(LG_PROP_KEY) || '',
    marketplace: (props.getProperty(LG_PROP_MARKETPLACE) || 'etsy').toLowerCase(),
    scope: (props.getProperty(LG_PROP_SCOPE) || 'content').toLowerCase()
  };
}

// ---- the sidebar calls these (google.script.run) ---------------------------------------------------------------

function lgGetSettings() {
  var settings = lgSettings();
  return { apiUrl: settings.apiUrl, hasKey: !!settings.apiKey, marketplace: settings.marketplace, scope: settings.scope };
}

function lgSaveSettings(apiUrl, apiKey, marketplace, scope) {
  var props = PropertiesService.getUserProperties();
  props.setProperty(LG_PROP_URL, String(apiUrl || '').replace(/\/+$/, ''));
  if (apiKey) props.setProperty(LG_PROP_KEY, String(apiKey));
  props.setProperty(LG_PROP_MARKETPLACE, marketplace === 'amazon' ? 'amazon' : 'etsy');
  props.setProperty(LG_PROP_SCOPE, scope === 'full' ? 'full' : 'content');
  return true;
}

function lgTestConnection() {
  var settings = lgSettings();
  if (!settings.apiUrl || !settings.apiKey) {
    return { ok: false, message: 'Nhập địa chỉ API và API key trước.' };
  }
  var response;
  try {
    response = UrlFetchApp.fetch(settings.apiUrl + '/api/v1/capabilities', {
      headers: { 'X-API-Key': settings.apiKey },
      muteHttpExceptions: true
    });
  } catch (e) {
    return { ok: false, message: lgErrorMessage(0, '', {}, null) };
  }
  if (response.getResponseCode() !== 200) {
    var code = '';
    try { code = JSON.parse(response.getContentText()).code || ''; } catch (ignored) { /* the status is enough */ }
    return { ok: false, message: lgErrorMessage(response.getResponseCode(), code, {}, null) };
  }
  var capabilities = JSON.parse(response.getContentText());
  var packs = (capabilities.packs || []).map(function (pack) { return pack.id; }).join(', ');
  return {
    ok: true,
    message: 'Kết nối được. Packs: ' + packs + '. Plans ' + (capabilities.plans.enforced ? 'đang bật' : 'đang tắt') + '.'
  };
}

function lgGetMapping() {
  var sheet = SpreadsheetApp.getActiveSheet();
  var headers = sheet.getRange(1, 1, 1, sheet.getLastColumn()).getDisplayValues()[0];
  var settings = lgSettings();
  var guessed = lgGuessColumns(headers, settings.marketplace);
  var remembered = lgReadMapping();
  var targets = settings.marketplace === 'amazon'
    ? ['sku', 'title', 'brand', 'bullet_points', 'description', 'search_terms', 'product_type', 'price', 'quantity',
      'item_highlights', 'parent_sku', 'variation_theme', 'attribute']
    : ['sku', 'title', 'description', 'tags', 'materials', 'price', 'quantity', 'category', 'who_made', 'when_made',
      'parent_sku', 'attribute'];
  return {
    headers: headers,
    targets: headers.map(function (header, i) { return remembered[header] || guessed[i] || ''; }),
    options: targets
  };
}

function lgSaveMapping(mapping) {
  PropertiesService.getDocumentProperties().setProperty(LG_PROP_MAPPING, JSON.stringify(mapping || {}));
  return true;
}
