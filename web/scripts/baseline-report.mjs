// Turns the JSON of e2e/baseline.spec.ts into the report under docs/ui-baseline/. Usage: node scripts/baseline-report.mjs <baseline.json> <out.md>
import { readFileSync, writeFileSync } from 'node:fs';

const [input, output] = process.argv.slice(2);
const data = JSON.parse(readFileSync(input, 'utf8'));
const median = values => [...values].sort((a, b) => a - b)[Math.floor((values.length - 1) / 2)];
const all = data.timing.flatMap(entry => entry.runs);
const rows = data.timing.map(entry => `| ${entry.role} | \`${entry.route}\` | ${entry.p50} | ${entry.p95} |`);
const heaviest = [...data.sql].sort((a, b) => b.statements - a.statements).slice(0, 10)
  .map(entry => `| ${entry.role} | \`${entry.request}\` | ${entry.status ?? '—'} | ${entry.statements} |`);
const markdown = `# Mốc giao diện · chỉ còn /app · ${data.generated.slice(0, 10)}

Chromium trên Linux, PostgreSQL 16 + pgvector, fixture tổng hợp (\`@example.test\`). Ba vai trò (SELLER, LEAD, OWNER) mở các route cố định trong spec.
Kết quả gồm cả lượt mở trang không tìm thấy và trang giới hạn theo vai trò.
Rà axe và tràn ngang ở 1440 và 390 px, sáng và tối (${data.pages} lượt mở trang).

| Chỉ số | Kết quả |
| --- | ---: |
| Trang đã rà axe và tràn ngang | ${data.pages} |
| Lượt mở trang có phát hiện axe mức serious hoặc critical | ${data.axe.length} |
| Trang tràn ngang | ${data.overflow.length} |
| Thời gian đến khi dùng được, trung vị (ms) | ${median(all)} |
| Thời gian đến khi dùng được, p95 (ms) | ${[...all].sort((a, b) => a - b)[Math.ceil(0.95 * all.length) - 1]} |
| Số câu SQL lớn nhất của một request /app-api | ${Math.max(0, ...data.sql.map(entry => entry.statements))} |

## Thời gian mỗi màn (1440 px, sáng, ${data.timing[0]?.runs.length ?? 0} lần)

| Vai trò | Màn | p50 (ms) | p95 (ms) |
| --- | --- | ---: | ---: |
${rows.join('\n')}

## Số câu SQL, mười request nhiều nhất

| Vai trò | Request | HTTP | Câu SQL |
| --- | --- | ---: | ---: |
${heaviest.join('\n')}

[Dữ liệu đo](${output.split('/').pop().replace(/\.md$/, '.json')})
`;
writeFileSync(output, markdown);
