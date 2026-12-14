# Common-English-word filter for sound-alike matching (v1, 2026-12-14)
Source: DeepSeek prompt 43 reviewed + our test with Ubuntu wamerican (SCOWL size 50, 99k lines) and wamerican-large (size 70, 164k).

## Choice
- SCOWL (permissive, keep its copyright notice in NOTICE). Size 60, american spelling, with inflections (plurals, -ed, -ing are in the SCOWL lists).
  Build from the SCOWL source (GitHub en-wl/wordlist) at a pinned release; do not use wordfreq data (CC BY-SA), COCA, Web 1T, Wiktionary.
- Slang supplement: small hand-curated file (bruh, sus, yall, y'all, lowkey, ...) written by us, reviewed by the team; no third-party slang list needed.

## Must-do filters (finding from our test)
1. KEEP ONLY all-lowercase entries. SCOWL contains proper names INCLUDING BRANDS: Nike, Pepsi, Gucci, Adidas, Reebok, Hermes, Starbucks are all in size 50 (capitalised).
   If case is ignored, "nike" counts as a common word and the brand list leaks into the filter. Lowercase-only size 50 = 62,887 words.
2. Drop entries with apostrophes ('s possessives).
3. Subtract our famous-mark list and the exact live word marks we flag as strong, so the filter can never hide them.
4. The filter applies ONLY to sound-alike / fuzzy candidates. Exact matches (apple, target, coach, dove, guess, shell) still go through normal scoring.

## Test result (size 50 lowercase vs size 70)
- Not in either list -> will be flagged as sound-alike: nyke, kool, fone, adidaz, pepsy, reebock, hermez, starbux, gucy, bruh, sus, yall.
- In list -> filtered as real words: love, live, bland, blend, vibes, lit, mama, nite, dove, coach, guess, target, shell, apple.
- Note "nite" is a real dictionary entry, so "Nite" vs a mark "NITE..." is only caught by exact/fuzzy path, not sound-alike.
- bruh/sus/yall are missing -> they need the slang supplement, otherwise e.g. "sus" could be called a sound-alike of a mark "SUZ".

## Java
- Load once into a sorted String[] (or fastutil ObjectOpenHashSet); ~120k words is a few MB. Lookup on the normalized lowercase token.
