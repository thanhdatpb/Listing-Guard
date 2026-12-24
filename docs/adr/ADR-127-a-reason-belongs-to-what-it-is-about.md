# ADR-127: a reason belongs to what it is about

Status: proposed, 2026-12-24.

## Context

- "Giữ lại và ghi lý do" ([ADR-125](ADR-125-what-is-left-by-cause.md)) keeps a verdict of [ADR-068](ADR-068-unified-workspace-listing-page-and-shared-editing-parts.md) §5: a row
  for a listing, the hash of its text (`input_hash`), a pack, a rule and a position in the list of findings.
- The page read the rows that had the `input_hash` **and** the `analysis_version` of the stored check. That version holds the rules, the trademark ruleset, the catalog, the watchlist, the
  rule profile and the Nice classes. So a new month of the catalog, or one new entry of the watchlist, hid every reason of every listing, and people wrote the same reason again.
- Any edit of the listing hid them too, also one in a field the finding is not in.
- `mine()`, what the person said themselves, did not look at the version and found a verdict by its position and rule. After a new version another finding can stand at that position, and the
  verdict was shown on it.
- The table took three packs only. A "Nên xem" of the Amazon template, of something drawn on a picture or of a design like one that was taken down could not be put away.

## Decision

### 1. The address of a finding is its content

`FindingFingerprints` makes one hash (SHA-256) of a finding. It holds:

| Part | What goes in |
| --- | --- |
| The listing | Its id, so the same words in another listing, project or company are another finding |
| The check | The pack and the rule |
| The place | The field of the text, the picture, or the column of the template |
| The mark | Its name, when the finding names one |
| The words | Those the finding stands on. A finding of a whole field, a title that is too long for example, stands on all of it. A column stands on its value |

- Words and marks are compared as a reader takes them: upper and lower case, the width of a letter, signs nobody sees and the number of blanks make no difference. An accent does.
- A bullet or a tag is meant by its words, not by its number in the list: a bullet put before it changes nothing. The same words in two bullets are one thing.
- The words read from a picture are those of its file, which never changes, so the picture and the mark say it all.
- A design like one that was taken down is meant by the picture and the design that was taken down. A drawn object is meant by the picture and the kind of object.
- The hash is stored, never a word of the listing (`workspace_finding_verdict.fingerprint`, V116).
- What cannot be told from another finding has no fingerprint and takes no reason on the page: nothing is guessed.

The serial number of a mark is not part of it: a new catalog may name another filing of the same mark, and the reason was about the words and the name.

### 2. When a reason counts, and when it is asked for again

A reason counts when the check of now has a finding with the same fingerprint **at the same level or a lower one**. The level is kept beside the fingerprint and compared, it is not in the hash.

| What happened | The reason |
| --- | --- |
| New catalog, ruleset, watchlist entry, rule profile or Nice class; the finding is still there | Stays, with the name and the time of the day it was written |
| An edit in another field, or around the words | Stays |
| Two findings of a rule change places | Each keeps its own |
| The words changed, another mark is meant, another picture | Asked for again |
| The level rose | Asked for again; when it falls back the reason counts again |
| The words that were judged come back | Counts again |

The last word of a person on the same finding counts, also when it takes back what they said before. `reasons()` and `mine()` ask the same question and get the same answer.

A reason changes no level and opens no gate. "Cần sửa ngay" has no "Giữ lại và ghi lý do", on the page or for whoever calls the address by hand.

### 3. More to put away with a reason

"Giữ lại và ghi lý do" is offered for every "Nên xem" that has an address: also those of the Amazon template, of a design like one that was taken down, and of a drawn object **after its questions were
answered**. A question that is open wants an answer first, because the answer can make it "Cần sửa ngay".

### 4. Rows from before

- They keep counting as they did: at their position, in the very check they were given on.
- They get a fingerprint only while the stored check is still that check and the listing still has the text that was checked. The finding at that position is then the one the person judged.
  `VerdictFingerprintJob` does this in batches of 200 after the start, and a check that is made again for the same text does it first for its listing.
- Where the stored check is another one, the row stays without. Those reasons are asked for once more. How many there are depends on when the server is updated: right after an update with an unchanged
  catalog and watchlist there are few.

### 5. The design check

Its reasons ([ADR-124](ADR-124-handing-a-design-to-a-seller.md)) belonged to a version of the design and to the mark, not to a version of the check, so a new catalog or a new watchlist entry never
hid one, and a level that rose asked for a repair. One thing was missing: a person can correct the text they typed within a version, and the reason stayed when the words were other words near the
same mark. The address of such a reason now ends with a number made from the words. Reasons written before count for the mark, as they did. What was written about other words of the same mark is
offered to begin with, never taken as an answer.

### 6. Storage

V116, additive:

- `workspace_finding_verdict.fingerprint`, nullable, and a small index on the rows that still wait for theirs;
- the list of packs of that table, wider by `template-requirements`, `taken-down-designs` and `design-objects`;
- `workspace_listing_finding.about`, nullable: the key of the column of the template or the id of the design that was taken down, which was only in the message before.

The unique key of V65 stays as it is, because an older version of the application writes by it after `lg-update.sh rollback --no-restore`. When a finding stands where another one stood that the person
judged, the earlier row moves to a position no finding has (1,000,000 and up) and is found by its fingerprint.

## Consequences

- After the update every listing with a picture like one that was taken down is checked once more, because the check now keeps which design it is like. "Giữ lại và ghi lý do" appears for it after that.
- The page of a listing asks the database as often as before: 12 statements for a set of 61 listings with pictures.
- The statistics of false alarms count one row more when a person judges a changed text again, as before. A drawn object is counted by its code.
- No new flag. `/api/v1` and the messages of the internal app API are unchanged.

## Open questions

1. **Reasons that cannot be carried over.** A row whose check was replaced before the update has no address. Proposal: leave it, one more question per finding is better than a guess.
2. **The same picture uploaded again** is another picture and is asked about again. Proposal: keep it; to say it of the file would also carry a reason to a listing that never had it.
3. **The same words in two bullets are one thing**, so one reason answers both. Proposal: keep it, the person judged the words.
4. **A reason has no end.** One written two years ago still counts while the words and the level are the same. Proposal: keep it and show the date, as now; a time limit is a separate decision of
   the company.
5. **A lead cannot see all reasons of a project in one list.** Proposal: decide after some weeks of use.
