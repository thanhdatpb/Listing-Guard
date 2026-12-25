#!/usr/bin/env python3
"""Build the list of historic names of ADR-139: people who died before 1930 and places that are known everywhere.

Names come from Wikidata (CC0). The surnames that stand for a person on their own and the estates that are known to enforce their rights are written by hand here,
from general knowledge, and checked against no register. No evaluation data is read. If Wikidata cannot be queried, the script fails and leaves the committed list
as it is.

A list is never edited after a ruleset names it: run this with --version for a new file, and name it in a new ruleset version.

Output: historic-names.v<N>.jsonl.gz with its .sha256, next to the other lists.
"""

import argparse
import importlib.util
from datetime import datetime, timezone
from pathlib import Path

_SPEC = importlib.util.spec_from_file_location("build_us_names", Path(__file__).with_name("build-us-names.py"))
us = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(us)

# Writers, poets, playwrights, novelists, painters, composers, sculptors, philosophers, physicists, mathematicians, astronomers, chemists, explorers
ARTS_AND_SCIENCES = ["Q36180", "Q49757", "Q214917", "Q6625963", "Q1028181", "Q36834", "Q1281618", "Q4964182", "Q169470", "Q170790", "Q11063",
                     "Q593644", "Q11900058"]
ARTS_SITELINKS = 100
POLITICIAN = "Q82955"
POLITICIAN_SITELINKS = 150
# a person who was also in business may have given their name to a company ("Louis Vuitton", "John Deere")
BUSINESS = "wd:Q43845 wd:Q131524"
# mountains, waterfalls, canyons, statues, towers, landmarks, bridges, castles, palaces, cathedrals, mausoleums, parks and monuments
PLACES = {"Q8502": 100, "Q34038": 80, "Q150784": 80, "Q1779653": 60, "Q179700": 80, "Q1440300": 80, "Q2319498": 80, "Q12280": 80, "Q23413": 80,
          "Q751876": 80, "Q16560": 80, "Q2977": 80, "Q162875": 80, "Q46169": 80, "Q4989906": 80}

# a surname that a listing writes for the person on its own
SURNAMES = {"William Shakespeare": ["Shakespeare"], "Vincent van Gogh": ["Van Gogh"], "Ludwig van Beethoven": ["Beethoven"],
            "Wolfgang Amadeus Mozart": ["Mozart"]}
# estates known to enforce their rights: the name stays "Nên xem" instead of information
ESTATES = [("Albert Einstein", ["Einstein"], "Q937"), ("Frida Kahlo", ["Kahlo"], "Q5588"), ("Bob Ross", [], "Q455511")]


def people_query(occupation, sitelinks):
    return ("SELECT ?item ?itemLabel WHERE { ?item wdt:P106 wd:" + occupation + " ; wdt:P31 wd:Q5 ; wikibase:sitelinks ?links ; wdt:P570 ?died . "
            f"FILTER(?links >= {sitelinks} && YEAR(?died) < 1930) "
            "FILTER NOT EXISTS { ?item wdt:P106 ?business . VALUES ?business { " + BUSINESS + " } } "
            'SERVICE wikibase:label { bd:serviceParam wikibase:language "en,mul" . } }')


def place_query(kind, sitelinks):
    return ("SELECT ?item ?itemLabel WHERE { ?item wdt:P31 wd:" + kind + " ; wikibase:sitelinks ?links . "
            f"FILTER(?links >= {sitelinks}) "
            'SERVICE wikibase:label { bd:serviceParam wikibase:language "en,mul" . } }')


def brand_names():
    """The names that a list calls a brand: such a name is never historic ("Louis Vuitton")."""
    names = {" ".join(us.words(line)) for line in us.word_list("famous-marks.v1.txt")}
    with us.gzip.open(us.RESOURCES / "famous-entities.v3.jsonl.gz", "rt", encoding="utf-8") as lines:
        for line in lines:
            entity = us.json.loads(line)
            if entity["kind"] == "BRAND":
                names.add(" ".join(us.words(entity["label"])))
    return names


def named(query, what):
    for row in us.sparql(query, what):
        item = us.qid(us.value(row, "item"))
        label = us.value(row, "itemLabel")
        # the label service gives the item id back when there is no English label
        if item and label != item and us.LATIN_NAME.match(label):
            yield label, item


def entries():
    brands = brand_names()
    found = {}
    queries = [("person", people_query(o, ARTS_SITELINKS), f"people {o}") for o in ARTS_AND_SCIENCES]
    queries.append(("person", people_query(POLITICIAN, POLITICIAN_SITELINKS), "politicians"))
    queries += [("place", place_query(kind, links), f"places {kind}") for kind, links in PLACES.items()]
    for kind, query, what in queries:
        for name, item in named(query, what):
            # a name of one word is an ordinary word, a brand or a given name too often ("Amazon", "Plato")
            if len(us.words(name)) < 2 or " ".join(us.words(name)) in brands:
                continue
            found.setdefault(name, {"name": name, "kind": kind, "source": f"wikidata {item}", "status": "unverified"})
    for name, also in SURNAMES.items():
        if name not in found:
            raise RuntimeError(f"{name} has a surname written by hand but is not in the list")
        found[name]["also"] = also
    for name, also, item in ESTATES:
        found[name] = {"name": name, "kind": "estate", "also": also, "source": f"wikidata {item}", "status": "unverified"}
    return [found[name] for name in sorted(found)]


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--version", default="v1")
    parser.add_argument("--replace", action="store_true", help="overwrite a list that no ruleset names yet")
    options = parser.parse_args()
    path = us.RESOURCES / f"historic-names.{options.version}.jsonl.gz"
    if path.exists() and not options.replace:
        raise SystemExit(f"{path.name} exists: a published list is never edited (use --version)")
    listed = entries()
    head = {"version": options.version, "date": datetime.now(timezone.utc).date().isoformat(), "status": "unverified",
            "note": "ADR-139: people who died before 1930 and places, from Wikidata (CC0); surnames and estates written by hand."}
    us.write_gzip(path, head, listed)
    counts = {}
    for entry in listed:
        counts[entry["kind"]] = counts.get(entry["kind"], 0) + 1
    print(path.name, len(listed), counts)


if __name__ == "__main__":
    main()
