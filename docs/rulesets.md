# Rulesets

## Etsy and Amazon rules

`rule-engine/src/main/resources/rulesets/etsy-2026-12.yaml` holds every threshold, word list and
severity. Each rule records where its values come from:

| Rule | Severity | Source status | Default per project (ADR-067) |
|---|---|---|---|
| `title_length` (max 140) | ERROR | verified | ERROR |
| `title_characters` | ERROR | verified: Etsy Open API `createDraftListing` | ERROR |
| `title_repeated_special_chars` (`%` `:` `&`, once each) | WARNING | secondary: the same API text also lists `+`, not checked here | WARNING |
| `tag_count` (max 13), `tag_length` (max 20) | ERROR | secondary: help.etsy.com blocks automated access | WARNING (source is secondary) |
| `tag_characters` | ERROR | verified: Etsy Open API `createDraftListing` | ERROR |
| `required_fields` | ERROR | verified: Etsy Open API `createDraftListing` | ERROR |
| `price_quantity_positive` | ERROR | verified: Etsy Open API `createDraftListing` | ERROR |
| `duplicate_tags` | WARNING | unverified | WARNING |
| `title_word_count` (over 15 words) | INFO | secondary: Etsy Seller Handbook of August 2025, read in an article; advice, not an Etsy limit | OFF |
| `title_repeated_words` (a word more than once, articles, prepositions, conjunctions exempt) | WARNING | secondary: same article ("Try not to repeat words", no number: once is our reading); the exempt list is ours | WARNING |
| `title_promotional_terms` (`free shipping`, `sale`, `% off`, `discount`, ...) | WARNING | secondary: same article (price, shipping and sales are badged by Etsy); the term list is ours | WARNING |
| `personalization_question_count` (max 5 questions, max 1 upload) | ERROR | verified: Etsy developer guide "Personalization migration" | ERROR |
| `personalization_question_text` (1 to 45 characters) | ERROR | verified: same guide | ERROR |
| `personalization_dropdown_options` (1 to 30 options, each 1 to 20 characters, no label twice) | ERROR | verified: same guide; whether "Red" and "red" are the same label is not stated, so only exact repeats are reported | ERROR |
| `personalization_upload_files` (max 10 files, a labeled upload at least 2) | ERROR | verified: same guide | ERROR |
| `personalization_instructions_length` (max 120 characters) | WARNING | secondary: the guide says 120, an Etsy account in discussion 1551 of the open-api repository says 256 still applies until the general launch | WARNING |
| `personalization_free_text_sensitive` (a free text question with `name`, `number`, `team` or `player`) | INFO, never higher | unverified: our own reminder that a dropdown keeps buyers from typing a team or player that is a trademark; no trademark verdict | OFF |
| `banned_words` | WARNING, **switched off** | unverified: sample list only, never backed by an Etsy policy | not in the profile (switched off in the ruleset) |

`etsy-2026-12` adds the optional `personalization` input block (see [input schema](input-schema.md)): a listing that does not send it is
hashed exactly as before. `tag_count_underused` is not in it (it needs a fix action that adds a value, ADR-014).

`amazon-2026-12c.yaml` is the Amazon ruleset (`amazon-2026-11.yaml`, `amazon-2026-12.yaml` and `amazon-2026-12b.yaml` are kept unchanged as history, like
`etsy-2026-10.yaml`; a test pins their hashes). It follows the Amazon announcement in the Seller Forums of June 10, 2026
(effective July 27, 2026): a 75-character title and the new Item Highlights field. Amazon uses ERROR only for verified values, so most of its rules
are WARNING (the sources are an Amazon announcement and forum replies; Seller Central help needs a login). A
rule can be overridden per product type (`categories`) and switched off (`enabled: false`); no product type is
overridden yet. See [ADR-006](adr/ADR-006-category-rulesets-and-amazon-severity.md).

A change to a ruleset inside the same month gets a letter after the month (`amazon-2026-12b`, then `c`), so the next
version of a month that is already taken keeps the `YYYY-MM` part. `amazon-2026-12b` adds the optional `customization` input block for Amazon
Custom products (see [input schema](input-schema.md)) and the five `customization_*` rules below; a listing that does not send the block is
hashed exactly as before, and every other rule is copied unchanged from `amazon-2026-12`. `amazon-2026-12c` adds one rule,
`description_length`, whose number is `unverified` (see the table): it is a WARNING, never an ERROR, and has no fix suggestion.

| Rule | Severity | Source status | Default per project (ADR-067) |
|---|---|---|---|
| `required_fields` (`product_type`) | ERROR | verified: Listings Items API model | ERROR |
| `title_length` (max 75) | WARNING | secondary: Seller Forums announcement of June 10, 2026, read in an article (the official page needs a Seller Central login). Media is exempt at Amazon; here it needs an override, none yet | WARNING |
| `title_repeated_words` (max 2, articles, prepositions, conjunctions exempt) | WARNING | secondary; the exempt list is ours | WARNING |
| `title_forbidden_chars` (`! $ ? _ { } ^ ¬ ¦`, unless in the brand) | WARNING | secondary | WARNING |
| `bullet_count` (max 5) | WARNING | unverified | WARNING |
| `bullet_length` | WARNING, **switched off** | unverified: sources disagree | not in the profile (switched off in the ruleset) |
| `item_highlights_length` (max 125 characters) | WARNING | secondary: same announcement; no fix suggestion | WARNING |
| `description_length` (max 2000 characters) | WARNING | **unverified**: no official page readable, no Amazon text names the number; two old Seller Forums posts by ordinary sellers say 2000 and the unit is not defined; no fix suggestion | WARNING |
| `search_terms_length` (max 249 bytes) | WARNING | secondary: Amazon staff, Seller Forums | WARNING |
| `prohibited_content` (web addresses, emails; title, description, bullets and `item_highlights`) | WARNING | secondary; scanning `item_highlights` is our extension of the same ban | WARNING |
| `customization_text_input_count` (max 10 text inputs, all surfaces together) | WARNING | secondary: two articles on Amazon Custom (ecomcrew, sellersnap); the Seller Central page needs a login | WARNING |
| `customization_dropdown_options` (max 100 options per print surface; no label twice in one dropdown) | WARNING | secondary: same articles; the repeated-label check is ours and reports only exact repeats | WARNING |
| `customization_image_input_count` (max 10 image inputs per print surface) | WARNING | secondary: same articles | WARNING |
| `customization_text_input_max_chars` (a text input without `max_chars`) | WARNING | unverified: our own check, the text can overflow the print area | WARNING |
| `customization_free_text_sensitive` (a text input whose label has `name`, `number`, `team` or `player`) | INFO, never higher | unverified: our own reminder to use a dropdown or limit the kinds of characters; no trademark verdict; shares its matching with the Etsy rule | OFF |
| `category_not_covered` | INFO | not an Amazon rule: the product type has no overrides (only reported when the ruleset has some) | OFF |

`variation-checks-2026-11.yaml` (in `variation-checks/`) is the ruleset of the variation checks
([ADR-015](adr/ADR-015-variation-checks.md)). No official page could be read, so **no value is `verified`** and no
finding is an `ERROR`; two of the four secondary pages answered `403` and their statements come from the maintainer's
brief. The product types and themes it knows are few on purpose (one apparel product type); any other product type is an
`INFO` ("no data"), not an error.

| Rule | Severity | Source status |
|---|---|---|
| `parent_child_structure` (Amazon: a parent with a SKU and a theme, children that point at it and fill the theme's attributes) | WARNING | secondary: godatafeed, error 8024 |
| `variation_theme_allowed` (Amazon: the theme is one of those listed for the parent's product type) | WARNING; INFO when the product type is unknown | secondary; the product type and one theme are unverified |
| `apparel_size_attributes` (Amazon apparel: `size_system`, `size_class`, `size`, `size_to` of a range, `body_type`) | WARNING; INFO when a range cannot be compared | secondary: storeautomator (not readable, from the brief); the alpha order is ours |
| `duplicate_combination`, `duplicate_sku` | WARNING | unverified |
| `children_differ_outside_theme` (titles that look like different products) | WARNING, never ERROR | unverified: a heuristic |
| `etsy_variation_limits` (at most 2 variation types, `Holiday` and `Occasion` cannot vary, only 10 variations take a photo) | WARNING; INFO for the photo limit | secondary: alura.io |

`personalization-screening-2026-11.yaml` (in `personalization-screening/`) is the ruleset of the personalization screening
([ADR-016](adr/ADR-016-personalization-screening.md)): character classes, print profiles, the three character rules and
the Vietnamese wording of the trademark findings. It is the maintainer's internal print policy, not a marketplace or legal rule,
so **every source is `unverified`**, no finding is an `ERROR`, and **the two shipped profiles (`latin_basic`, the default, and
`latin_extended`) are placeholders with invented numbers**: the real workshop's profile replaces them in a new ruleset version.

| Rule | Severity | Source status |
|---|---|---|
| `unsupported_characters` (a character outside the profile's classes: emoji, symbols, letters with marks the profile does not allow; with a capitals-only profile, lowercase letters) | WARNING; INFO for lowercase on a capitals-only profile | unverified |
| `too_long` (more characters than the profile allows for the field, by label or the default) | WARNING | unverified |
| `whitespace_issue` (space at the start or end, several in a row; nothing is removed) | INFO | unverified |

## Default level per project (ADR-067)

The levels above are the ruleset's own. A project has a **rule profile** (page "Hồ sơ rule", [workspace guide](workspace.md#16-hồ-sơ-rule-theo-project-adr-067), behind
`LISTING_GUARD_WORKSPACE_RULE_PROFILES_ENABLED`) with an effective level `OFF`, `INFO`, `WARNING` or `ERROR` for each rule of the active ruleset of each marketplace. The default is:

- **ERROR only when the rule is a requirement of the marketplace**: its ruleset severity is `ERROR` **and** its source is `verified`. Nothing else is an ERROR by default, and nothing whose source is
  `secondary` or `unverified` can be raised above WARNING.
- A rule whose ruleset severity is `ERROR` and whose source is `secondary` or `unverified` is a **WARNING** by default (`tag_count`, `tag_length` of Etsy). A WARNING never holds back "ready to export".
- An internal quality rule (ADR-039 and `clone_leftover_from_source`) is at most a **WARNING** and the project may switch it off.
- An INFO rule is **OFF** by default (the background audit never showed one); a project may show it as INFO.
- A rule switched off in the ruleset (`enabled: false`: `banned_words` of Etsy, `bullet_length` of Amazon) is not in the profile, so a project cannot turn it on.
- Trademark rules are the scanner's: no level of a profile applies. A project may skip one **catalog** mark with a reason (allowlist); a watchlist entry is never skipped.

The ERROR rules by default, with the source of each (the ruleset of the pilot, `etsy-2026-12b` and `amazon-2026-12d`):

| Marketplace | Rule | Source |
|---|---|---|
| Etsy | `title_length`, `title_characters`, `tag_characters`, `required_fields`, `price_quantity_positive` | verified: Etsy Open API `createDraftListing` |
| Etsy | `personalization_question_count`, `personalization_question_text`, `personalization_dropdown_options`, `personalization_upload_files` | verified: Etsy developer guide "Personalization migration" |
| Amazon | `required_fields` (`product_type`) | verified: Listings Items API model |

Every other rule of either marketplace is a WARNING, or OFF when the ruleset says INFO. The Amazon rules are all WARNING because their sources are `secondary` or `unverified`: the
Seller Central pages need a login, so no Amazon title, bullet or search-term limit has a `verified` source.

## Content hygiene and clone-leftover rules (ADR-039)

`etsy-2026-12b.yaml` and `amazon-2026-12d.yaml` add ten rules to everything their predecessor has (each earlier rule is copied as it was). They are **internal quality rules, not
marketplace policy**: every source is `unverified` with the note "Quy tắc chất lượng nội bộ của Listing Guard (ADR-039), không phải chính sách của sàn", every severity is **WARNING**, and none can
hold back "ready to export". The versions are opt-in (`LISTING_GUARD_ETSY_RULESET`, `LISTING_GUARD_AMAZON_RULESET`; `deploy/env.pilot.example` sets them); `etsy-2026-12` and `amazon-2026-12c` stay
the default and give the results they always gave, because a rule marked `optional` is not run by a ruleset that does not configure it. `fields` of each rule says which texts it reads; the word
lists, expressions and numbers are all in the file.

| Rule | Reports | Left alone on purpose |
|---|---|---|
| `mojibake` | broken character encoding (`CafÃ©`, `donâ€™t`, the replacement character) | `Café`, `Piñata`, `NÃO`, Vietnamese |
| `placeholder_leftover` | `[NAME]`, `{name}`, `{{first_name}}`, `XXXXX`, `TBD`, `lorem ipsum`, `insert text here` | `XXXL`, `Name Necklace`, `{Set of 2}`, `XOXO` |
| `whitespace` | two spaces in a row, tab, no-break space, zero-width characters, a space before a comma. **The only rule with a fix** (title and tags: the cleaned text) | trimmed ends, line breaks and indentation of a description |
| `unbalanced_brackets` | a `(` `[` `{` never closed, or a closing one never opened | `:)`, `:-)`, `1)` at the start of a line |
| `repeated_word` | the same word twice in a row (`Mug mug`) | `Mom Mom`, `no no`, `bye bye`, a comma or hyphen between |
| `all_caps_ratio` | a text written (almost) entirely in capitals | `BMW Racing Mug`, `NASA Space Mug`, acronyms, fewer than three counted words |
| `size_unit_conflict` | the title and another text state two different sizes in one unit (`11oz`, `15 oz`) | another unit, `weighs 8 oz`, `handle 4 inches`, "available in 11oz or 15oz", only one text with a size |
| `quantity_conflict` | two different quantities (`Pack of 2`, `4 pieces`) | `2 pack of 11oz mugs` reads 2, `two` = `2`, option sentences, only one text with a quantity |
| `recipient_conflict` | two recipients that exclude each other on an axis (Mom/Dad, him/her, girl/boy, wife/husband...) | `Mom and Dad` in one text, `also great for`, a pronoun alone, only one text with a recipient |
| `product_noun_conflict` | the title names a product (`Mug`) that the declared product type (`SHIRT`; for Etsy the last part of the category) does not fit | a type the table does not list, a title with no known noun or with the type's noun among others |

The four `*_conflict` rules compare the title with each other text and put the finding on the other text, at the conflicting value, with both values and both fields in the message; a fact stated in only
one text is not compared. A text-matching rule sets `matchStart`/`matchEnd` (ADR-061): the check API does not return them, the workspace audit marks them. `clone_leftover_from_source` (a clone that still
says what its original said) is **not** a rule of these files: it needs the workspace, so it lives in the pack `clone-leftover` and the audit only (see the [workspace guide](workspace.md#13-rule-bắt-thông-tin-sót-của-bản-nhân-bản-adr-039)).

To change a threshold or a severity, create a new ruleset file with a new `version`: the API refuses to
start if a registered version has different content (see [ADR-002](adr/ADR-002-ruleset-versioning.md)).
`etsy-2026-10.yaml`, `etsy-2026-11.yaml`, `amazon-2026-11.yaml` and `amazon-2026-12.yaml` are kept unchanged as history (a test pins their hashes) and are no longer loaded.
`etsy-2026-12.yaml` and `amazon-2026-12c.yaml` are still the default; `etsy-2026-12b.yaml` and `amazon-2026-12d.yaml` are opt-in (above).
Which rulesets are loaded is set by `listing-guard.rulesets.locations` in `application.yml`.

The numeric limits of the loaded rulesets are served, read only, by `GET /api/v1/rulesets/{marketplace}/limits` (and
`?productType=` for an Amazon override). Each rule that has a number declares it with `Rule.limits`, with the unit its own check
counts (code points, items, UTF-8 bytes, occurrences), so the endpoint and the console editor's counters show what the check
enforces and a new rule appears in the answer without a change outside the rule. See the
[integration guide](integration-guide.md#limits-for-a-character-counter).

## AI-generated people in images (amazon-2026-12e)

Unverified: a seller notice of 2026-07-23 reported by secondary sources asks for the keyword `contains-synthetic-performer` in the XMP `dc:subject` of images with photorealistic
AI-generated people; the Seller Central page needs a login and was not read. Images are judged, never from pixels, by what the uploader declared and by the file's metadata:

| Rule | Level | When |
| --- | --- | --- |
| `ai_person_tag_missing` | ERROR | declared yes, keyword missing |
| `ai_media_check_people` | WARNING | not declared, keyword missing, and the metadata names a trained-model source type or has a C2PA manifest |
| `ai_person_tag_unexpected` | WARNING | declared no, keyword present |

`ai_person_tag_missing` is ERROR although unverified (an exception to ADR-006): it rests on the seller's own statement. The version is a copy of `amazon-2026-12d` plus these rules.
The image check uses it through `listing-guard.ai-disclosure.ruleset`; it is not the default listing ruleset.

## Rules made from the account's own template (ADR-071)

Three rules are **not in any ruleset** and `/api/v1/checks` never runs them: they belong to the pack `template-requirements` of the workspace, are made from the requirements that the account's Amazon template file states (the definition sheet and the lists of valid values), and apply only while
`listing-guard.workspace.template-requirements.enabled` is on. Their source is the template of the account itself, taken as verified; they are in the project's rule profile (ADR-067) as the kind "account template".

| Rule | Reports | Default per project | Highest |
|---|---|---|---|
| `template_required_missing` | a column the template says is required, empty in a child or in a listing of its own (a parent row only for a column marked "applies to parent") | ERROR | ERROR |
| `template_invalid_value` | a value that is not in the column's list of valid values (the comparison the export uses) | ERROR | ERROR |
| `template_conditional_review` | a column the template says is required under a condition, empty ("conditionally required: check again") | OFF | WARNING |

A column the template calls recommended or optional makes no finding, and a column whose requirement could not be read (or that no definition names) is never reported. See [workspace.md section 20](workspace.md#20-yêu-cầu-của-template-adr-071).

