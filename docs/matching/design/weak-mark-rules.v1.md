# Common-word / weak marks: rules (v1, 2026-12-14)
Source: DeepSeek prompt 45 reviewed. Screening heuristic, not legal advice. Levels: Cần sửa ngay / Nên xem / Ổn.

## Core principle (from DeepSeek's own evidence)
Amazon removes listings on a rights-owner report without judging validity ("PURE GOLD", "What's your superpower?" cases).
So legal weakness (crowded field, failure-to-function) must NOT drop an exact phrase match of a LIVE class-25 mark to "Ổn".
Weakness changes ranking and notes inside a level, and fixes the MATCH UNIT; it does not erase risk.

## Rules
W1 Match unit: a multi-word mark matches only when the whole phrase (after normalization) appears in the listing.
   A listing word "love" does not match the mark "LOVE YOUR MOTHER EARTH". (Biggest false-positive cut.)
W2 Single common-word marks (LOVE, HAPPY, MAMA): an exact single-word hit -> "Ổn" + note, UNLESS the word is the main
   design text AND (owner in known-enforcer list OR mark filed/registered in the last 24 months in class 25) -> "Nên xem".
W3 Exact phrase match of a live class-25/merch-group mark (BEST DAD EVER, PURE GOLD) -> at least "Nên xem";
   "Cần sửa ngay" if known enforcer, or standard characters + filed in last 24 months (new phrase registrations are the ones used for takedowns).
W4 Disclaimer: if the matched text is only the disclaimed part of the mark (D0/D1 statement) -> do not count it as a match.
W5 Supplemental Register: keep the match, add note "Đăng ký phụ, phạm vi hẹp"; never lowers below "Nên xem" for an exact phrase.
W6 Crowdedness: we compute it ourselves from our USPTO table = number of live marks in class 25 whose word-mark contains the token as a whole word
   (document frequency). Used for ranking and the note "Từ thông dụng: N nhãn hiệu đang sống trong nhóm 25 có từ này". Not a level change.
W7 Famous list and known enforcers always win: minimum "Nên xem", usually "Cần sửa ngay".

## Data we need
- Known-enforcer list = owners from OUR company's own complaint notices (G6 dictionary) + manually added public cases. No PACER/docket scraping.
- Register type / Section 2(f) flags in the XML: element names VERIFY on a sample file (DeepSeek cites the old intake field list, not the XML).
- "New phrase mark" watch: weekly list of new class-25 filings that are short common phrases -> email digest (fits the weekly import).

## Not used
- DeepSeek's weighted net_risk formula (too many free weights for our pilot size); case citations from 2026 (Mario's, Vogue Schedule A) are unverified, never shown in the UI.
- Calibration on 2,000-5,000 labels: too heavy; we use the frozen-rule back-test on real takedowns + the 100-150 listing shadow set.
- UI words "An toàn"/"vi phạm": not used.
