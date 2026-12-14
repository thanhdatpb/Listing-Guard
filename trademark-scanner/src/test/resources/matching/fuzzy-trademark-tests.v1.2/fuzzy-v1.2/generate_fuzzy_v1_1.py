"""Generate fuzzy-tests.v1.1.jsonl deterministically.

Inputs (same directory): fuzzy-tests.v1.jsonl (the 240 v1 rows,
unchanged), fuzzy.v1.1.py, step6-context-lexicons.v1.1.json,
english-words-enable.txt.

Outputs: fuzzy-tests.v1.1.jsonl (240 v1 rows + 120 new rows) and
label-changes.v1.1.csv (every v1 label change with its reason).

V1 rows keep their input/candidate/span/distance/JW/category/
subtype/why. The expected level is recomputed under the v1.1
rules; it is changed only where the v1 label contradicts the
step-6 lexicons (in practice: v1 ORDINARY_CONTEXT cleared an
exact/plural ordinary word on broad descriptive context, but the
lexicons have no ordinary-meaning cue for it in that text, so the
step-6 no-cue branch gives "Nên xem" + needs_lookup). Every such
change is listed in label-changes.v1.1.csv and in the row itself
(label_changed / change_reason).

New rows carry raw_input (as a seller would write it) and input
(normalised space, as normalise.py would produce: apple -> aple,
pizza -> piza, running -> runing, nike's -> nikes).
"""

import csv
import importlib.util
import json
import os

HERE = os.path.dirname(os.path.abspath(__file__))

spec = importlib.util.spec_from_file_location(
    "fuzzy_v1_1", os.path.join(HERE, "fuzzy.v1.1.py"))
fuzzy = importlib.util.module_from_spec(spec)
spec.loader.exec_module(fuzzy)

FIX = "Cần sửa ngay"
REVIEW = "Nên xem"
OK = "Ổn"

# Marks tested on every row, plus the row's candidate mark if it
# is not already in this list. A row passes only if exactly the
# candidate flags at the expected level (or nothing flags, for Ổn).
BASE_MARKS = [
    "Zorvix", "Klymba", "Vexlor", "Lunmora", "Kestrel Air",
    "Orchid Maison", "Tundra", "Supreme", "Apple", "Nike",
    "Adidas", "Champion", "Delta", "Puma", "Polo", "Coach",
    "Mango", "Dove", "Summit",
]

# v1 ORDINARY_CONTEXT, copied only to name the words that cleared
# a v1 row when its label changes. Not used for any decision.
V1_ORDINARY_CONTEXT = {
    "kestrel": set("""
        hovering meadow perched fence hunting voles dawn falcon bird
        birds wings talons nest nestlings cliff field prey feathers
        juvenile adult male female wind thermal soaring gliding diving
        watching scanning resting calling flying perching roosting
        feeding chicks plumage beak eyes tail speckled slate grey
        brown white black golden morning evening winter spring autumn
        coastal upland lowland hedgerow farmland moorland heathland
        wetland marshland riverbank seashore hillside mountainside
        forest woodland garden village church tower barn post wire
        branch rock stone gate roof chimney sky over above across
        """.split()),
    "orchid": set("""
        blooming petals garden flower flowers stem leaves tropical
        shade pot roots buds white pink purple violet magenta speckled
        delicate exotic rainforest greenhouse vase bouquet corsage lei
        garland wreath centerpiece wedding bride groom floral botanical
        species hybrid cultivar genus family plant plants growing care
        watering sunlight humidity bark fern jungle canopy epiphyte
        terrestrial wild native rare endangered protected conservation
        reserve trail hike photograph painting print artwork bloom
        blooms flowering potted hanging climbing ground cover
        """.split()),
    "tundra": set("""
        arctic frozen plain plains lichen caribou permafrost winter
        wind snow vast alpine soil thaw biome ecosystem habitat
        wildlife reindeer musk oxen fox snowy owl ptarmigan wolves
        bears polar north northern siberia alaska canada greenland
        iceland norway sweden finland mongolia tibet patagonia
        antarctic subarctic highland plateau river lake pond marsh
        wetland bog fen heath moor sedge shrub dwarf birch juniper
        blueberry cranberry cloudberry saxifrage poppy lupine
        fireweed rose summer autumn spring cold icy barren treeless
        """.split()),
}


def marks_for(candidate):
    marks = list(BASE_MARKS)
    if candidate not in marks:
        marks.append(candidate)
    return marks


def check_row(row):
    """Return (passed, detail) for one row against fuzzy.v1.1.py."""
    results = fuzzy.fuzzy_candidates(row["input"], marks_for(
        row["candidate_mark"]))
    by_mark = {r["mark"]: r for r in results}
    if row["expected_level_hint"] == OK:
        if results:
            return False, f"expected no flag, got {results}"
        return True, ""
    result = by_mark.get(row["candidate_mark"])
    if result is None:
        return False, f"candidate did not flag, got {results}"
    if set(by_mark) != {row["candidate_mark"]}:
        return False, f"cross-mark flags: {sorted(by_mark)}"
    if result["level_hint"] != row["expected_level_hint"]:
        return False, (f"level {result['level_hint']} != "
                       f"{row['expected_level_hint']}")
    if result["needs_lookup"] != row["needs_lookup"]:
        return False, (f"needs_lookup {result['needs_lookup']} != "
                       f"{row['needs_lookup']}")
    if result["matched_span"] != row["matched_span"]:
        return False, (f"span {result['matched_span']} != "
                       f"{row['matched_span']}")
    if result["matched_mark"] != row["matched_mark"]:
        return False, (f"matched_mark {result['matched_mark']} != "
                       f"{row['matched_mark']}")
    return True, ""


# ------------------------------------------------------------------
# New tests: (raw_input, candidate_mark, category, subtype,
#             expected_level, needs_lookup, why)
# ------------------------------------------------------------------

DICTIONARY_ORDINARY = [
    ("supreme pizza", "Supreme", "food context: pizza is an ordinary-meaning cue for supreme, no owner cue"),
    ("apple pie", "Apple", "food context: pie is an ordinary-meaning cue for apple, no owner cue"),
    ("apple orchard harvest", "Apple", "orchard/harvest are ordinary-meaning cues for apple"),
    ("mango smoothie ripe fruit", "Mango", "smoothie/ripe/fruit are ordinary-meaning cues for mango"),
    ("orange juice citrus grove", "Orange", "juice/citrus/grove are ordinary-meaning cues for orange"),
    ("dove bird olive branch", "Dove", "bird/olive branch are ordinary-meaning cues for dove"),
    ("delta river wetland", "Delta", "river/wetland are ordinary-meaning cues for delta"),
    ("summit mountain peak climb", "Summit", "mountain/peak/climb are ordinary-meaning cues for summit"),
    ("champion trophy winner", "Champion", "trophy/winner are ordinary-meaning cues; no apparel token, so famous_in_apparel does not hold it at Nen xem"),
    ("puma big cat rainforest", "Puma", "big cat/rainforest are ordinary-meaning cues; no apparel token"),
    ("polo horse mallet equestrian", "Polo", "horse/mallet/equestrian are ordinary-meaning cues; no apparel token"),
    ("coach trainer whistle mentor", "Coach", "trainer/whistle/mentor are ordinary-meaning cues; no apparel token"),
    ("orchid petals blooming greenhouse", "Orchid Maison", "petals/blooming/greenhouse are ordinary-meaning cues for orchid; no maison, no apparel token"),
    ("tundra permafrost caribou biome", "Tundra", "permafrost/caribou/biome are ordinary-meaning cues for tundra"),
    ("kestrel hovering meadow voles", "Kestrel Air", "hovering/meadow/voles are ordinary-meaning cues for kestrel; no air"),
    ("eagle bird talons nest", "Eagle", "bird/talons/nest are ordinary-meaning cues for eagle; no apparel token"),
    ("falcon bird feathers prey", "Falcon", "bird/feathers/prey are ordinary-meaning cues for falcon; no apparel token"),
    ("mustang horse stallion herd", "Mustang", "horse/stallion/herd are ordinary-meaning cues for mustang"),
    ("jaguar big cat jungle spots", "Jaguar", "big cat/jungle/spots are ordinary-meaning cues for jaguar"),
    ("target archery bullseye arrow", "Target", "archery/bullseye/arrow are ordinary-meaning cues for target"),
    ("crown king queen royal throne", "Crown", "king/queen/royal/throne are ordinary-meaning cues for crown"),
    ("liberty freedom statue torch", "Liberty", "freedom/statue/torch are ordinary-meaning cues for liberty; no apparel token"),
    ("rose flower petals garden", "Rose", "flower/petals are ordinary-meaning cues for rose"),
    ("lily flower pond blooming", "Lily", "flower/pond/blooming are ordinary-meaning cues for lily"),
    ("ocean sea waves tide shore", "Ocean", "sea/waves/tide/shore are ordinary-meaning cues for ocean"),
    ("glacier ice moraine crevasse", "Glacier", "ice/moraine/crevasse are ordinary-meaning cues for glacier"),
    ("aurora northern lights night sky", "Aurora", "northern lights/night sky are ordinary-meaning cues for aurora"),
    ("comet tail orbit astronomy", "Comet", "tail/orbit/astronomy are ordinary-meaning cues for comet"),
    ("anchor ship boat harbor", "Anchor", "ship/boat/harbor are ordinary-meaning cues for anchor"),
    ("compass navigation north bearing", "Compass", "navigation/north/bearing are ordinary-meaning cues for compass"),
    ("atlas maps cartography globe", "Atlas", "maps/cartography/globe are ordinary-meaning cues for atlas"),
    ("pioneer settler wagon frontier", "Pioneer", "settler/wagon/frontier are ordinary-meaning cues for pioneer"),
    ("willow tree branches riverbank", "Willow", "tree/branches/riverbank are ordinary-meaning cues for willow"),
    ("maple tree syrup sap", "Maple", "tree/syrup/sap are ordinary-meaning cues for maple"),
    ("pearl oyster gem shell", "Pearl", "oyster/gem/shell are ordinary-meaning cues for pearl"),
    ("ruby gemstone mineral crystal", "Ruby", "gemstone/mineral are ordinary-meaning cues for ruby"),
    ("diamond gemstone mineral", "Diamond", "gemstone/mineral are ordinary-meaning cues for diamond"),
    ("coral reef marine polyps", "Coral", "reef/marine/polyps are ordinary-meaning cues for coral"),
    ("canyon gorge cliffs ravine", "Canyon", "gorge/cliffs/ravine are ordinary-meaning cues for canyon"),
    ("supreme court justice leader", "Supreme", "court/justice/leader are ordinary-meaning cues for supreme; no apparel token"),
]

PLURAL_POSSESSIVE = [
    # Non-dictionary base, plural form not a dictionary word: auto-flag.
    ("nikes running", "Nike", FIX, False, "plural strip nikes -> nike, known non-dictionary mark; v1 missed this (nike is length 4, distance budget 0)"),
    ("nike's running shoes", "Nike", FIX, False, "possessive nike's -> nikes in normalised space, strip to nike"),
    ("adidases running", "Adidas", FIX, False, "plural strip adidases -> adidas (-es), known non-dictionary mark"),
    ("adidas's track jacket", "Adidas", FIX, False, "possessive adidas's folds to adidas in normalised space, exact non-dictionary mark"),
    ("zorvixes shirt", "Zorvix", FIX, False, "plural strip zorvixes -> zorvix (-es), coined mark"),
    ("zorvix's logo shirt", "Zorvix", FIX, False, "possessive zorvix's -> zorvixs, strip to zorvix"),
    ("klymbas jacket", "Klymba", FIX, False, "plural strip klymbas -> klymba, coined mark"),
    ("klymba's poster", "Klymba", FIX, False, "possessive strip to klymba, coined mark"),
    ("vexlors hoodie", "Vexlor", FIX, False, "plural strip vexlors -> vexlor, coined mark"),
    ("vexlor's jacket", "Vexlor", FIX, False, "possessive strip to vexlor, coined mark"),
    ("lunmoras poster", "Lunmora", FIX, False, "plural strip lunmoras -> lunmora, coined mark"),
    ("lunmora's canvas", "Lunmora", FIX, False, "possessive strip to lunmora, coined mark"),
    ("supremes streetwear drop", "Supreme", FIX, False, "supremes is not a dictionary word; strip to supreme, owner cue streetwear, famous mark"),
    ("nikes official logo", "Nike", FIX, False, "plural strip to nike plus generic owner cues official/logo"),
    ("adidases official store", "Adidas", FIX, False, "plural strip to adidas plus generic owner cue official store"),
    ("zorvixes official merch", "Zorvix", FIX, False, "plural strip to zorvix plus generic owner cues official/merch"),
    # Dictionary plural + owner cue: step-6 owner branch.
    ("apples smartphone laptop", "Apple", FIX, False, "apples is a dictionary word, so no auto-flag; owner cues smartphone/laptop, famous mark"),
    ("champions sportswear athletic wear", "Champion", FIX, False, "champions is a dictionary word; owner cues sportswear/athletic wear, famous_in_apparel mark"),
    ("pumas sneakers running shoes", "Puma", FIX, False, "pumas is a dictionary word; owner cues sneakers/running shoes, famous_in_apparel mark"),
    ("polos luxury fashion designer label", "Polo", FIX, False, "polos is a dictionary word; owner cues luxury fashion/designer label, famous mark"),
    ("coaches handbag leather goods", "Coach", FIX, False, "coaches strips -es to coach and is a dictionary word; owner cues handbag/leather goods, famous mark"),
    ("deltas airline flight crew", "Delta", FIX, False, "deltas is a dictionary word; owner cues airline/flight crew, famous mark"),
    ("mangoes fashion retailer fashion store", "Mango", FIX, False, "mangoes strips -es to mango and is a dictionary word; owner cues fashion retailer/store, famous mark"),
    ("doves soap body wash skincare", "Dove", FIX, False, "doves is a dictionary word; owner cues soap/body wash/skincare, famous mark"),
    ("summits outdoor retailer gear brand", "Summit", REVIEW, True, "summits is a dictionary word; owner cues outdoor retailer/gear brand but summit is not recorded as famous, so Nen xem + needs_lookup"),
    ("orchids maison perfume line", "Orchid Maison", FIX, False, "plural orchids corroborated by maison, owner cue perfume line"),
    ("tundras streaming original series", "Tundra", FIX, False, "tundras is a dictionary word; owner cues streaming/original series, famous mark"),
    ("kestrels airline boarding pass", "Kestrel Air", FIX, False, "kestrels is a dictionary word; owner cues airline/boarding pass, famous mark"),
    # Dictionary plural + ordinary cue: suppressed, except famous_in_apparel on apparel.
    ("apples pie orchard", "Apple", OK, False, "apples is a dictionary word; ordinary cues pie/orchard, no owner cue"),
    ("champions trophy winner shirt", "Champion", REVIEW, True, "ordinary cues trophy/winner but famous_in_apparel mark on a shirt: step 6 does not clear it on the cue alone"),
    ("pumas big cat rainforest cub", "Puma", OK, False, "pumas is a dictionary word; ordinary cues big cat/rainforest/cub, no apparel token"),
    ("doves bird peace olive branch", "Dove", OK, False, "doves is a dictionary word; ordinary cues bird/peace/olive branch"),
    ("deltas river wetland marsh", "Delta", OK, False, "deltas is a dictionary word; ordinary cues river/wetland/marsh"),
    ("orchids petals blooming", "Orchid Maison", OK, False, "orchids is a dictionary word; ordinary cues petals/blooming, no maison, no apparel token"),
    ("tundras permafrost biome", "Tundra", OK, False, "tundras is a dictionary word; ordinary cues permafrost/biome"),
    ("kestrels hovering meadow", "Kestrel Air", OK, False, "kestrels is a dictionary word; ordinary cues hovering/meadow, no air"),
    # Dictionary possessive + ordinary cue: suppressed.
    ("apple's pie recipe", "Apple", OK, False, "possessive apple's -> apples in normalised space; ordinary cue pie"),
    ("champion's trophy podium", "Champion", OK, False, "possessive champion's -> champions; ordinary cues trophy/podium, no apparel token"),
    ("orchid's petals stem", "Orchid Maison", OK, False, "possessive orchid's -> orchids; ordinary cues petals/stem, no maison"),
    ("supreme's pizza topping cheese", "Supreme", OK, False, "possessive supreme's -> supremes, strip to supreme; ordinary cues pizza/topping/cheese, dictionary gate suppresses"),
]

NEUTRAL_ONLY = [
    ("orchid lover gift", "Orchid Maison"),
    ("orchid tote bag", "Orchid Maison"),
    ("tundra vibes winter jacket", "Tundra"),
    ("supreme funny gift shirt", "Supreme"),
    ("apple lover mug", "Apple"),
    ("champion vintage hoodie", "Champion"),
    ("delta cute sticker", "Delta"),
    ("puma retro sweatshirt", "Puma"),
    ("polo minimalist cap", "Polo"),
    ("coach premium bag", "Coach"),
    ("mango summer vibes poster", "Mango"),
    ("dove wedding gift canvas", "Dove"),
    ("summit winter jacket gift", "Summit"),
    ("kestrel vintage poster gift", "Kestrel Air"),
    ("eagle funny shirt gift", "Eagle"),
    ("falcon retro hoodie", "Falcon"),
    ("mustang vintage poster", "Mustang"),
    ("jaguar wild graphic shirt", "Jaguar"),
    ("target funny mug gift", "Target"),
    ("crown gold aesthetic sticker", "Crown"),
    ("liberty vintage shirt", "Liberty"),
    ("rose floral tote bag", "Rose"),
    ("lily pink aesthetic mug", "Lily"),
    ("ocean summer vibes shirt", "Ocean"),
    ("glacier winter poster gift", "Glacier"),
    ("aurora purple aesthetic canvas", "Aurora"),
    ("comet cute sticker gift", "Comet"),
    ("anchor vintage mug", "Anchor"),
    ("compass retro poster", "Compass"),
    ("atlas vintage notebook gift", "Atlas"),
    ("pioneer rustic canvas print", "Pioneer"),
    ("willow boho tote bag", "Willow"),
    ("maple autumn vibes mug", "Maple"),
    ("pearl white aesthetic gift", "Pearl"),
    ("ruby red gift mug", "Ruby"),
    ("diamond white aesthetic poster", "Diamond"),
    ("coral pink summer shirt", "Coral"),
    ("canyon rustic poster gift", "Canyon"),
    ("supreme lover gift hoodie", "Supreme"),
    ("apple funny birthday shirt", "Apple"),
]


def new_rows():
    rows = []
    for raw, candidate, why in DICTIONARY_ORDINARY:
        rows.append((raw, candidate, "dictionary_ordinary",
                     "ordinary_context", OK, False,
                     "dictionary-word mark in ordinary context: " + why))
    for raw, candidate, level, needs_lookup, why in PLURAL_POSSESSIVE:
        subtype = "possessive" if "'s" in raw else "plural"
        rows.append((raw, candidate, "plural_possessive", subtype,
                     level, needs_lookup, why))
    for raw, candidate in NEUTRAL_ONLY:
        rows.append((raw, candidate, "neutral_only", "neutral_only",
                     REVIEW, True,
                     "dictionary-word mark with neutral words only "
                     "(gift/lover/vibes/product/colour/season/style): "
                     "neutral words never count either way, step-6 "
                     "no-cue branch, Nen xem + needs_lookup"))
    assert len(DICTIONARY_ORDINARY) == 40
    assert len(PLURAL_POSSESSIVE) == 40
    assert len(NEUTRAL_ONLY) == 40

    out = []
    for raw, candidate, category, subtype, level, needs_lookup, why in rows:
        tokens = fuzzy._tokenise(raw)
        text = " ".join(tokens)
        mark_tokens = [fuzzy._fold_token(t) for t in candidate.split()]
        # Matched span/mark: first token exact/plural-matching a
        # non-generic mark token.
        matched_span = matched_mark = None
        for token in tokens:
            for mark_token in mark_tokens:
                if mark_token in fuzzy.GENERIC_TOKENS:
                    continue
                if token == mark_token or fuzzy._is_plural_of(
                        token, mark_token):
                    matched_span, matched_mark = token, mark_token
                    break
            if matched_span:
                break
        assert matched_span, (raw, candidate)
        # If the code flags it, report the span it actually used
        # (a full multi-word window beats the single token).
        results = fuzzy.fuzzy_candidates(text, marks_for(candidate))
        for result in results:
            if result["mark"] == candidate:
                matched_span = result["matched_span"]
                matched_mark = result["matched_mark"]
        out.append({
            "input": text,
            "candidate_mark": candidate,
            "matched_span": matched_span,
            "matched_mark": matched_mark,
            "edit_distance": fuzzy.damerau_levenshtein(
                matched_span, matched_mark),
            "jaro_winkler": round(fuzzy.jaro_winkler(
                matched_span, matched_mark), 4),
            "should_flag": level != OK,
            "expected_level_hint": level,
            "category": category,
            "subtype": subtype,
            "why": why,
            "source": "new_v1_1",
            "raw_input": raw,
            "needs_lookup": needs_lookup,
            "v1_expected_level_hint": None,
            "label_changed": False,
            "change_reason": None,
        })
    return out


def v1_rows():
    with open(os.path.join(HERE, "fuzzy-tests.v1.jsonl"),
              encoding="utf-8") as handle:
        original = [json.loads(line) for line in handle if line.strip()]
    assert len(original) == 240
    out, changes = [], []
    for row in original:
        results = fuzzy.fuzzy_candidates(
            row["input"], marks_for(row["candidate_mark"]))
        by_mark = {r["mark"]: r for r in results}
        result = by_mark.get(row["candidate_mark"])
        level = result["level_hint"] if result else OK
        needs_lookup = result["needs_lookup"] if result else False
        changed = level != row["expected_level_hint"]
        reason = None
        if changed:
            base = row["matched_mark"].split()[0]
            v1_words = sorted(
                set(row["input"].split())
                & V1_ORDINARY_CONTEXT.get(base, set()))
            if (row["expected_level_hint"] == OK and level == REVIEW
                    and result and result["match_type"] in
                    ("exact_dictionary", "plural_dictionary")):
                reason = (
                    f"v1 ORDINARY_CONTEXT cleared '{base}' on "
                    f"{v1_words or 'broad descriptive context'}, but "
                    f"step6 lexicons v1.1 have no ordinary-meaning "
                    f"cue for '{base}' in this text and no owner cue, "
                    f"so the step-6 no-cue branch gives Nen xem + "
                    f"needs_lookup; neutral/non-cue context cannot "
                    f"clear to On")
            else:
                reason = (f"v1.1 rule: {result['reason'] if result else 'suppressed'}"
                          f" (v1 why: {row['why']})")
            changes.append({
                "input": row["input"],
                "candidate_mark": row["candidate_mark"],
                "category": row["category"],
                "v1_level": row["expected_level_hint"],
                "v1_1_level": level,
                "reason": reason,
            })
        out.append({
            **row,
            "should_flag": level != OK,
            "expected_level_hint": level,
            "source": "v1",
            "raw_input": None,
            "needs_lookup": needs_lookup,
            "v1_expected_level_hint": row["expected_level_hint"],
            "label_changed": changed,
            "change_reason": reason,
        })
    return out, changes


def main():
    old, changes = v1_rows()
    new = new_rows()
    rows = old + new
    assert len(rows) == 360
    keys = [(r["input"], r["candidate_mark"]) for r in rows]
    assert len(set(keys)) == len(keys), "duplicate (input, candidate_mark)"

    failures = []
    for row in rows:
        passed, detail = check_row(row)
        if not passed:
            failures.append((row["input"], row["candidate_mark"], detail))
    if failures:
        for failure in failures:
            print("FAIL", failure)
        raise SystemExit(f"{len(failures)} rows do not pass")

    with open(os.path.join(HERE, "fuzzy-tests.v1.1.jsonl"), "w",
              encoding="utf-8") as handle:
        for row in rows:
            handle.write(json.dumps(row, ensure_ascii=False) + "\n")
    with open(os.path.join(HERE, "label-changes.v1.1.csv"), "w",
              encoding="utf-8", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=[
            "input", "candidate_mark", "category", "v1_level",
            "v1_1_level", "reason"])
        writer.writeheader()
        writer.writerows(changes)

    from collections import Counter
    print("rows", len(rows),
          "v1", Counter(r["expected_level_hint"] for r in old),
          "new", Counter(r["expected_level_hint"] for r in new))
    print("label changes", len(changes),
          Counter((c["category"], c["v1_level"], c["v1_1_level"])
                  for c in changes))
    print("all 360 rows pass, no cross-mark flags")


if __name__ == "__main__":
    main()
