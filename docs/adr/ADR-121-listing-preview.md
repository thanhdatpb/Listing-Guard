# ADR-121: a listing as its marketplace would draw it

Status: proposed, 2026-12-23. Uses the room [ADR-084](ADR-084-role-based-ui-v3.md) left for a preview, in the app of
[ADR-083](ADR-083-react-frontend-for-role-based-app.md) and [ADR-094](ADR-094-react-only-ui.md). Followed up on the same day by `fix/preview-follow-up`: the
pictures of a set, the row a set opens at, text that is not saved, and five places of the two pages. The sections below say what holds now.

## Context

Checked in the code: a listing is written here as the cells of a template. Nobody sees it the way a buyer would before the file is uploaded, and a finding names a
field ("Bullet point 2"), not a place on a page.

The company already draws both product pages, in the Product Preview Studio. It is another application with its own sign-in and its own data, so a listing that is
being written here has to be put in there a second time. And where a value is missing the Studio shows a sample: a rating of 4.9, a coupon, a delivery date, four
colours, the material Cotton, reviews with names. That is right for a mockup, and wrong beside a check, because a person would look at a page that says what the
listing does not say.

## Decision

### 1. The code of the Studio is ported, not rebuilt

- `web/src/preview/` holds the two pages and their components from `HappyC_Product_Preview_Studio` at `b1cec74`, as strict TypeScript. The first line of each file
  names its path in the Studio. The first commit only converts, so it can be compared with the Studio file by file; what Listing Guard changes comes after it, and
  every change a person can see is in the table below.
- Since the follow-up the code lives here. It is not ported from the Studio again: a change is made in `web/src/preview/`, and gets a row in the table when a person
  can see it.
- Not taken: the panel of the product API, the search results (a later phase), comments, sign-in, stores, router, tasks, `hc-app.css`, and `EtsyInfo`, which nothing
  imports there.
- No new dependency. On a phone the Studio zooms with a library that adds a `<style>` element, which our policy refuses. Here a tap zooms and a swipe moves the
  picture; there is no pinch.

### 2. The page is drawn in a frame

- The pages of the Studio choose their layout by the width of the window, so the phone view needs a window of 390 px, and the element rules of `app.css` must not
  reach them. So `web/preview.html` is a second entry of the build with its own style sheet, and Tailwind does not read `web/src/preview` for the sheet of the app.
- Spring serves it at `/app/preview-frame`, only to a person who is signed in. It has the policy of every page of `/app` with one difference: `frame-ancestors 'self'`
  and `X-Frame-Options: SAMEORIGIN`. Every other page keeps `'none'` and `DENY`. No `'unsafe-inline'` and no other host is allowed anywhere.
- The frame holds no listing and asks the server for no data. It says that it is there; the tab then sends it the view model with `postMessage`, and again when a
  choice changes what is drawn. Each side takes a message only from its own origin and from the window of the other one. The frame loads the pictures from
  `/app-api/listings/{id}/images/{asset}/file`, which checks the rights of the person itself, and the fonts.
- A computer is a frame of 1280 px, scaled down to the room there is; a phone is one of 390 px. Links, buttons and forms in it lead nowhere. The header, the footer
  and the buttons of the marketplace are scenery (`inert`): nobody can reach them, by keyboard or screen reader either.
- Inter and Roboto Slab stand in for the fonts of the marketplaces, as in the Studio. Their files and licences are beside Be Vietnam Pro in `/brand/fonts`.

### 3. The data is finished in Java, and nothing is filled in

- `GET /app-api/listings/{id}/preview?row={rowId}` has its own view model (`ListingPreview`). Who may read it is who may read the page of the listing, a trademark
  reviewer too; for anybody else, and for a row of another set, it is a 404.
- The product is built from the columns of the row through `StandardFields`, as the import builds it, not from the columns the page of a set shows, which may hide the
  bullets or the price.
- A value the listing does not have is left out or said to be missing ("Chưa có"), and the fields the page of the marketplace shows are listed beside the frame under
  "Listing chưa có". The price is the text of the file; a plain number gets the "$" of the Studio, because no currency is kept with it. "$" stays: a currency
  comes with the first selling account outside the US.
- The gallery holds the mockups in the order the seller gave them. A design is never in it. Without a picture the slots stay empty and one line says why: the picture
  store is off, or this listing has no mockup.
- The pictures of a set are kept with its parent when they were added on the page of the set. So a child without a mockup of its own is drawn with the mockups of its
  parent, in their order, and one line says so. One mockup of its own replaces them all; the two are never mixed. A parent never borrows.
- The button of the Amazon page is "Customize now" only for a listing with a row in the Customize file that says more than its SKU (for a parent: any listing of its
  set), and "Add to Cart" for any other. When no Customize file of the selling account was ever read, a missing row says nothing: the button stays "Customize now"
  and one line above the frame says that nobody can tell.
- `item_highlights` is listed with the search terms, among the fields buyers do not see. The personalization text of an Etsy listing stands under the choices.
- The variants come from `variation_theme` and the attribute columns of the children, and from nothing else. A child whose columns do not tell it from the others is
  named by its SKU. No colour and no size is read out of a title or a SKU.

### 4. What to fix is marked where a buyer would read it

- The marks are the stored findings of the row in the title, the bullets, the description and the tags. A finding names an entry of a list after its column was split,
  which is also how the page draws it, so the place needs no guess. When the finding has no place, its field is not drawn as text, or the text drawn is not the text
  that was checked, the issue is listed and says that its place is not known.
- The levels are the three of the app. A finding that only takes note stays on the page of the listing. "Ổn" is said only of a full check. A check that is out of date
  says so and lists nothing, as on the page of the listing.
- An issue about a picture has the number and the kind the tab "Ảnh" gives it, and leads there. An issue about a text leads to "Nội dung".
- The issues of borrowed pictures are the stored findings of the parent. They say "ảnh của listing cha" and lead to the pictures of the parent. While the check of the
  parent is missing or out of date (its pictures or the rules of the project changed after it), none of its issues is listed. Then, and when that check was not a full
  one, one line says so and the row is not called "Ổn".

### 5. The tab

- "Xem trước" stands between "Ảnh" and "Lịch sử", at `/app/listings/{id}/preview`, loaded when it is opened. It draws the saved content only and says so. From the tab
  "Nội dung" it opens at the row the person stands at.
- Without a row in the address a set opens at its first child, because a parent often has no price and no bullets. The parent is still in "Biến thể", and a row in the
  address wins, the parent too.
- The tab "Ảnh" of a set has the same chooser: the parent as "Dùng chung cho cả bộ", then the children by the name of the variant and the SKU, or by the SKU alone.
  The chosen row stands in the address (`?row=`) and goes along between "Nội dung", "Ảnh" and "Xem trước". The address of the pictures of a child becomes the one of
  its set with that child chosen, as on "Nội dung".
- Device, layout (Amazon only), row and marks are in the address. The selling account decides the marketplace. A listing without a product type, or with one that is
  worn, starts with the layout for clothing; any other starts with Home & Kitchen.
- It is read only: no comment, no upload, no editing. The places of A+ content and of the video are empty slots.

### 6. Text that is not saved

- What is typed on "Nội dung" is kept in the memory of the page, above the routes (`web/src/drafts.ts`), so it survives a change of tab of the same listing and of the
  row of its set. It never goes into the storage or the address of the browser, and a reload of the page drops it. The tab "Nội dung" says "Chưa lưu" meanwhile.
- Leaving the listing asks first. The router of the app cannot hold a navigation back, so the page stays drawn for the address it had until the person answers, and
  "Ở lại" goes back by as many steps as were made. Where a link loads the whole page again, the browser asks in its own words, as it did before.
- A save goes with the version of the row the person sees. When somebody else saved one of the typed cells in the meantime, it goes with the version the text was typed
  on, so the server refuses it and shows both texts, as before. "Giữ phần tôi sửa trên bản mới" puts the typed text over the text that was shown; when a third text was stored by then,
  the next save is refused again.
- A row that somebody removed from the set takes its typed text along, and the page says so. The text of the other rows stays and can be saved.

### 7. The switch

`listing-guard.workspace.listing-preview.enabled` (`LISTING_GUARD_WORKSPACE_LISTING_PREVIEW_ENABLED`), off by default. It needs the page of a listing and the families.
Off: no tab, and the API and the frame are a 404. No migration, nothing on `/api/v1`, no write. On a server `scripts/vps/trademark-setup.sh preview on` turns it on with
the picture store and without the AI sidecar ([ADR-116](ADR-116-server-setup-of-the-trademark-check.md)). The rest of the follow-up has no switch.

## What looks different from the Studio

| Place | In the Studio | Here |
| --- | --- | --- |
| Amazon, title | "Amazon's Choice", rating, how many were bought, badges | gone; "Visit the … Store" only with a brand |
| Amazon, price | 24.99 when there is none, a coupon, four savings lines | the price of the file, or "Chưa có" |
| Amazon, choices | colour tiles with a price, fixed sizes, "Size Chart", "Customizations: N" | the groups of the set in the look the Studio has for a product of its API, without picture and price; the control "Biến thể" chooses, the buttons only show |
| Amazon, buy box | delivery price and date, "Usually ships within", "needs to be customized", "non-returnable" | gone; the seller is the name of the selling account |
| Amazon, button of the buy box and of the bar on a phone | "Customize now" for everything | "Customize now" for a customized listing, "Add to Cart" for any other |
| Amazon, zoom of the horizontal layout | the panel lies under the text of the next column | above it |
| Amazon, top highlights | fabric, care, origin, "Closure type: Button" | the attribute columns of the row |
| Amazon, bullets and description | left out when there is none | "Chưa có" |
| Amazon, product information | fixed ASIN, date, rank, pattern, fit, weight, rating | brand, attributes, product type as Department, and the ASIN when the listing has one; the second list, "Product details", only with an ASIN |
| Amazon, breadcrumb | fixed categories | the product type, or none |
| Amazon, clothing gallery | six pictures and a slot for a video; a seventh picture is lost | seven pictures, or six and the video; more are counted in a line |
| Amazon, picture on a phone | pinch and pan | a tap zooms, a swipe moves; more pictures than the gallery holds are counted in a line |
| Amazon, reviews | rating, bars, "Customers say", photos, sample reviews | the heading, "Chưa có" and the button |
| Amazon, other products | in the code, hidden | not in the code |
| Etsy, price | "+", list price, percent off, Klarna | the price of the file, or "Chưa có" |
| Etsy, choices | sizes S to XXL, four colours | the variants of the listing; today none, because families are Amazon only |
| Etsy, buy box | "In demand", rating, returns, bundle, "Designed by", highlights, Cotton, shipping and returns | gone; the materials of the listing, or "Chưa có" |
| Etsy, details of the listing | a line only for what is there | the same, but description and tags say "Chưa có" |
| Etsy, breadcrumb | "Home & Living" when there is none; two levels without a line between them | every level of the category of the listing with "/" between them, or none |
| Etsy, order on a phone | reviews and shop before price, title and choices | price, title and choices right after the pictures |
| Etsy, personalization | not drawn | the text of the listing under the choices |
| Etsy, gallery | "Bestseller"; a picture of another host when one cannot be loaded | gone; an empty slot |
| Etsy, shop and reviews | place, rating, sales, years, "Rave reviews", sample reviews, other products | the name of the selling account; the heading and "Chưa có" |
| Etsy, below | "You may also like", "Shoppers with similar taste" | gone; "Explore related searches" shows the tags of the listing |
| Both | "Upload …" in an empty slot, Vietnamese helper text | "Chưa có ảnh" and the like, in the language of the person |
| Both | hover and pointer on buttons that do nothing | none |
| Both | no marks | the marks of the check |

## Measurements

On the development machine, 2026-12-23, with synthetic listings, after the follow-up.

| What | Measured | Budget |
| --- | --- | --- |
| Statements of the preview, a set of 151 rows | 12 | 15 |
| Bytes of the preview, a set of 151 rows | 19,080 | 150,000 |
| Statements of the preview, a listing with eight pictures | 12 | 15 |
| Statements of the preview, a child with the pictures of its parent | 14 | 15 |
| The frame, JavaScript and CSS beyond the shell, gzip | 32,497 | 60,000 |
| The tab, JavaScript and CSS, gzip | 9,043 | 60,000 |
| JavaScript of the shell and Listing, gzip | 117,467 | 120,000 |
| CSS of the shell and Listing, gzip | 7,563 | 25,000 |

`AppListingPreviewIntegrationTest` asserts the statements and the bytes, `web/scripts/size.mjs` the sizes. `web/e2e/v3/preview.spec.ts` opens both marketplaces at 1280
and 390 px, in Vietnamese and English, under the policies read from `AppWebPolicy`. It fails on a refused style, script or host, on a request of the frame for
anything but pictures, fonts and its own files, and on a sideways scroll. It also looks at which element lies on top of the zoom panel, and at the order of the Etsy page
on a phone. `web/e2e/v3/layout.spec.ts` walks through the tabs with text that is not saved. Not measured: real listings and pictures, Safari and Firefox, and
`web/e2e/baseline.spec.ts`.

## Left open inside the frame

- The words of an empty slot and the small line "Gifts" keep the pale grey of the Studio, which is below the contrast of WCAG AA. A listing without any picture is also
  named above the frame, in the colours of the app.
- The small pictures of the horizontal layout and the zoom of a phone work with a pointer only, as in the Studio. The same pictures are on the tab "Ảnh".
- The words of Listing Guard in the frame may be Vietnamese inside a page marked as English, because nearly all of its text is. Letters with Vietnamese marks come from
  a font of the computer there: the two fonts are the Latin subsets of the Studio.

## Open questions

The five questions of the first version are answered by the follow-up. These are new.

1. The pictures of a parent may show another colour than the child they are drawn for. The line above the frame says whose they are. Recommendation: keep, and compare
   one real set with its page on the marketplace.
2. Whether a listing is customized comes from the Customize file. A seller account that never uploaded one keeps "Customize now". Recommendation: keep; reading one
   Customize file settles it.
3. A link of the list, and the header, load the whole page, so leaving by "back" shows the question of the browser and not ours. Recommendation: keep until the list opens
   listings with the router.
