#!/usr/bin/env python3
"""Build the lists of US names of ADR-135: college sports, US services and organisations, and well-known people.

School, state, society and people names come from Wikidata (CC0). Cheers, service phrases, the two Scout organisations, the Red Cross,
a few nicknames and every exclusion are written by hand here, from general knowledge, and checked against no register. No evaluation
data is read. If Wikidata cannot be queried, the script fails and leaves the committed lists as they are.

A list is never edited after a ruleset names it: run this with --version for new files, and name them in a new ruleset version.

Output: college-teams.v<N>.json, organisations.v<N>.json and famous-people.v<N>.jsonl.gz with its .sha256, next to the other lists.
"""

import argparse
import gzip
import hashlib
import json
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

ENDPOINT = "https://query.wikidata.org/sparql"
USER_AGENT = "list-snapshot-builder/1.0"
RESOURCES = Path(__file__).resolve().parents[1] / "trademark-scanner/src/main/resources/matching"
ENTITY_ID = re.compile(r"Q[1-9][0-9]*$")
LATIN_NAME = re.compile(r"^[A-Za-zÀ-ɏ][A-Za-zÀ-ɏ0-9.'’&()\- ]*$")

# Wikidata: NCAA Division I athletic programmes, by their division items
DIVISIONS = "wd:Q2842604 wd:Q19673326 wd:Q94861615"
# Fraternities and sororities: the two classes, and the members of the three national councils
GREEK = ("{ ?i wdt:P31 wd:Q18811582 } UNION { ?i wdt:P31 wd:Q18811583 } UNION { ?i wdt:P463 wd:Q3336916 } "
         "UNION { ?i wdt:P463 wd:Q1352596 } UNION { ?i wdt:P463 wd:Q278121 }")
GREEK_LETTERS = set("alpha beta gamma delta epsilon zeta eta theta iota kappa lambda mu nu xi omicron pi rho sigma tau upsilon phi chi psi omega".split())
# Two letters that people also write for something else
GREEK_EXCLUDED = {"alpha omega", "alpha beta"}

# Well-known people: the occupation, and the group of cues that names a single name of it
OCCUPATIONS = [
    ("Q33999", "screen"), ("Q177220", "music"), ("Q2252262", "music"), ("Q639669", "music"), ("Q753110", "music"), ("Q245068", "screen"),
    ("Q17125263", "screen"), ("Q4610556", "screen"), ("Q947873", "screen"),
    ("Q19204627", "sport"), ("Q3665646", "sport"), ("Q10871364", "sport"), ("Q11774891", "sport"), ("Q11303721", "sport"), ("Q13474373", "sport"),
    ("Q16947675", "sport"), ("Q10843402", "sport"), ("Q10833314", "sport"), ("Q11338576", "sport"), ("Q11607585", "sport"), ("Q378622", "sport"),
    ("Q13219587", "sport"), ("Q937857", "sport"), ("Q11513337", "sport"),
]
US_SITELINKS = 25
OTHER_SITELINKS = 50
# from list v2 (ADR-138): gymnasts and combat sports too, and the athletes of these sports from other countries from fewer sitelinks
OCCUPATIONS_V2 = [("Q13381572", "sport"), ("Q24037210", "sport"), ("Q6665249", "sport"), ("Q13382533", "sport"), ("Q9017214", "sport"),
                  ("Q11296761", "sport"),
                  # many are filed only under the professional form of the occupation
                  ("Q490253", "sport"), ("Q11336312", "sport"), ("Q22269196", "sport")]
LOWER_FROM = 40
# gymnasts, baseball, golf, tennis, boxing, martial arts, judo, taekwondo, karate, kickboxing and wrestling
LOWER_SPORTS = ["Q16947675", "Q13381572", "Q24037210", "Q10871364", "Q11303721", "Q10833314", "Q11338576", "Q11607585", "Q6665249",
                "Q13382533", "Q9017214", "Q11296761", "Q13474373", "Q490253", "Q11336312", "Q22269196"]
# Names of people that a listing means as words of its own ("wall art farmer gift"): they count only beside a word of the person's work
PHRASE_NAMES = {"art farmer", "gig young", "lake bell", "red buttons", "rip torn", "son house"}
# A name is not read when the word after it makes its last word part of a phrase of goods: "Dallas long sleeve", "St John wall art"
NOT_BEFORE_LAST = {"long": ["sleeve", "sleeved", "sleeves"], "short": ["sleeve", "sleeved", "sleeves"],
                   "wall": ["art", "clock", "decal", "decor", "hanging", "sign", "sticker"]}
# Ranges of sitelinks, each small enough for the query service to answer; below the floor of the others only citizens of the United States count
PEOPLE_RANGES = [(US_SITELINKS, 28, True), (28, 32, True), (32, 40, True), (40, OTHER_SITELINKS, True),
                 (OTHER_SITELINKS, 60, False), (60, 80, False), (80, 100, False), (100, None, False)]

CUE_SETS = {
    "music": ["rapper", "singer", "song", "songs", "album", "tour", "concert", "music", "lyrics", "band"],
    "screen": ["movie", "movies", "film", "actor", "actress", "show", "series", "youtube", "youtuber"],
    "sport": ["football", "basketball", "baseball", "softball", "hockey", "soccer", "tennis", "golf", "wrestling", "boxing", "racing",
              "nfl", "nba", "wnba", "mlb", "nhl", "jersey"],
    "college_sport": ["football", "basketball", "baseball", "softball", "volleyball", "soccer", "hockey", "lacrosse", "wrestling",
                      "gymnastics", "ncaa", "college", "university", "alumni", "gameday", "game day", "tailgate", "tailgating",
                      "cheerleader", "cheer mom", "mascot", "athletics"],
    "scouting": ["girl scout", "girl scouts", "scout", "scouts", "troop", "cookie season"],
    "cookies": ["cookie", "cookies", "scout", "scouts"],
}

# Schools whose whole name is made of ordinary words: with a sport word beside them they are not reported, except these well-known ones
ORDINARY_SCHOOLS_KEPT = {"duke", "wake forest"}
SECOND_TEAM = re.compile(r"\s+and\s+(?:Lady\s.*|Cowgirls)$")
# A nickname written by hand beside the one Wikidata states, by the programme's name
EXTRA_NICKNAMES = {
    "Tennessee Volunteers": ["Vols"],
    "Florida State Seminoles": ["Noles"],
    "Georgia Bulldogs": ["Dawgs"],
    "Nebraska Cornhuskers": ["Huskers"],
    "Gonzaga Bulldogs": ["Zags"],
    "Miami Hurricanes": ["Canes"],
    "Ohio State Buckeyes": ["Bucks"],
}
# A programme the query does not return: its name, university, state and nicknames
HAND_PROGRAMMES = {"Maryland Terrapins": ("University of Maryland", "Maryland", ["Terrapins", "Terps"])}
# Cheers and sayings: (text, programmes, alone). "college": reported on its own; "college_review": on its own only to look at; None: only with
# the school. Cheers already in slogans-and-nicknames are not repeated here.
CHEERS = [
    ("Go Blue", ["Michigan Wolverines"], "college_review"),
    ("Hail to the Victors", ["Michigan Wolverines"], "college"),
    ("Go Green Go White", ["Michigan State Spartans"], "college"),
    ("Hail State", ["Mississippi State Bulldogs"], "college"),
    ("Hotty Toddy", ["Ole Miss Rebels"], "college"),
    ("Woo Pig Sooie", ["Arkansas Razorbacks"], "college"),
    ("Rock Chalk", ["Kansas Jayhawks"], "college"),
    ("Go Dawgs", ["Georgia Bulldogs"], "college_review"),
    ("Go Bucks", ["Ohio State Buckeyes"], "college_review"),
    ("O-H I-O", ["Ohio State Buckeyes"], "college"),
    ("Fear the Turtle", ["Maryland Terrapins"], "college"),
    ("Go Gators", ["Florida Gators"], "college_review"),
    ("Sic Em", ["Baylor Bears"], "college_review"),
    ("Fight On", ["USC Trojans"], None),
    ("Go Pack", ["NC State Wolfpack"], None),
    ("Anchor Down", ["Vanderbilt Commodores"], None),
    ("Wreck Em", ["Texas Tech Red Raiders"], "college_review"),
    ("Guns Up", ["Texas Tech Red Raiders"], None),
    ("Go Vols", ["Tennessee Volunteers"], "college"),
    ("Rocky Top", ["Tennessee Volunteers"], None),
    ("On Wisconsin", ["Wisconsin Badgers"], None),
    ("Ski U Mah", ["Minnesota Golden Gophers"], "college"),
    ("Wahoowa", ["Virginia Cavaliers"], "college"),
    ("Go Noles", ["Florida State Seminoles"], "college_review"),
    ("Go Huskers", ["Nebraska Cornhuskers"], "college"),
    ("Go Zags", ["Gonzaga Bulldogs"], "college"),
]

SERVICE_FAMILY = [("mom", "moms"), ("dad", "dads"), ("wife", "wives"), ("husband", "husbands"), ("sister", "sisters"), ("brother", "brothers"),
                  ("grandma", "grandmas"), ("grandpa", "grandpas"), ("son", "sons"), ("daughter", "daughters"), ("girlfriend", "girlfriends"),
                  ("boyfriend", "boyfriends"), ("veteran", "veterans"), ("family", "families")]
# the branch words a family phrase takes
SERVICE_BRANCHES = ["army", "navy", "marine", "air force", "space force", "coast guard", "national guard"]
SERVICE_NAMES = [
    "US Army", "U.S. Army", "United States Army", "Army Strong", "US Navy", "U.S. Navy", "United States Navy", "Navy SEAL", "Navy SEALs",
    "Marine Corps", "US Marines", "United States Marines", "Marines", "USMC", "Semper Fi", "Semper Fidelis", "Air Force", "US Air Force",
    "United States Air Force", "USAF", "Space Force", "US Space Force", "Coast Guard", "US Coast Guard", "USCG", "National Guard",
    "Army National Guard", "Air National Guard",
]
# "air force 1" is a shoe
SERVICE_NOT_BEFORE = {"Air Force": ["1", "one", "ones"]}

SCOUTS = ["Girl Scout", "Girl Scouts", "Boy Scout", "Boy Scouts", "Cub Scout", "Cub Scouts", "Eagle Scout", "Girl Scouts of the USA",
          "Scouts of America", "Boy Scouts of America", "Scouting America"]


def sparql(query, what):
    body = urllib.parse.urlencode({"query": query, "format": "json"}).encode()
    error = None
    for attempt in range(5):
        request = urllib.request.Request(ENDPOINT, data=body, headers={"Accept": "application/sparql-results+json", "User-Agent": USER_AGENT})
        try:
            with urllib.request.urlopen(request, timeout=120) as response:
                bindings = json.load(response).get("results", {}).get("bindings")
            if not isinstance(bindings, list):
                raise RuntimeError(f"Wikidata response for {what} is missing results.bindings")
            time.sleep(1)
            return bindings
        except urllib.error.HTTPError as http_error:
            error = http_error
            if http_error.code not in (429, 500, 502, 503, 504):
                break
            time.sleep(int(http_error.headers.get("Retry-After") or 15 * (attempt + 1)))
        except (urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError) as transport_error:
            error = transport_error
            time.sleep(15 * (attempt + 1))
    raise RuntimeError(f"Wikidata query for {what} failed: {error}")


def value(row, key):
    return row[key]["value"] if key in row else ""


def qid(uri):
    item = uri.rsplit("/", 1)[-1]
    return item if ENTITY_ID.match(item) else ""


def words(name):
    return [w for w in re.split(r"[^a-z0-9]+", name.lower()) if w]


def word_list(name):
    lines = (RESOURCES / name).read_text(encoding="utf-8").splitlines()
    return {line.strip().lower() for line in lines if line.strip() and not line.startswith("#")}


class Words:
    def __init__(self):
        self.common = word_list("common-words-sco-s60-v1.txt")
        self.capital = word_list("capitalised-words-scowl-v1.txt")
        self.given = word_list("given-names-ssa.v1.txt")

    def ordinary(self, word):
        """An English word, or its plural of one."""
        singular = word[:-3] + "y" if word.endswith("ies") else word[:-1] if word.endswith("s") else word
        return any(w in self.common or w in self.capital for w in (word, singular))

    def ordinary_name(self, name):
        return all(self.ordinary(w) for w in words(name))


def entry(text, name, detail, source, alone=None, cues=None, cue_group=None, weak_cues=None, weak_cue_group=None, not_before=None):
    result = {"text": text}
    if alone:
        result["alone"] = alone
    if cues:
        result["cues"] = cues
        result["cue_group"] = cue_group
    if weak_cues:
        result["weak_cues"] = weak_cues
        result["weak_cue_group"] = weak_cue_group
    if not_before:
        result["not_before"] = not_before
    result["name"] = name
    result["detail"] = detail
    result["source"] = source
    result["status"] = "unverified"
    return result


def unique(values):
    seen, result = set(), []
    for item in values:
        if item and item.lower() not in seen:
            seen.add(item.lower())
            result.append(item)
    return result


def programmes():
    rows = sparql(f"""SELECT ?item ?itemLabel ?nick ?uni ?uniLabel WHERE {{
      ?item wdt:P31 wd:Q2367225 ; wdt:P118 ?division . VALUES ?division {{ {DIVISIONS} }}
      OPTIONAL {{ ?item wdt:P1449 ?nick FILTER(LANG(?nick) = "en") }}
      OPTIONAL {{ ?item wdt:P1268 ?uni }}
      SERVICE wikibase:label {{ bd:serviceParam wikibase:language "en,mul". }} }}""", "NCAA Division I programmes")
    found = {}
    for row in rows:
        item = qid(value(row, "item"))
        # "Cowboys and Cowgirls", "Tigers and Lady Tigers": the name sellers print is the first one
        label = SECOND_TEAM.sub("", " ".join(value(row, "itemLabel").split()))
        if not item or not LATIN_NAME.match(label):
            continue
        programme = found.setdefault(item, {"label": label, "nicks": set(), "uni": "", "university": ""})
        nick = " ".join(value(row, "nick").split())
        if nick:
            programme["nicks"].add(nick)
        uni = qid(value(row, "uni"))
        if uni and not programme["uni"]:
            programme["uni"] = uni
            programme["university"] = value(row, "uniLabel")
    return found


def us_states():
    rows = sparql("""SELECT ?state ?stateLabel WHERE { ?state wdt:P31 wd:Q35657 .
      ?state rdfs:label ?stateLabel FILTER(LANG(?stateLabel) = "en") }""", "states of the United States")
    return {qid(value(row, "state")): value(row, "stateLabel") for row in rows}


def hand_programmes(found, facts):
    """Adds the programmes written by hand that the query does not return."""
    labels = {p["label"] for p in found.values()}
    for label, (university, state, nicks) in HAND_PROGRAMMES.items():
        if label not in labels:
            key = "hand " + label
            found[key] = {"label": label, "nicks": set(nicks[:1]), "uni": key, "university": university}
            facts[key] = {"states": {state}, "short": set()}
            EXTRA_NICKNAMES.setdefault(label, nicks[1:])


def universities(ids):
    """The short names of each university and the state it lies in, up to three steps of "located in"."""
    states = us_states()
    result = {}
    ids = sorted(ids)
    for start in range(0, len(ids), 120):
        batch = " ".join("wd:" + i for i in ids[start:start + 120])
        # the states are matched here: joining them in the query runs past the time the service allows
        places = sparql(f"""SELECT ?uni ?a ?b ?c WHERE {{ VALUES ?uni {{ {batch} }} ?uni wdt:P131 ?a .
          OPTIONAL {{ ?a wdt:P131 ?b . OPTIONAL {{ ?b wdt:P131 ?c }} }} }}""", "places of universities")
        for row in places:
            uni = result.setdefault(qid(value(row, "uni")), {"states": set(), "short": set()})
            uni["states"].update(states[item] for item in (qid(value(row, key)) for key in ("a", "b", "c")) if item in states)
        shorts = sparql(f"""SELECT ?uni ?short WHERE {{ VALUES ?uni {{ {batch} }} ?uni wdt:P1813 ?short
          FILTER(LANG(?short) = "en") }}""", "short names of universities")
        for row in shorts:
            result.setdefault(qid(value(row, "uni")), {"states": set(), "short": set()})["short"].add(value(row, "short").strip())
    return result


def shared_nicknames(found):
    """The nicknames that two or more programmes have: each in lower case, with its spelling and the names of the schools."""
    schools = {}
    for programme in found.values():
        label = programme["label"]
        nicks = sorted(n for n in programme["nicks"] if label.endswith(" " + n))
        if not nicks:
            continue
        for n in unique(nicks[:1] + EXTRA_NICKNAMES.get(label, [])):
            schools.setdefault(n.lower(), (n, set()))[1].add(label)
    return {key: (text, sorted(labels)) for key, (text, labels) in schools.items() if len(labels) > 1}


def college_entries(lists):
    found = programmes()
    facts = universities({p["uni"] for p in found.values() if p["uni"]})
    hand_programmes(found, facts)
    shared = shared_nicknames(found)
    entries = []
    detail = "NCAA Division I"
    for item, programme in sorted(found.items(), key=lambda pair: (pair[1]["label"], pair[0])):
        label = programme["label"]
        nicks = sorted(n for n in programme["nicks"] if label.endswith(" " + n))
        if not nicks:
            continue
        nick = nicks[0]
        school = label[: -len(nick)].strip()
        uni = facts.get(programme["uni"], {"states": set(), "short": set()})
        university = programme["university"] if LATIN_NAME.match(programme["university"] or "") else ""
        university = "" if university.lower() == school.lower() else university
        source = "written by hand" if item.startswith("hand ") else "wikidata " + item
        shorts = sorted(s for s in uni["short"] if 3 <= len(s) <= 6 and s.isupper() and not lists.ordinary(s.lower()))
        school_cues = unique([school, university] + shorts)
        state_cues = unique(s for s in sorted(uni["states"]) if s.lower() != school.lower())
        cheers = [text for text, of, _ in CHEERS if label in of]
        all_nicks = unique(nicks + EXTRA_NICKNAMES.get(label, []))

        entries.append(entry(label, label, detail, source, alone="college"))
        if university:
            entries.append(entry(university, label, detail, source, alone="college"))
        for short in shorts:
            entries.append(entry(short, label, detail, source, alone="college_review", cues=unique(all_nicks + cheers), cue_group="college",
                                 weak_cues=["@college_sport"], weak_cue_group="college"))
        for n in all_nicks:
            cues = unique(school_cues + cheers)
            weak = ["@college_sport"] + state_cues
            if n.lower() in shared:
                # many schools: a sport word alone does not say which, so it is left to the entry of the nickname below
                entries.append(entry(n, label, detail, source, cues=cues, cue_group="college", weak_cues=state_cues or None,
                                     weak_cue_group="college_review" if state_cues else None))
            elif lists.ordinary_name(n):
                entries.append(entry(n, label, detail, source, cues=cues, cue_group="college", weak_cues=weak, weak_cue_group="college_review"))
            else:
                entries.append(entry(n, label, detail, source, alone="college_review", cues=cues, cue_group="college", weak_cues=weak,
                                     weak_cue_group="college"))
        if not lists.ordinary_name(school) or school.lower() in ORDINARY_SCHOOLS_KEPT:
            entries.append(entry(school, label, detail, source, cues=unique(all_nicks + cheers), cue_group="college",
                                 weak_cues=["@college_sport"], weak_cue_group="college_review"))
        for text, of, alone in CHEERS:
            if label in of:
                entries.append(entry(text, label, detail, "written by hand", alone=alone, cues=unique(school_cues + all_nicks), cue_group="college"))
    for text, schools in sorted(shared.values()):
        name = ", ".join(schools[:3]) + (", …" if len(schools) > 3 else "")
        if lists.ordinary_name(text):
            entries.append(entry(text, name, detail, "wikidata", weak_cues=["@college_sport"], weak_cue_group="college_review"))
        else:
            entries.append(entry(text, name, detail, "wikidata", alone="college_review", weak_cues=["@college_sport"], weak_cue_group="college"))
    missing = sorted({name for _, of, _ in CHEERS for name in of} | set(EXTRA_NICKNAMES))
    labels = {p["label"] for p in found.values()}
    for name in missing:
        if name not in labels:
            print(f"warning: no programme is called {name!r}: its cheers and nicknames are left out", file=sys.stderr)
    return entries


def greek_entries():
    rows = sparql(f"""SELECT DISTINCT ?i ?l WHERE {{ {GREEK}
      ?i rdfs:label ?l . FILTER(LANG(?l) = "en") ?i wikibase:sitelinks ?links . FILTER(?links >= 1) }}""", "fraternities and sororities")
    entries, seen = [], set()
    for row in sorted(rows, key=lambda r: (value(r, "l"), value(r, "i"))):
        name = " ".join(value(row, "l").split())
        parts = words(name)
        form = " ".join(parts)
        if len(parts) < 2 or not all(p in GREEK_LETTERS for p in parts) or form in GREEK_EXCLUDED or form in seen:
            continue
        seen.add(form)
        source = "wikidata " + qid(value(row, "i"))
        entries.append(entry(name, name, "fraternity or sorority", source, alone="organisation"))
        if not name.endswith("s"):
            entries.append(entry(name + "s", name, "fraternity or sorority", source, alone="organisation"))
    for text in ("Tri Delta", "Tri Deltas"):
        entries.append(entry(text, "Delta Delta Delta", "fraternity or sorority", "written by hand", alone="organisation"))
    return entries


def organisation_entries():
    hand = "written by hand"
    entries = []
    service = "US armed forces"
    for text in SERVICE_NAMES:
        entries.append(entry(text, text, service, hand, alone="service", not_before=SERVICE_NOT_BEFORE.get(text)))
    for branch in SERVICE_BRANCHES:
        for relative, several in SERVICE_FAMILY:
            text = f"{branch} {relative}"
            entries.append(entry(text, text, service, hand, alone="service"))
            entries.append(entry(f"{branch} {several}", text, service, hand, alone="service"))
    for text in SCOUTS:
        entries.append(entry(text, text, "Scouting", hand, alone="organisation"))
    for text in ("cookie dealer", "cookie dealers"):
        entries.append(entry(text, "Girl Scouts", "Scouting", hand, alone="organisation_review", cues=["@scouting"], cue_group="organisation"))
    for text in ("troop leader", "troop leaders"):
        entries.append(entry(text, "Girl Scouts", "Scouting", hand, weak_cues=["@cookies"], weak_cue_group="organisation_review"))
    for text in ("Red Cross", "American Red Cross"):
        entries.append(entry(text, "American Red Cross", "Red Cross", hand, alone="organisation",
                             not_before=["stitch", "stitching"] if text == "Red Cross" else None))
    return entries + greek_entries()


def people_rows(low, high, only_us, wanted):
    occupations = " ".join("wd:" + occupation for occupation in wanted)
    upper = f" && ?links < {high}" if high else ""
    citizen = "?item wdt:P27 wd:Q30 ." if only_us else ""
    # the range of sitelinks first: asked for occupation by occupation the service runs out of time
    return sparql(f"""SELECT ?item ?name ?links ?occ ?born ?died ?given ?family WHERE {{
      hint:Query hint:optimizer "None" .
      ?item wikibase:sitelinks ?links . hint:Prior hint:rangeSafe true . FILTER(?links >= {low}{upper}) {citizen}
      ?item wdt:P31 wd:Q5 . VALUES ?occ {{ {occupations} }} ?item wdt:P106 ?occ .
      ?item rdfs:label ?name . FILTER(LANG(?name) IN ("en", "mul"))
      OPTIONAL {{ ?item wdt:P569 ?born }} OPTIONAL {{ ?item wdt:P570 ?died }}
      OPTIONAL {{ ?item wdt:P735/rdfs:label ?given . FILTER(LANG(?given) IN ("en", "mul")) }}
      OPTIONAL {{ ?item wdt:P734/rdfs:label ?family . FILTER(LANG(?family) IN ("en", "mul")) }} }}""", f"people with {low} sitelinks and more")


def named(person, parts, form, lists):
    """Whether a name of several words reads as a person's: it starts with their given name, ends with their family name, or holds a word
    that is not ordinary English. "Ice Cube" does none of this."""
    return (any(given and parts[0] == given for given in person["given"])
            or any(family and form.endswith(" " + family) for family in person["family"])
            or not all(lists.ordinary(p) and p not in lists.given for p in parts))


def year(date):
    found = re.match(r"-?\d+", date)
    return int(found.group()) if found else None


def people_entries(lists, later):
    kinds = dict(OCCUPATIONS + (OCCUPATIONS_V2 if later else []))
    ranges = [(low, high, only_us, list(kinds)) for low, high, only_us in PEOPLE_RANGES]
    if later:
        ranges.append((LOWER_FROM, OTHER_SITELINKS, False, LOWER_SPORTS))
    people = {}
    for low, high, only_us, wanted in ranges:
        for row in people_rows(low, high, only_us, wanted):
            item = qid(value(row, "item"))
            name = " ".join(value(row, "name").split())
            born, died = year(value(row, "born")), year(value(row, "died"))
            if not item or not LATIN_NAME.match(name) or "(" in name or len(name) > 60 or (born and born < 1900) or (died and died < 1955):
                continue
            person = people.setdefault(item, {"name": name, "kinds": set(), "links": int(value(row, "links")), "given": set(), "family": set()})
            person["kinds"].add(kinds[qid(value(row, "occ"))])
            person["given"].add(" ".join(words(value(row, "given"))))
            person["family"].add(" ".join(words(value(row, "family"))))
        print(f"people: from {low} sitelinks -> {len(people)} so far", file=sys.stderr)
    entries, seen = [], set()
    for item, person in sorted(people.items(), key=lambda pair: (-pair[1]["links"], pair[0])):
        name = person["name"]
        parts = words(name)
        form = " ".join(parts)
        if not parts or len(parts) > 4 or any(p.isdigit() for p in parts) or form in seen:
            continue
        seen.add(form)
        source = "wikidata " + item
        full = len(parts) > 1 and form not in PHRASE_NAMES and named(person, parts, form, lists)
        if full:
            after = {"not_before": NOT_BEFORE_LAST[parts[-1]]} if parts[-1] in NOT_BEFORE_LAST else {}
            entries.append({"text": name, "alone": "full_name", **after, "source": source, "status": "unverified"})
        elif len(form) >= 3:
            cues = ["@" + kind for kind in sorted(person["kinds"])]
            entries.append({"text": name, "cues": cues, "cue_group": "single_name", "source": source, "status": "unverified"})
    entries.sort(key=lambda e: (e["text"], e["source"]))
    return entries


def header(version, note):
    return {"version": version, "date": datetime.now(timezone.utc).strftime("%Y-%m-%d"), "status": "unverified", "note": note,
            "cue_sets": CUE_SETS}


def write_json(path, document):
    lines = ["{"]
    for key, item in document.items():
        if key != "entries":
            lines.append(f" {json.dumps(key)}: {json.dumps(item, ensure_ascii=False)},")
    lines.append(' "entries": [')
    lines.append(",\n".join(f"  {json.dumps(e, ensure_ascii=False)}" for e in document["entries"]))
    lines.append(" ]\n}")
    path.write_bytes(("\n".join(lines) + "\n").encode("utf-8"))
    print(f"{path.name}: {len(document['entries'])} entries")


def write_gzip(path, head, entries):
    content = "\n".join(json.dumps(line, ensure_ascii=False, separators=(",", ":")) for line in [head] + entries) + "\n"
    with path.open("wb") as raw, gzip.GzipFile(filename="", mode="wb", fileobj=raw, mtime=0) as out:
        out.write(content.encode("utf-8"))
    digest = hashlib.sha256(path.read_bytes()).hexdigest()
    path.with_name(path.name + ".sha256").write_bytes(f"{digest}  {path.name}\n".encode("ascii"))
    print(f"{path.name}: {len(entries)} entries, SHA-256 {digest}")


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--version", default="v1", help="the version of the three lists (default v1)")
    parser.add_argument("--only", choices=["college", "organisations", "people"], help="build one of the lists")
    arguments = parser.parse_args()
    lists = Words()
    version = arguments.version
    if arguments.only in (None, "college"):
        document = header(version, "NCAA Division I college sports (ADR-135): school, university and nickname names from Wikidata (CC0), "
                          "cheers and a few nicknames written by hand. An entry says that a text is well known, never that it is registered.")
        document["entries"] = college_entries(lists)
        write_json(RESOURCES / f"college-teams.{version}.json", document)
    if arguments.only in (None, "organisations"):
        document = header(version, "US armed forces, Scouting, the Red Cross and Greek letter societies (ADR-135): written by hand, the societies "
                          "from Wikidata (CC0). An entry says that a text is well known, never that it is registered.")
        document["entries"] = organisation_entries()
        write_json(RESOURCES / f"organisations.{version}.json", document)
    if arguments.only in (None, "people"):
        later = version != "v1"
        lower = f" Athletes of gymnastics, baseball, golf, tennis and combat sports of other countries from {LOWER_FROM} (ADR-138)." if later else ""
        head = header(version, "Well-known people (ADR-135), from Wikidata (CC0): citizens of the United States with at least "
                      f"{US_SITELINKS} sitelinks and others with at least {OTHER_SITELINKS}, born from 1900, alive or died from 1955.{lower}")
        write_gzip(RESOURCES / f"famous-people.{version}.jsonl.gz", head, people_entries(lists, later))


if __name__ == "__main__":
    main()
