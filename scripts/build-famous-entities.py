#!/usr/bin/env python3
"""Build a small, provenance-carrying CC0 Wikidata snapshot; golden data is never read."""

import argparse
import json
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
import time
from datetime import datetime, timezone
from pathlib import Path


ENDPOINT = "https://query.wikidata.org/sparql"
ENTITY_API = "https://www.wikidata.org/w/api.php"
USER_AGENT = "ListingGuard-famous-entity-snapshot/1.0 (https://github.com/thanhdatpb/Listing-Guard)"
DEFAULT_OUTPUT = Path(__file__).resolve().parents[1] / (
    "trademark-scanner/src/main/resources/matching/famous-entities.v1.jsonl"
)
MAX_ENTITIES_PER_KIND = 60
MAX_CELEBRITIES_PER_OCCUPATION = 15
MAX_SNAPSHOT_BYTES = 2 * 1024 * 1024
ENTITY_ID = re.compile(r"Q[1-9][0-9]*$")

ENTITY_CLASSES = (
    ("BRAND", ("Q431289", "Q167270")),
    ("FRANCHISE", ("Q196600",)),
    ("CHARACTER", ("Q95074",)),
    ("SPORTS_TEAM", ("Q4438121",)),
)
CELEBRITY_OCCUPATIONS = (
    "Q33999",       # actor
    "Q177220",      # singer
    "Q639669",      # musician
    "Q2066131",     # athlete
    "Q82955",       # politician
    "Q49757",       # writer
    "Q250867",      # comedian
    "Q2526255",     # film director
)


def entity_query(kind, class_ids=(), occupations=(), limit=MAX_ENTITIES_PER_KIND):
    if occupations:
        type_clause = (
            "?item wdt:P106 wd:" + occupations[0] + " ; wikibase:sitelinks ?links .\n"
        )
    else:
        type_clause = (
            "?item wdt:P31 ?class ; wikibase:sitelinks ?links .\n"
            "  VALUES ?class { " + " ".join("wd:" + item for item in class_ids) + " }\n"
        )
    return f"""
SELECT DISTINCT ?item ?itemLabel ?links
WHERE {{
  {type_clause}
  FILTER(?links >= 15)
  SERVICE wikibase:label {{ bd:serviceParam wikibase:language "en" . }}
}}
ORDER BY DESC(?links) ?item
LIMIT {limit}
"""


def fetch_bindings(query, kind):
    parameters = urllib.parse.urlencode({"query": query, "format": "json"})
    request = urllib.request.Request(
        ENDPOINT + "?" + parameters,
        headers={
            "Accept": "application/sparql-results+json",
            "User-Agent": USER_AGENT,
        },
    )
    try:
        response_context = urllib.request.urlopen(request, timeout=90)
    except urllib.error.HTTPError as error:
        detail = error.read(500).decode("utf-8", errors="replace")
        raise RuntimeError(f"Wikidata {kind} query returned HTTP {error.code}: {detail}") from error
    with response_context as response:
        if response.status != 200:
            raise RuntimeError(f"Wikidata SPARQL returned HTTP {response.status}")
        payload = json.load(response)
    bindings = payload.get("results", {}).get("bindings")
    if not isinstance(bindings, list):
        raise RuntimeError("Wikidata SPARQL response is missing results.bindings")
    return bindings


def read_value(binding, name):
    return binding.get(name, {}).get("value", "").strip()


def fetch_aliases(entity_ids):
    aliases_by_id = {}
    batches = [entity_ids[start:start + 50] for start in range(0, len(entity_ids), 50)]
    for batch_number, batch in enumerate(batches):
        if batch_number:
            time.sleep(1)
        parameters = urllib.parse.urlencode({
            "action": "wbgetentities",
            "ids": "|".join(batch),
            "props": "aliases",
            "languages": "en",
            "format": "json",
        })
        request = urllib.request.Request(
            ENTITY_API + "?" + parameters,
            headers={"User-Agent": USER_AGENT},
        )
        try:
            with urllib.request.urlopen(request, timeout=60) as response:
                payload = json.load(response)
        except (urllib.error.URLError, OSError, json.JSONDecodeError) as error:
            raise RuntimeError(f"Wikidata entity API failed for a batch of {len(batch)} QIDs: {error}") from error
        entities = payload.get("entities")
        if not isinstance(entities, dict):
            raise RuntimeError("Wikidata entity API response is missing entities")
        for entity_id in batch:
            entry = entities.get(entity_id, {})
            english_aliases = entry.get("aliases", {}).get("en", [])
            aliases_by_id[entity_id] = {
                alias.get("value", "").strip()
                for alias in english_aliases
                if alias.get("value", "").strip()
            }
    return aliases_by_id


def collect_entities():
    queries = [("CELEBRITY", (), (occupation,), MAX_CELEBRITIES_PER_OCCUPATION)
               for occupation in CELEBRITY_OCCUPATIONS]
    queries.extend((kind, class_ids, (), MAX_ENTITIES_PER_KIND) for kind, class_ids in ENTITY_CLASSES)
    entities = {}
    for query_number, (kind, class_ids, occupations, limit) in enumerate(queries):
        if query_number:
            time.sleep(1)
        bindings = fetch_bindings(entity_query(kind, class_ids, occupations, limit), kind)
        for binding in bindings:
            entity_id = read_value(binding, "item").rsplit("/", 1)[-1]
            label = read_value(binding, "itemLabel")
            if not ENTITY_ID.fullmatch(entity_id) or not label or label == entity_id:
                continue
            entity = entities.get(entity_id)
            if entity is None:
                entities[entity_id] = {"wikidata_id": entity_id, "label": label, "kind": kind, "aliases": set()}
    aliases_by_id = fetch_aliases(sorted(entities))
    for entity_id, aliases in aliases_by_id.items():
        label = entities[entity_id]["label"]
        entities[entity_id]["aliases"] = {alias for alias in aliases if alias != label}
    return entities


def build_snapshot(output_path):
    retrieval_date = datetime.now(timezone.utc).date().isoformat()
    snapshot_version = f"wikidata-cc0-{retrieval_date}"
    entities = collect_entities()
    records = []
    for entity_id, entity in sorted(entities.items()):
        records.append({
            "aliases": sorted(entity["aliases"]),
            "kind": entity["kind"],
            "label": entity["label"],
            "license": "CC0-1.0",
            "retrieved_date": retrieval_date,
            "snapshot_version": snapshot_version,
            "source_url": f"https://www.wikidata.org/wiki/{entity_id}",
            "wikidata_id": entity_id,
        })
    if len(records) < 200:
        raise RuntimeError(f"Wikidata returned only {len(records)} usable entities; refusing to replace the snapshot")
    content = "".join(json.dumps(record, ensure_ascii=False, sort_keys=True, separators=(",", ":")) + "\n"
                      for record in records).encode("utf-8")
    if len(content) > MAX_SNAPSHOT_BYTES:
        raise RuntimeError(f"Snapshot is {len(content)} bytes, above the {MAX_SNAPSHOT_BYTES}-byte budget")
    output_path.parent.mkdir(parents=True, exist_ok=True)
    temporary_path = output_path.with_suffix(output_path.suffix + ".tmp")
    temporary_path.write_bytes(content)
    temporary_path.replace(output_path)
    print(f"Wrote {len(records)} entities ({len(content)} bytes), version {snapshot_version}: {output_path}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT, help="output JSONL path")
    args = parser.parse_args()
    try:
        build_snapshot(args.output)
    except (urllib.error.URLError, OSError, RuntimeError, json.JSONDecodeError) as error:
        print(f"build-famous-entities: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
