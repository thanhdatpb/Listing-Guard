import { expect, test } from '@playwright/test';
import { axePath, messages, serve, sound } from './design-check-fixtures';
import type { Who } from './design-check-fixtures';

/**
 * "Kiểm thiết kế" (ADR-111, ADR-123) at 1440 and 390 px, in both languages and themes: the list of pictures with the form of a person who only checks designs, a
 * result whose picture was not read in full (never "Ổn"), and the result a lead sees with numbered marks on the picture, the things to do with the same numbers and
 * the attachment to a listing. The caveat is on every page, nothing overflows and axe finds nothing serious. The list is also seen with several designs of which one
 * was refused (ADR-120). Every answer and picture is made up.
 */
const screens = [
  { name: 'list', who: 'designer' as Who, path: '/app/design-check' },
  { name: 'batch', who: 'designer' as Who, path: '/app/design-check' },
  { name: 'unread', who: 'designer' as Who, path: '/app/design-check/unread' },
  { name: 'found', who: 'lead' as Who, path: '/app/design-check/found' },
];

for (const locale of ['vi', 'en'] as const) {
  for (const screen of screens) {
    for (const size of [{ width: 1440, height: 980 }, { width: 390, height: 844 }]) {
      test(`design check ${screen.name} in ${locale} at ${size.width}`, async ({ page, baseURL }) => {
        const sent: unknown[] = [];
        const words = await messages(locale);
        await page.addInitScript({ path: axePath });
        await page.setViewportSize(size);
        await serve(page, screen.who, locale, baseURL!, sent);
        await page.goto(screen.path);
        const main = page.locator('main');
        await expect(main.getByRole('note')).toHaveText(words[screen.name === 'found' ? 'app.designcheck.caveat.objects' : 'app.designcheck.caveat']);
        if (screen.who === 'designer') {
          // nothing to pick and nothing to search for a person who only checks designs
          await expect(page.locator('select.project')).toHaveCount(0);
          await expect(page.locator('header.top nav a')).toHaveCount(1);
        }
        if (screen.name === 'batch') {
          const files = ['secret-one.png', 'secret-two.png', 'secret-three.png'].map(name => ({ name, mimeType: 'image/png', buffer: Buffer.from([137, 80, 78, 71]) }));
          await main.getByLabel(words['app.designcheck.upload.file']).setInputFiles(files);
          await main.getByLabel(words['app.designcheck.upload.name'] + ' 1', { exact: true }).fill('Spring mug, back, with a name that is long enough to need two lines on a phone');
          await main.getByLabel(words['app.designcheck.upload.name'] + ' 2', { exact: true }).fill('Night owl');
          await main.getByLabel(words['app.check.type.mug'], { exact: true }).check();
          await main.getByRole('button', { name: words['app.designcheck.upload.submit'] }).click();
          await expect(main.getByText(words['app.designcheck.error.busy'])).toBeVisible();
          await expect(main.getByRole('button', { name: words['app.designcheck.batch.retry'].replace('{0}', '1') })).toBeVisible();
          await expect(main.getByRole('link', { name: new RegExp('^' + words['app.designcheck.batch.open']) })).toHaveCount(2);
          expect(sent).toHaveLength(3);
          expect(sent.join('\n')).not.toContain('secret-');
          // ADR-134: the product that was named goes with every design
          expect(sent.join('\n').match(/name="product"\r\n\r\nmug\r\n/g)).toHaveLength(3);
        } else if (screen.name === 'list') {
          await expect(main.getByRole('link', { name: 'Spring mug, front', exact: true })).toBeVisible();
          await expect(main.getByRole('button', { name: words['app.designcheck.upload.submit'] })).toBeVisible();
          await expect(main.getByRole('tab')).toHaveText(['fix', 'answer', 'checking', 'ok', 'given', 'all'].map(code => new RegExp('^' + words['app.designcheck.filter.' + code])));
          await expect(main.getByRole('link', { name: words['app.designcheck.do.fix'] + ': Quilt night tee' })).toHaveAttribute('href', '/app/design-check/found');
        } else if (screen.name === 'unread') {
          await expect(main.locator('.design-check-level')).toHaveAttribute('data-risk', 'WATCH');
          await expect(main.getByRole('heading', { level: 2, name: words['app.designcheck.todo.self'] })).toBeVisible();
          await expect(main.getByText(words['app.designcheck.note.unread'], { exact: true })).toBeVisible();
          await expect(main.locator('.design-check-typed')).toBeHidden();
          await main.getByText(words['app.designcheck.clear.texts'], { exact: true }).click();
          await expect(main.locator('.design-check-typed')).toHaveCSS('white-space', 'pre-wrap');
        } else {
          await expect(main.locator('.design-check-level')).toHaveAttribute('data-risk', 'FIX');
          await expect(main.locator('q').first()).toHaveText('Zorvex Quilt');
          // the numbers stand where the words do, at any size, and lead to the words about them
          await expect(main.locator('.marked-place')).toHaveText(['13', '2', '1']);
          const places = await main.locator('.marked-picture').evaluate(node => {
            const drawn = node.querySelector('img')!.getBoundingClientRect();
            return [...node.querySelectorAll('.marked-place')].map(place => {
              const box = place.getBoundingClientRect();
              return [(box.left - drawn.left) / drawn.width, (box.top - drawn.top) / drawn.height, (box.right - drawn.left) / drawn.width, (box.bottom - drawn.top) / drawn.height];
            });
          });
          for (const [at, box] of [[270 / 900, 520 / 1200, 630 / 900, 600 / 1200], [0, 0, 880 / 900, 400 / 1200], [350 / 900, 630 / 1200, 1, 1]].entries()) {
            box.forEach((part, side) => expect(places[at][side], `side ${side} of place ${at}`).toBeCloseTo(part, 1));
          }
          const third = main.getByRole('link', { name: new RegExp('^3: night owl club') });
          await third.focus();
          await page.keyboard.press('Enter');
          await expect(main.locator('#design-task-3')).toBeFocused();
          await expect(main.locator('#design-task-3')).toBeInViewport();
          await expect(page).toHaveURL('/app/design-check/found');
          await expect(main.getByRole('link', { name: words['app.takedown.open'] })).toHaveAttribute('href', '/app/design-check/ok');
          await expect(main.getByRole('button', { name: words['app.takedown.submit'] })).toBeVisible();
          await expect(main.getByRole('link', { name: words['app.designcheck.previous'] + ': Spring mug, front' })).toHaveAttribute('href', '/app/design-check/unread');
          await expect(main.getByRole('link', { name: words['app.designcheck.next'] + ': Plain words poster' })).toHaveAttribute('href', '/app/design-check/ok');
        }
        await expect(main.locator('img')).toHaveCount(screen.name === 'list' || screen.name === 'batch' ? 3 : 1);

        await sound(page, 'design-check-' + screen.name, size.width, locale);

        if (screen.name === 'found') {
          await main.getByLabel(words['app.designcheck.attach.sku']).fill('JRS-0412');
          await main.getByRole('button', { name: words['app.designcheck.attach.find'] }).click();
          await main.getByRole('button', { name: words['app.designcheck.attach.submit'] }).click();
          await expect(main.getByRole('link', { name: words['app.designcheck.attach.open'] })).toHaveAttribute('href', '/app/listings/jrs');
          expect(sent).toEqual([{ listingId: 'jrs' }]);
        }
      });
    }
  }
}
