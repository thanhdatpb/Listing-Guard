# ADR-121: a listing as its marketplace would draw it

Status: proposed, 2026-12-23. Uses the room [ADR-084](ADR-084-role-based-ui-v3.md) left for a preview, in the app of
[ADR-083](ADR-083-react-frontend-for-role-based-app.md) and [ADR-094](ADR-094-react-only-ui.md).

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
  "Listing chưa có". The price is the text of the file; a plain number gets the "$" of the Studio, because no currency is kept with it.
- The gallery holds the mockups in the order the seller gave them. A design is never in it. Without a picture the slots stay empty and one line says why: the picture
  store is off, or this listing has no mockup.
- The variants come from `variation_theme` and the attribute columns of the children, and from nothing else. A child whose columns do not tell it from the others is
  named by its SKU. No colour and no size is read out of a title or a SKU.

### 4. What to fix is marked where a buyer would read it

- The marks are the stored findings of the row in the title, the bullets, the description and the tags. A finding names an entry of a list after its column was split,
  which is also how the page draws it, so the place needs no guess. When the finding has no place, its field is not drawn as text, or the text drawn is not the text
  that was checked, the issue is listed and says that its place is not known.
- The levels are the three of the app. A finding that only takes note stays on the page of the listing. "Ổn" is said only of a full check. A check that is out of date
  says so and lists nothing, as on the page of the listing.
- An issue about a picture has the number and the kind the tab "Ảnh" gives it, and leads there. An issue about a text leads to "Nội dung".

### 5. The tab

- "Xem trước" stands between "Ảnh" and "Lịch sử", at `/app/listings/{id}/preview`, loaded when it is opened. It draws the saved content only and says so. From the tab
  "Nội dung" it opens at the row the person stands at.
- Device, layout (Amazon only), row and marks are in the address. The selling account decides the marketplace. A listing without a product type, or with one that is
  worn, starts with the layout for clothing; any other starts with Home & Kitchen.
- It is read only: no comment, no upload, no editing. The places of A+ content and of the video are empty slots.

### 6. The switch

`listing-guard.workspace.listing-preview.enabled` (`LISTING_GUARD_WORKSPACE_LISTING_PREVIEW_ENABLED`), off by default. It needs the page of a listing and the families.
Off: no tab, and the API and the frame are a 404. No migration, nothing on `/api/v1`, no write.

## What looks different from the Studio

| Place | In the Studio | Here |
| --- | --- | --- |
| Amazon, title | "Amazon's Choice", rating, how many were bought, badges | gone; "Visit the … Store" only with a brand |
| Amazon, price | 24.99 when there is none, a coupon, four savings lines | the price of the file, or "Chưa có" |
| Amazon, choices | colour tiles with a price, fixed sizes, "Size Chart", "Customizations: N" | the groups of the set in the look the Studio has for a product of its API, without picture and price; the control "Biến thể" chooses, the buttons only show |
| Amazon, buy box | delivery price and date, "Usually ships within", "needs to be customized", "non-returnable" | gone; the seller is the name of the selling account |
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
| Etsy, breadcrumb | "Home & Living" when there is none | the category of the listing, or none |
| Etsy, gallery | "Bestseller"; a picture of another host when one cannot be loaded | gone; an empty slot |
| Etsy, shop and reviews | place, rating, sales, years, "Rave reviews", sample reviews, other products | the name of the selling account; the heading and "Chưa có" |
| Etsy, below | "You may also like", "Shoppers with similar taste" | gone; "Explore related searches" shows the tags of the listing |
| Both | "Upload …" in an empty slot, Vietnamese helper text | "Chưa có ảnh" and the like, in the language of the person |
| Both | hover and pointer on buttons that do nothing | none |
| Both | no marks | the marks of the check |

## Measurements

On the development machine, 2026-12-23, with synthetic listings.

| What | Measured | Budget |
| --- | --- | --- |
| Statements of the preview, a set of 151 rows | 10 | 15 |
| Bytes of the preview, a set of 151 rows | 18,707 | 150,000 |
| Statements of the preview, a listing with eight pictures | 10 | 15 |
| The frame, JavaScript and CSS beyond the shell, gzip | 32,325 | 60,000 |
| The tab, JavaScript and CSS, gzip | 8,937 | 60,000 |
| JavaScript of the shell and Listing, gzip | 116,565 | 120,000 |
| CSS of the shell and Listing, gzip | 7,563 | 25,000 |

`AppListingPreviewIntegrationTest` asserts the statements and the bytes, `web/scripts/size.mjs` the sizes. `web/e2e/v3/preview.spec.ts` opens both marketplaces at 1280
and 390 px, in Vietnamese and English, under the policies read from `AppWebPolicy`. It fails on a refused style, script or host, on a request of the frame for
anything but pictures, fonts and its own files, and on a sideways scroll. Not measured: real listings and pictures, Safari and Firefox, and
`web/e2e/baseline.spec.ts`.

## Left open inside the frame

- The words of an empty slot and the small line "Gifts" keep the pale grey of the Studio, which is below the contrast of WCAG AA. A listing without any picture is also
  named above the frame, in the colours of the app.
- The small pictures of the horizontal layout and the zoom of a phone work with a pointer only, as in the Studio. The same pictures are on the tab "Ảnh".
- The words of Listing Guard in the frame may be Vietnamese inside a page marked as English, because nearly all of its text is. Letters with Vietnamese marks come from
  a font of the computer there: the two fonts are the Latin subsets of the Studio.

## Open questions

1. "$" stands before a plain price although no currency is kept. Recommendation: keep, and add the currency to the selling account before the first account outside the
   US uses the preview.
2. A child without its own mockup shows empty slots, not the pictures of its parent. Recommendation: keep until it is known which picture the marketplace would show.
3. Two fields are not drawn, and nothing says so: `item_highlights`, and the personalization of an Etsy listing. Recommendation: add them when the Studio draws them.
4. Text typed on the tab "Nội dung" and not saved is lost when the person opens another tab of the listing. That was so before, and the preview makes it more likely.
   Recommendation: ask before leaving, for all tabs, in a change of its own.
5. In the horizontal layout the panel of the zoom is drawn under the text of the next column. The Studio does the same. Recommendation: put it right in the Studio and
   port it again.
