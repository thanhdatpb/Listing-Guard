# Unreleased changes

- AI-INT04: an LLM answer that is cut, over the asked output limit, with usage that does not add up or from another served model is now told apart and recorded on the attempt (migration V131, two nullable columns on `llm_attempt`); **an answer over its asked limit is refused for every provider**. A purpose can have its own route order and the context check its own time limit (`LISTING_GUARD_LLM_CONTEXT_TIMEOUT`, 3 s by default). Without the managed runtime, only a timeout, a rate limit or a bad status now moves to the next route. The custom gateway host is also refused as an embedding or sidecar address. While AI is on, the admin overview lists routes and use. An approved evaluation of the custom gateway runs on staging only, never in production. No change to `/api/v1`, to levels or to what blocks. [ADR-148](../adr/ADR-148-ai-usage-routing-and-staging-evaluation.md), [staging pilot](../ops/ai-staging-pilot.md)

- AI-QA03: a project with strict trademark verification no longer asks the LLM context judge, so a model cannot lower or hide a finding of its audit; a judge reason that claims something about a register or the law lowers nothing; a rewrite that adds a word about rights or law is not shown. Only servers with the judge or rewrite suggestions on are affected (both off by default). No migration, no change to `/api/v1`. `eval/ai` now reports the six kinds of evaluation. [ADR-147](../adr/ADR-147-no-model-in-strict-verification.md)

- AI-INT03: OpenRouter and NVIDIA can be configured as providers (both off; NVIDIA needs the `dev` profile). **Free-only is on by default** (`LISTING_GUARD_LLM_FREE_ONLY=true`): a route is called only while its price is declared free and was verified within 180 days, so the shipped Groq, Cloudflare and Gemini routes stop after 2027-05-15 unless their `*_VERIFIED_ON` is set. **A policy analyzer on a remote address now needs `LISTING_GUARD_ANALYZER_LLM_PRICING` and `_VERIFIED_ON`**, or policy checks turn off. 401, 402 and 403 pause a route and its account for 10 minutes. Routes of one vendor account share their limits; token budgets can be set (migration V130). No change to `/api/v1`, to levels or to what blocks. [ADR-146](../adr/ADR-146-which-model-routes-may-be-called.md), [guide](../llm.md#which-routes-may-be-called-adr-146)

- AI-LIVE01: an opt-in benchmark of real providers on committed synthetic cases, off unless a written approval and `-Dai.benchmark.approval` are given. No live call has been made: live evaluation is BLOCKED. No change to `/api/v1`, no migration. [guide](../llm-live-benchmark.md)

- A preview of a Quick Check fix or rewrite now runs the listing rules and the trademark check again: it could show `READY` while a `HIGH` trademark finding stayed. It names what goes away, what stays and every new word. A rewrite is no longer suggested when it has a rule finding of any level that the listing did not have, when it adds a number or a material, origin, certification, safety, personalization, affiliation or quantity claim the listing does not state, or when it states what the listing or the replaced text denies. A title or description of thousands of apostrophes or digit groups no longer overflows the stack in the rewrite checks. Each finding shows its own level word instead of "Unreadable". `/app-api` gains fields; no change to `/api/v1`, no migration. [ADR-037, amendment](../adr/ADR-037-llm-rewrite-suggestions-verified-by-rules.md)

- AI-OPS01: LLM requests of listing and design context are reserved in PostgreSQL for each provider attempt, with a host-wide, tenant, purpose and provider limit, a total deadline and bounded failover (migration V128). `LISTING_GUARD_LLM_RUNTIME_ENABLED=true` (off by default) extends this to rewrite, the trademark context judge and the policy analyzer. The API keeps no in-memory answer cache any more, and the `base-url` of an LLM provider must be HTTPS (plain HTTP only for loopback). No change to `/api/v1`, to levels or to what blocks. [AI-OPS01 runbook](../quality/ai/runtime-ops01.md)

- AI-KB02: reviewed knowledge can be ranked by meaning (`LISTING_GUARD_POLICIES_KNOWLEDGE_RETRIEVAL=SEMANTIC` or `HYBRID`; `LEXICAL` stays the default) with 384-dimension vectors from the local AI sidecar (migration V129, `--knowledge-index`). Eligibility, conflicts, abstention and citations are unchanged, and a read that cannot compare vectors ranks lexically. Only synthetic fixtures exist, so no other mode is certified. No change to `/api/v1`. [Knowledge base](../architecture/internal-ip-knowledge-base.md)

- AI-EVAL02: `eval/ai/manifest.json` lists the frozen datasets and tests of every AI track, its quality gates and scenarios; `scripts/ai-eval.py` runs them and reports, and `AiEvaluationManifestTest` fails on a removed or renamed test, or a changed hashed dataset. Synthetic evidence only; no change to `/api/v1` or to behaviour. [eval/ai](../../eval/ai/README.md)

- Optional evidence of a design check at `/app-api/design-checks/{id}/evidence` (off unless `LISTING_GUARD_WORKSPACE_DESIGN_CHECK_EVIDENCE_ENABLED=true`), and an optional second reading of light print on a transparent ground (`AI_SIDECAR_OCR_DARK_COPY`, off by default). Migration V127 adds two nullable columns to `workspace_design_check`. No change to `/api/v1`, to levels or to what blocks. [AI-MM01](../architecture/ai-multimodal-intelligence.md)

- AI-CTX02: each explanation of a listing review or of a design check now carries an `actionPlan` (what was identified, why it matters, the evidence, what is uncertain, where to look, what evidence is needed next and what the seller could change) in sentences the server writes, in Vietnamese or English. `advisory.status` `NOT_NEEDED` now returns explanations too. When a stored USPTO status says every record of a mark is dead, `evidenceReferences` adds `TSDR_STATUS_DEAD`; the status is now read for all records of the mark, not a sample of five, so the conflict it raises needs all of them. Additive in `/api/v1`; no change to levels or to what blocks. No migration. [Context Intelligence](../architecture/ai-context-intelligence.md)

- Thêm đối chứng PostgreSQL XML/HF cho ruleset 11b và 12n. Runner shadow cô lập hỗ trợ opt-in 12n theo fingerprint đã kiểm tra. Batch exact dài tra theo khóa trên cùng generation và giữ thứ tự trả về. Không cần migration hoặc đổi API. [TM-QA02](../quality/trademark/combined-quality-v2.md)

- Nghiên cứu shadow AI-RISK02 (chỉ chạy khi có `-Dtm.risk02=true`) đo tín hiệu bổ sung cho HIGH bị bỏ sót trên bộ nhãn. Không đổi sản phẩm; kết luận NO-GO cho việc bật. [AI-RISK02](../quality/trademark/missed-risk-shadow.md)

- Added the opt-in trademark candidate `trademark-risk-2026-12n` for four-token exact catalog phrases, with the same fuzzy budget and priority for existing HIGH findings. [TM-OPT01B evaluation and rollback](../quality/trademark/long-phrase-matching.md)

- Added optional `advisory.knowledgeReading` to `POST /api/v1/listing-reviews` for allowlisted test tenants. Migration V123 extends the policy corpus with scoped, versioned synthetic fixtures. ADR-022 reports the listing-review operation as additive against v0.10.0. [AI-KB01](../architecture/internal-ip-knowledge-base.md)

- New: a connector for Claude. The MCP server can run behind Cloudflare Access (`LISTING_GUARD_MCP_AUTH=cloudflare-access`, compose profile `mcp`), so a member of staff adds one address to Claude, signs in and gets a short review of a listing ([setup](../claude-connector.md)). Off unless `.env` names `LISTING_GUARD_MCP_PUBLIC_HOST`. Install the new `scripts/vps/lg-update.sh` before the first update that should build it. The MCP tool `screen_phrases` is no longer marked read-only. No migration.

- Added optional `explain_context` and `advisory` on listing reviews. Authorized clients can request a bounded explanation tied to the findings the review returns. [Context Intelligence](../architecture/ai-context-intelligence.md)
- New: `POST /api/v1/listing-reviews` reviews one listing given as plain text and answers one level with at most five causes in Vietnamese or English, and `POST /api/v1/phrase-screenings/short` lists only the ideas that are not clear. An API key can get the right to send `X-Listing-Guard-Caller` (`key names-caller <keyId> on`); any other key that sends it gets `400`. Who checked, when and with what level is logged without text for 90 days (`review stats`). Migration V120; additive in `/api/v1` ([ADR-145](../adr/ADR-145-review-a-listing-from-a-chat.md)).

- The API trademark check, the paste page, the re-audit, the batch job and the rewrite check now give a listing the same Nice classes as an import does (noise reduction on), so one listing has one level everywhere. Such a check can answer lower than before, and its analysis version changes once. No migration, no change to `/api/v1` ([ADR-134, amendment](../adr/ADR-134-the-classes-of-a-product-and-words-the-catalog-shows.md)).

- Trademark ruleset `trademark-risk-2026-12m` is served when noise reduction is on: a clean listing of real length is no longer held by its washing instructions, by a comma in the title or by the name of the blank shirt. A title of everyday words ("inside out") no longer holds a sentence; a general word such as "season" counts only near the name; a name is not read across punctuation; makers of blanks, carriers, payment services, social networks and phones a case fits are read as such beside the words that say so; 217 little-known shops left the list. No migration; `riskAdjustments.reason` can be `across_punctuation` or `supply_name` (additive). To go back, set the noise reduction ruleset to `trademark-risk-2026-12l` ([ADR-144](../adr/ADR-144-names-in-prose.md)).

- "Chất lượng kiểm" shows for each cause its share of the checked listings and where it stands most often, and says when one mark is likely a sentence the listings share. `scripts/vps/measure-listings.sh` counts by place (title or tags, description or bullet points, printed text). No migration, no change to `/api/v1` (ADR-144).

- One-shot jobs start again on a server with the workspace on and the demo off. Every job profile except `design-measure` and `catalog-preview` failed there on a missing `ConsoleProperties` (and next, with magic-link sign-in, on a mail server a job is not told), and `uspto-odp-check` never started at all. No migration, no API change.

- [Keep the evidence shown on listing pages and shorten superseded check retention](../adr/ADR-143-lighter-checks.md) (ADR-143).

- [Check everyday titles against context and live POD classes](../adr/ADR-142-titles-and-lines.md) (ADR-142).

- [Recognise joined and split names in candidate 2026-12l](../adr/ADR-141-joined-names.md) (ADR-141).

- The `/app` export area accepts a manually downloaded Processing Report, matches messages to workspace listings by account and SKU, and keeps unknown SKUs separate (V94 and V95, ADR-098). Report layouts remain unverified pending a real company file check.
- Workspace history now retains entries within the newest 20 versions or newer than 14 days by default. The `/app` seller guide covers import, review, export and report feedback.
- Thêm chẩn đoán catalog nhãn hiệu chỉ đọc, kiểm thử hành vi hiện tại và runbook đối chiếu trên VPS. [Hướng dẫn vận hành](../operations/trademark-readiness/05-vps-verification-runbook.md)
- Thêm chính sách project yêu cầu kiểm tra đầy đủ với catalog nhãn hiệu trước khi phát hành listing. [ADR-106](../adr/ADR-106-complete-trademark-verification-for-publication.md)
- Thêm mục "Chữ in trên thiết kế" trên listing và trang duyệt, người duyệt xác nhận thiết kế và chính sách project `design.review` (mặc định tắt). Migration V104. [ADR-107](../adr/ADR-107-design-review-and-human-confirmation.md), [hướng dẫn](../operations/trademark-reviewer/design-review.md)

Changes for the next release after [v0.11.0](v0.11.0.md). Changes prepared for v0.11.0 are in those release notes.
The active OpenAPI and input-schema baselines are v0.10.0 until the v0.11.0 contract is published and a separate PR advances them.

For each API change, run `./mvnw -B -pl contract-tools verify` and record additive and non-breaking changes from
`contract-tools/target/contract/compatibility-report.md` (ADR-022).

## Ordinary words of the catalog (ADR-130)

- With the real USPTO catalog nearly every listing is "Cần sửa ngay": live marks such as THE, TO, WASH or 20. The new ruleset `trademark-risk-2026-12i` makes one ordinary word information only, a word that is also a famous brand "Nên xem", and a phrase of ordinary words "Nên xem" or "Cần sửa ngay" only where it reads as a brand. A listing keeps ten information findings and their total.
- This change alone leaves too many clean listings with a level (30 of 301 "Cần sửa ngay", 269 "Nên xem"), so it is served only with the faster search below ([ADR-130](../adr/ADR-130-a-mark-made-of-ordinary-words.md)).
- `scripts/measure-trademark.sh` measures the served ruleset on the labelled sets against a catalog and prints totals only.
- `riskAdjustments.reason` of `/api/v1` can be `ordinary_word`, `brand_word` or `ordinary_phrase` (additive). No migration.

## A faster trademark check and misspelled brands (ADR-131)

- With the noise reduction on (off by default) the server now serves `trademark-risk-2026-12i`. With the real catalog of October 2026 a listing takes 0.4 s at the 95th percentile instead of 6.9 s, and on the labelled sets 20 of 301 clean listings are "Cần sửa ngay" instead of all of them; `LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_RULESET=classpath:rulesets/trademark-risk-2026-12h.yaml` goes back. The workspace is audited again once.
- A famous brand written almost right (N I K E, Nik3, Vanz, Nkie, Pumma) is "Cần sửa ngay" whatever the product, and the finding says which brand it looks like.
- The similar search is asked only about words that are not ordinary and not the listing's own brand, and remembers its answers.
- No migration, no change to `/api/v1`. [ADR-131](../adr/ADR-131-faster-similar-search-and-misspelled-brands.md)

## The monthly catalog with one command (ADR-140)

- `bash scripts/vps/trademark-setup.sh catalog latest` downloads the newest USPTO data of the Hugging Face dataset, converts, imports, counts the words, shows how many stored listings would change level (a sample of up to 200, nothing written) and uses it only after a yes. It can be run again after a stop; `catalog --back` returns. [deploy-vps](../deploy-vps.md), section 9.
- Classes 9 (phone cases) and 27 (doormats) join the import filter (`hf-convert-filters-2026-12`): with the October data 1,447,014 marks instead of 1,040,779 and 780 MB instead of 568 MB (+37%).
- A similar-mark search no longer scans the whole catalog: right after an import a listing took 9 to 13 s at the 95th percentile, now 0.5 s.
- "Quản trị" and `trademark-setup.sh check` warn when the data is older than 45 days and name the command. Nothing downloads by itself.
- `restore.sh` restores with `--no-owner --no-acl`: a dump that names a role the new server lacks no longer fails; grant `lg_eval` again after a restore. [ADR-140](../adr/ADR-140-the-monthly-catalog-with-one-command.md)
- No migration, no change to `/api/v1`.

## Fewer findings on ordinary listings (ADR-139)

- Words of goods ("hard shell" on a phone case, sherpa, canvas), a word in its plain sense (apple picking, soccer coach) and the full name of a person who died before 1930 or of a known place (Van Gogh, Mount Everest) are information. Albert Einstein, Frida Kahlo and Bob Ross stay "Nên xem".
- **With the noise reduction on, the server now serves `trademark-risk-2026-12k`** (ADR-138 and ADR-139). `LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_RULESET=classpath:rulesets/trademark-risk-2026-12j.yaml` goes back. The workspace is audited again once.
- With the October catalog: 13 of 301 open clean rows are "Cần sửa ngay" (12j: 15) and 113 "Nên xem" (12j: 137), 280 of 339 open risky rows "Cần sửa ngay" (12j: 254), p95 368 ms. Four limits of the gate are missed by 1 or 2 rows. [ADR-139](../adr/ADR-139-fewer-findings-from-goods-words-plain-senses-and-historic-names.md)
- `riskAdjustments.reason` of `/api/v1` can be `historic_name` (additive). No migration.

## A famous name is never lost among ordinary words (ADR-138)

- New ruleset `trademark-risk-2026-12k` (served with ADR-139): a well-known name in the title, the tags or a printed text is "Cần sửa ngay" whatever its words and class, also when the catalog has no mark; elsewhere "Nên xem". An everyday word that is also a name (Target, Frozen, Mario) needs a word of its field; a name beside a word of another sense (Puma with "mountain lion") is "Nên xem". New lists: 8,040 Wikidata names, more athletes, and a hand-written list of exceptions.
- With the October catalog, 282 of 339 open risky rows are "Cần sửa ngay" (12j: 254) and 18 of 301 open clean rows (12j: 15), p95 397 ms. Numbers and open questions: [ADR-138](../adr/ADR-138-a-famous-name-is-never-lost-among-ordinary-words.md).
- The keyword check of the app calls a famous name "tên nổi tiếng" instead of a registered mark, with any ruleset.
- `riskAdjustments.reason` of `/api/v1` can be `other_sense` (additive). No migration.

## Clearer import and quality screens (ADR-137)

- The preview of an Etsy import names the required fields the file has no column for and how many listings will be "Cần sửa ngay" for it, before anything is written. It does not block.
- "Chất lượng kiểm" shows the trademark check apart from missing fields and marketplace rules, for all projects and for each; the warning over half says which it is, and `trademark-setup.sh check` prints the same.
- From a cause on that page a lead answers "Báo nhầm" for one listing, with a reason.
- New on the server: `scripts/vps/measure-listings.sh` counts the stored listings by level and cause, without title, SKU or mark.
- No migration, no change to `/api/v1`. [ADR-137](../adr/ADR-137-clearer-import-and-quality-screens.md)

## The classes of a listing, and words the catalog shows to be ordinary (ADR-134)

- New ruleset `trademark-risk-2026-12j`, **in the build but not served**: the gate on the labelled sets is not met, so `trademark-risk-2026-12i` stays served. `LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_RULESET=classpath:rulesets/trademark-risk-2026-12j.yaml` turns 12j on; removing the variable goes back.
- With 12j: an Etsy listing gets Nice classes from its category (else from the one product noun of its title), printed text takes the listing's classes, the design check asks for the products (optional), a word of 40 or more multi-word marks of the catalog is ordinary, and "One Piece" needs a cue. The panel of a listing's findings says which classes were used (with 12i too, from the template or the project).
- Migration V118: the words of each catalog version are counted at its import and activation (`admin catalog word-counts` for older ones; `trademark-setup.sh words` and `noise on` run it and restart the API), and `workspace_design_check.products`. The read-only role of `measure-trademark.sh` on a server needs `SELECT` on `trademark_catalog_word_count` and `trademark_catalog_word`.
- No change to `/api/v1`. [ADR-134](../adr/ADR-134-the-classes-of-a-product-and-words-the-catalog-shows.md)

## Reading more text from designs on an 8 GB server (ADR-136)

- The AI sidecar looks for lines on copies of 640 and 960 px: on 30 made-up designs it reads 73 of 100 words, before 56, and keeps the small lines of a large picture. Worn lettering is still not read.
- `trademark-setup.sh pictures text` limits the sidecar to 1.5 GB (before 2 GB). After the update, run `pictures text` again to set it. Before going back to an older release with reading on, run `pictures off` first.
- The design check says that curved, worn or outlined letters are often missed. An ONNX engine was tried and not taken.
- No migration, no change to `/api/v1`. [ADR-136](../adr/ADR-136-reading-more-text-from-designs.md)

## Names of colleges, services, organisations and people (ADR-135)

- Part of ruleset `trademark-risk-2026-12j` (not served): NCAA Division I teams, schools and nicknames; US forces and family phrases ("Nên xem", licensed by the services); Scouts, the Red Cross and Greek letter societies; the full name of a well-known person in the title, tags or printed text; a single name beside a word of their work; "Let It Go" beside a word of its film. Lists from Wikidata (CC0) and by hand (`scripts/build-us-names.py`), every entry "unverified".
- "Chất lượng kiểm" lists causes of the brand field first and says that a shop's own brand can be allowed for the project.
- No migration, no change to `/api/v1`. [ADR-135](../adr/ADR-135-names-of-colleges-services-organisations-and-people.md)

## Reading the text of designs on an 8 GB server (ADR-133)

- `scripts/vps/trademark-setup.sh pictures text` runs the AI sidecar for reading text only, from 8 GB of RAM; `pictures on` still needs 12 GB. New setting of the sidecar: `AI_SIDECAR_ENGINES` (default all).
- Where only the text is read, a designer confirms what the machine read before a design can be "Ổn" or given to a seller; the page says that drawings and logos were not checked.
- No migration, no change to `/api/v1`. [ADR-133](../adr/ADR-133-reading-the-text-of-designs-on-an-8-gb-server.md)

## The server shows how well the check does (ADR-132)

- "Quản trị · Tổng quan" has a block "Chất lượng kiểm": the share of listings at each level (a warning when more than half are "Cần sửa ngay"), how long one check took in the last background run, how often people answered "Báo nhầm" and what holds back the most listings.
- The page "Chất lượng kiểm" shows a lead the same for their projects, the listings of one cause, and "Cho phép trong dự án" for a catalog mark, with who, when and why. It lists the reasons people wrote.
- `scripts/vps/trademark-setup.sh check` prints the same totals. Times are recorded for checks from this release on (migration V117). No change to `/api/v1`. [ADR-132](../adr/ADR-132-the-server-shows-how-well-the-check-does.md)

## Cues from the whole listing (ADR-129)

- With the noise reduction on (off by default) the trademark check serves `trademark-risk-2026-12h`. The name of a character or a team that is also a word ("Belle", "Giants") is "Cần sửa ngay" when its franchise, owner, league, sport or full name stands anywhere in the listing or design: in the title, the bullets, the description, the tags, the typed text or, for a name on the design, on a picture. The name itself never counts. The typed text now counts for the fields as well, for slogans too.
- "Barça" (also the Spanish word for a boat) and "War Eagle" alone are "Nên xem" and no longer hold back an export; with the club, the university or the sport they are "Cần sửa ngay". Peter Parker is "Cần sửa ngay". The advice for "Onesie" says "baby bodysuit".
- `LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_RULESET=classpath:rulesets/trademark-risk-2026-12g.yaml` goes back. The workspace is audited again once. No migration, no change to `/api/v1`. [ADR-129](../adr/ADR-129-cues-from-the-whole-listing.md), [measurements](../eval/name-cues-2026-12-24.md)

## The design check on a server that reads no pictures (ADR-128)

- `scripts/vps/trademark-setup.sh designs on|off` turns "Kiểm thiết kế" and the picture store on without the AI sidecar and without the rule of 12 GB of RAM. The designer types the text of the picture and confirms it. `check` reports the design check and says what staff must do by hand.
- `pictures off` stops only what needs the sidecar. The design check, the designs that were taken down and the picture store stay on; use `designs off` to turn the design check off. `takedowns on` works after `designs on` or `preview on`.
- A design that got no answer from the reading or the object search for ten minutes stands under "Cần trả lời" with what to do, not under "Đang kiểm" for ever. Where nothing reads pictures it stands there from the start, also when it was sent while the reading was on. A late answer still counts.
- The text a designer typed and confirmed goes into an empty "Chữ in trên thiết kế" when the design is attached or a listing is made of it, and the listing says who confirmed it and when. A text that is there is never changed. A listing that was "Sẵn sàng xuất" is a draft again.
- The monthly catalog in the server guide reads the revision of the dataset by itself and compares the month before the large files are loaded.
- No migration, no new flag, `/api/v1` is unchanged. The internal app API gains `textConfirmed` on the design of a listing. [ADR-128](../adr/ADR-128-the-design-check-on-a-server-that-reads-no-pictures.md)

## A reason somebody wrote once stays (ADR-127)

- "Giữ lại và ghi lý do" keeps counting after a new month of the trademark catalog, a new ruleset, a new watchlist entry and an edit elsewhere in the listing. It is asked for again when the words it is about change, when another mark is meant or when the level rises. The card says who wrote it and when.
- It is offered for a "Nên xem" of the Amazon template, of a design like one that was taken down, and of something drawn on a picture once its questions are answered. "Cần sửa ngay" never takes a reason, and a reason lowers no level and opens no gate.
- Repair: after a new version of the check, what a person had said about one finding could be shown on another finding at the same place.
- In "Kiểm thiết kế" a reason is asked for again when the text typed for the design has other words near the same mark.
- Additive migration V116 (`fingerprint` on `workspace_finding_verdict`, `about` on `workspace_listing_finding`, three more packs). Reasons from before are carried over where the stored check is still the one they were given on; the others are asked for once more. Listings with a picture like one that was taken down are checked once more after the update. `/api/v1` is unchanged, no new flag. [ADR-127](../adr/ADR-127-a-reason-belongs-to-what-it-is-about.md)

## One menu for administration (ADR-126)

- An owner and an admin have the entry "Quản trị" in the row, with the pages of administration in groups: Tổng quan, Người và quyền, Project, Quy tắc, Hệ thống. The long list in the personal menu is gone, every old address keeps working, and who may open what is unchanged. A lead keeps "Cài đặt".
- "Tổng quan" shows what waits (people without a project, trademark data of 45 days or more, an Amazon account without a template) and "Hệ thống đang kiểm được gì": every check with "Đang chạy", "Đang tắt" or "Có lỗi" and one sentence on what that means for staff.
- "Mọi người" shows everybody of the company with their projects, roles and listings in charge, the filters "Chưa có project" and "Đang khóa", and a form to add a person to a project with one line on what the role means. Same rules and same log as "Thành viên project", which now says "Khóa truy cập" and "Đang khóa" where it said "Tạm dừng truy cập" and "Đã tạm dừng".
- The status of the trademark data moved from "Tất cả project" to its own page "Dữ liệu trademark"; its link to the background audit led to an address that does not exist and works now.
- Repair: pages without a link of their own in the row said "Không tìm thấy trang" since the one-line menu: the import, the export, the brands and the accounts of a lead, the listings and the projects of an owner, the listings of an admin in no project. They open again.
- No migration, no new flag, `/api/v1` is unchanged. The internal app API gains `GET /app-api/settings/admin`, `/people`, `/trademark-data` and `POST /app-api/settings/people/add`. [ADR-126](../adr/ADR-126-administration-menu.md)

## What is left to do, by cause (ADR-125)

- The page of a listing has a panel "Còn n việc trước khi gửi duyệt" on "Nội dung" and "Ảnh": one card for each cause in all rows and pictures of the set (the same mark, the same missing column), with the number of places, the level, the reason, the source and the date of the data, the worst first. Each card has one main step: replace a mark in every place, fill a missing column like the other rows, go to the place, keep a "Nên xem" with a reason, or ask the designer for a new version. Changes are shown before and after and only put into the grid; nothing is saved by itself. The summary by rule beside the grid is gone.
- The list of listings says "Vì sao cần xử lý" and "Việc tiếp theo", and the switch "Theo listing / Theo nguyên nhân" shows the same listings by cause, each leading to the bulk fix (needs the work queue, `LISTING_GUARD_WORKSPACE_QUEUE_ENABLED`). Saved filters and addresses keep working.
- Repair: in a project that reviews, the page of a draft had no button to send it and offered "Sẵn sàng xuất", which was always refused; a listing sent back before it was ever approved had no "Gửi lại". The page now has "Gửi duyệt" or "Gửi lại", and "Gửi duyệt" in the list sends that row after a question.
- Repair: the time of a step of a design could be stored a fraction of a microsecond later than it was, so its e-mail was sent one round late.
- No migration, no new flag, `/api/v1` is unchanged. The internal app API gains the paths `causes` and `causes/keep`, `operation` takes `replace` and `fill` with a cause, and the page of a listing loses `rules`. [ADR-125](../adr/ADR-125-what-is-left-by-cause.md)

## A checked design goes straight to a seller (ADR-124)

- Part of "Kiểm thiết kế" (off by default, `LISTING_GUARD_WORKSPACE_DESIGN_CHECK_ENABLED`): "Gửi bản sửa" sends a corrected picture as the next version of the same design, and "Giao cho seller" gives the newest version to a seller of the project. It opens only when nothing is to be fixed or answered and everything that stays "Nên xem" has a written reason.
- Without a machine that reads pictures the designer confirms that the typed text is all the text on the picture; the seller then sees "Người xác nhận, máy chưa đọc" with the name and the time.
- A seller gets "Thiết kế được giao" in the menu and "Thiết kế mới được giao" on "Listing", sees only the designs that are with them, makes a listing of one or attaches it by SKU, or gives it back with a note. The designer can take it back while no listing uses it. Sellers could not open the design check before.
- Repair: when the trademark scan of a design failed with an error, the check counted as complete and the design could be "Ổn". It is now "Nên xem" and says that the trademark check did not run in full. A design checked before is not changed until "Kiểm lại".
- Additive migration V115 (`workspace_design_step` and columns on `workspace_design_check`). The internal app API gains the steps of the hand-over; `/api/v1` is unchanged. No new flag. [ADR-124](../adr/ADR-124-handing-a-design-to-a-seller.md), [guide](../design-check.md#giving-a-design-to-a-seller)

## Designs in pictures, with numbered marks (ADR-123)

- "Kiểm thiết kế" (off by default, `LISTING_GUARD_WORKSPACE_DESIGN_CHECK_ENABLED`) lists the designs with a small picture, one sentence that says why each stands where it does, and one next step. The filters are "Cần sửa", "Cần trả lời", "Đang kiểm", "Ổn" and "Tất cả", with counts; old addresses keep working. Pictures can be dropped on the form.
- The result has the picture on the left with numbered frames and on the right what to fix, answer and look at, with the same numbers, the reason, the source and the date of the data. What has no problem is folded in one line. The pictures of a listing have the same frames.
- Additive migration V114 keeps the places of the text lines read on a picture. A picture read before has no frames on its text until "Đọc lại" is pressed; nothing is read or checked again by itself. The internal app API of the design check changes, `/api/v1` does not. [ADR-123](../adr/ADR-123-pictures-with-numbered-marks.md)

## Slogans, product names and nicknames (ADR-122)

- With the noise reduction on (off by default) the trademark check serves `trademark-risk-2026-12g`: the rule `famous_name` also finds 166 slogans, product names, fan names and catchphrases ("Just Do It", "Big Mac", "Roll Tide"). A phrase people also use in ordinary English is "Nên xem" and becomes "Cần sửa ngay" only when its owner or sport stands in the same listing or design. `LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_RULESET=classpath:rulesets/trademark-risk-2026-12f.yaml` goes back. The workspace is audited again once. No migration, no change to `/api/v1`. [ADR-122](../adr/ADR-122-slogans-and-nicknames.md), [measurements](../eval/slogans-and-nicknames-2026-12-23.md)

## A listing as its marketplace would draw it (ADR-121)

- Off by default (`LISTING_GUARD_WORKSPACE_LISTING_PREVIEW_ENABLED`, needs the page of a listing and the families): the tab "Xem trước" of a listing draws the saved listing as the product page of Amazon or Etsy, on a computer or a phone, with the places the last check found and the issues beside it. It is read only. What the listing does not have is said to be missing; no rating, coupon, colour or delivery date is made up. [ADR-121](../adr/ADR-121-listing-preview.md)
- The two pages are the code of our Product Preview Studio at `b1cec74`, ported to `web/src/preview/`. They are drawn in a frame, `/app/preview-frame`, the only page that may be framed, and only by the application itself. Inter (SIL OFL 1.1) and Roboto Slab (Apache-2.0) are new in `/brand/fonts`.
- The internal app API gains `GET /app-api/listings/{id}/preview` and `can.preview`. No migration, no write, and `/api/v1` is unchanged.
- In the preview a set opens at its first variation. A variation without a mockup of its own is drawn with the mockups of its parent and says so. The Amazon button is "Customize now" only for a customized listing. The Etsy page shows every level of the category, the personalization text, and on a phone the price before the reviews.
- Without a flag: the tab "Ảnh" of a set has a chooser for the pictures of one variation, and the chosen row is kept between the tabs. Text typed on "Nội dung" and not saved is kept when a person goes to another tab of the same listing, the tab says "Chưa lưu", and leaving the listing asks first. It is kept in memory only.
- On a server: `scripts/vps/trademark-setup.sh preview on|off` turns the preview and the picture store on without the AI sidecar. The parts that need the picture store share it: the last one that is turned off turns the store off.

## Several designs at once (ADR-120)

- "Kiểm thiết kế" (off by default, `LISTING_GUARD_WORKSPACE_DESIGN_CHECK_ENABLED`) takes up to twenty pictures in one go, each with its own name and printed text. They are sent one after another; what was refused shows the reason and can be sent again. The name of a file is no longer part of the request. [ADR-120](../adr/ADR-120-several-designs-at-once.md)
- The list has counts and a filter for each level and "Chưa kiểm xong", and a result page goes to the design before and after it. The internal app API gains `batchMax`, `newest`, `cut`, `filters` and `unfinished`; no migration, `/api/v1` is unchanged.

## Designs that were taken down (ADR-119)

- Off by default (`LISTING_GUARD_WORKSPACE_TAKEDOWNS_ENABLED`, needs the pictures): a lead or an owner records that a marketplace took a listing or a design down (reason, day, marketplace, note). The same picture of the client is then "Cần sửa ngay" and blocks the export; one that looks like it, also mirrored, is "Nên xem" and blocks nothing. `LISTING_GUARD_WORKSPACE_TAKEDOWNS_NEAR_DISTANCE` is how alike (8 of 64 bits). Additive migration V113. [Guide](../taken-down-designs.md), [ADR-119](../adr/ADR-119-designs-that-were-taken-down.md)
- The internal app API gains `takedowns` and `takenDown` on the pictures of a listing and on a design check, with their routes; `/api/v1` is unchanged.
- In the form for a listing only its designs are ticked to begin with. A listing without a design has nothing ticked and is refused without a choice, so that a shared size chart does not block every listing that uses it. Beside each picture the form says in how many other listings of the company the same file is used (`elsewhere` in the internal app API).

## Gallery of logos (ADR-118)

- Off by default (`LISTING_GUARD_WORKSPACE_LOGO_GALLERY_ENABLED`): the parts of a picture are compared with drawings of registered logos an operator chose. A likeness is "Nên xem" with one question and the USPTO page; it blocks nothing. With an empty gallery the screen says that logos are not checked. Additive migration V112. [Guide](../logo-gallery.md), [ADR-118](../adr/ADR-118-gallery-of-logos.md)
- `hf-convert --logo-candidates=<owners.txt>` lists the live marks with a drawing of those owners. The one-shot job `logo-gallery` fills the gallery from a folder, or with `--live` from the USPTO (at most 200 a run; what the USPTO answers is unverified).
- The AI sidecar returns image vectors (`/internal/look?vectors=true`, `/internal/logo`) and has the setting `AI_SIDECAR_LOGO_GRID`; build it at the same commit. The internal app API gains `logoNote` and `link`; `/api/v1` is unchanged.

## Characters in pictures, and thresholds of the operator (ADR-117)

- The list of what is looked for in pictures (off by default, `LISTING_GUARD_WORKSPACE_DESIGN_OBJECTS_ENABLED`) is `design-objects-2026-12b`: the thirteen objects and thirty characters, each with one question. At most the three best characters of a picture are shown. Every picture is looked at again once; the answers given before stay. The AI sidecar must be built at the same commit.
- `LISTING_GUARD_WORKSPACE_PICTURE_THRESHOLDS` names a file of the operator with the scores from which something is reported. A new threshold needs no new look and loses no answer. Compose mounts the git-ignored folder `operator/`. No migration, no change to `/api/v1`. [ADR-117](../adr/ADR-117-picture-list-with-characters-and-operator-thresholds.md)

## Setting the trademark check up on a server (ADR-116)

- `scripts/vps/trademark-setup.sh` (status, words, catalog, noise, pictures, takedowns, logos, check): sets the trademark check up one pasted line at a time, asks before it changes `.env`, and puts the old file back when the API does not start. It prints no value of `.env`. [Server guide, section 9](../deploy-vps.md#9-catalog-trademark)
- `lg-update.sh` builds and starts the AI sidecar at the same commit when `.env` has it on. A sidecar that fails is reported; the API stays on the new version. Install the script again: `install -m 700 scripts/vps/lg-update.sh ~/lg-update.sh`.
- `scripts/vps/measure-designs.sh` measures the design check on a folder of real designs on the server and prints totals only. No migration, no API change. [ADR-116](../adr/ADR-116-server-setup-of-the-trademark-check.md)

## Well-known names (ADR-115)

- With the noise reduction on (off by default) the trademark check serves `trademark-risk-2026-12f`: the rule `famous_name` finds characters, US teams, event terms, brands and real persons of the scanner's own lists. It needs no catalog, so a check is answered (incomplete) where it was refused before. A finding names no registration and has no serial number. `LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_RULESET` goes back to `12e`. No migration; `/api/v1` has no new field, `ruleId` may be `famous_name`. [ADR-115](../adr/ADR-115-well-known-names.md), [measurements](../eval/famous-names-2026-12-22.md)

## Long marks and printed text (ADR-114)

- With the noise reduction on (off by default) the trademark check serves `trademark-risk-2026-12e` instead of `12c`: catalog marks of four to eight words match exactly, and one ordinary English word printed on a design or read on a picture is "Nên xem" with the reason instead of "Cần sửa ngay". `LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_RULESET` goes back to `12c`. The workspace is audited again once. [ADR-114](../adr/ADR-114-long-marks-and-printed-text.md), [measurements](../eval/long-marks-and-printed-text-2026-12-22.md)
- `LISTING_GUARD_WORKSPACE_IMAGE_TEXT_COLUMNS` (off): two clear columns of text on a picture are read one after the other.
- Corrected: the documents named `12b` as the version the flag serves; it was `12c`. No migration, no change to `/api/v1`.

## USPTO status of the marks findings name (ADR-113)

- The job `tsdr-status` also picks the marks of the current findings of listings that are not deleted and of design checks. Its report counts `listings`, `designs` and `checkFindings` in place of `matches`.
- Off by default (`LISTING_GUARD_TSDR_RECHECK_ENABLED`): the button "Kiểm tra trạng thái USPTO" on a trademark finding, answered by a worker of the API. Additive migration V110. The internal app API gains three paths and `uspto` on a finding; `/api/v1` is unchanged. Nothing has talked to the real TSDR. [ADR-113](../adr/ADR-113-uspto-status-of-the-marks-findings-name.md)
- `tsdr-status --check` tests a new key with one call and stores nothing. The job and the worker store "not found" only when the same run proved the key, because a key of another USPTO service is reported to get `404` for everything; otherwise the run ends `REFUSED`. An answer about another serial number is not used.
- Beside a finding the app also shows the owner and the goods the USPTO names (additive migration V111). The report of the job lists the marks that `changed` since the last report.
- An answer a person asked for does not count for the intervals of the job, so the job still asks about that mark.
- Fixed: the trademark screen failed with an alert made from a catalog version (it read a column that V16 dropped).

## Sponsored Brands and Display bulksheets (ADR-102)

- Off by default (`LISTING_GUARD_ADS_SB_ENABLED`, `LISTING_GUARD_ADS_SD_ENABLED`): each ad batch now has one ad product with its own template, aliases, labels, entity index and limits. Additive migration V99. The internal app API gains `product`; `/api/v1` is unchanged. Layouts are built from synthetic templates and are unverified. See [ads bulk files](../ads.md).

## Sponsored Products local bulksheets (backend Phase 1, ADR-097)

- Off by default: account-scoped SP plans, template alias maps, identity-only console-download index, configurable naming/marketplace limits, existing listing and keyword gates, XLSX export for manual upload, and result error attachment. `ads-export` is ADMIN only by default. No Ads API or performance import.
- Additive migration V93 is merged history and is not edited by the follow-up review. The referenced processing-report branch was absent at verification. No UI screen; the internal app API contract/types are refreshed.
- Current `/api/v1` contract and input schema are unchanged by this feature. Compatibility verification against v0.10.0 passed with zero breaking changes. The additive/non-breaking lines below describe the accumulated release delta, including earlier main changes.

- Follow-up [requirement review](../implementation/ads-sp-review.md): fix keyword transaction/refusal handling, repeated-phrase mapping and fuzzy-budget chunking; reject inconsistent index IDs and invalid template values; support informational name columns and unambiguous ID/code-only result layouts; keep incomplete listings blocked and complete VI/EN findings.

<details>
<summary>Compatibility report against v0.10.0</summary>

Current contract compared with the baseline of release `v0.10.0` (ADR-022).

## `docs/api/openapi.json`

### Breaking (0)

None.

### Additive (30)

- `operation-added` at `GET /api/v1/data-versions`
- `operation-added` at `GET /api/v1/marks/lookup`
- `operation-added` at `POST /api/v1/listing-reviews`
- `operation-added` at `POST /api/v1/marks/screen`
- `operation-added` at `POST /api/v1/phrase-screenings`
- `operation-added` at `POST /api/v1/phrase-screenings/short`
- `response-property-added` at `schema Capabilities.phraseScreening`
- `response-property-added` at `schema ImageView.aiDisclosure`
- `response-property-added` at `schema ImageView.aiProvenance`
- `response-property-added` at `schema ImageView.containsAiPerson`
- `response-property-added` at `schema RiskAdjustmentView.distinctiveness`
- `response-property-added` at `schema RiskAdjustmentView.judgeEvidence`
- `response-property-added` at `schema TrademarkCheckFindingView.floorReason`
- `response-enum-value-added` at `schema TrademarkCheckFindingView.matchType enum PLURAL`
- `response-enum-value-added` at `schema TrademarkCheckFindingView.matchType enum SOUND_ALIKE`
- `response-enum-value-added` at `schema TrademarkCheckFindingView.matchType enum WORD_ORDER_VARIANT`
- `response-property-added` at `schema TrademarkCheckFindingView.ownerCountSameMark`
- `response-property-added` at `schema TrademarkCheckFindingView.proposedRiskLevel`
- `response-property-added` at `schema TrademarkCheckFindingView.reasons`
- `response-property-added` at `schema TrademarkCheckFindingView.riskScore`
- `response-property-added` at `schema TrademarkCheckResult.dataVersions`
- `response-enum-value-added` at `schema TrademarkFindingView.matchType enum PLURAL`
- `response-enum-value-added` at `schema TrademarkFindingView.matchType enum SOUND_ALIKE`
- `response-enum-value-added` at `schema TrademarkFindingView.matchType enum WORD_ORDER_VARIANT`
- `response-property-added` at `schema TrademarkWatchlistEntry.matchType`
- `response-property-added` at `schema TrademarkWatchlistEntry.safeContexts`
- `request-optional-property-added` at `schema TrademarkWatchlistEntryInput.matchType`
- `request-optional-property-added` at `schema TrademarkWatchlistEntryInput.safeContextReason`
- `request-optional-property-added` at `schema TrademarkWatchlistEntryInput.safeContexts`
- `response-property-added` at `schema TrademarkWatchlistLimits.maxSafeContexts`

### Other non-breaking (0)

None.

## `docs/api/input-schema.json`

### Breaking (0)

None.

### Additive (3)

- `request-optional-property-added` at `schema ImageCheckImage.containsAiPerson`
- `input-definition-added` at `schema PhraseInput`
- `input-definition-added` at `schema PhraseScreeningRequest`

### Other non-breaking (0)

None.


</details>

## Disclosure of AI-generated people in images (Amazon US, unverified)

- The image reader notes XMP `dc:subject`, `Iptc4xmpExt:DigitalSourceType` and the presence of a C2PA manifest from the raw bytes (no signature check, no pixel is judged).
- The uploader can declare per image whether it shows an AI-generated person (`containsAiPerson` in `POST /api/v1/image-checks`; a toggle on the images screen of an Amazon listing). Migration `V90`.
- Ruleset `amazon-2026-12e` adds `ai_person_tag_missing` (ERROR), `ai_media_check_people` and `ai_person_tag_unexpected` (WARNING). The source is unverified. Images are judged by it
  (`listing-guard.ai-disclosure.ruleset`); the default listing ruleset is unchanged.
- `/api/v1` additive: `ImageView.containsAiPerson`, `aiProvenance`, `aiDisclosure`; metadata `images[].containsAiPerson`. The compatibility report of ADR-022 has no breaking change.

## Baseline measurement for the trademark risk scorer (PHASE-1 step 5)

`scripts/baseline-measure.py` ([docs](../baseline-measurement.md)) measures the current trademark ruleset with noise
reduction OFF (`trademark-risk-2026-11b`) and ON (`trademark-risk-2026-12c`, latest on `main`) against a labelled set,
so step 6 can gate the risk scorer against it. It takes a step-4 labelled TSV and a findings TSV (the scanner's levels
for those rows under both variants) and writes an aggregate-only report (`baseline.md` + `baseline.json`): gate recall,
recall on all REAL_RISK rows, REAL_RISK rows below MEDIUM, the share of HARMLESS listings still HIGH or MEDIUM,
precision of HIGH, warnings per 100 listings, and the level distribution. The gate set is defined by this step —
watchlist findings plus `KNOWN_BRAND` / `CLAIMED` strata (famous brands and known enforced marks) — because step 4
defined strata but no gate set; Tran confirms it when the real baseline is measured. The report records the SHA-256 of
both inputs and the ruleset/catalog version of each variant, and accepts the locked split's `split-manifest.json`.
Step 6 reuses the same script with `--mode shadow` to compare the scorer's proposed levels against the levels shown
today. A synthetic example is committed under `eval/listing/trademark/baseline-synthetic/` (25 rows from `fp1.tsv`,
findings produced by the real scanner in `BaselineSyntheticFindingsTest`): gate recall 10/10 both variants, real
recall 12/12 both, HARMLESS still HIGH/MEDIUM 13/13 → 8/13, precision of HIGH 0.4348 → 0.7692, warnings per 100
100.00 → 80.00 — synthetic numbers, marked as such; the real numbers are pending a real labelled file and a real
catalog run. No migration, no new ruleset, no `analysisVersion` change.

## Trademark risk scorer and enriched catalog (PHASE-1 step 2, ADR-092)

Docs only, no code, no migration. [ADR-092](../adr/ADR-092-trademark-risk-scorer-and-enriched-catalog.md)
(Proposed) decides the risk scorer for PHASE-1: a weighted 0–100 score from per-mark
distinctiveness features (live serial count, owner count, dictionary word, word frequency,
disclaimed word, supplemental register, design vs word mark, owner-based tier per ADR-046/054),
use-in-listing features (field, title-start position, all caps, single word vs phrase,
"inspired by / style / dupe" patterns, FP-1b safe contexts), Nice-class overlap with the
listing's product type, and REGISTERED vs PENDING status. Per-mark features are computed
offline in the converter; listing features at scan time; the scorer runs at scan time.
Thresholds live in a new ruleset version `trademark-risk-2026-12d` (a copy of 12c, not
shipped by default; v0 only lowers, never raises, with initial bands ≥70 HIGH, 40–69 MEDIUM,
10–39 LOW, <10 INFO, to be calibrated in steps 4–5). Shadow mode (flag off by default)
stores score, proposed level and top 3 reasons in evidence while the level stays unchanged;
the scorer version (`risk-scorer-0`) enters the fingerprint only when the flag is on.
Release gate for leaving shadow: 100% recall on the gate set, at least 50% fewer HARMLESS
listings at HIGH/MEDIUM than baseline on the locked test split, and no REAL_RISK row below
MEDIUM. Hard rules stay: watchlist stays HIGH, brand/`shop_name` never lowered, gate cases
stay caught. Step 3 will build the data bundle (`tm_text_stats`, `tm_disclaimer`, `tm_owner`,
`tm_goods`, `tm_mark` extra columns) and must first verify statement type codes, drawing
codes and the register source from the dataset lookups — none of those values are claimed
in the ADR.

## Proprietary license and per-customer deployment (LIC-1, ADR-091)

- **License:** `LICENSE` is now proprietary ("All rights reserved"); releases before this change keep the MIT License for those
  releases. POMs, `web/package.json`, the Dockerfiles and the image labels say so. `CONTRIBUTING.md` is an internal convention that assigns
  rights in a contribution to the owner. `THIRD-PARTY-NOTICES.md` lists the licenses of the Maven, npm and Python dependencies, models,
  fonts and data, with the copyleft items to watch.
- **Distribution:** no public image or SDK. A `vX.Y.Z` tag builds and scans the image (amd64) and builds the SDK jars as artifacts; pushing to
  `ghcr.io` or GitHub Packages is a manual run, allowed only on a private repository. A customer installation builds its own image
  with `scripts/vps/lg-update.sh`.
- **CI:** `push` only on `main`, `workflow_dispatch`, cancelled superseded runs, `paths-ignore` for docs that no test reads; CodeQL runs only
  on a public repository or by hand. Every check of `ci.yml` is kept.
- **Docs:** [HappyC deployment pack](../deploy-happyc.md) and [`.env.happyc.example`](../../.env.happyc.example); the README is rewritten in
  Vietnamese and the former English README is [docs/product-reference.md](../product-reference.md).
- No migration, no change to `/api/v1`, rulesets or `analysisVersion`. Test fixtures that named a customer now use a synthetic name.
## Fewer trademark false positives, measured (FP-1, ADR-088)

A labelled synthetic eval set (`eval/listing/trademark/fp1.tsv`, 28 cases) measures precision/recall before and after. A catalog
finding that exactly matches one common word naming the product type / Nice class of the listing now drops to MEDIUM ("Nên xem")
with an explanation, in the new pack `trademark-risk-2026-12c` (not the default; 11b stays shipped, 12b stays the noise variant).
It never drops when the word is on the watchlist, the match is a multi-word label, or the label is in the right class but the word
is not common. Real-risk recall is unchanged at 12/13; harmless cases still at HIGH fall from 10/15 to 3/15 (the three left are
deliberate guardrails: watchlist, brand field, a match outside its safe phrase).

A watchlist entry can name safe-context phrases it does not apply inside, with a match type (`WORD_BOUNDARY` by default, `SUBSTRING`
only when chosen). The checker skips a match lying inside one. Migration V85 (additive) stores them plus a history of who changed
them, when and the required reason; a change without a reason is refused. The matcher version moves to `watchlist-2`, so the
fingerprint and `analysisVersion` change once for watchlist users. SDK models, the OpenAPI spec and `docs/watchlist.md` follow.

`GET /app-api/false-positives` counts "báo nhầm" verdicts of the last 30 days (configurable) by watchlist entry, by rule and by
catalog label, for the "Cần chỉnh" tab of UX-3. Only a LEAD or an ADMIN reads it. It only counts: no rule, list or finding is
changed, and nothing is ever auto-disabled. New settings: `listing-guard.trademark.watchlist.max-safe-contexts` (20),
`listing-guard.trademark.false-positives.window-days` (30) and `.threshold` (3, strictly more than this marks a row as needing
adjustment).

## Light or dark follows the system (THEME-1)

The theme picker is gone from the Console sidebar, the manager's report, the sign-in pages and the personal menu of `/app`. Light or
dark follows `prefers-color-scheme` of the device or browser only; both palettes are unchanged and paper is still light. A choice an
earlier version stored in the browser has no effect. `/brand/theme.js` no longer exists. No migration, setting or `/api/v1` change.
Why: little used, and one more choice beside the one the device already has ([ADR-060 appendix](../adr/ADR-060-console-consistency-pass-and-theme-switch.md)).

## Sign-in pages (UX-7)

The Console's sign-in pages are redone. How a person is let in does not change: the e-mail link (15 minutes, one use, 5 per address in
15 minutes), CSRF, the cookies, Cloudflare Access and `LISTING_GUARD_CONSOLE_AUTH_MODE`. No migration, no change to `/api/v1`, the SDK or
the MCP server.

- The card offers only the ways that are on: the e-mail link, the company sign-in through Cloudflare Access, or both. It works without
  JavaScript; the one script of the page counts down before another link and copies an address.
- After a link is asked for: where to look, "send again" after 60 seconds (once the 5 links are used, after the end of the 15 minutes),
  and "Open Gmail" for Gmail addresses.
- A used or expired link offers a new one, with the address filled in when it was typed in the same browser.
- An identity that Cloudflare Access lets through and the Console refuses now reads which address it is, can copy it, and can sign out of
  both sessions. The answer is still 403.
- After signing in a person returns to the page they asked for, when it is a page under `/console` or `/app`; otherwise the first page of
  their role as before.
- A member of more than one project who never chose one is asked which to open, once, after signing in.
- New, optional: `LISTING_GUARD_CONSOLE_ACCESS_PROVIDER` (`google`, the default, or `email` for an Access application that signs in by
  One-time PIN; it changes only the words) and `LISTING_GUARD_CONSOLE_GMAIL_DOMAINS` (domains, besides `gmail.com`, whose mail is read in
  Gmail). Any other value of the first stops the start-up. Both compose files pass the two on.
- The sign-in page shows the server version and, when there is exactly one client with accounts and its name was given by a person, that
  name. Anyone who can open `/login` reads them.
- **Tell the team before the upgrade:** the words and the layout of the sign-in page change, and Access-only installations whose
  application uses One-time PIN should set the provider to `email`, or the button names Google.

## VPS findings from 2026-12-05

- The workspace Console takes owners to the project board or the project list when the board is unavailable.
- Console and internal app API denials log the request ID at WARN for 403 and INFO for 404.
- `admin catalog common-words` dispatches to the SHA-256 checked loader and reports when the list already exists.
- Flyway V81 adds client display names, with the slug as the default. Use `admin client display-name <slug> "<name>"` to update the label in the Console footer and the app project picker.
- Flyway V82 adds optional account display names. The Console footer shows the account name or email above the client name.

## React shell for the role-based app (ADR-083, FE-0)

- `/app` provides the new shell and waiting pages with links to the equivalent Console pages.
  Opt in with `LISTING_GUARD_APP_WEB_ENABLED=true`. See [the frontend guide](../frontend.md)
  for per-screen switches and Cloudflare Access paths.
- The internal `/app-api/nav` and `/app-api/messages` share the Console session. The build
  checks the internal OpenAPI artifact, generated types and gzip budgets. No database migration.

## Listing Quick Check backend (QC-1a, ADR-087)

- `/app/check` now has server contracts for context, synthetic sample rows, scan, verified fix preview/apply, fix-all-certain, clean/held CSV/TSV export and ADR-034 false-positive feedback. The tab uses the same bounded row parser and bulk checking service as `/console/bulk`.
- Deterministic packs decide row levels. Results are client/account/session scoped in memory for up to 59 minutes; V84 stores only daily client-level counts. Undo is performed in the browser by rescanning the original text. Rewrite suggestions are available only when ADR-037 and an eligible provider are enabled.
- The Compose defaults keep `LISTING_GUARD_APP_TRADEMARK_ENABLED` and `LISTING_GUARD_APP_QUICK_CHECK_ENABLED` off. See the [frontend API guide](../frontend.md) and [ADR-087](../adr/ADR-087-quick-check-listing.md).

## App frame: the menu by role, "Listing Guard" and `/app-api/me` (ADR-080, UI-1)

- New, **off by default**: `LISTING_GUARD_APP_NAV_ENABLED` (`listing-guard.app.nav.enabled`). It needs the Console, the workspace, the projects and `LISTING_GUARD_CONSOLE_MODE=workspace`; without them it
  does nothing and the start-up log says so. No migration, no change to `/api/v1`, OpenAPI, the SDK, the MCP server, the rules, permissions, data or jobs. Off, every page is what it was.
- With it on: the menu is "My work", "Listings", "Export" for a seller; a lead adds "Review", "Project status" and "Settings"; a reviewer has "Review" and "Listings"; an OWNER "Project status" and
  "Settings"; an ADMIN "Administration". The folded "More" list is gone; every earlier address still opens. The tools of a pasted Sheet are in no menu.
- Tab titles name "Listing Guard", and the sentences of the sign-in page and the menu that said "console" do too. The e-mails still say "Console".
- New internal endpoint `GET /app-api/me` ([docs](../app-api/me.md)) on the Console's session. `/app-api/**` is refused without a session, whatever the flag. **Behind Cloudflare Access**, which guards
  `/console/*` only, the path is protected by the application's session alone.
- **Tell the team before turning it on:** members lose the menu entries for the quick check, the keyword screening, the print readiness, the background audit and, with the pilot off, the watchlist,
  statistics, report and API keys; a lead loses the entry for the project's watchlist; an OWNER loses the entries for the review queue, the list and the export. The pages still open by address.

## Console UI consolidation before the pilot (ADR-075)

Workspace Console mode only; the classic Console renders as before. No migration, no change to `/api/v1`, the SDK, the MCP server, the rules or `analysisVersion`.

- **The menu follows the role** (with the projects on): a seller sees "Việc cần làm", "Kho" and "Thay đổi chưa xuất"; a reviewer the review queue with the number of sets that wait, and "Kho"; a lead and an OWNER the boards,
  both queues, "Kho", the changes and the rule profile (an OWNER also the project settings). Every other page the person may open is under "Thêm".
- **Where the Console opens** (with the work queue on): an OWNER and a lead now open on the boards (before: the home page), a reviewer on the review queue, a seller on their work. "Trang chủ" can be chosen at the bottom of the work queue.
- **Quick search, Ctrl/Cmd+K:** pages of the person's menu, a few commands, and listings by SKU or title within the projects they may see.
- A browser that opens a Console address it cannot be shown (404, 403, a hidden Sheet tool) reads an HTML page with "Thử lại" instead of JSON; the status and every non-browser answer are unchanged.
- Fixed: the workspace menu held links inside a link when the projects were on. A printed family page leaves out buttons, tabs and filters. Some Vietnamese words of the workspace that still said `HIGH`, `owner` or `error`.
- **Tell the team before the upgrade:** the menu and the first page change for people with a project role.

## Portfolio and project dashboards (ADR-074)

- New, off by default: `LISTING_GUARD_WORKSPACE_DASHBOARDS_ENABLED` (needs the work queue and what it needs). "Bảng điều hành" for an OWNER, a board for each project for its lead, and a manager report that prints on A4 (`/console/workspace/dashboard`).
- Migration **V71** (additive): five `workspace_dashboard_*` tables and two nullable columns of the export log. The counts are made again after each change and, from the data, at the start and every 15 minutes; on 100,000 listings a full count takes 4.7-7 s in the background.
- With the flag on, the list takes `check=BLOCKED`, the project settings have "show figures per person" (on), `workspace export` writes `dashboard-history.json` and `workspace purge` removes the new tables.
- **Before turning it on:** history that only the dashboards keep (when a new risk or a group of work was resolved, how many sets an export held) starts then.
- A banner with the `hidden` attribute could still show, because its class sets `display`; fixed for the boards' banner.

## Workspace switches reach the containers

- Both Compose files now pass every switch of a part of the workspace (projects, rule profiles, listing page, families, variations, template requirements, review e-mails, queue, dashboards) with the application's default (off). Before, writing them in `.env` changed nothing.
- `deploy/env.pilot.example` and `deploy/env.demo-local.example` turn the parts on (review e-mails stay off); **compare your `.env` before copying them over an existing deployment**. The admin job gets the workspace, projects and multipart settings.

## Risk-ordered work queue, impact preview and verified bulk fixes (ADR-073)

Behind `listing-guard.workspace.queue.enabled` (`LISTING_GUARD_WORKSPACE_QUEUE_ENABLED`, default false; needs the workspace, the Console, projects, the background audit, the listing page, families and
`families.variations`). Flag off: no bean, every new route answers 404, no page gains a link or a button, and what V70 adds stays empty (`QueueDisabledIntegrationTest`). No change to `/api/v1`, the SDK, the
MCP server, the rules or `analysisVersion`; nothing is sent outside and nothing is written to a marketplace.

- **Work queue** `/console/workspace/queue`: the work of a project grouped **by cause** (a trademark mark, a rule at ERROR or WARNING, comments and sets sent back, sets waiting for review, changes not approved,
  approved rows not exported), ordered by a stated score (level × how exposed the listings are, plus age and size), with "why it is here". A seller starts with their own work, a lead can give sets to a person, a
  reviewer sees the review's work. In the workspace console a seller lands on it (can be changed) and the menu shows the count of their open groups.
- **Impact before a change**: of a group, of a bulk fix, of a new mark on a project's watchlist, of a new level of a rule. Nothing is written by any of them.
- **Bulk fix** in three steps (choose, preview cell by cell with the new text tested, apply): replace or remove a phrase, fill an empty required column, or apply a rule's verified suggestion. One transaction per
  set, rows changed by someone else are skipped, permission is asked per set, the review states of ADR-072 follow. The whole run can be undone for 24 hours; rows changed since are left and listed.
- **Evidence** of a finding in a drawer (rule, source, level and why, the trademark record and watchlist entry, the template's requirement, the false positive rate and latest verdicts).
- **Feedback was used**: a change of level of a rule keeps how many "false positive" verdicts it had; the queue lists those changes.
- A row whose test found nothing but could not run every check is **not** called clean.
- **Migration V70** (additive): `first_seen_at` on findings, `false_positives` on rule level events, the bulk run tables, `bulk_run_id` on listing history and family saves, the family save kinds `BULK` and
  `UNDO`, the start page preference, two indexes. `workspace export` and `workspace purge` handle the new tables.
- **Known limits**: applying runs inside the request (2,000 rows took 53 s on the measuring machine); a preview is kept in memory of one instance; see ADR-073.
- `scripts/seed-perf-data.sh --queue` makes the queue's data and `scripts/measure-console-pages.sh` measures the queue.

## Local baseline on Windows with Docker Desktop

Documentation and one measuring script only; no application code and no test changes.

- [Running the tests](../testing.md#máy-windows--docker-desktop) has a new section for Windows with Docker Desktop: the full build and its baseline, the browser tests, running the application, measuring the pages and what is particular to Windows.
- [Deploy readiness](../deploy-readiness.md#windows--docker-desktop-số-đo-ngày-2026-11-30) has the page timings of 2026-11-30 on 100,000 listings. Every page with a time budget is within it; the family page of 65 children (433 KB) and the seller accounts page (157 KB) are above the 150 KB of HTML.
- `scripts/measure-console-pages.sh` also measures the "Template requirements" tab (row `workspace-template-requirements`).
- Found and **not fixed** here: `.xlsx`/`.xlsm` files above 1 MiB cannot be read when the application runs on Windows; the export from the family page does not start the download (the page does not load `family-export.js`); `scripts/demo-local.ps1` does not run on Windows PowerShell 5.1, `docker-compose.yml` does not pass six workspace flags, and `admin demo seed` does not finish.
- The two classic-Console golden tests that failed from the week of 2026-11-30 are fixed in PR #173.

## Template requirements: required columns and valid values from the account's template (ADR-071)

V68, behind `listing-guard.workspace.template-requirements.enabled` (`LISTING_GUARD_WORKSPACE_TEMPLATE_REQUIREMENTS_ENABLED`, default false; needs the workspace, and the Console for the tab). Flag off: no bean, no route, V68 neither read nor written by the application, no mark or choice on a page, the analysis
version and the input hash of an audit are the old formulas, and the HTML of the pages that exist is the same (`TemplateRequirementsDisabledIntegrationTest`). Not verified with a real Amazon template: every fixture is synthetic.

- **Reads the account's own template file** (`workspace-sheets`, `TemplateRequirements`; no macro, no formula, the existing limits): the definition sheet (default `Data Definitions`; a header row with a field-name column and a requirement column, by configurable titles), tied to the template's columns by the
  field-name row and then the label rows (**equal names only**, nothing similar is guessed), the level words normalized to `REQUIRED`, `CONDITIONAL`, `RECOMMENDED`, `OPTIONAL`, `UNKNOWN` with the original word kept; the lists of valid values from the data validations and, for columns they do not cover, a `Valid Values` sheet in
  either layout. A coverage report says how many columns have a level, how many do not tie, how many are unclear, how many have a list, and which lists could not be read.
- **Stored once per template version** (`workspace_template_requirement_set`, `_requirement`, `_requirement_event`), when a template is uploaded or on request (button **Đọc lại từ file**, or `workspace template requirements --client=… [--template=…] --refresh` for templates uploaded before). **`workspace template requirements --file=<template>`**
  prints the coverage and the table of columns of a file on the person's own computer, with no database and no network, to check the real template before anything is turned on.
- **Marks by hand** (who manages the account's templates: an ADMIN, or a LEAD or OWNER with the projects on): the level and "also applies to the parent row" of a column, **always with a reason**, with a history; the only way for a template with no definition sheet; kept for the columns that are still there when a new
  version comes, and listed to be confirmed.
- **Three rules of a new pack `template-requirements`** (not in any ruleset: the rule files, their hashes and the `analysisVersion` of `/checks` do not change): `template_required_missing` (ERROR by default: a required column empty in a child or in a listing of its own; **a parent row is not checked** unless the column is marked
  "applies to parent"), `template_invalid_value` (ERROR: a value outside the column's list; the export uses the same comparison) and `template_conditional_review` (OFF by default, at most a Warning: "conditionally required: check again", with the original word). New kind `TEMPLATE` in `RuleDefaults` (the source is the account's own
  template, taken as verified; addendum to ADR-067 §3). A project sets the levels in its rule profile like any rule. `required_fields` and `template_required_missing` on the same cell are one entry on the page and one count at the gate; nothing stored is changed.
- **Every path**: the version of the template's requirements is part of the analysis version, so a new template version or a mark audits again exactly the listings of that template (a run is queued with their ids and the notice says how many); the gate trusts an audit only if it applied the version in force; the input hash
  now holds the columns the requirements look at (a column with no standard field was not in it); the test of unsaved text, the gate and the export give what the audit gives (`TemplateRequirementsIntegrationTest`).
- **Console**: the tab "Yêu cầu của template" of an Amazon template (coverage bar, columns with level, source and valid values, filter, one drawer to mark with a reason, read-again dialog, marks to confirm, history; every state: never read, cannot be read with a retry, no file, no definition sheet, partial, complete); on the family grid and the
  listing page: a `*` on the header of a required column with its source, the empty required cell or the value outside the list marked as an error, the list of valid values as a choice that still takes a pasted value and says at once when it is not in the list, the group "Template" of the findings panel and the gate ("Thiếu item_type_keyword ở 12
  child"), and the filter "only rows that miss a required column". New component `coverageBar` with its entry in `/console/_components`.
- **Also in this change**: `SheetValidations` keeps the order of the file; `workspace purge` and `workspace export` handle the three tables (`template-requirements.json`: levels, words, marks with reasons, the number of values of each list, the history; no listing text).
- **Not changed**: `/api/v1`, the SDK, MCP, the rulesets and every `analysisVersion` of `/checks`. No new dependency. Nothing of the text of a listing goes to a service outside, and no marketplace API is called.
- Not done: anything verified against a real Amazon template (sheet and title names, the words of the levels, the layout of `Valid Values`, whether the parent needs a column of the child), requirements of Etsy templates and Amazon Custom, marks by hand of the valid values. To turn on for the HappyC pilot: first run
  `workspace template requirements --file=<real template>` on the real files ([pilot checklist 5e](../pilot-setup-checklist.md), [workspace guide](../workspace.md#20-yêu-cầu-của-template-adr-071)).

## Family SKU patterns, added variations, family export and unexported changes (ADR-070)

V67, behind `listing-guard.workspace.families.variations.enabled` (`LISTING_GUARD_WORKSPACE_FAMILIES_VARIATIONS_ENABLED`, default false; needs the workspace, the Console, the listing page, the families and the projects). Flag off: no bean, every new route is a 404,
no mark or button on a page, no new mode on the clone page, V67 neither read nor written, and the HTML of the pages that exist is the same byte for byte (`VariationsDisabledIntegrationTest`).

- **SKU patterns per project** (`/console/projects/{id}/sku-patterns`, settings `sku.parent-pattern` and `sku.child-pattern`): tokens `{BRAND}` `{YYYY}` `{YY}` `{MM}` `{SEQ:n}` `{PARENT}` `{CHILD:n}` and fixed text; chips that insert a token, every
  problem of a pattern shown under its field at once, the next three SKUs, and a drawer that explains each token. The number of the set comes from a counter per project, brand and month taken under a row lock in the transaction that writes the
  set, so two people never get the same one (tested with parallel transactions against the database); a SKU the account already has is skipped; a SKU typed by hand is always allowed and a SKU from a file that does not fit the pattern is only an information on the page of the set.
  Used by a new set whose SKU was left empty, by the clone page (new mode "project patterns", the default when the project has them) and by adding children.
- **Add children to a set that exists** (drawer of three steps; nothing is written before "Create N children"): the child to copy; the column and one pasted value on each line, with the counts of usable, existing, repeated and empty lines; a preview grid with the SKU from the pattern,
  the value, the title from a template of columns and the test of unsaved text of each child. The write is one transaction under the lock of the account and one family save (kind `ADD`); a ready family goes back to a draft; a family that was posted keeps its status
  and shows the new children as **New** until the next export. **Stop a child** marks it (`discontinued_at`); nothing is deleted.
- **Export of whole sets by scope**: the whole set, only the new or changed children (the hash of the last export, ADR-064), or only the children with an error or a warning or edited since their export; with or without the parent row; stopped children as a row of the
  operation "delete" and a value for the operation column (new standard field `operation`, **unverified with a real template**). Only the rows that go pass the gate; the rows held back are listed apart with the reason and a link; after the export exactly those rows
  get the new `exported_hash`. A dialog with a radio and the number of rows for each scope, the rows grouped by set with why, a toast with the number of rows and a link to download the file again (kept in memory for a few minutes, for the person who made it only).
- **Changes not exported yet** (`/console/workspace/changes`, menu entry and the line "3 children not exported yet" on the page of a set): one row for each set with new, changed and stopped children, its status, last export and person responsible; open a row for what each child
  changed since the exported version (found in the history by its hash; "no version from the export" when the history no longer holds it); choose sets of one account and export only what changed.
- **Customize by set**: the customize row of each child, "apply this row to the whole set / to the children chosen" with a confirmation, and the export of those rows by the same scopes.
- **`workspace roundtrip --simulate-changed=… [--simulate-stopped=…] [--simulate-no-parent] [--simulate-update=…] [--simulate-delete=…]`** makes the file such an export would make from the user's own template.
- **Also in this change**: `DraftChecker.checkNew` (the test of listings that do not exist yet), `ListingEditor.childOf` and `insertChildren`, `WorkspaceListings.marks`, `stop`, `exportRow` and `pasts`, `WorkspaceExports.Request.family`, `workspace purge` and `workspace export` for the counter and the marks.
- **Not changed**: `/api/v1`, the SDK, MCP, the rulesets and every `analysisVersion`. No new dependency. Nothing of the text of a listing goes to a service outside, and no marketplace API is called.
- Not done: approval and comments by set (P-2), anything verified against a real Amazon template, an exported-hash for customize rows. To turn on for the HappyC pilot: `LISTING_GUARD_WORKSPACE_FAMILIES_VARIATIONS_ENABLED=true` next to the families and projects, then set the
  SKU pattern of each project ([pilot checklist 5d](../pilot-setup-checklist.md), [workspace guide](../workspace.md#19-mẫu-sku-thêm-child-xuất-theo-bộ-và-thay-đổi-chưa-xuất-adr-070)).

## Amazon product families (ADR-069)

V66, behind `listing-guard.workspace.families.enabled` (`LISTING_GUARD_WORKSPACE_FAMILIES_ENABLED`, default false; needs the workspace, the Console and the unified listing page of ADR-068). An Amazon **family** is a parent and the listings that name its SKU as
`parent_sku`; there is no table of families: the status and the person responsible of the family are the parent row's (one source of truth) and a change of either is written to every member in one transaction. A parent without children, a lone Amazon
listing and every Etsy listing are families of one and keep the listing page. Children whose parent is missing are shown as one family, told "parent missing", and can still be edited.

- **List by family** (the default, remembered per person, switch "By family / By listing"): a row for each family with the parent, the number of children, the status of the family, the worst check state with the number of listings in each, the person
  responsible and the last change; a child opens under its family with htmx; a search or a filter that matches a child returns its family. Two statements whatever the number of children.
- **Page of a family** `/console/workspace/families/{id}`: a grid with a row for the parent and each child; columns are the assigned fields (title, bullets, keywords, description, price, quantity), the variation attributes and the columns a person adds (remembered per
  person and template). A column every child agrees on is "Common" and is edited at its head; a cell can be copied to the whole family; a column can be filled from a template such as `{base} - {color}`. Each of the three shows what it would change before it changes
  anything. Cells with findings are marked with a word, a shape and a border (not colour alone); the findings are summarised by rule and filter the rows; "Test" checks the changed rows without writing.
- **Save the family**: one transaction under the lock of the account; a listing that does not change is not written; each listing that changes goes through `ListingEditor` (version, history with the id of the save, background audit); two people saving the same
  family get a 409 that lists every colliding cell and nothing is written; a family that was ready goes back to a draft as a whole. History of the family: the saves, and per child and per cell what each changed.
- **Gate of the family**: ready to export only when every listing passes the gate of ADR-062/067 (or a valid reason of someone who may open it); the screen names the held-back listings; the family moves as a whole or not at all. A listing of a family is never made ready
  alone. The person responsible of the whole family is changed in one step.
- **Addresses**: the old address of a parent or a child (detail, edit, notices, search) goes to the page of the family at that row. "Clone the family" opens the new family.
- **Also in this change**: `DraftChecker.MAX_LISTINGS` 65 to 66 (a parent and 65 children); `ListingStatusService.verdictsRead` (the gate of many listings whose audits are already read); `AuditStore.findingsOf`; `scripts/seed-perf-data.sh` seeds a family of a parent and
  65 children and `scripts/measure-console-pages.sh` measures the list by family and its page.
- **Not changed**: `/api/v1`, the SDK, MCP, the rulesets and every `analysisVersion` of `/checks`. **Flag off: the Console is the same** (`FamiliesDisabledIntegrationTest`, the workspace suite, and the HTML of the list, the detail page and the editor compared byte by byte with `origin/main`).
- Not done: adding children to a published family and SKU templates (F-2), approval and comments by family (P-2), exporting only the children that changed (the export screen lists every listing of the family; `exported_hash` stays per listing). Not tried with a seller or a real Amazon file.
- To turn on for the HappyC pilot: `LISTING_GUARD_WORKSPACE_FAMILIES_ENABLED=true` next to the listing page. See the [workspace guide](../workspace.md#18-bộ-sản-phẩm-amazon-adr-069).

## Unified listing page, test of unsaved text and feedback on workspace findings (ADR-068)

V65, behind `listing-guard.workspace.listing-page.enabled` (`LISTING_GUARD_WORKSPACE_LISTING_PAGE_ENABLED`, default false; needs the workspace and the console, and the audit for the findings). One page, `/console/workspace/listings/{id}`, reads **and edits** an
Etsy listing and an Amazon listing without a parent (an Amazon parent or child keeps the detail and edit pages until the set page of F-1): the form by template column with counters and the findings under each field, the gate and the findings in a sticky column,
the Etsy options and "copy each item", the Amazon export link, previous/next in the list that was opened (filter and order kept in the link), and the old `…/edit` address redirects. It saves through `ListingEditor` (account lock, optimistic version, a 409 with the
differences and what was typed kept). Permissions come from `ProjectAccess`: edit at once with `EDIT`, read only otherwise (with "clone for me" for a seller who may import), a reviewer reads, a project that is off is read only, outside the project is a 404.

- **Test of unsaved text** (`DraftChecker`, a service for one or up to 65 listings): the same path as the background audit with the project's rule levels, allowlist, watchlist (the client's and the project's) and the clone comparison, **writing nothing** (no check result, audit,
  history, event or quota), not asking the LLM judge, limited per person (`…_CHECK_PER_MINUTE`, default 20 a minute, 429 above), answered as "not saved" with no feedback buttons. Button "Test" and a test when a changed field is left (htmx, debounced).
- **Findings panel** (component `findingsPanel`, shared with F-1): by field, with source and effective level (ADR-067 §7), a click scrolls to the words and selects them, and a `clone_leftover_from_source` finding and a `*_conflict` finding on the same words are shown once (ADR-039 open question 1; no data changes).
- **Feedback** on a finding of the saved audit (correct / false positive / not useful): `workspace_finding_verdict` (V65), one per person and finding, tied to the audited content, a 404 for another client or project, no listing text, counted in the project's false-positive rate of the page "Hồ sơ rule" (ADR-067 §8, "of which n from the workspace").
  `workspace purge` and `export` handle the table (the export has the verdicts, never the note).
- **Also in this change**: `PostgresTrademarkCatalog.fuzzyCandidates` asks for a plan made for its values (`plan_cache_mode = force_custom_plan`, local to its transaction): after five runs the driver prepares the statement and PostgreSQL could keep a generic plan that scanned the catalog
  (a test of a listing took 3 s at 50,000 marks, 0.15 s now; the background audit had the same cost). The result of the query does not change. `scripts/measure-console-pages.sh` follows the new links of the list and measures an Etsy listing from a list.
- **Not changed**: `/api/v1`, the SDK, MCP, the rulesets and every `analysisVersion` of `/checks`. **Flag off: the Console is the same** (the golden files, the workspace suite, `ListingPageDisabledIntegrationTest`).
- Known and not fixed here: `css/pages/workspace-listing.css` is not linked by the older detail and edit pages (it is by the new one); the `ConsoleClassic*GoldenTest` files held a week that moves with the date and failed on `main` from 2026-11-29; they now compare with the dates masked (`ConsoleClassicGoldenBase.sameWeek`).
- Measured on one machine with 100,000 synthetic listings: the page 39-47 ms p95, 148 ms from a list, 181 ms from the whole unfiltered list (budget 400); at most 15 statements; a test of one listing p50 153 ms, p95 202 ms at 50,000 marks (budget 1 s). See [deploy-readiness](../deploy-readiness.md#trang-listing-hợp-nhất-adr-068).
- To turn on for the HappyC pilot: `LISTING_GUARD_WORKSPACE_LISTING_PAGE_ENABLED=true` (with the projects, the rule profiles and the audit on). See the [workspace guide](../workspace.md#17-trang-listing-hợp-nhất-kiểm-thử-trước-khi-lưu-và-phản-hồi-adr-068) and the [ADR](../adr/ADR-068-unified-workspace-listing-page-and-shared-editing-parts.md).

## Projects, brands and project roles (ADR-066)

V63, behind `listing-guard.workspace.projects.enabled` (default false; needs the workspace). Projects with brands (name and short code for the SKU template of a later change), people with a project
role (`SELLER`, `REVIEWER`, `LEAD`), typed project settings (`export.permission`, `review.self-approve`), the client role `OWNER` (the CCO: every project, what a lead does in each; ADMIN keeps system
configuration and is not by itself a reviewer, editor or exporter of listings), and **one permission service** (`ProjectAccess`) that every list, page, export, audit view and alert asks. A project the person may not see is a
404. The watchlist has a client part and a project part; a scan of a project's listing uses the union, the analysis key holds both, and changing a project's list audits only that project's accounts again. Import
chooses the project first and warns, row by row and without blocking, when the brand column of a file differs from the brand of the account. The Console has a project picker (the `scopeSwitcher` component, kept per person),
pages for Projects, People of a project (with a previewed move of a person's listings and its history) and Brands, a brand field on the accounts page, and a menu that shows only what the person may do. The admin job has
`project import <file.csv> --client=…` and `project list`; `workspace purge` and `export` handle the new tables. The first time the flag is on, a client's seller accounts move into the project "Mặc định" (brands made
of the old text, members become sellers; nobody becomes an owner). **Flag off: the Console is unchanged byte for byte** (the golden files, the whole workspace suite and `ProjectsDisabledIntegrationTest`).
`/api/v1`, the SDK, MCP, the rules and every `analysisVersion` of `/checks` are unchanged. See the [workspace guide](../workspace.md#15-project-brand-và-vai-trò-adr-066), the [ADR](../adr/ADR-066-projects-brands-and-project-roles.md)
(with the permission matrix) and the [setup checklist](../pilot-setup-checklist.md).

- Admin job (new, only with the flag on): `project import <file.csv> --client=<id|name> [--dry-run]`, `project list --client=<id|name>`; `account role <email> OWNER` and `account import` accept `OWNER` only with the flag on.
- The alert e-mail goes to the person responsible for a listing and to the people who run its project (every OWNER and ADMIN, and the leads of that project), never to the lead of another project.
- To turn on for the HappyC pilot: set `LISTING_GUARD_WORKSPACE_PROJECTS_ENABLED=true` and `LISTING_GUARD_WORKSPACE_IMPORT_ROLES=ADMIN,MEMBER`, then follow step 5c of the pilot checklist.
- The ADMIN who wants to edit or export listings with the projects on must be made a member of the project (or an OWNER): this is deliberate (ADR-066 §3).

## Project rule profiles and warning precision (ADR-067)

V64, behind `listing-guard.workspace.rule-profiles.enabled` (`LISTING_GUARD_WORKSPACE_RULE_PROFILES_ENABLED`, default false; needs the workspace and the projects). Each project has a **rule profile**: an effective level
`OFF | INFO | WARNING | ERROR` for every rule of the active rulesets, the internal quality rules (ADR-039) and the clone comparison, a version that moves with each change, an allowlist of catalog trademark marks and a history.
**Default: only a rule that is a requirement of the marketplace (ruleset severity ERROR and a `verified` source) is an ERROR; a rule with a `secondary` or `unverified` source is at most a WARNING; an internal rule is
at most a WARNING and the project may switch it off; the trademark scanner's level is never read from a profile, and a watchlist entry is never skipped.** The background audit stores the effective level (an OFF rule makes no
finding), the analysis key holds the profile version (changing a project's profile audits that project's listings again and no other project's, reason `RULESET`), and the gate holds a listing back as unchecked while its
result applied an older profile version. The listing page says where each finding comes from (marketplace policy with its link and how well it is backed, or an internal rule of the project) and, when the level is not
the ruleset's, the project's level and the reason. New Console page "Hồ sơ rule" (`/console/rule-profile`, a LEAD of the project and an OWNER): table of rules with the occurrences of the last 30 days and the false-positive rate
of the verdicts of ADR-034 (a rule above 20% from at least 10 verdicts is marked "to review"), a reason and a history for every change, the allowlist, and a copy of another project's profile. See the
[workspace guide](../workspace.md#16-hồ-sơ-rule-theo-project-adr-067), the [ADR](../adr/ADR-067-project-rule-profiles-and-warning-precision.md) and the [default per rule](../rulesets.md#default-level-per-project-adr-067).

- **Flag off: nothing changes** (no bean, the page is a 404, no V64 row is written, the analysis key and the stored results are the old ones; `RuleProfilesDisabledIntegrationTest`, the golden files, the whole workspace suite).
- **Turning it on audits every project's listings once** and shows fewer ERRORs than before: an ERROR of the ruleset whose source is not verified (Etsy `tag_count`, `tag_length`) is a WARNING and no longer holds back "ready to export".
- `Level.INFO` is new in the audit (`ck_workspace_listing_finding_level` also allows `info`); `Operation.MANAGE_RULE_PROFILE` is a new column of the permission matrix; `ProjectStore` publishes `ProjectCreated`.
- Contract (ADR-022): no `/api/v1` change, so no additive or breaking line; OpenAPI, SDK, MCP, rulesets and every `analysisVersion` of `/checks` are untouched (`./mvnw -B -pl contract-tools verify`).
- Not done: the checks "duplicate title" and "valid values of the template" are not findings of the audit yet, so they have no level; UX-1 (test before save) is not on `main`; the false-positive rate is the client's, not the project's.
- Not verified: the default ERROR list is read from the rulesets (no one compared each rule with the marketplace page by hand); the 20% and 10 are defaults not measured on real data; the VI/EN words were not read by a native speaker.

## Phrase screening

ADR-055 adds batch checks for seller keywords and print text, with shared exact and bounded fuzzy lookups, tenant watchlists
and count-only V53 records. `POST /api/v1/phrase-screenings`, the Java SDK and MCP tool `screen_phrases` use a feature flag
that is off by default. The pilot env example opts in on images that include this feature.

ADR-022, additive against v0.10.0

- `operation-added` at `POST /api/v1/phrase-screenings`
- `response-property-added` at `schema Capabilities.phraseScreening`
- `input-definition-added` at `schema PhraseInput`
- `input-definition-added` at `schema PhraseScreeningRequest`

## Kiểm keyword trong Console

ADR-056 thêm luồng tải CSV/TSV hoặc dán danh sách, xác nhận cột, xem kết quả theo nhóm và xuất từ bộ nhớ của phiên.
V54 lưu tên cột đã chọn và metadata vận hành, thêm thống kê theo tuần và dùng lại widget feedback cho finding của cụm từ.

## Demo workspace

Optional demo workspace (ADR-057, V55) seeds synthetic input through the real Console services, isolates the fictional catalog, and blocks demo API key issuance. See the [demo runbook](../demo.md).

## Role-based home and manager report

Pilot and demo Console can show **Overview** for client administrators and **My work** for members (ADR-058, V56). The existing pilot report has a compact manager view for A4 printing and retains the CSV export.

## Listing workspace (kho listing)

ADR-059, V57. A tenant-scoped store for listings per seller account, with templates kept in versions and an import of `.xlsx`/`.xlsm`/TSV/CSV
or pasted cells, behind `listing-guard.workspace.enabled` (default false). It is the one place that stores listing text; `/api/v1`, the SDK, the
MCP server, the rules, the fingerprints and every other page are unchanged, and with the flag off the Console renders as before.
See the [workspace guide](../workspace.md).

- New module `workspace-sheets` and the one new dependency, Apache POI `poi-ooxml` 5.5.1 (only in that module): bounded reading, zip-bomb limits, no macro run, no
  formula recalculation, encrypted and binary files refused. The `Dockerfile` copies the module.
- Console (flag on): "Kho listing" menu group with the list (filters, search, parent/child grouping, pagination), a read-only detail page, "Tài khoản và
  template" and a four-step import (sheet and rows, SKU column, column mapping remembered per template, preview of new / updated / unchanged / error rows).
- Permissions: MEMBER reads the whole client and changes only own listings (`LISTING_GUARD_WORKSPACE_MEMBER_EDIT_SCOPE=own`, or `all`); ADMIN everything.
- Operations: `workspace export` and `workspace purge` admin commands; the PostgreSQL backup already includes the workspace. New settings
  `LISTING_GUARD_WORKSPACE_*` and `LISTING_GUARD_MULTIPART_MAX_FILE_SIZE` / `..._MAX_REQUEST_SIZE` (raise them to 25MB / 60MB before switching on).
- Contract (ADR-022): no `/api/v1` change, so no additive or breaking line.
- Not verified: no real Amazon template; the column-name guesses are `unverified`. Not measured: import time and memory at 10,000 rows. W2 (background
  check), W3 (editor, cloning) and W4 (export to `.xlsm`/`.txt`) are not done.

## Console consistency and theme

ADR-060 standardizes pilot Console navigation icons, scrollable table headers, loading and save feedback. Printed
reports use the light palette. Added a local DEMO screenshot gallery script.

## Workspace background audit, highlights and e-mail alerts

ADR-061 (V58, off by default, behind `LISTING_GUARD_WORKSPACE_AUDIT_ENABLED`; needs the workspace and the Console) audits the listings stored by the workspace
(ADR-059) in the background, marks the words a finding points at in the stored text, and can e-mail a summary of new risks. See the
[workspace guide](../workspace.md#9-rà-nền-tô-đỏ-và-email-adr-061).

- **Queue.** A PostgreSQL table (`SELECT … FOR UPDATE SKIP LOCKED`, a lease, a configurable number of workers, one instance, no broker). A run stopped halfway is taken
  again and finishes without redoing or double-counting. Triggers: after an import (only the rows it wrote), after a save (synchronous, `WorkspaceAudit.auditNow`),
  a new catalog, a changed watchlist, a changed ruleset (found by comparing the analysis context, so a change made while the API was stopped is found too), an optional
  cron (`LISTING_GUARD_WORKSPACE_AUDIT_SCHEDULE_CRON`, empty by default) and the ADMIN button "Rà lại tài khoản".
- **Checks.** Exactly `CheckService.checkDetailed` (content scope of the template, ADR-052) and `TrademarkCheckService.check`; a listing whose input hash and analysis
  version are unchanged is skipped. A listing whose trademark part did not run is "Chưa rà đủ", never clean. "Rủi ro mới" follows ADR-035 per listing (a listing audited
  for the first time has nothing to compare with).
- **Positions.** `core` `Finding` gains two optional components `matchStart` and `matchEnd` (the old constructors are unchanged; the three word-matching rules set
  them; nothing stores or returns them: no `/api/v1` change). Trademark spans are mapped from the canonical (NFC, stripped) text back to the stored text; when a span
  cannot be proved, the field alone is marked.
- **Console (flag on).** Page "Rà nền" (progress x/y by seller account refreshed with htmx, history with the catalog and watchlist used and the number of new risks,
  an ADMIN button, the person's own e-mail switch), a state column and filter in the list, the marked content and the findings table on the detail page, a
  "Listing có rủi ro mới" card on the home pages. Design tokens only, state words and icons, VI and EN.
- **E-mail (`LISTING_GUARD_WORKSPACE_ALERTS_EMAIL_ENABLED`, off by default).** One plain-text summary for each person after a run (owner: own listings; every ADMIN: all, with
  the count by seller account), a short excerpt around each match and never the listing, a daily cap (`..._DAILY_CAP`, 3), a switch for each person, the SMTP of the
  sign-in link; the `dev` profile logs the e-mail.
- **Operations.** New settings `LISTING_GUARD_WORKSPACE_AUDIT_*` and `LISTING_GUARD_WORKSPACE_ALERTS_EMAIL_*` (`deploy/env.pilot.example`, `deploy/env.prod.example`, both
  Compose files). `workspace purge` and `workspace export` cover the new `workspace_*` tables.
- Contract (ADR-022): no `/api/v1` change; `./mvnw -B -pl contract-tools verify` is recorded in the pull request.
- Not measured: a run on real PostgreSQL with the real catalog (command in `docs/deploy-readiness.md`). Not run: Playwright in a browser, real SMTP, Docker Compose.

## Workspace editor and cloning

ADR-062 (V59; behind the same `LISTING_GUARD_WORKSPACE_ENABLED`, so with the flag off every new path is a 404 and nothing is read or written). The listing workspace gains an
editor, new listings, clones, a history with restore, a "ready to export" status with a gate, and a warning when an import would overwrite what was changed in the workspace.
See the [workspace guide](../workspace.md#11-trình-soạn-tạo-mới-nhân-bản-adr-062).

- **Editor** (`/console/workspace/listings/{id}/edit`). Columns of the template grouped by the standard field they were given, with the original column name, counters from the active
  ruleset (the console `editor.js`), passthrough columns folded away. A save takes the account lock, checks the `version`, writes a history entry and says `ListingSaved`; the audit hears
  it after the commit. `fields`, `title` and `content_hash` are built again from `data` by the import's own `StandardFields` and hash (`ListingContent`); a save that changes nothing writes
  nothing. A stale save is refused with a table of the columns that differ. A MEMBER reads another person's listing and can clone it to their own drafts.
- **New and clone.** A new listing from the newest template of the account (Etsy: the fixed fields), SKU required and unique. Clone one listing, a parent with its children, or a selection, into
  the same account or another account of the same marketplace (columns paired by standard field, then by header; columns with no partner are listed to leave out or place), SKUs typed or made from
  a pattern with a preview and a check against the account and the batch, optional Amazon Custom rows, one transaction, then the audit through the import's event.
- **Compared with the original**, **history** (column differences, restore as a new version) and **status**: a bulk "draft to ready to export" held back by an error, a HIGH trademark risk or an
  incomplete check (`LISTING_GUARD_WORKSPACE_BLOCK_ON_ERROR`, default true, only with the audit on); an ADMIN opens the block with a required reason that is stored with who, when, the content hash and
  the audit state and stops counting when the content changes.
- **Importing again** over a listing that was edited, created, cloned or restored in the workspace after its latest import: the preview says "changed in the workspace", skips the row by default
  and lets the person overwrite it row by row or by family.
- **Data (V59).** `ck_workspace_history_kind` also allows `NEW`, `CLONE`, `RESTORE`, `STATUS`, `EXPORT`; new table `workspace_status_override` with a composite foreign key `(listing_id, client_id)`.
  `workspace purge` and `workspace export` cover it.
- **Two fixes found by this work.** The audit's `@TransactionalEventListener(AFTER_COMMIT)` methods (`onSaved`, `onImported`) now run in a transaction of their own: inside the finished transaction the
  check's JPA reads failed with "No active transaction" and the audit failed silently. `quantity` of a workspace listing is stored as a JSON number as `docs/input-schema.md` requires, not as a string
  (the string made the rules report a missing quantity on every listing that had one).
- **Console.** New pages: edit, new, clone, history, status; a selection column and bulk buttons in the list; edit/clone/history buttons on the detail page; "changed in the workspace" rows in the import
  preview. Design tokens only, state words and icons, VI and EN. No AI call: suggestions are the rules' stored `suggestion` sentences.
- Contract (ADR-022): no `/api/v1` change, so no additive or breaking line; `./mvnw -B -pl contract-tools verify` is recorded in the pull request.
- Not verified: no real Amazon template (all fixtures are synthetic, the column pairing is untested on two real files). Not run: the Testcontainers suite (no Docker here; run on PostgreSQL 16 without
  pgvector instead), Playwright (`scripts/test-console-workspace-editor.py`), Docker Compose. Not measured: a 500-listing clone.

## Documentation

- Documented the listing workspace import, background audit, inline highlights and e-mail alerts in the README and workspace guide.
- Added an opt-in Playwright integration test to capture the live synthetic workspace in light and dark themes.
- Documented the workspace editor, cloning, history, status gate and import conflicts in the workspace guide and ADR-062.

## Workspace screenshots and tests without Docker

No API, schema, ruleset or contract change (no migration, no ADR).

- `TestcontainersConfig` uses an existing PostgreSQL when `LG_TEST_JDBC_URL` is set (with `LG_TEST_JDBC_USER` and `LG_TEST_JDBC_PASSWORD`), as connection details that win over every profile, and starts no container; unset, it behaves as before (CI). `scripts/test-db-local.sh` installs PostgreSQL 16 and pgvector with apt, starts a throwaway cluster and makes a new database for each run. See [testing](../testing.md), which lists the tests that still need Docker.
- A synthetic workspace dataset (two Amazon accounts with different templates, an Etsy shop, 23 POD listings, five clones, four people), shared by the tests and a later demo seed: `demo/workspace/*.csv` and `WorkspaceDemoDataset`. It is made through the real import, editor, cloner and status services and the real background audit; `WorkspaceDemoDatasetIntegrationTest` reads the final state from the database.
- `WorkspaceBrowserIntegrationTest` and `scripts/capture-workspace-screens.py` take 12 pages in the light and dark themes (the six existing ones and `workspace-editor`, `-clone`, `-compare`, `-history`, `-status`, `-conflict`) in Chromium; the images are in `docs/images/console` and the README and [workspace guide](../workspace.md#10-chụp-lại-ảnh) show them.
- `scripts/check-doc-links.py`: the Linux form of `docs/check-doc-links.ps1`.
- Not changed: the tests that need Docker, and no real Amazon template was read (**not verified against a real file**).

## Xuất theo template của tài khoản (W4)

ADR-063, V60, sau `listing-guard.workspace.enabled`. Xuất listing Amazon ra bản sao template gốc (`.xlsm`/`.xlsx`, giữ macro, data validation, sheet phụ), file `.txt` tab-delimited hoặc text để dán vào Google Sheet; xuất Amazon Custom; panel "Copy từng mục" và nút "Đã đăng" cho Etsy; trạng thái Đã xuất/Đang bán, mục lịch sử `EXPORT` và nhật ký xuất chỉ có số đếm; lệnh admin `workspace roundtrip`. Xem [hướng dẫn](../workspace.md#12-xuất-theo-template-của-tài-khoản-adr-063).

**Thay đổi hành vi so với W3 (cổng "Sẵn sàng xuất", ADR-063 §1):** client chưa cấu hình trademark không còn bị chặn bởi "Chưa rà đủ" (listing được ghi "chưa kiểm trademark"); khi rà nền tắt, mọi listing là "Chưa kiểm" và bị chặn (ADMIN mở được kèm lý do; `block-on-error=false` tắt hẳn cổng). Kết quả rà lưu trước V60 được rà lại một lần để có nguyên nhân. Biến mới: `LISTING_GUARD_WORKSPACE_EXPORT_MAX_LISTINGS`, `LISTING_GUARD_WORKSPACE_EXPORT_TEXT_ENCODING`. Không đổi `/api/v1`, OpenAPI, SDK, MCP, ruleset, `analysisVersion`; không dependency mới.

## Content hygiene and clone-leftover rules (W5)

ADR-039. No migration (V60 stays the last) and no `/api/v1` change. Ten internal quality rules in two new ruleset versions, and a comparison of a clone with its original in the
workspace audit. See the [rulesets](../rulesets.md#content-hygiene-and-clone-leftover-rules-adr-039) and the [workspace guide](../workspace.md#13-rule-bắt-thông-tin-sót-của-bản-nhân-bản-adr-039).

- **New ruleset versions `etsy-2026-12b` and `amazon-2026-12d`** (opt-in: the default of `application.yml` stays `etsy-2026-12` and `amazon-2026-12c`; `LISTING_GUARD_ETSY_RULESET` and
  `LISTING_GUARD_AMAZON_RULESET` select them, and `deploy/env.pilot.example` does). Every earlier rule is copied as it was (a test compares each one); the old versions stay and their
  hashes are pinned. `Rule.optional()` lets a ruleset leave a rule out, so the old versions run on the same Java and give results equal to an engine that never had the new rules.
- **Ten rules**, all `unverified` ("quy tắc chất lượng nội bộ, không phải chính sách của sàn") and WARNING: `mojibake`, `placeholder_leftover`, `whitespace`, `unbalanced_brackets`,
  `repeated_word`, `all_caps_ratio`, and four that find a fact told two ways in one listing: `size_unit_conflict`, `quantity_conflict`, `recipient_conflict`, `product_noun_conflict`.
  Every word list, expression and number is in the YAML. A text-matching rule sets `matchStart`/`matchEnd` so the workspace marks it. Only `whitespace` proposes a fix (title and tags).
- **`clone_leftover_from_source`** (pack `clone-leftover`, `workspace/clone-leftover-2026-12.yaml`, WARNING): in the workspace audit, a clone whose variation attribute (size, quantity,
  recipient) or product type is new while a text still states the original's value. Columns are paired by `ListingComparison.aligned`, the pairing of ADR-062 §4. It is not in the rule
  engine, so `/api/v1/checks`, the SDK and MCP are unchanged. **`listing-guard.workspace.audit.clone-leftover` / `LISTING_GUARD_WORKSPACE_AUDIT_CLONE_LEFTOVER`, off by default.** Off:
  every analysis version and every stored result is what it was. On: each clone is audited once more (its analysis version holds the pack and what of the original decides the result);
  a listing that is no clone is not.
- Explanations in both languages for the eleven rules (`rules_vi.properties`, `rules.properties`); the eval set has 16 new cases (43) and a baseline written by a real run (the eval job
  and the CI gate score the two new versions, `application-eval-listing.yml`).
- Contract (ADR-022): no `/api/v1` change. `./mvnw -B -pl contract-tools verify`: 0 breaking; the additive lines are the ones already listed above (phrase screening and v0.11.0), none is new.
- Not verified: no real Amazon template (all fixtures synthetic; the attribute column is found by the guesses of `standard-targets.yaml`); the product-type tables of both marketplaces are not checked
  against the marketplaces' lists. Not measured: the false-positive rate on real listings (the test and eval sets were written with the rules), the time to audit a large batch of clones again, the
  marking in a real browser. Not run here: the Docker-only tests (they run in CI).


## Workspace-first console mode (ADR-064)

ADR-064, V61. The Console gets a mode: `listing-guard.console.mode = classic | workspace` (`LISTING_GUARD_CONSOLE_MODE`). **`classic` is the default and is unchanged byte for byte**
(golden HTML taken from `main` before the change, see below). `workspace` takes effect only while `listing-guard.workspace.enabled=true`; with the workspace off the Console stays classic and the
start-up log warns once. An unknown value stops the start. See the [workspace guide](../workspace.md#14-chế-độ-console-workspace-adr-064).

- **Menu (workspace mode):** Home · Workspace (Listings with the reader's "New risks: n", Create new, Export file) · Tools (keyword screening, Quick check = the single-listing check) · Monitor (background audit; the
  slot of the notifications page is left for UX-4) · Manage for ADMIN (accounts and templates, import, watchlist, statistics, report, readiness, API keys) · Experiments as before.
- **Sheet tools hidden** (bulk check, edit before/after, re-audit by file, history of checks): no menu entry, no page links to them, and their paths answer **404** for every method (a servlet filter before the
  security chain, so a GET of a POST-only path is a 404, not a 405). `LISTING_GUARD_CONSOLE_SHEET_TOOLS=true` brings them back. `/api/v1/*`, the SDK, MCP, the jobs and the single check are unchanged.
- **Import:** `LISTING_GUARD_WORKSPACE_IMPORT_ROLES` (`ADMIN`, or `ADMIN,MEMBER`): ADMIN only by default in the workspace mode, both roles in classic (as W1). A role that is not listed gets 403 on every import step.
- **Member home (pilot):** the Sheet buttons are replaced by shortcuts to the workspace and Create new; the guide text is about the workspace; lists built from the check history show text without links.
- **Gate (changes ADR-063 §1, also in classic when the workspace is on):** a client with a **watchlist and no catalog** (`WATCHLIST_ONLY`) is **no longer held back**. The listing is said to be "not checked against
  the catalog" on the status page, the export confirmation, the paste page and the export log (`workspace_export_log.uncatalogued_count`, a count only). A HIGH hit of the watchlist still holds a listing back.
- **"Needs to be exported again" (V61 `workspace_listing.exported_hash`, also in classic when the workspace is on):** an export or a post records the listing's content hash. Editing an exported or live listing still does
  not change its status; a listing whose content differs from the last export shows a warning chip (word and icon) on its page and in the list, and loses it when the exported text is back. Draft and ready listings are unchanged.
  Exporting again goes back through the gate. Listings exported before V61 are recorded as "as they are now": only later edits show.
- **Text for a Sheet:** option "Escape cells that start with = + - @" (a single quote in front), on by default in the workspace mode and **not offered in classic**; `.xlsm`/`.xlsx`/`.txt` are never changed.
- `deploy/env.pilot.example` sets `LISTING_GUARD_CONSOLE_MODE=workspace`, the workspace and the audit on and the multipart limits; the note says what to do for sellers who do not use the workspace. The two compose files
  pass `LISTING_GUARD_CONSOLE_MODE`, `LISTING_GUARD_CONSOLE_SHEET_TOOLS` and `LISTING_GUARD_WORKSPACE_IMPORT_ROLES` through (**without this the settings never reach the container**).
- Console screenshots script: `scripts/capture-workspace-screens.py` has a "menu" run (`ConsoleMenu{Classic,Workspace}BrowserIntegrationTest`) that takes the menu of each mode for an ADMIN and a MEMBER in both themes
  (`docs/images/console/console-menu-*`).
- Contract (ADR-022): no `/api/v1` change, so no additive or breaking line; OpenAPI, SDK and MCP are untouched (`./mvnw -B -pl contract-tools verify` is run in the pull request).
- Not verified: the order and the words of the menu have not been tried by sellers. The Vietnamese menu is held by a test, not photographed. Not measured: the cost of the "New risks" count in the menu on a very large workspace.
  Not run here: the Docker-only tests (see the pull request).

## Console UI foundation and performance budget

[ADR-065](../adr/ADR-065-console-ui-foundation-and-performance-budget.md), V62. No change of `/api/v1`, the SDK, the MCP server, rulesets or `analysisVersion` (`contract-tools` reports nothing to record).

- **Component library** in `templates/console/components/` (page header, breadcrumb, filter bar with `hx-push-url`, data table with sticky header, row selection and bulk bar, pager, skeleton, status chip, empty state,
  KPI card, tabs, stepper, scope switcher, dialog, drawer, toast, column diff, comment thread, SVG line and column charts with a data table). The workspace list, the classic home page and the seller accounts page use it;
  the home page of the classic console is byte for byte what it was (the golden files of ADR-064 still pass).
- **Style guide** at `/console/_components`: off unless `LISTING_GUARD_CONSOLE_STYLE_GUIDE_ENABLED=true` (404 for everyone), then ADMIN only.
- **CSS in layers** (`tokens, base, layout, components, utilities`) in `static/console/css/`, still served as one file, `/brand/app.css`. The computed style of every element of 17 pages in both themes is unchanged.
- **Scripts as small ES modules** in `static/console/js/` (`clipboard` replaces `copy.js`, `selection`, `shortcuts`, `dialog`, `unsaved-changes`, `auto-submit`).
- **Cache and compression.** Console scripts and sheets asked for with the `?v=` of the build are cached for a year (`immutable`), without it they revalidate; the server compresses text (HTML, CSS, JS, SVG) from 1 KB
  (`LISTING_GUARD_COMPRESSION_ENABLED=false` turns it off; CSV is not touched; since ADR-083 JSON and problem JSON are compressed too). On the measuring machine this costs about 30 ms at the first byte of the 84 KB list page and takes the wire size from 84 KB to 8 KB.
- **V62**: `pg_trgm` GIN indexes on `workspace_listing.sku` and `title` (live rows) for the search box of the list (p95 227 ms to 63 ms on 100,000 listings), and a partial index of the new risks for the menu number of the workspace mode.
- **Performance budget** and its measurement (`scripts/seed-perf-data.sh`, `scripts/measure-console-pages.sh`, the statement counter of `api/src/test/.../perf/`); numbers in [deploy-readiness](../deploy-readiness.md#console-hiệu-năng-adr-065).
- **Setting that changes nothing by default:** `LISTING_GUARD_CONSOLE_HOME_CACHE_TTL` (default `0s`): shares the home page data of a client between the pages it opens within that time (the pilot may set `30s`).
- Changes you can see at the default settings: the list of the workspace and the seller accounts page are built from components (same ids and functions; the bulk bar has a border and counts the selected rows; a select-all box and
  the `/` key for the search box are new); the files of the console carry `?v=` in their addresses; the menu number "new risk" of the workspace mode reads an index.
- Not done here: sort and "select all that match the filter" are in the library but no endpoint uses them yet; the other Console pages stay as they are.

## Luồng duyệt listing (ADR-072, V69)

- **Đổi hành vi khi projects, trang listing và bộ sản phẩm cùng bật**: cài đặt project `review.required` mặc định **bật**. Gửi duyệt, duyệt hoặc yêu cầu sửa, góp ý theo ô, chỉ xuất dòng đã duyệt, hàng đợi duyệt, thông báo. Bộ đã xuất/đang bán từ trước phải được duyệt một lần trước khi xuất lại. Tắt cài đặt để giữ luồng cũ.
- Migration **V69** (chỉ thêm): ba trạng thái mới, nới `status` thành `VARCHAR(24)`, ba cột `approved_*`, năm bảng. `workspace purge` và `export` gồm chúng.
- Gửi duyệt nhiều bộ và xoá mẫu góp ý hỏi trước trong hộp thoại. Listing đơn đặt khối Duyệt trên form. Dòng bị để lại ở lần xuất đầu vẫn ở "Thay đổi chưa xuất" và file "chỉ phần mới hoặc đã đổi".
- Email duyệt: `LISTING_GUARD_WORKSPACE_REVIEW_EMAIL_ENABLED` (mặc định `false`).
- Nợ T-1: chỉ báo đang tải cho bộ lọc "Yêu cầu của template"; sửa trang bộ của project có mẫu SKU tốn một câu SQL mỗi child.


## Smoke check after deploy and error code table (OPS-1)

No change to `/api/v1`, the SDK, the MCP server, rulesets or `analysisVersion`
(`contract-tools` reports nothing to record). No migration.

- **`scripts/vps/smoke-check.sh`** (new): smoke test after deploy, only `curl` + `jq` for the
  HTTP steps. It reads `API_PORT` and the optional `LG_SMOKE_API_KEY` from `.env` (never
  prints the key) and checks `/health`, `/api/v1/capabilities` (401 without a key, 200 with
  one), `/app/` (200 while `LISTING_GUARD_APP_WEB_ENABLED=true`, or 302/303 to a sign-in
  page whose `Location` contains `/login` or `/console/login`; 404, 5xx, or a 302 elsewhere
  fails), `/console/` (200 or 302), `POST /api/v1/checks` with the synthetic listing of
  `ApiExamples` (200 and a `rulesetVersion`), and the Flyway version in the database against
  the largest migration of the image. It prints one row per step and exits non-zero when a
  step fails; without a key the steps that need one are skipped as "bỏ qua". Tested by
  `scripts/vps/smoke-check-test.sh` against a fake server (no Docker, no database).
- **`scripts/vps/lg-update.sh`**: after `/health` it runs the smoke check; a failing smoke
  check rolls back like a failing `/health`. New command `lg-update.sh smoke` runs the
  smoke check alone on the running deployment. See [deploy-vps](../deploy-vps.md#7-kiểm-tra)
  for the dedicated `smoke` client and key and for reinstalling `~/lg-update.sh`
  from the repo.
- **`docs/api/error-codes.md`** (new): every `code` of `problem+json` and every stable
  `/app-api` code, with HTTP status, meaning, what the caller should do, and a short
  Vietnamese column. `ErrorCodesTest` scans the codes out of `api/src/main/java` and fails
  when a code is missing from the table or a row is stale.

## Shadow trademark risk scorer and public API fields (ADR-092, ADR-093)

No change to existing behaviour when `listing-guard.trademark.scorer.enabled` is off (the default).

- **Additive fields when `listing-guard.trademark.scorer.enabled=true`:** `POST/GET /api/v1/trademark-checks`,
  `POST /api/v1/listing-edits` and `POST /api/v1/phrase-screenings` add optional nullable `dataVersions`
  (`catalog`, `bundle`, `scorer`) and per-finding `riskScore` (0-100, unverified), `proposedRiskLevel`,
  `reasons[]` (`code`, `params`, `messageKey`, `delta`) and `floorReason` without changing reported `riskLevel`.
- **Migration V88** (additive only): nullable `data_versions`, `risk_score`, `proposed_risk_level`, `risk_reasons`,
  `floor_reason` on `trademark_check` and `trademark_check_finding`.
- **SDK, MCP and skill:** `client` (`DataVersions`, `RiskReason`, `ProposedRiskLevel` + tolerant reader fields),
  `mcp-server` tool descriptions, `skills/listing-guard/SKILL.md` and `messages{,_vi}.properties` updated;
  `contract-tools` reports additive changes only (zero breaking changes).

## Read-only mark intelligence API (PHASE-1 step 1, ADR-093 section 5)

New additive endpoints, no change to existing behaviour, no migration, scorer stays in shadow:

- `GET /api/v1/marks/lookup` — normalized mark text, distinctiveness stats, famous-entity matches, capped/paged live USPTO serials, disclaimer flag and TSDR links. Requires X-API-Key, rate limited, quota units configurable (`listing-guard.trademark.mark-intelligence.quota-lookup-units`, default 0).
- `POST /api/v1/marks/screen` — short phrases screened against the served catalog and shadow risk scorer, per-phrase verdict, candidates, shadow score and proposed level. Requires X-API-Key, rate limited, quota units configurable (`listing-guard.trademark.mark-intelligence.quota-screen-units`, default 0). Max 25 phrases per request.
- `GET /api/v1/data-versions` — active catalog, data bundle and scorer versions. Public (no API key), rate limited, no quota.
- **SDK:** `MarkIntelligenceModels` (`DataVersionsResult`, `MarkScreenRequest`, `MarkLookupResult`, `MarkScreenResult`), `HttpTransport.MARK_LOOKUP` emits `?mark=...&marketplace=...`.
- **MCP:** tools `mark_lookup`, `mark_screen`, `get_data_versions` in `ToolCatalog`; `GET` handling in `ToolRunner.toRequest`.
- **Skill:** `skills/listing-guard/SKILL.md` documents `mark_lookup`, `mark_screen`, `get_data_versions`.
- **OpenAPI:** `docs/api/openapi.json` regenerated with the three new paths and schemas; `OpenApiIntegrationTest` lists them.
- Additive contract only (ADR-022): zero breaking changes.

## Production rollout of the shadow scorer (PHASE-1 step 7, ADR-092 §6 / ADR-093 §6)

The scorer is off by default (`listing-guard.trademark.scorer.enabled=false`) and changes nothing until turned on:

1. **Import a bundle:** `TrademarkImportRunner --bundle=<folder inside catalogs/raw>` loads enriched signals
   (`tm_text_stats`, `tm_owner`, `tm_owner_stats`, `tm_disclaimer`, `tm_goods`, `tm_serial_meta`,
   `famous_entity`) into `tm_data_bundle` with SHA-256 verification (see `DataBundleImporterIntegrationTest`).
2. **Activate the catalog:** `catalog activate <version>` in the admin job (`CatalogAdminCommands`), or let
   `uspto-sync` activate after a successful import.
3. **Turn the scorer on in production:** set `LISTING_GUARD_TRADEMARK_SCORER_ENABLED=true` and
   `LISTING_GUARD_TRADEMARK_SCORER_BUNDLE_VERSION=<bundle version>`. With no bundle version, the scorer runs
   on catalog features only (distinctiveness, status, register, drawing code).
4. **Measure before changing levels:** `RiskScorer` stays in shadow — it computes `riskScore`,
   `proposedRiskLevel`, `reasons[]` and `floorReason` but never mutates the reported `riskLevel`. Watch FP rate
   with `FalsePositiveReviewService` (FP-1, ADR-088) before any production level change.
5. **Mark intelligence quota defaults to free:** `quota-lookup-units` and `quota-screen-units` default to `0`;
   set them > 0 only when you want to charge API-key quota for `GET /api/v1/marks/lookup` and
   `POST /api/v1/marks/screen`.

## Gỡ khỏi Amazon (ADR-099)

- The list of listings can make a removal file for the chosen listings of one Amazon account. It changes no status and sends nothing.
- Internal `/app-api/listings/remove/preview` and `/app-api/listings/remove/file` are new. `/api/v1` is unchanged.
- `LISTING_GUARD_ADS_SP_ENABLED` is now read by `application.yml` and passed by `docker-compose.yml`; default off.
- Manual test pack with synthetic files: `docs/uat/`.
