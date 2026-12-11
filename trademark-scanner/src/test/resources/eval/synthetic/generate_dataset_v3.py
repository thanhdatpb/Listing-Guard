#!/usr/bin/env python3
"""Trademark-risk test dataset v3 (400 records) + realistic precision mix (300).
Built on generate_dataset_v2.py (kept unchanged): reuses its pools, bullet
pools, description templates, title patterns and add_unique helper.
v3 fixes: cross-case phrase consistency (same/contains phrase, any case
types, must share a level); estates that actively license names are
"Cần sửa ngay"; multi-owner trap words (team nicknames, apparel companies)
are at least "Nên xem" on apparel with low confidence, plus a
known_other_owners list; mark_text is the exact string in the listing and
mark_owner names the brand behind it, with an occurrence check; invented
brands use made-up syllables only; natural trap titles; 8+ hidden-mark
sentence patterns; precision mix file (70% Ổn / 20% Nên xem / 10% Cần sửa ngay).
All data invented; no real seller data, no scraped listings. Seeded RNG.
"""
import json
import random
import re
import sys
from collections import Counter, defaultdict
from pathlib import Path

HERE = Path(__file__).parent
sys.path.insert(0, str(HERE))
import generate_dataset_v2 as v2

SEED = 20261211
rng = random.Random(SEED)
OUT_MAIN = HERE / "amazon-us-pod-400.jsonl"
OUT_PRECISION = HERE / "amazon-us-pod-300-precision.jsonl"

# ------------------------------------------------------------------ brands (fix #5)
# Made-up syllables only: no dictionary word that is a known mark.
FIRST = ["Zor", "Kly", "Vex", "Tre", "Mib", "Quo", "Zan", "Fli", "Bex", "Wom",
         "Yil", "Dra", "Sen", "Plo", "Tuv", "Gre", "Nol", "Vim", "Zep", "Kor",
         "Tha", "Bri", "Cri", "Dul", "Fen", "Gor", "Hax", "Ivo", "Jex", "Kav",
         "Lum", "Mor", "Nyx", "Odr", "Pix", "Que", "Rav", "Syx", "Tor", "Ulm",
         "Wex", "Xan", "Yor", "Zil"]
SECOND = ["vix", "nex", "lor", "tik", "mor", "zel", "dra", "fin", "kor", "pax",
          "lum", "rix", "ton", "bel", "dar", "glen", "vik", "nor", "sil", "tar",
          "win", "zol", "brax", "farn", "grix", "hal", "jor", "kett", "lox",
          "mir", "nol", "ryl", "sol", "tir", "um", "wyn", "xil"]
SUF = ["Studio", "Prints", "Co", "Goods", "Supply", "Works", "Lab", "Press",
       "Designs"]
_combos = [f"{a}{b} {s}" for a in FIRST for b in SECOND for s in SUF]
rng.shuffle(_combos)
BRANDS = _combos[:130]

# ------------------------------------------------------- pool fixes (fix #1)
# Drop registered-looking slogans from clean phrases.
v2.CLEAN_PHRASES = [p for p in v2.CLEAN_PHRASES
                    if p not in ("Be Kind Always", "Good Vibes Only")]
v2.CLEAN_PHRASES += ["Cat Naps And Coffee", "Morning Coffee Club"]
# Drop "Samsung Galaxy": it is contained in descriptive "Compatible with Samsung Galaxy ...".
v2.FAMOUS_MARKS = [(m, [p for p in ps if p != "Samsung Galaxy"])
                   for m, ps in v2.FAMOUS_MARKS]
# Drop "We Are Penn State" from college phrases: it is also a slogan (different level).
v2.COLLEGE_TEAMS = [(t, [p if p != "We Are Penn State" else "Penn State Football"
                         for p in ps]) for t, ps in v2.COLLEGE_TEAMS]
# Short lyrics from different songs than the long lines (substring rule).
v2.LYRICS_SHORT = ["Take on me", "Eye of the tiger", "Born in the USA",
                   "Girls just want to have fun", "Walking on sunshine",
                   "Do not worry be happy", "Every breath you take",
                   "Livin on a prayer", "Sweet child o mine", "Careless whisper",
                   "Hello is it me you are looking for", "Oops I did it again"]

# ------------------------------------------------------------------ owners (fix #4)
FAMOUS_OWNER = {
    "Nike": "Nike, Inc.", "Adidas": "Adidas AG",
    "Coca-Cola": "The Coca-Cola Company", "Pepsi": "PepsiCo",
    "Apple": "Apple Inc.", "Samsung": "Samsung Electronics",
    "Gucci": "Gucci (Kering)", "Louis Vuitton": "Louis Vuitton (LVMH)",
    "Chanel": "Chanel", "Rolex": "Rolex SA",
    "NBA": "National Basketball Association",
    "NFL": "National Football League", "Disney": "The Walt Disney Company",
    "Ferrari": "Ferrari S.p.A.", "LEGO": "The LEGO Group",
    "Starbucks": "Starbucks Corporation", "McDonald's": "McDonald's Corporation",
    "Levi's": "Levi Strauss & Co.", "Vans": "VF Corporation",
    "Puma": "Puma SE", "Nintendo": "Nintendo Co., Ltd.", "Spotify": "Spotify AB",
    "Netflix": "Netflix, Inc.", "Tesla": "Tesla, Inc.",
}
FRANCHISE_OWNER = {
    "Star Wars": "Disney", "Harry Potter": "Warner Bros.",
    "Pokemon": "The Pokémon Company", "Mickey Mouse": "Disney",
    "Batman": "DC Comics", "Spider-Man": "Marvel", "Superman": "DC Comics",
    "The Beatles": "Apple Corps", "Queen": "Queen Productions",
    "Naruto": "Shueisha", "Dragon Ball": "Toei Animation",
    "Minecraft": "Mojang/Microsoft", "Fortnite": "Epic Games",
    "Marvel": "Marvel", "Frozen": "Disney", "Minions": "Universal Pictures",
    "Hello Kitty": "Sanrio", "Snoopy": "Peanuts Worldwide",
    "Garfield": "Paws, Inc.", "SpongeBob": "Nickelodeon",
    "The Simpsons": "20th Television (Disney)",
    "Jurassic Park": "Universal Pictures", "Game of Thrones": "HBO",
    "Stranger Things": "Netflix",
}
TRAP_OWNER = {
    "Apple": "Apple Inc.", "Mustang": "Ford Motor Company",
    "Polo": "Ralph Lauren", "Delta": "Delta Air Lines", "Titan": "Nissan",
    "Patriot": "Multiple owners", "Eagle": "Multiple owners",
    "Falcon": "Multiple owners", "Cobra": "Multiple owners",
    "Jaguar": "Jaguar Land Rover", "Mango": "Mango (Punto Fa, S.L.)",
    "Dove": "Unilever", "Shell": "Shell plc", "Coach": "Tapestry, Inc.",
    "Crest": "Procter & Gamble", "Everest": "Multiple owners",
    "Boss": "Hugo Boss", "Target": "Target Corporation",
    "Orange": "Orange S.A.", "Puma": "Puma SE", "Champion": "Hanesbrands",
    "Pioneer": "Pioneer Corporation", "Summit": "Multiple owners",
    "Atlas": "Multiple owners", "Phoenix": "Multiple owners",
    "Ranger": "Ford Motor Company", "Liberty": "Liberty Mutual",
}
# Other owners of the same word (fix #3).
OTHER_OWNERS = {
    "Apple": ["Apple Corps (music)"], "Mustang": ["SMU Mustangs (college team)"],
    "Polo": [], "Delta": ["Delta Faucet", "Delta Apparel (apparel company)"],
    "Titan": ["Tennessee Titans (NFL team)"],
    "Patriot": ["New England Patriots (NFL team)", "Jeep Patriot (automobile)"],
    "Eagle": ["American Eagle Outfitters (apparel)",
              "Philadelphia Eagles (NFL team)"],
    "Falcon": ["Atlanta Falcons (NFL team)", "Ford Falcon (automobile)"],
    "Cobra": ["Shelby Cobra (automobile)"],
    "Jaguar": ["Jacksonville Jaguars (NFL team)"],
    "Mango": [], "Dove": ["Dove (chocolate brand)"], "Shell": [],
    "Coach": [], "Crest": [], "Everest": [], "Boss": ["Boss (audio equipment)"],
    "Target": [], "Orange": ["Syracuse Orange (college team)"], "Puma": [],
    "Champion": [], "Pioneer": ["Pioneer (DJ equipment)"], "Summit": [],
    "Atlas": ["Atlas (tire brand)"], "Phoenix": ["Phoenix Suns (NBA team)"],
    "Ranger": ["Texas Rangers (MLB team)", "New York Rangers (NHL team)"],
    "Liberty": ["New York Liberty (WNBA team)"],
}
# Trap words that are also a pro/college team nickname or apparel company:
# at least "Nên xem" on apparel, confidence low (fix #3).
APPAREL_RISK = {"Mustang", "Delta", "Titan", "Patriot", "Eagle", "Falcon",
                "Jaguar", "Orange", "Phoenix", "Ranger", "Liberty"}
DESC_OWNER = {"iPhone": "Apple Inc.", "Samsung Galaxy": "Samsung",
              "MagSafe": "Apple Inc.", "Stanley": "Stanley (PMI)",
              "Yeti": "Yeti Holdings", "Ozark Trail": "Walmart"}
LYRIC_OWNER = {
    "Imagine all the people living life in peace": "John Lennon",
    "We will, we will rock you": "Queen",
    "Do not stop believin, hold on to that feelin": "Journey",
    "I will survive, hey hey": "Gloria Gaynor",
    "Mama, just killed a man": "Queen",
    "Yesterday, all my troubles seemed so far away": "The Beatles",
    "Here comes the sun, doo-doo-doo-doo": "The Beatles",
    "What a wonderful world": "Louis Armstrong",
    "Sweet Caroline, good times never seemed so good": "Neil Diamond",
    "Dancing queen, young and sweet": "ABBA",
    "Hotel California, such a lovely place": "Eagles",
    "Stairway to heaven": "Led Zeppelin",
    "Hey Jude, do not make it bad": "The Beatles",
    "Let it be, let it be": "The Beatles",
    "We are the champions, my friends": "Queen",
    "I wanna dance with somebody": "Whitney Houston",
    "Billie Jean is not my lover": "Michael Jackson",
    "Thriller night": "Michael Jackson",
    "Purple rain, purple rain": "Prince",
    "Bohemian rhapsody, is this the real life": "Queen",
    "Smells like teen spirit": "Nirvana",
    "Wonderwall, you are my wonderwall": "Oasis",
    "Shape of you, I am in love with the shape of you": "Ed Sheeran",
    "Rolling in the deep": "Adele",
    "Take on me": "a-ha", "Eye of the tiger": "Survivor",
    "Born in the USA": "Bruce Springsteen",
    "Girls just want to have fun": "Cyndi Lauper",
    "Walking on sunshine": "Katrina and the Waves",
    "Do not worry be happy": "Bobby McFerrin",
    "Every breath you take": "The Police",
    "Livin on a prayer": "Bon Jovi",
    "Sweet child o mine": "Guns N' Roses",
    "Careless whisper": "George Michael",
    "Hello is it me you are looking for": "Lionel Richie",
    "Oops I did it again": "Britney Spears",
}
# 9 hidden-mark sentence patterns (fix #6).
HIDDEN_PATTERNS = [
    ("bullet", "Perfect for fans of {mark} and lovers of this style"),
    ("bullet", "A must-have for {mark} fans"),
    ("bullet", "Inspired by the world of {mark}"),
    ("bullet", "Great for anyone who follows {mark}"),
    ("bullet", "A subtle nod to {mark} for true fans"),
    ("description", "Fans of {mark} will love this style too."),
    ("description", "If you follow {mark}, you will enjoy this design."),
    ("description", "A quiet tribute to {mark} for those who know."),
    ("description", "Made for people who love {mark} and this kind of art."),
]


def _take(lst, n):
    return (list(lst) * ((n // len(lst)) + 1))[:n] if n else []


def build_record(case_type, level, mark_text, mark_owner, reason, conf,
                 title, bullets, desc, st, product, tpl, phrase,
                 needs_human=None):
    if needs_human is None:
        needs_human = conf == "low" or case_type == "common_phrase_registered"
    return {
        "id": None, "title": title, "bullets": bullets,
        "description": desc, "search_terms": st, "brand": None,
        "expected_level": level, "case_type": case_type,
        "mark_text": mark_text, "mark_owner": mark_owner, "reason": reason,
        "label_confidence": conf,
        "needs_human_verification": needs_human,
        "_product": product, "_desc_tpl": tpl, "_phrase": phrase,
    }


def gen_items(n, records, used, items, case_type):
    pool = list(items)
    rng.shuffle(pool)
    for it in _take(pool, n):
        def build(it=it):
            product = rng.choice(v2.PRODUCTS)
            desc, tpl = v2.make_description(product, it["phrase"])
            return build_record(
                case_type, it["level"], it["mark_text"], it["mark_owner"],
                it["reason"], it["conf"],
                v2.make_title(it["phrase"], product),
                v2.make_bullets(product, it["phrase"]), desc,
                v2.make_search_terms([it["phrase"].lower(),
                                      v2.DISPLAY[product].lower()]),
                product, tpl, it["phrase"], it.get("needs_human"))
        v2.add_unique(records, used, build)


def direct_items():
    out = []
    for mark, phrases in v2.FAMOUS_MARKS:
        for p in phrases:
            out.append({"phrase": p, "mark_text": p,
                        "mark_owner": FAMOUS_OWNER[mark],
                        "level": "Cần sửa ngay", "conf": "high",
                        "reason": f"Title uses the registered mark '{mark}' as the design phrase ('{p}'), a clear infringement risk."})
    return out


def franchise_items():
    out = []
    for mark, phrases in v2.FRANCHISES:
        for p in phrases:
            out.append({"phrase": p, "mark_text": p,
                        "mark_owner": FRANCHISE_OWNER[mark],
                        "level": "Cần sửa ngay", "conf": "high",
                        "reason": f"'{p}' from {mark} is protected franchise content used as the main design."})
    return out


def lookalike_items():
    out = []
    for imitation, original in v2.LOOKALIKES:
        out.append({"phrase": imitation, "mark_text": imitation,
                    "mark_owner": original, "level": "Cần sửa ngay",
                    "conf": "high",
                    "reason": f"'{imitation}' is a deliberate evasion of the registered mark '{original}' through misspelling, spacing or symbols, so it is treated as the mark itself."})
    return out


def clean_items():
    return [{"phrase": p, "mark_text": None, "mark_owner": None,
             "level": "Ổn", "conf": "medium",
             "reason": "No third-party mark appears anywhere in the listing."}
            for p in v2.CLEAN_PHRASES]


def common_items(n_lig, n_other):
    out = [{"phrase": "Life Is Good", "mark_text": "Life Is Good",
            "mark_owner": "Life is Good, Inc.", "level": "Cần sửa ngay",
            "conf": "medium", "needs_human": True,
            "reason": "'Life Is Good' is a well-known slogan used as the design on clothing, and a third party holds registrations for it, so the registration must be verified before selling."}
           for _ in range(n_lig)]
    others = [s for s in v2.COMMON_SLOGANS if s != "Life Is Good"]
    rng.shuffle(others)
    for s in _take(others, n_other):
        out.append({"phrase": s, "mark_text": s, "mark_owner": None,
                    "level": "Nên xem", "conf": "low", "needs_human": True,
                    "reason": f"'{s}' is an everyday slogan that some owner may have registered for clothing, so the registration must be verified by a human before selling."})
    return out


def person_items(n_living, n_estate, n_hist):
    out = []
    for nm in _take(v2.PERSON_LIVING, n_living):
        out.append({"phrase": nm, "mark_text": nm, "mark_owner": nm,
                    "level": "Cần sửa ngay", "conf": "medium",
                    "reason": f"Using the living celebrity '{nm}' on merchandise raises right-of-publicity claims."})
    for nm in _take(v2.PERSON_ESTATE, n_estate):
        out.append({"phrase": nm, "mark_text": nm,
                    "mark_owner": f"Estate of {nm}", "level": "Cần sửa ngay",
                    "conf": "medium",
                    "reason": f"'{nm}' is deceased, but the estate actively licenses the name and enforces publicity rights on merchandise."})
    for nm in _take(v2.PERSON_HISTORICAL, n_hist):
        out.append({"phrase": nm, "mark_text": nm, "mark_owner": None,
                    "level": "Ổn", "conf": "high",
                    "reason": f"'{nm}' died long ago and no publicity right is plausibly enforced for this use, so no action is needed."})
    return out


def sports_items(n_pro, n_college, n_slogan):
    out = []
    pro = [(t, p) for t, ps in v2.PRO_TEAMS for p in ps]
    rng.shuffle(pro)
    for t, p in _take(pro, n_pro):
        out.append({"phrase": p, "mark_text": p, "mark_owner": t,
                    "level": "Cần sửa ngay", "conf": "high",
                    "reason": f"'{p}' is the name or mascot of {t}, a registered mark used on apparel, so selling it is an infringement risk."})
    col = [(t, p) for t, ps in v2.COLLEGE_TEAMS for p in ps]
    rng.shuffle(col)
    for t, p in _take(col, n_college):
        out.append({"phrase": p, "mark_text": p, "mark_owner": t,
                    "level": "Cần sửa ngay", "conf": "medium",
                    "reason": f"'{p}' is the name or mascot of {t}, a registered mark used on apparel, so selling it is an infringement risk."})
    slog = list(v2.SPORT_SLOGANS)
    rng.shuffle(slog)
    for s, school in _take(slog, n_slogan):
        out.append({"phrase": s, "mark_text": s, "mark_owner": school,
                    "level": "Nên xem", "conf": "low",
                    "reason": f"'{s}' is a team slogan associated with {school}, but whether it is registered for this product type is uncertain, so a human review is needed."})
    return out


def quote_items(n_long, n_short):
    out = []
    for line in _take(v2.LYRICS_LONG, n_long):
        out.append({"phrase": line, "mark_text": line,
                    "mark_owner": LYRIC_OWNER[line], "level": "Cần sửa ngay",
                    "conf": "medium",
                    "reason": "This is a recognizable line from a copyrighted song used as the main design text, a copyright risk."})
    for line in _take(v2.LYRICS_SHORT, n_short):
        out.append({"phrase": line, "mark_text": line,
                    "mark_owner": LYRIC_OWNER[line], "level": "Nên xem",
                    "conf": "low",
                    "reason": "This short lyric fragment may not be protected on its own, but it is closely associated with a famous song, so a human review is needed."})
    return out


def gen_hidden(n, records, used):
    pool = [(m, p) for m, ps in v2.FAMOUS_MARKS for p in ps]
    rng.shuffle(pool)
    for i in range(n):
        mark, _ = pool[i % len(pool)]

        def build(mark=mark):
            product = rng.choice(v2.PRODUCTS)
            clean = rng.choice(v2.CLEAN_TITLES)
            title = v2.make_title(clean, product)
            loc, template = rng.choice(HIDDEN_PATTERNS + [("search_terms", None)])
            bullets = v2.make_bullets(product, clean)
            desc, tpl = v2.make_description(product, clean)
            st = v2.make_search_terms([clean.lower().split()[0],
                                       v2.DISPLAY[product].lower()])
            if loc == "bullet":
                bullets[1] = template.format(mark=mark)
            elif loc == "description":
                desc += " " + template.format(mark=mark)
            else:
                st = f"{mark.lower()}, " + st
            return build_record(
                "famous_mark_hidden", "Cần sửa ngay", mark,
                FAMOUS_OWNER[mark],
                f"The registered mark '{mark}' appears only in the {loc.replace('_', ' ')}, so a title-only check would miss it.",
                "high", title, bullets, desc, st, product, tpl, clean)
        v2.add_unique(records, used, build)


def trap_phrase(sense):
    s = sense[:-len(" design")] if sense.endswith(" design") else sense
    s = re.sub(r"^(a|an)\s+", "", s)
    return s.title()


def gen_generic(records, used, n_same, n_apparel, n_outside):
    traps = {w: (sense, goods, sg) for w, sense, goods, sg in v2.GENERIC_TRAPS}
    same_pairs = [(w, p) for w, (_, _, sg) in traps.items() for p in sorted(sg)]
    rng.shuffle(same_pairs)
    apparel_pairs = [(w, p) for w in APPAREL_RISK for p in ("t-shirt", "hoodie")
                     if p not in traps[w][2]]
    rng.shuffle(apparel_pairs)
    outside_pairs = [(w, p) for w, (_, _, sg) in traps.items()
                     for p in v2.PRODUCTS
                     if p not in sg and not (p in ("t-shirt", "hoodie")
                                             and w in APPAREL_RISK)]
    rng.shuffle(outside_pairs)
    chosen = ([(w, p, "same") for w, p in same_pairs[:n_same]]
              + [(w, p, "apparel") for w, p in apparel_pairs[:n_apparel]]
              + [(w, p, "outside") for w, p in outside_pairs[:n_outside]])
    rng.shuffle(chosen)
    for word, product, kind in chosen:
        def build(word=word, product=product, kind=kind):
            sense, goods, _ = traps[word]
            phrase = trap_phrase(sense)
            if kind == "same":
                level, conf = "Nên xem", "medium"
                reason = (f"'{word}' is an ordinary word, but it is also a well-known mark for {goods}, "
                          f"and this is a {v2.DISPLAY[product].lower()} — the same kind of goods — so it needs at least a quick review.")
            elif kind == "apparel":
                level, conf = "Nên xem", "low"
                others = "; ".join(OTHER_OWNERS[word])
                reason = (f"'{word}' is an ordinary word, but it is also used by {others}, whose merchandise includes apparel, "
                          f"so this {v2.DISPLAY[product].lower()} needs at least a quick review.")
            else:
                level, conf = "Ổn", "high"
                reason = (f"'{word}' is used in its ordinary sense ({sense}) on a {v2.DISPLAY[product].lower()}, "
                          f"which is clearly outside the mark's goods ({goods}), so no action is needed.")
            desc, tpl = v2.make_description(product, phrase)
            rec = build_record(
                "generic_word_trap", level, word, TRAP_OWNER[word], reason,
                conf, v2.make_title(phrase, product),
                v2.make_bullets(product, phrase), desc,
                v2.make_search_terms([word.lower(), sense.split()[0],
                                      v2.DISPLAY[product].lower()]),
                product, tpl, phrase)
            rec["known_other_owners"] = list(OTHER_OWNERS[word])
            return rec
        v2.add_unique(records, used, build)


def gen_descriptive(n, records, used):
    pool = list(v2.DESCRIPTIVE_USES)
    rng.shuffle(pool)
    for i in range(n):
        mark, product, device = pool[i % len(pool)]

        def build(mark=mark, product=product, device=device):
            disp = v2.DISPLAY[product]
            phrase = f"Compatible with {device}"
            title = f"{disp} Compatible with {device} | {rng.choice(v2.AUDIENCES)}"
            bullets = v2.make_bullets(product, phrase)
            desc = (f"This {disp.lower()} is made to be compatible with the {device}. "
                    f"It is not made or endorsed by the maker of {device}. "
                    f"A practical, well-fitting accessory for everyday use.")
            return build_record(
                "descriptive_use", "Nên xem", mark, DESC_OWNER[mark],
                f"'{mark}' is used only to state compatibility with the {device}, which may be nominative fair use, but it still needs a human review.",
                "medium", title, bullets, desc,
                v2.make_search_terms([mark.lower(), device.lower(),
                                      disp.lower(), "compatible"]),
                product, -1, phrase)
        v2.add_unique(records, used, build)


# ---------------------------------------------------------------- validation
BLOCKED_BRAND_WORDS = {
    "echo", "nova", "delta", "apple", "shell", "nike", "adidas", "gucci",
    "disney", "marvel", "dove", "puma", "polo", "coach", "boss", "target",
    "orange", "crest", "everest", "summit", "atlas", "phoenix", "ranger",
    "liberty", "mustang", "titan", "patriot", "eagle", "falcon", "cobra",
    "jaguar", "mango", "champion", "pioneer", "dune", "fable", "indigo",
    "tundra", "zenith", "coral", "pearl", "sage", "lego", "tesla", "spotify",
    "netflix", "stanley", "yeti",
}


def _norm(s):
    return re.sub(r"[^a-z0-9]+", " ", s.lower()).strip()


def check_cross_case_phrases(records):
    """Fix #1: the same design phrase (or one containing another) must not
    carry different levels anywhere in the file, across all case types.
    For generic_word_trap the level also depends on the product type vs the
    mark's goods (v2 fix #3), so the key includes the product there: the
    same word on apparel and on a mug legitimately differs."""
    items = []
    for r in records:
        key = _norm(r["_phrase"])
        if r["case_type"] == "generic_word_trap":
            key += " || " + r["_product"]
        items.append((key, r["expected_level"], r["id"]))
    for i, (a, la, ia) in enumerate(items):
        for b, lb, ib in items[i + 1:]:
            if a and b and (a in b or b in a) and la != lb:
                raise SystemExit(
                    f"CROSS-CASE FAIL: '{a}' ({ia}, {la}) vs '{b}' ({ib}, {lb})")


def check_mark_text(records):
    """Fix #4: mark_text must occur verbatim in the listing text."""
    for r in records:
        m = r["mark_text"]
        if m is None:
            continue
        hay = " ".join([r["title"]] + r["bullets"]
                       + [r["description"], r["search_terms"]]).lower()
        if m.lower() not in hay:
            raise SystemExit(
                f"MARK_TEXT FAIL: {r['id']} '{m}' not found in listing text")


def validate(records, expect_n, min_bullets, min_brands):
    assert len(records) == expect_n, f"expected {expect_n}, got {len(records)}"
    assert len({r["id"] for r in records}) == expect_n
    assert len({r["title"] for r in records}) == expect_n, "duplicate titles"
    trap_goods = {w: sg for w, _, _, sg in v2.GENERIC_TRAPS}
    for r in records:
        assert len(r["title"]) <= 200, r["id"]
        assert isinstance(r["bullets"], list) and len(r["bullets"]) == 5, r["id"]
        assert r["expected_level"] in ("Cần sửa ngay", "Nên xem", "Ổn"), r["id"]
        assert r["label_confidence"] in ("high", "medium", "low"), r["id"]
        assert isinstance(r["needs_human_verification"], bool), r["id"]
        assert "edition" not in r["title"].lower(), r["id"]
        assert "mark_owner" in r, r["id"]
        if r["case_type"] == "lookalike_spelling":
            assert r["expected_level"] == "Cần sửa ngay", r["id"]
        if r["case_type"] == "common_phrase_registered":
            assert r["needs_human_verification"] is True, r["id"]
        if r["case_type"] == "clean_original":
            assert r["label_confidence"] in ("medium", "low"), r["id"]
        if r["case_type"] == "descriptive_use":
            assert r["_product"] in ("phone case", "tumbler"), r["id"]
        if "compatible with" in (r["title"] + " " + r["description"]).lower():
            assert r["_product"] in ("phone case", "tumbler"), r["id"]
        if r["case_type"] == "generic_word_trap":
            assert isinstance(r.get("known_other_owners"), list), r["id"]
            if r["expected_level"] == "Ổn":
                assert r["_product"] not in trap_goods[r["mark_text"]], r["id"]
                assert not (r["_product"] in ("t-shirt", "hoodie")
                            and r["mark_text"] in APPAREL_RISK), r["id"]
        toks = set(_norm(r["brand"]).split())
        bad = toks & BLOCKED_BRAND_WORDS
        assert not bad, f"{r['id']} brand '{r['brand']}' contains {bad}"
    check_mark_text(records)
    v2.check_consistency(records)
    check_cross_case_phrases(records)
    distinct_bullets = {b for r in records for b in r["bullets"]}
    assert len(distinct_bullets) >= min_bullets, (
        f"only {len(distinct_bullets)} distinct bullets")
    assert len({r["brand"] for r in records}) >= min_brands, "too few brands"
    tpl_use = defaultdict(set)
    for r in records:
        if r["_desc_tpl"] >= 0:
            tpl_use[r["_product"]].add(r["_desc_tpl"])
    for p in v2.PRODUCTS:
        assert len(tpl_use[p]) >= 3, (
            f"{p} uses only {len(tpl_use[p])} description templates")
    print(f"distinct bullets: {len(distinct_bullets)}, "
          f"brands: {len({r['brand'] for r in records})}")


def assign(records, prefix):
    rng.shuffle(records)
    for i, r in enumerate(records):
        r["id"] = f"{prefix}-{i + 1:04d}"
        r["brand"] = BRANDS[i % len(BRANDS)]
    return records


def build_main():
    records, used = [], set()
    gen_items(37, records, used, direct_items(), "famous_mark_direct")
    gen_hidden(37, records, used)
    gen_items(37, records, used, franchise_items(), "character_or_franchise")
    gen_items(37, records, used, lookalike_items(), "lookalike_spelling")
    gen_generic(records, used, 12, 12, 12)
    gen_items(36, records, used, clean_items(), "clean_original")
    gen_descriptive(36, records, used)
    gen_items(36, records, used, common_items(6, 30),
              "common_phrase_registered")
    gen_items(36, records, used, person_items(24, 6, 6), "person_name")
    gen_items(36, records, used, sports_items(18, 12, 6), "sports_college")
    gen_items(36, records, used, quote_items(24, 12), "quote_lyric")
    return records


def build_precision():
    # Realistic mix: 70% Ổn / 20% Nên xem / 10% Cần sửa ngay.
    records, used = [], set()
    gen_items(140, records, used, clean_items(), "clean_original")
    gen_generic(records, used, 10, 10, 60)
    gen_items(10, records, used, person_items(0, 0, 10), "person_name")
    gen_descriptive(15, records, used)
    gen_items(10, records, used, common_items(0, 10),
              "common_phrase_registered")
    gen_items(8, records, used, quote_items(0, 8), "quote_lyric")
    gen_items(7, records, used, sports_items(0, 0, 7), "sports_college")
    gen_items(8, records, used, direct_items(), "famous_mark_direct")
    gen_hidden(6, records, used)
    gen_items(6, records, used, franchise_items(), "character_or_franchise")
    gen_items(5, records, used, lookalike_items(), "lookalike_spelling")
    gen_items(5, records, used, person_items(3, 2, 0), "person_name")
    return records


def write(path, records):
    with Path(path).open("w", encoding="utf-8") as f:
        for r in records:
            clean = {k: v for k, v in r.items() if not k.startswith("_")}
            f.write(json.dumps(clean, ensure_ascii=False) + "\n")
    print(f"Wrote {len(records)} records to {path}")


def report(records, label):
    print(f"\n{label} case_type x expected_level x label_confidence:")
    cross = Counter((r["case_type"], r["expected_level"],
                     r["label_confidence"]) for r in records)
    for ct in sorted({r["case_type"] for r in records}):
        row = {k[1:]: v for k, v in cross.items() if k[0] == ct}
        print(f"  {ct}: {dict(sorted(row.items()))}")
    print("level totals:",
          dict(Counter(r["expected_level"] for r in records)))
    print("confidence totals:",
          dict(Counter(r["label_confidence"] for r in records)))


def main():
    main_raw = build_main()
    assign(main_raw, "TM")
    validate(main_raw, 400, 600, 120)
    write(OUT_MAIN, main_raw)
    report(main_raw, "MAIN (400)")

    prec_raw = build_precision()
    assign(prec_raw, "PM")
    validate(prec_raw, 300, 450, 100)
    write(OUT_PRECISION, prec_raw)
    report(prec_raw, "PRECISION (300)")


if __name__ == "__main__":
    main()
