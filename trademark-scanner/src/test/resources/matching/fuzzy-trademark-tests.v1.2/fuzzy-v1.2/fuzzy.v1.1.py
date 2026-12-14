"""Fuzzy trademark matching v1.1, run AFTER normalise().

One pure function: fuzzy_candidates(text, marks) -> list[dict].
Standard library only. Deterministic. The only I/O is loading the
bundled wordlist (and, if present beside this file, the step-6
lexicons JSON) once at import.

What changed from v1
--------------------
(a) Dictionary-word gate. A mark token that is an ordinary English
    word is only flagged when the step-6 rule says so (see below).
    "supreme pizza" and "apple pie" do not flag; "supreme" with
    neutral words only flags at "Nên xem" + needs_lookup; an owner
    cue ("supreme streetwear") flags at "Cần sửa ngay".
    Wordlist: the ENABLE word list (Enhanced North American
    Benchmark LExicon), 172,823 words, compiled by Mendel Cooper
    with Alan Beale and formally released into the public domain
    ("The ENABLE master word list, WORD.LST, is herewith formally
    released into the Public Domain"). Bundled as
    english-words-enable.txt beside this file, byte-identical to
    enable1.txt from github.com/dolph/dictionary
    (sha256 3f16130220645692ed49c7134e24a18504c2ca55b3c012f7290e3e77c63b1a89).
    Licence/credit text: WORDLIST-LICENCE.txt in the same package.
    A small documented supplement covers ordinary words ENABLE
    lacks (French maison/saison/raison, the adjective tundral,
    the proper names madison/jason) plus the lexicon mark tokens.
(b) Plural/possessive strip for matching: nikes, nike's (the
    apostrophe vanishes in normalise(), giving nikes) and
    adidases match the base marks Nike/Adidas. The strip only
    applies when the base is a known mark token being compared,
    and a plural form that is itself a dictionary word
    (apples, champions, orchids) never auto-flags: it is routed
    through the step-6 gate like the exact ordinary word, so
    "apples pie" is suppressed, "apples gift" is "Nên xem" and
    "apples smartphone" is "Cần sửa ngay".
(c) ORDINARY_CONTEXT is gone. Ordinary/owner cues come from
    step6-context-lexicons.v1.1.json (embedded below; the JSON
    file beside this module, if present, overrides the embedded
    copy). Neutral words (gift, lover, vibes, winter, jacket,
    tote bag, ...) never count for either side, so
    "tundra vibes winter jacket" and "orchid lover gift" are
    "Nên xem" + needs_lookup, not cleared and not "Cần sửa ngay".

Step-6 rule (guideline v1.2, as operationalised by the lexicons)
-----------------------------------------------------------------
For an exact or plural dictionary-word mark token, in the same
field/text:
  owner cue present        -> "Cần sửa ngay" if the mark is famous
                              (famous_mark or famous_in_apparel)
                              or the other token of a multi-word
                              mark corroborates it, else
                              "Nên xem" + needs_lookup.
                              An owner cue overrides any ordinary
                              cue in the same text.
  ordinary cue, no owner   -> suppressed ("Ổn"), UNLESS
                              famous_in_apparel and an apparel
                              product token is present, in which
                              case "Nên xem" + needs_lookup (a
                              known apparel mark / team nickname
                              on a shirt is not cleared by an
                              ordinary cue alone).
  no cue either way        -> "Nên xem" + needs_lookup (mark alone,
                              or mark + neutral words only).
A dictionary-word mark with no lexicon entry can never clear to
"Ổn" here (no ordinary cues are known for it): owner cue ->
"Nên xem" + needs_lookup, otherwise "Nên xem" + needs_lookup.
Add a lexicon entry to clear it. That is deliberate: absence of
evidence is a lookup, not a clearance and not a "Cần sửa ngay".

Fuzzy layer (unchanged thresholds from v1)
-----------------------------------------
Length thresholds on the compared mark string (spaces removed):
<= 5: distance 0 only; 6-8: distance <= 1; 9+: distance <= 2.
Plus a Jaro-Winkler floor of 0.80 (sanity floor, not a separator).
A lone token that is a dictionary word and is not the exact/plural
mark token does not fuzzy-flag ("mason" ~ maison, "orchard" ~
orchid); corroboration by the other token of a multi-word mark
("orchid mason") or a generic owner cue still flags it, at
"Nên xem" for a lone dictionary neighbour with an owner cue and
at the full-window level inside a multi-word window.
The generic token "air" never flags alone; it only counts inside
the full "Kestrel Air" window.

Input contract: `text` is already normalised by normalise.py
(lowercase, accents/homoglyphs/leet folded, repeated letters
collapsed, punctuation as spaces, apostrophes removed), so
"apple pie" arrives as "aple pie" and "supreme pizza" as
"supreme piza". Marks, lexicon cues and the wordlist are folded
into the same normalised space here. As a convenience the text
tokens are folded the same way, so raw "apple pie" / "nike's
running" also work and give the same result; matched_span is
always reported in normalised space.

Each result: {mark, matched_span, matched_mark, edit_distance,
jaro_winkler, level_hint, needs_lookup, match_type,
dictionary_word, cue_found, reason}. At most one result per mark
(full multi-word window preferred, then lowest distance, then
highest Jaro-Winkler). Suppressed ("Ổn") matches are not returned.
"""

import json
import os
from functools import lru_cache

LEVEL_FIX = "Cần sửa ngay"
LEVEL_REVIEW = "Nên xem"
LEVEL_OK = "Ổn"

WORDLIST_FILENAME = "english-words-enable.txt"
LEXICONS_FILENAME = "step6-context-lexicons.v1.1.json"
WORDLIST_SOURCE = (
    "ENABLE word list (Enhanced North American Benchmark LExicon), "
    "172,823 words, compiled by Mendel Cooper with Alan Beale, "
    "formally released into the public domain; bundled file is "
    "byte-identical to enable1.txt from github.com/dolph/dictionary "
    "(sha256 3f16130220645692ed49c7134e24a18504c2ca55b3c012f7290e3e77c63b1a89)"
)

# Ordinary words ENABLE lacks (French maison/saison/raison, the
# adjective tundral, proper names madison/jason), plus the v1
# starter ordinary-word list as a fallback if the bundled ENABLE
# file is missing. With the wordlist present this supplement is
# almost entirely redundant; without it the gate is degraded
# (WORDLIST_LOADED is False) but does not collapse. Lexicon mark
# tokens are added separately at load time.
SUPPLEMENT_WORDS = frozenset("""
    maison maisons saison raison tundral madison jason
    about above across adult after again against alpine also animal
    apple arctic area around art artwork autumn avenue baby back
    bag barn beach bear bears bee bird birds black blue botanical
    bouquet branch bride brown care caribou chair cider cliff clip
    coffee coastal color colour common conservation corsage cotton
    cup cute design dog door dwarf endangered evening exotic fair
    family farm farmland feather feathers female fern field fir
    fireweed flower floral forest fox frozen garden garland gate
    gift golden grass green greenhouse grey groom growing habitat
    hair hairstyle heir hike hillside home hoodie house humidity
    hybrid jar jason jungle juvenile lake leaves lei liaison lichen
    lowland madison magenta male marsh marshland mason masons
    meadow moorland morning mountainside mug native nest nestlings
    north northern orchard orchids orchil orchis organic pair
    permafrost petals photograph pink plain plains plant plants
    plumage polar poppy poster pot prey print protected purple rain
    rainforest rare red reindeer reserve river riverbank road rock
    roof roots rose russet saison savanna seashore shade shirt shop
    sir slate snow snowy soil speckled spring stair stem stone
    summer sunlight tail talons thermal tower trail tropical
    tundral tundras vase violet village vintage voles watering
    wedding wetland white wild wildlife willow wind window winter
    woodland wreath yellow airs airy aired aria flair lair liar
    rail rain aid aim ail kestrels maison maisons mansion raison
    velour vexer zoril
    """.split())

# Mark tokens too generic to flag alone (only inside a full window).
GENERIC_TOKENS = frozenset({"air"})

# Apparel product tokens for the famous_in_apparel rule, in
# normalised space (hoodie -> hodie). Product words that are not
# apparel (mug, poster, tote bag, sticker, canvas) are absent.
APPAREL_TOKENS = frozenset({
    "shirt", "hodie", "jacket", "sweatshirt", "tee", "cap", "hat",
    "apparel", "clothing", "sneakers", "shoes", "tracksuit",
    "crewneck", "pulover", "socks",
})
APPAREL_PHRASES = (("tank", "top"), ("t", "shirt"))

FUNCTION_WORDS = frozenset({
    "a", "an", "the", "in", "of", "on", "over", "with", "at",
    "and", "for", "by", "to", "from", "into", "under", "above",
})

# Embedded copy of step6-context-lexicons.v1.1.json. If that file
# sits beside this module it is loaded instead, so the lexicons
# can be updated without editing code.
_EMBEDDED_LEXICONS_JSON = r'''{
  "version": "step6-context-lexicons v1.1",
  "guideline": "labelling guideline v1.2 step 6 (ordinary meaning); attached guideline file is headed v1.1 inside despite v1.2 filename",
  "owner_policy": "No owner is named. Every entry: owner: unverified. famous_mark and apparel_risk are labelling assumptions for synthetic tests and must be replaced by a verified mark record before production use.",
  "matching": "Match cues as whole words/phrases in normalised text (lowercase, punctuation as spaces), in the same field as the mark. A cue containing the mark itself is never used. Neutral words never count for either side, however many of them appear.",
  "decision_rule": {
    "owner_cue_present": "Can sua ngay if famous_mark, else Nen xem + needs_lookup (owner cue overrides any ordinary-meaning cue in the same text)",
    "ordinary_cue_and_no_owner_cue": "On, needs_lookup=false",
    "no_cue_either_way": "Nen xem + needs_lookup=true (mark alone, or mark + neutral words only)",
    "apparel_risk": "Does not override an ordinary-meaning cue and does not by itself raise a neutral text above Nen xem; it prioritises the lookup when the product is apparel. A known apparel mark presented as a brand is caught by the owner-cue branch, not by apparel_risk alone.",
    "levels_vi": {
      "fix_now": "Cần sửa ngay",
      "review": "Nên xem",
      "ok": "Ổn"
    },
    "famous_in_apparel": "If famous_in_apparel is true and an apparel product token is present (shirt, hoodie, jacket, sweatshirt, tee, cap, hat, apparel, clothing, sneakers, shoes, tracksuit, crewneck, pullover, tank top, socks), an ordinary-meaning cue alone does not clear the listing to On: it stays Nen xem + needs_lookup (guideline step 6: a known apparel mark or team nickname on a shirt). With no apparel token, an ordinary cue still clears to On. An owner cue still overrides to Can sua ngay when famous_mark or famous_in_apparel is true, else Nen xem + needs_lookup."
  },
  "generic_neutral_cues": {
    "gift_occasion": [
      "gift",
      "gifts",
      "lover",
      "lovers",
      "mom",
      "dad",
      "mother",
      "father",
      "birthday",
      "funny",
      "vibes",
      "vibe",
      "cute",
      "aesthetic",
      "love",
      "loved",
      "happy",
      "best",
      "favorite",
      "favourite",
      "fan",
      "obsessed",
      "christmas",
      "halloween",
      "valentine",
      "anniversary",
      "wedding",
      "baby shower",
      "thank you"
    ],
    "product": [
      "tote bag",
      "jacket",
      "mug",
      "t-shirt",
      "shirt",
      "hoodie",
      "poster",
      "sticker",
      "phone case",
      "tumbler",
      "bag",
      "sweatshirt",
      "tank top",
      "hat",
      "cap",
      "notebook",
      "pillow",
      "blanket",
      "socks",
      "crewneck",
      "pullover",
      "canvas",
      "print",
      "design",
      "graphic",
      "artwork",
      "illustration",
      "apparel",
      "clothing"
    ],
    "audience_size": [
      "women",
      "men",
      "kids",
      "unisex",
      "girls",
      "boys",
      "ladies",
      "adult",
      "youth",
      "small",
      "large",
      "oversized"
    ],
    "colour_season_style": [
      "red",
      "blue",
      "green",
      "pink",
      "purple",
      "black",
      "white",
      "gold",
      "silver",
      "winter",
      "summer",
      "spring",
      "autumn",
      "fall",
      "vintage",
      "retro",
      "wild",
      "nature",
      "floral",
      "beautiful",
      "lovely",
      "cool",
      "awesome",
      "trending",
      "popular",
      "premium",
      "handmade",
      "custom",
      "personalized",
      "new",
      "sale",
      "perfect",
      "great",
      "amazing",
      "boho",
      "minimalist",
      "rustic"
    ]
  },
  "generic_neutral_rule": "NEUTRAL for every word: never ordinary-meaning evidence, never owner evidence, however many appear. Includes gift/occasion words (gift, lover, mom, birthday, funny, vibes), product words (tote bag, jacket, mug), audience, colour, season and style words. 'fan' alone is neutral (an enthusiast); only 'fan club' / official merchandise phrasing is an owner cue.",
  "generic_owner_cues": [
    "official",
    "logo",
    "authentic",
    "licensed",
    "merchandise",
    "merch",
    "fan club",
    "brand store",
    "authorized retailer",
    "trademark",
    "team store",
    "official store",
    "sponsored by"
  ],
  "words": [
    {
      "mark": "delta",
      "ordinary_sense": "river mouth / triangle / Greek letter",
      "ordinary_meaning_cues": [
        "river",
        "riverbank",
        "wetland",
        "marsh",
        "estuary",
        "triangle",
        "greek letter",
        "sediment",
        "alluvial",
        "bayou"
      ],
      "owner_cues": [
        "airline",
        "flight crew",
        "airport lounge",
        "frequent flyer",
        "boarding pass",
        "aircraft livery"
      ],
      "apparel_risk": true,
      "famous_mark": true,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "apple",
      "ordinary_sense": "fruit / tree",
      "ordinary_meaning_cues": [
        "orchard",
        "fruit",
        "pie",
        "cider",
        "harvest",
        "blossom",
        "tree",
        "seeds",
        "crisp",
        "gala"
      ],
      "owner_cues": [
        "smartphone",
        "laptop",
        "tablet",
        "app store",
        "operating system",
        "tech support",
        "device repair"
      ],
      "apparel_risk": true,
      "famous_mark": true,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "champion",
      "ordinary_sense": "winner of a contest",
      "ordinary_meaning_cues": [
        "winner",
        "trophy",
        "medal",
        "tournament",
        "race winner",
        "title holder",
        "victory lap",
        "podium",
        "contest",
        "defending"
      ],
      "owner_cues": [
        "sportswear",
        "sports brand",
        "athletic brand",
        "athletic wear",
        "sportswear label"
      ],
      "apparel_risk": true,
      "famous_mark": true,
      "owner": "owner: unverified",
      "famous_in_apparel": true
    },
    {
      "mark": "summit",
      "ordinary_sense": "mountain top / meeting of leaders",
      "ordinary_meaning_cues": [
        "mountain",
        "peak",
        "climb",
        "climbing",
        "trailhead",
        "altitude",
        "ridge",
        "hikers",
        "leaders meeting",
        "mountaineer"
      ],
      "owner_cues": [
        "outdoor retailer",
        "gear brand",
        "outdoor gear store",
        "climbing equipment brand"
      ],
      "apparel_risk": true,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "orchid",
      "ordinary_sense": "flowering plant",
      "ordinary_meaning_cues": [
        "blooming",
        "petals",
        "greenhouse",
        "botanical",
        "lei",
        "corsage",
        "stem",
        "roots",
        "epiphyte",
        "cultivar",
        "flower",
        "plant"
      ],
      "owner_cues": [
        "maison",
        "luxury fashion house",
        "perfume line",
        "fashion collection launch",
        "haute couture"
      ],
      "apparel_risk": true,
      "famous_mark": true,
      "owner": "owner: unverified",
      "famous_in_apparel": true
    },
    {
      "mark": "tundra",
      "ordinary_sense": "treeless Arctic plain",
      "ordinary_meaning_cues": [
        "permafrost",
        "arctic plain",
        "caribou",
        "lichen",
        "biome",
        "treeless",
        "sedge",
        "musk oxen",
        "ptarmigan",
        "ecosystem"
      ],
      "owner_cues": [
        "streaming",
        "original series",
        "pickup truck",
        "truck model",
        "off road truck",
        "tv series"
      ],
      "apparel_risk": true,
      "famous_mark": true,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "pioneer",
      "ordinary_sense": "early settler / trailblazer",
      "ordinary_meaning_cues": [
        "settler",
        "wagon",
        "frontier",
        "homestead",
        "trailblazer",
        "expedition",
        "prairie",
        "covered wagon",
        "homesteader"
      ],
      "owner_cues": [
        "car audio",
        "dj equipment",
        "electronics brand",
        "speaker system",
        "head unit"
      ],
      "apparel_risk": false,
      "famous_mark": true,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "atlas",
      "ordinary_sense": "book of maps / mythological figure",
      "ordinary_meaning_cues": [
        "maps",
        "map book",
        "cartography",
        "globe",
        "geography",
        "world maps",
        "mythology",
        "holding up the sky",
        "continents"
      ],
      "owner_cues": [
        "moving company",
        "van lines",
        "publishing house",
        "travel guide publisher"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "eagle",
      "ordinary_sense": "bird of prey",
      "ordinary_meaning_cues": [
        "bird",
        "talons",
        "nest",
        "soaring",
        "beak",
        "feathers",
        "raptor",
        "eyrie",
        "hunting",
        "wings"
      ],
      "owner_cues": [
        "football team",
        "team mascot",
        "stadium",
        "quarterback",
        "touchdown"
      ],
      "apparel_risk": true,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": true
    },
    {
      "mark": "falcon",
      "ordinary_sense": "bird of prey",
      "ordinary_meaning_cues": [
        "bird",
        "talons",
        "stoop",
        "prey",
        "feathers",
        "raptor",
        "nesting",
        "cliff nest",
        "hunting"
      ],
      "owner_cues": [
        "football team",
        "team mascot",
        "stadium",
        "quarterback",
        "touchdown"
      ],
      "apparel_risk": true,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": true
    },
    {
      "mark": "phoenix",
      "ordinary_sense": "mythical bird rising from ashes / city name in plain geographic use",
      "ordinary_meaning_cues": [
        "ashes",
        "rebirth",
        "mythology",
        "rising",
        "flames",
        "legendary bird",
        "renewal",
        "mythical"
      ],
      "owner_cues": [
        "basketball team",
        "team mascot",
        "arena",
        "point guard",
        "slam dunk"
      ],
      "apparel_risk": true,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": true
    },
    {
      "mark": "titan",
      "ordinary_sense": "mythological giant / very large thing",
      "ordinary_meaning_cues": [
        "mythology",
        "giant",
        "greek myth",
        "colossal",
        "olympus",
        "ancient gods"
      ],
      "owner_cues": [
        "football team",
        "team mascot",
        "stadium",
        "linebacker",
        "touchdown"
      ],
      "apparel_risk": true,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": true
    },
    {
      "mark": "mustang",
      "ordinary_sense": "roaming",
      "ordinary_meaning_cues": [
        "roaming",
        "horse",
        "stallion",
        "mare",
        "herd",
        "prairie",
        "galloping",
        "mane",
        "foal"
      ],
      "owner_cues": [
        "sports car",
        "convertible",
        "v8 engine",
        "muscle car",
        "car model",
        "dealership"
      ],
      "apparel_risk": true,
      "famous_mark": true,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "jaguar",
      "ordinary_sense": "big cat",
      "ordinary_meaning_cues": [
        "big cat",
        "rainforest",
        "spots",
        "jungle",
        "predator",
        "paws",
        "wildlife",
        "rosette"
      ],
      "owner_cues": [
        "luxury car",
        "sedan",
        "car model",
        "dealership",
        "sports car"
      ],
      "apparel_risk": true,
      "famous_mark": true,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "puma",
      "ordinary_sense": "big cat / cougar",
      "ordinary_meaning_cues": [
        "big cat",
        "cougar",
        "mountain lion",
        "predator",
        "paws",
        "wildlife",
        "habitat",
        "cub"
      ],
      "owner_cues": [
        "sneakers",
        "running shoes",
        "sportswear",
        "athletic shoes",
        "shoe brand"
      ],
      "apparel_risk": true,
      "famous_mark": true,
      "owner": "owner: unverified",
      "famous_in_apparel": true
    },
    {
      "mark": "polo",
      "ordinary_sense": "horseback ball sport / collared shirt style",
      "ordinary_meaning_cues": [
        "horse",
        "mallet",
        "chukker",
        "equestrian",
        "pony",
        "match",
        "field",
        "rider"
      ],
      "owner_cues": [
        "luxury fashion",
        "designer label",
        "fashion house",
        "runway label",
        "fragrance line"
      ],
      "apparel_risk": true,
      "famous_mark": true,
      "owner": "owner: unverified",
      "famous_in_apparel": true
    },
    {
      "mark": "coach",
      "ordinary_sense": "trainer / horse-drawn carriage",
      "ordinary_meaning_cues": [
        "trainer",
        "training",
        "team practice",
        "whistle",
        "carriage",
        "horses",
        "mentor",
        "sideline"
      ],
      "owner_cues": [
        "handbag",
        "leather handbag",
        "designer label",
        "leather goods",
        "fashion house"
      ],
      "apparel_risk": true,
      "famous_mark": true,
      "owner": "owner: unverified",
      "famous_in_apparel": true
    },
    {
      "mark": "target",
      "ordinary_sense": "aim / mark to hit",
      "ordinary_meaning_cues": [
        "archery",
        "bullseye",
        "aim",
        "arrow",
        "shooting range",
        "dartboard",
        "marksmanship"
      ],
      "owner_cues": [
        "retail store",
        "department store",
        "shopping cart",
        "store pickup",
        "retail chain"
      ],
      "apparel_risk": true,
      "famous_mark": true,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "dove",
      "ordinary_sense": "bird / symbol of peace",
      "ordinary_meaning_cues": [
        "bird",
        "peace",
        "olive branch",
        "feathers",
        "cooing",
        "nest",
        "wings",
        "gentle bird"
      ],
      "owner_cues": [
        "soap",
        "body wash",
        "skincare",
        "beauty brand",
        "shampoo"
      ],
      "apparel_risk": false,
      "famous_mark": true,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "mango",
      "ordinary_sense": "tropical fruit",
      "ordinary_meaning_cues": [
        "fruit",
        "smoothie",
        "tropical fruit",
        "juice",
        "ripe",
        "orchard",
        "salsa",
        "sorbet"
      ],
      "owner_cues": [
        "fashion retailer",
        "fashion store",
        "fashion label",
        "retail chain"
      ],
      "apparel_risk": true,
      "famous_mark": true,
      "owner": "owner: unverified",
      "famous_in_apparel": true
    },
    {
      "mark": "orange",
      "ordinary_sense": "fruit / colour name in plain descriptive use",
      "ordinary_meaning_cues": [
        "fruit",
        "juice",
        "grove",
        "citrus",
        "peel",
        "orchard",
        "zest",
        "marmalade"
      ],
      "owner_cues": [
        "telecom",
        "mobile network",
        "phone carrier",
        "broadband provider"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "crest",
      "ordinary_sense": "top of a hill or wave / heraldic emblem",
      "ordinary_meaning_cues": [
        "hilltop",
        "wave top",
        "ridge",
        "summit ridge",
        "heraldic",
        "coat of arms",
        "feather tuft"
      ],
      "owner_cues": [
        "toothpaste",
        "dental care",
        "mouthwash",
        "oral care brand"
      ],
      "apparel_risk": false,
      "famous_mark": true,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "crown",
      "ordinary_sense": "royal headpiece / top part",
      "ordinary_meaning_cues": [
        "king",
        "queen",
        "royal",
        "throne",
        "jewels",
        "monarchy",
        "coronation",
        "prince",
        "princess"
      ],
      "owner_cues": [
        "casino",
        "gambling",
        "betting",
        "casino resort"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "liberty",
      "ordinary_sense": "freedom / statue in plain civic use",
      "ordinary_meaning_cues": [
        "freedom",
        "statue",
        "independence",
        "torch",
        "harbor statue",
        "civic",
        "rights"
      ],
      "owner_cues": [
        "insurance",
        "insurance company",
        "insurance policy",
        "insurance agent"
      ],
      "apparel_risk": true,
      "famous_mark": true,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "victory",
      "ordinary_sense": "winning",
      "ordinary_meaning_cues": [
        "winning",
        "triumph",
        "battle won",
        "celebration of winning",
        "trophy",
        "conquest"
      ],
      "owner_cues": [
        "motorcycle",
        "motorcycle brand",
        "cruiser bike",
        "dealership"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "legend",
      "ordinary_sense": "traditional story / famous person in plain use",
      "ordinary_meaning_cues": [
        "folklore",
        "myth",
        "story",
        "tale",
        "storytelling",
        "ancient tale",
        "hero of story"
      ],
      "owner_cues": [
        "car model",
        "luxury sedan",
        "dealership",
        "automobile"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "hero",
      "ordinary_sense": "admired brave person / sandwich in plain use",
      "ordinary_meaning_cues": [
        "brave",
        "rescue",
        "firefighter",
        "courage",
        "sandwich",
        "lifesaver",
        "bravery"
      ],
      "owner_cues": [
        "motorcycle",
        "motorcycle brand",
        "scooter brand",
        "dealership"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "warrior",
      "ordinary_sense": "fighter",
      "ordinary_meaning_cues": [
        "fighter",
        "battle",
        "sword",
        "shield",
        "armor",
        "ancient fighter",
        "combat"
      ],
      "owner_cues": [
        "basketball team",
        "team mascot",
        "arena",
        "point guard"
      ],
      "apparel_risk": true,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": true
    },
    {
      "mark": "ranger",
      "ordinary_sense": "park warden / soldier",
      "ordinary_meaning_cues": [
        "forest warden",
        "forest",
        "national park",
        "trail patrol",
        "warden",
        "conservation officer"
      ],
      "owner_cues": [
        "hockey team",
        "baseball team",
        "team mascot",
        "stadium",
        "arena"
      ],
      "apparel_risk": true,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": true
    },
    {
      "mark": "hunter",
      "ordinary_sense": "person who hunts",
      "ordinary_meaning_cues": [
        "hunting",
        "deer",
        "bow",
        "rifle",
        "tracking",
        "deer stand",
        "woodsman",
        "duck hunting"
      ],
      "owner_cues": [
        "rain boots",
        "wellington boots",
        "boot brand",
        "footwear brand"
      ],
      "apparel_risk": true,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "wolf",
      "ordinary_sense": "wild canine",
      "ordinary_meaning_cues": [
        "pack",
        "howling",
        "forest",
        "predator",
        "den",
        "pup",
        "wildlife",
        "alpha of the pack"
      ],
      "owner_cues": [
        "basketball team",
        "team mascot",
        "arena",
        "point guard"
      ],
      "apparel_risk": true,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": true
    },
    {
      "mark": "tiger",
      "ordinary_sense": "big cat",
      "ordinary_meaning_cues": [
        "big cat",
        "stripes",
        "jungle",
        "predator",
        "cub",
        "wildlife",
        "safari animal",
        "roar"
      ],
      "owner_cues": [
        "baseball team",
        "team mascot",
        "stadium",
        "home run"
      ],
      "apparel_risk": true,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": true
    },
    {
      "mark": "lion",
      "ordinary_sense": "big cat",
      "ordinary_meaning_cues": [
        "big cat",
        "mane",
        "savanna",
        "pride",
        "roar",
        "cub",
        "wildlife",
        "safari animal"
      ],
      "owner_cues": [
        "football team",
        "team mascot",
        "stadium",
        "touchdown"
      ],
      "apparel_risk": true,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": true
    },
    {
      "mark": "panther",
      "ordinary_sense": "big cat",
      "ordinary_meaning_cues": [
        "big cat",
        "jungle",
        "predator",
        "paws",
        "wildlife",
        "rainforest",
        "cub"
      ],
      "owner_cues": [
        "football team",
        "hockey team",
        "team mascot",
        "stadium"
      ],
      "apparel_risk": true,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": true
    },
    {
      "mark": "raven",
      "ordinary_sense": "black bird in plain descriptive use",
      "ordinary_meaning_cues": [
        "bird",
        "feathers",
        "cawing",
        "nest",
        "beak",
        "wings",
        "corvid"
      ],
      "owner_cues": [
        "football team",
        "team mascot",
        "stadium",
        "touchdown"
      ],
      "apparel_risk": true,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": true
    },
    {
      "mark": "cardinal",
      "ordinary_sense": "songbird / church official / direction in plain use",
      "ordinary_meaning_cues": [
        "songbird",
        "bird",
        "feathers",
        "nest",
        "perched",
        "bishop",
        "church",
        "directions"
      ],
      "owner_cues": [
        "baseball team",
        "football team",
        "team mascot",
        "stadium",
        "home run"
      ],
      "apparel_risk": true,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": true
    },
    {
      "mark": "kestrel",
      "ordinary_sense": "small falcon",
      "ordinary_meaning_cues": [
        "falcon",
        "hovering",
        "meadow",
        "talons",
        "prey",
        "nest",
        "bird",
        "feathers",
        "voles"
      ],
      "owner_cues": [
        "airline",
        "flight crew",
        "boarding pass",
        "aircraft livery",
        "frequent flyer"
      ],
      "apparel_risk": false,
      "famous_mark": true,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "willow",
      "ordinary_sense": "tree",
      "ordinary_meaning_cues": [
        "tree",
        "branches",
        "riverbank",
        "weeping",
        "leaves",
        "shade tree",
        "catkins"
      ],
      "owner_cues": [
        "furniture brand",
        "home goods retailer",
        "furniture store"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "maple",
      "ordinary_sense": "tree / syrup",
      "ordinary_meaning_cues": [
        "tree",
        "leaves",
        "syrup",
        "sap",
        "forest",
        "fallen leaves",
        "wood"
      ],
      "owner_cues": [
        "furniture brand",
        "flooring brand",
        "lumber company"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "rose",
      "ordinary_sense": "flower / plant",
      "ordinary_meaning_cues": [
        "flower",
        "petals",
        "garden",
        "thorns",
        "bouquet",
        "stem",
        "blooming",
        "bush"
      ],
      "owner_cues": [
        "wine brand",
        "winery",
        "wine label",
        "vineyard"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "lily",
      "ordinary_sense": "flower",
      "ordinary_meaning_cues": [
        "flower",
        "petals",
        "pond",
        "blooming",
        "garden",
        "stem",
        "bulb",
        "fragrant flower"
      ],
      "owner_cues": [
        "fashion label",
        "fashion store",
        "designer label"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "iris",
      "ordinary_sense": "flower / part of the eye",
      "ordinary_meaning_cues": [
        "flower",
        "petals",
        "garden",
        "blooming",
        "eye",
        "pupil",
        "rhizome"
      ],
      "owner_cues": [
        "camera brand",
        "lens brand",
        "optics brand",
        "software brand"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "violet",
      "ordinary_sense": "flower / colour name in plain descriptive use",
      "ordinary_meaning_cues": [
        "flower",
        "petals",
        "garden",
        "blooming",
        "woodland flower",
        "leaves"
      ],
      "owner_cues": [
        "fashion label",
        "fashion store",
        "designer label"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "jasmine",
      "ordinary_sense": "fragrant flowering plant / rice",
      "ordinary_meaning_cues": [
        "flower",
        "fragrant",
        "vine",
        "blooming",
        "tea",
        "rice",
        "garden",
        "petals"
      ],
      "owner_cues": [
        "fashion label",
        "fashion store",
        "designer label"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "lotus",
      "ordinary_sense": "aquatic flower",
      "ordinary_meaning_cues": [
        "flower",
        "pond",
        "petals",
        "blooming",
        "lily pad",
        "aquatic plant",
        "seed pod"
      ],
      "owner_cues": [
        "yoga studio",
        "fitness brand",
        "activewear brand",
        "yoga wear"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "pearl",
      "ordinary_sense": "gem from an oyster",
      "ordinary_meaning_cues": [
        "oyster",
        "necklace",
        "gem",
        "shell",
        "diver",
        "strand",
        "jewelry making"
      ],
      "owner_cues": [
        "jewelry brand",
        "jewelry retailer",
        "luxury jewelry"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "ruby",
      "ordinary_sense": "red gemstone in plain descriptive use / programming language name in plain technical use",
      "ordinary_meaning_cues": [
        "gemstone",
        "gem",
        "jewel",
        "mineral",
        "crystal gem",
        "cut gem",
        "polished gem"
      ],
      "owner_cues": [
        "jewelry brand",
        "jewelry retailer",
        "luxury jewelry"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "diamond",
      "ordinary_sense": "gemstone / baseball field / card suit",
      "ordinary_meaning_cues": [
        "gemstone",
        "gem",
        "jewel",
        "baseball field",
        "card suit",
        "mineral",
        "sparkle gem"
      ],
      "owner_cues": [
        "jewelry brand",
        "jewelry retailer",
        "luxury jewelry",
        "baseball team"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "crystal",
      "ordinary_sense": "mineral / glass",
      "ordinary_meaning_cues": [
        "mineral",
        "quartz",
        "geode",
        "glassware",
        "formation",
        "gem",
        "cave"
      ],
      "owner_cues": [
        "cruise line",
        "cruise ship",
        "resort brand",
        "hotel brand"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "amber",
      "ordinary_sense": "fossilised resin / traffic-light colour in plain use",
      "ordinary_meaning_cues": [
        "resin",
        "fossil",
        "insect inclusion",
        "gem",
        "tree resin",
        "traffic light"
      ],
      "owner_cues": [
        "fashion label",
        "fashion store",
        "designer label"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "coral",
      "ordinary_sense": "marine invertebrate / reef",
      "ordinary_meaning_cues": [
        "reef",
        "ocean reef",
        "marine",
        "polyps",
        "snorkeling",
        "sea life",
        "atoll"
      ],
      "owner_cues": [
        "fashion label",
        "fashion store",
        "designer label"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "ocean",
      "ordinary_sense": "sea",
      "ordinary_meaning_cues": [
        "sea",
        "waves",
        "tide",
        "shore",
        "marine life",
        "deep sea",
        "coast",
        "surf"
      ],
      "owner_cues": [
        "cruise line",
        "airline",
        "shipping company",
        "resort brand"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "harbor",
      "ordinary_sense": "sheltered port",
      "ordinary_meaning_cues": [
        "port",
        "boats",
        "dock",
        "marina",
        "ships",
        "lighthouse",
        "pier",
        "anchorage"
      ],
      "owner_cues": [
        "hotel brand",
        "resort brand",
        "property developer",
        "real estate"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "canyon",
      "ordinary_sense": "deep gorge",
      "ordinary_meaning_cues": [
        "gorge",
        "cliffs",
        "river gorge",
        "rock walls",
        "desert gorge",
        "hiking trail",
        "ravine"
      ],
      "owner_cues": [
        "university",
        "college team",
        "campus store",
        "university bookstore"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "glacier",
      "ordinary_sense": "slow-moving ice mass",
      "ordinary_meaning_cues": [
        "ice",
        "icefield",
        "moraine",
        "crevasse",
        "iceberg calving",
        "frozen valley",
        "ice sheet"
      ],
      "owner_cues": [
        "water brand",
        "bottled water",
        "beverage brand"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "aurora",
      "ordinary_sense": "polar lights / dawn",
      "ordinary_meaning_cues": [
        "northern lights",
        "polar lights",
        "night sky",
        "dawn",
        "solar wind",
        "sky lights"
      ],
      "owner_cues": [
        "airline",
        "hotel brand",
        "cruise line",
        "university"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "eclipse",
      "ordinary_sense": "astronomical obscuring of sun or moon",
      "ordinary_meaning_cues": [
        "solar",
        "lunar",
        "moon shadow",
        "sun shadow",
        "astronomy",
        "totality",
        "corona"
      ],
      "owner_cues": [
        "car model",
        "sports car",
        "dealership",
        "automobile"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "comet",
      "ordinary_sense": "icy solar-system body with a tail",
      "ordinary_meaning_cues": [
        "tail",
        "orbit",
        "astronomy",
        "ice and dust",
        "night sky",
        "meteor shower"
      ],
      "owner_cues": [
        "cleaner brand",
        "cleaning powder",
        "household cleaner"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "anchor",
      "ordinary_sense": "ship's anchor / news presenter in plain use",
      "ordinary_meaning_cues": [
        "ship",
        "boat",
        "harbor",
        "mooring",
        "sailor",
        "nautical",
        "news presenter",
        "chain"
      ],
      "owner_cues": [
        "beer brand",
        "brewery",
        "beer label",
        "craft brewery"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "compass",
      "ordinary_sense": "navigation instrument / drawing tool",
      "ordinary_meaning_cues": [
        "navigation",
        "north",
        "directions",
        "map reading",
        "orienteering",
        "drawing circles",
        "bearing"
      ],
      "owner_cues": [
        "bank",
        "banking",
        "financial services",
        "real estate brokerage"
      ],
      "apparel_risk": false,
      "famous_mark": false,
      "owner": "owner: unverified",
      "famous_in_apparel": false
    },
    {
      "mark": "supreme",
      "ordinary_sense": "highest in rank or authority; a pizza/burger with many toppings in plain food use",
      "ordinary_meaning_cues": [
        "pizza",
        "burger",
        "sandwich",
        "topping",
        "toppings",
        "cheese",
        "pepperoni",
        "court",
        "justice",
        "leader",
        "highest",
        "authority",
        "sacrifice",
        "being"
      ],
      "owner_cues": [
        "streetwear",
        "box logo",
        "skate brand",
        "skate shop",
        "fashion label",
        "clothing drop",
        "limited drop"
      ],
      "apparel_risk": true,
      "famous_mark": true,
      "famous_in_apparel": true,
      "owner": "owner: unverified",
      "supplement": "Added in v1.1: 'supreme pizza' is the task example and supreme was absent from the attached lexicons."
    },
    {
      "mark": "maison",
      "ordinary_sense": "house in French, in plain descriptive use",
      "ordinary_meaning_cues": [
        "provence",
        "house",
        "home",
        "village",
        "french",
        "countryside",
        "river",
        "stone house"
      ],
      "owner_cues": [
        "orchid",
        "fashion house",
        "luxury fashion",
        "perfume line",
        "haute couture"
      ],
      "apparel_risk": true,
      "famous_mark": true,
      "famous_in_apparel": true,
      "owner": "owner: unverified",
      "supplement": "Added in v1.1: maison is the second token of the invented Orchid Maison mark and was absent from the attached lexicons; it is not in the ENABLE English wordlist."
    }
  ],
  "source_note": "Built from the attached step6-context-lexicons.json, which is version 'step6-context-lexicons v1' and has no famous_in_apparel field and no supreme/maison entries, despite the task naming step6-context-lexicons.v1.1.json. v1.1 adds famous_in_apparel to every entry (labelling assumption, owner unverified) and two documented supplement entries (supreme, maison). No v1 cue, apparel_risk or famous_mark value was changed."
}'''


# ------------------------------------------------------------------
# Folding into normalised space
# ------------------------------------------------------------------

def _fold_token(token):
    """Casefold, drop apostrophes, collapse repeated letters."""
    out = []
    for ch in token.casefold():
        if ch in "'\u2019":
            continue
        if ch.isalpha() and out and out[-1] == ch:
            continue
        out.append(ch)
    return "".join(out)


def _fold_phrase(phrase):
    return tuple(_fold_token(t) for t in phrase.split() if _fold_token(t))


def _tokenise(text):
    cleaned = "".join(
        ch if (ch.isalnum() or ch in "'\u2019") else " "
        for ch in text.casefold()
    )
    return [_fold_token(t) for t in cleaned.split() if _fold_token(t)]


# ------------------------------------------------------------------
# Wordlist and lexicons (loaded once)
# ------------------------------------------------------------------

def _load_lexicons():
    here = os.path.dirname(os.path.abspath(__file__))
    path = os.path.join(here, LEXICONS_FILENAME)
    data = None
    if os.path.isfile(path):
        with open(path, encoding="utf-8") as handle:
            data = json.load(handle)
    if data is None:
        data = json.loads(_EMBEDDED_LEXICONS_JSON)
    words = {}
    for entry in data["words"]:
        mark = _fold_token(entry["mark"])
        words[mark] = {
            "mark": entry["mark"],
            "ordinary_cues": [(_fold_phrase(c), c)
                              for c in entry["ordinary_meaning_cues"]],
            "owner_cues": [(_fold_phrase(c), c)
                           for c in entry["owner_cues"]],
            "apparel_risk": bool(entry.get("apparel_risk")),
            "famous_mark": bool(entry.get("famous_mark")),
            "famous_in_apparel": bool(entry.get("famous_in_apparel")),
        }
    neutral = set()
    for group in data["generic_neutral_cues"].values():
        for cue in group:
            neutral.add(_fold_phrase(cue))
    generic_owner = [(_fold_phrase(c), c)
                     for c in data["generic_owner_cues"]]
    return words, frozenset(neutral), generic_owner


LEXICON_WORDS, NEUTRAL_CUES, GENERIC_OWNER_CUES = _load_lexicons()
NEUTRAL_TOKENS = frozenset(
    cue[0] for cue in NEUTRAL_CUES if len(cue) == 1
)


def _load_wordlist():
    here = os.path.dirname(os.path.abspath(__file__))
    path = os.path.join(here, WORDLIST_FILENAME)
    words = set()
    if os.path.isfile(path):
        with open(path, encoding="utf-8") as handle:
            for line in handle:
                word = line.strip()
                if word:
                    words.add(_fold_token(word))
    # Supplement + every lexicon mark token is an ordinary word
    # for the gate, even when ENABLE lacks it (maison).
    words |= {_fold_token(w) for w in SUPPLEMENT_WORDS}
    words |= set(LEXICON_WORDS)
    return frozenset(words)


DICTIONARY_WORDS = _load_wordlist()
WORDLIST_LOADED = os.path.isfile(
    os.path.join(os.path.dirname(os.path.abspath(__file__)),
                 WORDLIST_FILENAME))


def is_dictionary_word(token):
    """True if `token` (raw or normalised) is an ordinary word."""
    return _fold_token(token) in DICTIONARY_WORDS


# ------------------------------------------------------------------
# String metrics (standard library only)
# ------------------------------------------------------------------

@lru_cache(maxsize=65536)
def damerau_levenshtein(a, b):
    """True (unrestricted) Damerau-Levenshtein distance."""
    la, lb = len(a), len(b)
    inf = la + lb
    d = [[0] * (lb + 2) for _ in range(la + 2)]
    d[0][0] = inf
    for i in range(la + 1):
        d[i + 1][0] = inf
        d[i + 1][1] = i
    for j in range(lb + 1):
        d[0][j + 1] = inf
        d[1][j + 1] = j
    last_row = {}
    for i in range(1, la + 1):
        last_match_col = 0
        for j in range(1, lb + 1):
            i1 = last_row.get(b[j - 1], 0)
            j1 = last_match_col
            cost = 1
            if a[i - 1] == b[j - 1]:
                cost = 0
                last_match_col = j
            d[i + 1][j + 1] = min(
                d[i][j] + cost,
                d[i + 1][j] + 1,
                d[i][j + 1] + 1,
                d[i1][j1] + (i - i1 - 1) + 1 + (j - j1 - 1),
            )
        last_row[a[i - 1]] = i
    return d[la + 1][lb + 1]


@lru_cache(maxsize=65536)
def jaro_winkler(a, b):
    """Jaro-Winkler similarity in [0, 1] (prefix boost if Jaro > 0.7)."""
    if a == b:
        return 1.0
    la, lb = len(a), len(b)
    if la == 0 or lb == 0:
        return 0.0
    match_dist = max(la, lb) // 2 - 1
    if match_dist < 0:
        match_dist = 0
    a_matches = [False] * la
    b_matches = [False] * lb
    matches = 0
    for i in range(la):
        lo = max(0, i - match_dist)
        hi = min(lb, i + match_dist + 1)
        for j in range(lo, hi):
            if not b_matches[j] and a[i] == b[j]:
                a_matches[i] = True
                b_matches[j] = True
                matches += 1
                break
    if matches == 0:
        return 0.0
    transpositions = 0
    k = 0
    for i in range(la):
        if not a_matches[i]:
            continue
        while not b_matches[k]:
            k += 1
        if a[i] != b[k]:
            transpositions += 1
        k += 1
    transpositions //= 2
    jaro = (matches / la + matches / lb
            + (matches - transpositions) / matches) / 3
    if jaro > 0.7:
        prefix = 0
        for i in range(min(4, la, lb)):
            if a[i] == b[i]:
                prefix += 1
            else:
                break
        jaro += prefix * 0.1 * (1 - jaro)
    return jaro


def max_distance(mark_string):
    """Distance budget by compared mark length (spaces removed)."""
    n = len(mark_string.replace(" ", ""))
    if n <= 5:
        return 0
    if n <= 8:
        return 1
    return 2


# ------------------------------------------------------------------
# Plural / possessive strip
# ------------------------------------------------------------------

def plural_bases(token):
    """Candidate base forms of a plural/possessive token.

    Possessives arrive here already apostrophe-free (nike's ->
    nikes), so they share the plural rules: -ies -> -y,
    -es -> base (adidases -> adidas, coaches -> coach,
    mangoes -> mango, zorvixes -> zorvix), -s -> base
    (nikes -> nike, apples -> apple, supremes -> supreme).
    The caller only accepts a base that is a known mark token
    being compared, so ordinary words are never stripped into
    marks they do not name.
    """
    bases = []
    if token.endswith("ies") and len(token) > 3:
        bases.append(token[:-3] + "y")
    if token.endswith("es") and len(token) > 2:
        bases.append(token[:-2])
    if token.endswith("s") and len(token) > 1:
        bases.append(token[:-1])
    return bases


def _is_plural_of(token, base):
    return token != base and base in plural_bases(token)


# ------------------------------------------------------------------
# Cue matching
# ------------------------------------------------------------------

def _find_cue(tokens, cues, exclude_token=None):
    """First cue phrase occurring as whole words in `tokens`.

    A cue containing the mark token itself is never used.
    """
    token_tuple = tuple(tokens)
    for item in cues:
        # Cues are (folded_tuple, display_phrase); plain tuples
        # (apparel phrases) display as themselves.
        if item and isinstance(item[0], tuple):
            cue, display = item
        else:
            cue, display = item, " ".join(item)
        if not cue or (exclude_token and exclude_token in cue):
            continue
        width = len(cue)
        for i in range(len(token_tuple) - width + 1):
            if token_tuple[i:i + width] == cue:
                return display
    return None


def _has_apparel(tokens):
    if set(tokens) & APPAREL_TOKENS:
        return True
    return _find_cue(tokens, APPAREL_PHRASES) is not None


def _neutral_only(tokens, mark_tokens):
    rest = [t for t in tokens
            if t not in mark_tokens and t not in FUNCTION_WORDS]
    if not rest:
        return True
    # Greedy phrase cover: every remaining token must be covered
    # by a neutral cue (single word or phrase such as tote bag).
    covered = [False] * len(rest)
    for cue in NEUTRAL_CUES:
        width = len(cue)
        for i in range(len(rest) - width + 1):
            if tuple(rest[i:i + width]) == cue:
                for j in range(i, i + width):
                    covered[j] = True
    return all(covered)


# ------------------------------------------------------------------
# The one pure function
# ------------------------------------------------------------------

@lru_cache(maxsize=1024)
def _prepared_marks(marks_key):
    prepared = []
    for mark in marks_key:
        tokens = tuple(_fold_token(t) for t in mark.split()
                       if _fold_token(t))
        if tokens:
            prepared.append((mark, tokens))
    return tuple(prepared)


def _step6_decision(base_token, span_token, tokens, other_mark_tokens):
    """Decide an exact/plural dictionary-word match.

    Returns (level, needs_lookup, cue_found, reason); level
    LEVEL_OK means suppress.
    """
    entry = LEXICON_WORDS.get(base_token)
    ordinary_cues = entry["ordinary_cues"] if entry else []
    owner_cues = list(entry["owner_cues"]) if entry else []
    owner_cues += GENERIC_OWNER_CUES
    famous = bool(entry and (entry["famous_mark"]
                             or entry["famous_in_apparel"]))
    corroborated = bool(set(tokens) & set(other_mark_tokens))

    owner_cue = _find_cue(tokens, owner_cues, exclude_token=base_token)
    if owner_cue or corroborated:
        cue = owner_cue or " ".join(
            sorted(set(tokens) & set(other_mark_tokens)))
        if famous or corroborated:
            return (LEVEL_FIX, False, cue,
                    "dictionary-word mark token with owner cue "
                    f"'{cue}': step-6 owner-cue branch, famous mark")
        return (LEVEL_REVIEW, True, cue,
                "dictionary-word mark token with owner cue "
                f"'{cue}': step-6 owner-cue branch, mark not "
                "recorded as famous, needs lookup")

    ordinary_cue = _find_cue(tokens, ordinary_cues,
                             exclude_token=base_token)
    if ordinary_cue:
        if entry and entry["famous_in_apparel"] and _has_apparel(tokens):
            return (LEVEL_REVIEW, True, ordinary_cue,
                    "ordinary-meaning cue "
                    f"'{ordinary_cue}' but famous_in_apparel mark "
                    "on an apparel product: step 6 does not clear "
                    "it on the cue alone, needs lookup")
        return (LEVEL_OK, False, ordinary_cue,
                "ordinary-meaning cue "
                f"'{ordinary_cue}', no owner cue: guideline step 6")

    if entry is None:
        return (LEVEL_REVIEW, True, None,
                "dictionary-word mark token with no step-6 lexicon "
                "entry: cannot clear without ordinary-meaning "
                "cues, needs lookup")
    if _neutral_only(tokens, {base_token, span_token}):
        return (LEVEL_REVIEW, True, None,
                "dictionary-word mark token with neutral words "
                "only: neutral words never count either way, "
                "step-6 no-cue branch, needs lookup")
    return (LEVEL_REVIEW, True, None,
            "dictionary-word mark token with no ordinary-meaning "
            "cue and no owner cue in the lexicons: step-6 no-cue "
            "branch, needs lookup")


def fuzzy_candidates(text, marks):
    """Return fuzzy mark candidates found in normalised `text`.

    See the module docstring for the rules and the result shape.
    An empty list means "no flag" (suppressed ordinary-meaning
    uses and real-word neighbours included), not "no similar
    string exists".
    """
    tokens = _tokenise(text)
    if not tokens:
        return []
    results = []

    for mark, mark_tokens in _prepared_marks(tuple(marks)):
        mark_string = " ".join(mark_tokens)
        candidates = []

        comparisons = []  # (span_tokens, compared_tokens, is_full)
        for token in tokens:
            for mark_token in mark_tokens:
                if mark_token in GENERIC_TOKENS:
                    continue
                comparisons.append(((token,), (mark_token,), False))
        width = len(mark_tokens)
        if width > 1:
            for i in range(len(tokens) - width + 1):
                comparisons.append(
                    (tuple(tokens[i:i + width]), mark_tokens, True))

        for span_tokens, compared_tokens, is_full in comparisons:
            span = " ".join(span_tokens)
            compared = " ".join(compared_tokens)
            exact = span_tokens == compared_tokens
            plural = (not exact and len(span_tokens) == len(compared_tokens)
                      and all(s == c or _is_plural_of(s, c)
                              for s, c in zip(span_tokens, compared_tokens))
                      and any(s != c for s, c in
                              zip(span_tokens, compared_tokens)))
            if exact or plural:
                distance = damerau_levenshtein(span, compared)
            else:
                # Length prefilter before the quadratic metric.
                if abs(len(span) - len(compared)) > max_distance(compared):
                    continue
                distance = damerau_levenshtein(span, compared)
                if distance > max_distance(compared):
                    continue
            similarity = jaro_winkler(span, compared)
            if similarity < 0.80:
                continue

            single = len(span_tokens) == 1
            base_token = compared_tokens[0] if single else None
            dictionary = bool(single and base_token in DICTIONARY_WORDS)

            if is_full:
                if exact or plural:
                    level, needs_lookup, cue = LEVEL_FIX, False, None
                    match_type = "full_window_plural" if plural \
                        else "full_window_exact"
                    reason = ("exact/plural match to full multi-word "
                              "mark: corroborated, dictionary-word "
                              "gate does not apply")
                else:
                    level = LEVEL_FIX if distance <= 1 else LEVEL_REVIEW
                    needs_lookup = distance > 1
                    cue = None
                    match_type = "full_window_fuzzy"
                    reason = "fuzzy match to full multi-word mark"
            elif exact or plural:
                if dictionary:
                    other = [t for t in mark_tokens if t != base_token]
                    level, needs_lookup, cue, reason = _step6_decision(
                        base_token, span_tokens[0], tokens, other)
                    if level == LEVEL_OK:
                        continue
                    match_type = "plural_dictionary" if plural \
                        else "exact_dictionary"
                    if plural and span_tokens[0] in DICTIONARY_WORDS:
                        reason += ("; plural form is itself a "
                                   "dictionary word, so it was "
                                   "routed through step 6 rather "
                                   "than auto-flagged")
                elif plural and span_tokens[0] in DICTIONARY_WORDS:
                    # Plural strip guard: the stripped form is a
                    # dictionary word and the base is not, so this
                    # is an ordinary word, not a mark evasion.
                    continue
                else:
                    level, needs_lookup, cue = LEVEL_FIX, False, None
                    match_type = "plural" if plural else "exact"
                    reason = ("plural/possessive strip to known "
                              "non-dictionary mark" if plural else
                              "exact match to distinctive mark token")
            else:
                # Fuzzy neighbour, distance > 0.
                if span_tokens[0] in DICTIONARY_WORDS:
                    other = [t for t in mark_tokens if t != base_token]
                    owner_cue = _find_cue(
                        tokens, GENERIC_OWNER_CUES,
                        exclude_token=base_token)
                    corroborated = bool(set(tokens) & set(other))
                    if not owner_cue and not corroborated:
                        continue  # lone real-word neighbour
                    level, needs_lookup = LEVEL_REVIEW, True
                    cue = owner_cue
                    match_type = "dictionary_neighbour_corroborated"
                    reason = ("dictionary-word neighbour of mark "
                              "token with owner cue/corroboration: "
                              "human should confirm")
                else:
                    level = LEVEL_FIX if distance <= 1 else LEVEL_REVIEW
                    needs_lookup = distance > 1
                    cue = None
                    match_type = "fuzzy"
                    reason = "fuzzy match to distinctive mark token"

            candidates.append((is_full, distance, -similarity, {
                "mark": mark,
                "matched_span": span,
                "matched_mark": compared,
                "edit_distance": distance,
                "jaro_winkler": round(similarity, 4),
                "level_hint": level,
                "needs_lookup": needs_lookup,
                "match_type": match_type,
                "dictionary_word": dictionary,
                "cue_found": cue,
                "reason": reason,
            }))

        if candidates:
            full = [c for c in candidates if c[0]]
            pool = full if full else candidates
            pool.sort(key=lambda c: (c[1], c[2]))
            results.append(pool[0][3])

    return results
