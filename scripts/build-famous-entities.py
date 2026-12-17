#!/usr/bin/env python3
"""Build the provenance-carrying CC0 Wikidata snapshot of famous entities.

Entities are selected by Wikidata class (or occupation, or league) and sitelink count; names come
from the English and language-neutral ("mul") labels, aliases and nicknames (P1449). Nothing is
typed in by hand and no evaluation data is read. If Wikidata cannot be queried, the script fails
and leaves the committed snapshot as it is.

Output: a deterministic gzip of JSON lines, plus a .sha256 file next to it.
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
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path


ENDPOINT = "https://query.wikidata.org/sparql"
USER_AGENT = "ListingGuard-famous-entity-snapshot/2.0 (https://github.com/thanhdatpb/Listing-Guard)"
RESOURCES = Path(__file__).resolve().parents[1] / "trademark-scanner/src/main/resources/matching"
DEFAULT_OUTPUT = RESOURCES / "famous-entities.v2.jsonl.gz"
COMMON_WORDS = RESOURCES / "common-words-sco-s60-v1.txt"
MAX_SNAPSHOT_BYTES = 10 * 1024 * 1024
ENTITY_ID = re.compile(r"Q[1-9][0-9]*$")
LATIN_NAME = re.compile(r"^[\u0020-\u024F\u1E00-\u1EFF\u2018\u2019\u2013]+$")
MAX_ALIASES = 25
MAX_NAME_LENGTH = 80
MIN_ALIAS_LENGTH = 4
BATCH_SIZE = 250


def by_class(classes, sitelinks):
    values = " ".join("wd:" + item for item in classes)
    return (f"VALUES ?class {{ {values} }} ?item wdt:P31 ?class ; wikibase:sitelinks ?links . "
            f"FILTER(?links >= {sitelinks})")


def by_occupation(occupation, sitelinks):
    return (f"?item wdt:P106 wd:{occupation} ; wdt:P31 wd:Q5 ; wikibase:sitelinks ?links . "
            f"FILTER(?links >= {sitelinks}) "
            "OPTIONAL { ?item wdt:P569 ?born } FILTER(!BOUND(?born) || YEAR(?born) >= 1900)")


def by_league(league):
    return (f"?item wdt:P118 wd:{league} ; wdt:P31/wdt:P279* wd:Q12973014 . "
            "FILTER NOT EXISTS { ?item wdt:P576 ?dissolved }")


# (kind, group name, minimum sitelinks, WHERE clause). The first group that returns an entity gives its kind.
GROUPS = [
    ("SPORTS_TEAM", "NFL", 0, by_league("Q1215884")),
    ("SPORTS_TEAM", "NBA", 0, by_league("Q155223")),
    ("SPORTS_TEAM", "MLB", 0, by_league("Q1163715")),
    ("SPORTS_TEAM", "NHL", 0, by_league("Q1215892")),
    ("SPORTS_TEAM", "MLS", 0, by_league("Q18543")),
    ("SPORTS_TEAM", "WNBA", 0, by_league("Q2593221")),
    ("SPORTS_TEAM", "NWSL", 0, by_league("Q1101443")),
    ("SPORTS_TEAM", "NCAA Division I athletic programmes", 0,
     "?item wdt:P31 wd:Q2367225 ; wdt:P118 ?division . "
     "VALUES ?division { wd:Q2842604 wd:Q19673326 wd:Q94861615 }"),
    ("SPORTS_TEAM", "association football clubs", 40, by_class(["Q476028"], 40)),
    ("CHARACTER", "fictional characters", 20, by_class(
        ["Q95074", "Q15632617", "Q15773347", "Q1114461", "Q15773317", "Q1569167", "Q15711870",
         "Q3658341", "Q3966183"], 20)),
    ("FRANCHISE", "media franchises and video game series", 20, by_class(["Q196600", "Q7058673"], 20)),
    ("FRANCHISE", "musical groups", 50, by_class(["Q215380"], 50)),
    ("BRAND", "brands and trademarks", 20, by_class(["Q431289", "Q167270"], 20)),
    ("BRAND", "companies", 50, by_class(["Q891723", "Q4830453", "Q6881511"], 50)),
    ("CELEBRITY", "actors", 70, by_occupation("Q33999", 70)),
    ("CELEBRITY", "singers", 70, by_occupation("Q177220", 70)),
    ("CELEBRITY", "musicians", 70, by_occupation("Q639669", 70)),
    ("CELEBRITY", "rappers", 70, by_occupation("Q2252262", 70)),
    ("CELEBRITY", "association football players", 70, by_occupation("Q937857", 70)),
    ("CELEBRITY", "basketball players", 70, by_occupation("Q3665646", 70)),
    ("CELEBRITY", "American football players", 70, by_occupation("Q19204627", 70)),
    ("CELEBRITY", "baseball players", 70, by_occupation("Q10871364", 70)),
    ("CELEBRITY", "tennis players", 70, by_occupation("Q10833314", 70)),
    ("CELEBRITY", "film directors", 70, by_occupation("Q2526255", 70)),
]


def sparql(query, what):
    body = urllib.parse.urlencode({"query": query, "format": "json"}).encode()
    error = None
    for attempt in range(5):
        request = urllib.request.Request(ENDPOINT, data=body, headers={
            "Accept": "application/sparql-results+json", "User-Agent": USER_AGENT})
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


def select_ids():
    kinds = {}
    for kind, group, _, where in GROUPS:
        bindings = sparql(f"SELECT DISTINCT ?item WHERE {{ {where} }}", group)
        if not bindings:
            raise RuntimeError(f"Wikidata returned no entities for {group}; refusing to build a partial snapshot")
        fresh = 0
        for binding in bindings:
            entity_id = binding["item"]["value"].rsplit("/", 1)[-1]
            if ENTITY_ID.fullmatch(entity_id) and entity_id not in kinds:
                kinds[entity_id] = kind
                fresh += 1
        print(f"  {kind:11s} {group}: {len(bindings)} selected, {fresh} new", flush=True)
    return kinds


def fetch_names(entity_ids):
    labels = {}
    names = {entity_id: set() for entity_id in entity_ids}
    for start in range(0, len(entity_ids), BATCH_SIZE):
        batch = entity_ids[start:start + BATCH_SIZE]
        values = " ".join("wd:" + item for item in batch)
        query = f"""SELECT ?item ?property ?name WHERE {{
  VALUES ?item {{ {values} }}
  VALUES ?property {{ rdfs:label skos:altLabel wdt:P1449 }}
  ?item ?property ?name .
  FILTER(LANG(?name) IN ("en", "mul"))
}}"""
        for binding in sparql(query, f"names {start}-{start + len(batch)}"):
            entity_id = binding["item"]["value"].rsplit("/", 1)[-1]
            name = " ".join(binding["name"]["value"].split())
            if not name:
                continue
            if binding["property"]["value"].endswith("#label"):
                language = binding["name"].get("xml:lang")
                if language == "en" or entity_id not in labels:
                    labels[entity_id] = name
            else:
                names[entity_id].add(name)
        print(f"  names {start + len(batch)}/{len(entity_ids)}", flush=True)
    return labels, names


def usable_alias(alias, kind, common_words):
    """An alias is looked up in listing text, so a short or everyday word would flag ordinary listings."""
    if len(alias) < MIN_ALIAS_LENGTH or len(alias) > MAX_NAME_LENGTH or not LATIN_NAME.fullmatch(alias):
        return False
    words = [word for word in re.split(r"[^0-9a-z\u00c0-\u024f]+", alias.lower()) if word]
    if not words:
        return False
    if len(words) == 1:
        return kind != "CELEBRITY" and words[0] not in common_words and not words[0].isdigit()
    return True


def build_snapshot(output_path):
    retrieval_date = datetime.now(timezone.utc).date().isoformat()
    snapshot_version = f"wikidata-cc0-{retrieval_date}"
    common_words = {line.strip().lower() for line in COMMON_WORDS.read_text(encoding="utf-8").splitlines()
                    if line.strip() and not line.startswith("#")}
    kinds = select_ids()
    labels, names = fetch_names(sorted(kinds, key=lambda item: int(item[1:])))
    lines = []
    counts = Counter()
    alias_count = 0
    for entity_id in sorted(kinds, key=lambda item: int(item[1:])):
        label = labels.get(entity_id)
        kind = kinds[entity_id]
        if not label or len(label) > MAX_NAME_LENGTH or not LATIN_NAME.fullmatch(label):
            continue
        aliases = sorted({alias for alias in names[entity_id]
                          if alias != label and usable_alias(alias, kind, common_words)},
                         key=lambda alias: (len(alias), alias))[:MAX_ALIASES]
        counts[kind] += 1
        alias_count += len(aliases)
        lines.append(json.dumps({
            "aliases": sorted(aliases),
            "kind": kind,
            "label": label,
            "license": "CC0-1.0",
            "retrieved_date": retrieval_date,
            "snapshot_version": snapshot_version,
            "source_url": f"https://www.wikidata.org/wiki/{entity_id}",
            "wikidata_id": entity_id,
        }, ensure_ascii=False, sort_keys=True, separators=(",", ":")) + "\n")
    content = gzip.compress("".join(lines).encode("utf-8"), compresslevel=9, mtime=0)
    if len(content) > MAX_SNAPSHOT_BYTES:
        raise RuntimeError(f"Snapshot is {len(content)} bytes, above the {MAX_SNAPSHOT_BYTES}-byte budget")
    output_path.parent.mkdir(parents=True, exist_ok=True)
    temporary_path = output_path.with_name(output_path.name + ".tmp")
    temporary_path.write_bytes(content)
    temporary_path.replace(output_path)
    digest = hashlib.sha256(content).hexdigest()
    output_path.with_name(output_path.name + ".sha256").write_bytes(
        f"{digest}  {output_path.name}\n".encode("ascii"))
    for kind, count in sorted(counts.items()):
        print(f"{kind}: {count}")
    print(f"Wrote {len(lines)} entities, {alias_count} aliases, {len(content)} bytes gzip, "
          f"version {snapshot_version}, sha256 {digest}: {output_path}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT, help="output .jsonl.gz path")
    args = parser.parse_args()
    try:
        build_snapshot(args.output)
    except (OSError, RuntimeError) as error:
        print(f"build-famous-entities: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
