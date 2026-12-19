# ADR-102: Sponsored Brands and Sponsored Display bulk files

## Status

Proposed. Neither layout is verified: no Sponsored Brands or Sponsored Display file of the Ads console has been read. Built and tested on
synthetic templates, behind switches that are off.

## Context

[ADR-097](ADR-097-sponsored-products-bulksheets.md) writes Sponsored Products files from the account's own template. The same work is wanted
for Sponsored Brands and Sponsored Display, whose rows carry other fields.

## Decision

- A batch has one ad product, SP, SB or SD, and keeps it. Each product has its own switch `listing-guard.ads.<sp|sb|sd>.enabled` (default
  off), alias and label files, template and entity index per account, and limits in the account policy. A product that is off answers 404.
- Limits of SB and SD are `Policy.productLimits`; SP keeps `marketplaces`. Nothing ships for SB or SD: without configured limits a batch can
  be saved but not exported. No number is written in Java and SP limits are never borrowed.
- Rows gain the entity `TARGET` and a map of typed fields (`extra`, one JSONB column per entity table; targets in `ads_target`; V99). Each
  product and entity has a list of the fields it accepts; anything else is refused.
- Budget type, ad format, tactic, cost type and bid optimisation must be values of the template's lists, or values the person typed while
  uploading it. They are never invented.
- Creative fields (brand name, headline, logo, custom image and video asset IDs) are text the person types. Listing Guard never uploads or
  stores a picture or a video.
- Brand name and headline go through the phrase screening used for keywords. Another company's brand is reported at the policy's level for
  brand keywords, "Nên xem" by default.
- Everything else is as for SP: Create by exact parent names, Update by IDs of a console download, Paused or Archived only, live and clean
  SKUs, the campaign cap, the results upload with hints (ADR-101) and the roles (ADR-100).

## Unverified assumptions

To be checked against a real template and a real upload before any production use:

- Column headers in `sb-aliases.json` and `sd-aliases.json`, and labels in `sb-values.json` and `sd-values.json` (entity names, the Product
  value, the date pattern).
- One budget range and one bid range per marketplace and product are enough, although budgets may be daily or for the campaign's life and
  bids may be per click or per thousand views.
- An SB ad group needs no bid; SD bid optimisation is set on the ad group.
- Brand name, headline and asset IDs are optional; the console may require some for some ad formats.
- One layout per product: there is no older dialect.

## Consequences

The first real file will likely change the alias and label files, which is data, and may change which fields are required, which is code.
Policies and batches saved before V99 are read as Sponsored Products.
