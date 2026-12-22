# ADR-117: characters in the list of a picture, thresholds of the operator, answers that last

Status: proposed, 2026-12-22. Extends [ADR-112](ADR-112-listed-objects-drawn-in-a-picture.md).

## Context

Checked in the code: a look and an answer were tied to the version of the list, and the thresholds were inside the list. A new object or a new threshold was a
new version, and a new version threw away every look and every answer. The thresholds are unverified and will change once somebody measures them, so staff
would have answered the same questions again. The scores of every object were kept already (`workspace_picture_look.objects`), below the threshold too.

The first list has no character, and a character is what a made-to-order design most often borrows.

## Decision

### 1. Thresholds are the operator's

- `LISTING_GUARD_WORKSPACE_PICTURE_THRESHOLDS` names a YAML file on the server (`/operator/picture-thresholds.yaml`; Compose mounts the git-ignored
  folder `operator/` read-only). Empty: 0.10 for everything, unverified.
- They are compared with the kept scores each time a screen is shown. A change needs a restart of the API, no new look and no new answer.
- A file that cannot be read, names something that is not in the list or has a value that is not between 0 and 1 stops the start.
- `measure_objects.py --thresholds` reads the same file.

### 2. When an answer counts

For the same picture, the same bytes (SHA-256), the same object, and questions that are word for word the same (code, kind, Vietnamese and English), under
whichever published list it was given. Every published list stays in the application, so this is worked out from the lists and needs no column and no migration.
A picture is still looked at again for a new list, because the new list looks for more; until then it says "Chưa kiểm được hình". The answers come back
with the new look.

### 3. The list `design-objects-2026-12b`

The thirteen objects with the same questions, and thirty characters: Mickey Mouse, Minnie Mouse, Donald Duck, Winnie the Pooh, Tigger, Eeyore, Spider-Man, Iron
Man, Captain America, Deadpool, Darth Vader, Yoda, Grogu, Stormtrooper, Pikachu, Charizard, Hello Kitty, Kuromi, My Melody, SpongeBob, Patrick Star, Sonic
the Hedgehog, Super Mario, Bugs Bunny, Tweety, Scooby-Doo, Wonder Woman, Homer Simpson, Ninja Turtles, Naruto. A test holds that each is a name
`characters.v1.json` calls distinctive.

- One question each, "Nhân vật trong hình có phải {tên} không?": yes is "Cần sửa ngay", no is "Ổn", not answered is "Nên xem".
- The headline is "Có thể là nhân vật {tên}". At most the three best characters of a picture, by score, are shown.
- The first list stays in the application for its questions. The sidecar holds the served list only.
- It blocks nothing, as before.

## Measurements

Measured on 2026-12-22 with `measure_objects.py` in the sidecar image, two threads, no network, on 25 invented drawings (seven with a listed object, none with a
character). Before is the first list with 13 objects, after is `design-objects-2026-12b` with 43 entries.

| | before | after |
| --- | --- | --- |
| time per picture, p50 / p95 | 3,921 / 4,559 ms | 3,844 / 4,121 ms |
| peak memory of the look model alone | 1,012 MB | 1,059 MB |
| objects found of the 7 drawn | 7 | 7 |
| false flags of objects | 9 | 9 |
| false flags of characters | - | 4 (2 Winnie the Pooh, 1 Tigger, 1 My Melody) |
| clean drawings with any flag, of 18 | 4 | 5 |

The time is the image model's, which runs as before; thirty more text vectors cost nothing that can be measured.

**Recall on real designs is unknown.** No picture of a real character was used or may be committed, so nothing here says how often the model finds one, or
which of the thirty it can tell apart. `scripts/vps/measure-designs.sh` counts them on the server as the row `design_characters`, without a name.

## Open questions

1. A picture that reaches the threshold for more than three characters shows three. When all three are answered no, the picture is "Ổn" although a fourth had
   a lower score. Recommended: keep three until the first measurement on real designs, then decide whether the next one should move up.
2. An answer belongs to one picture. A design attached to a listing is a second picture with the same bytes and is asked about again. Recommended: keep it;
   carrying answers over would show who answered in another project.
3. The thirty names are a judgement. Recommended: replace them from the takedowns staff record (ADR-119), in a new list version.
4. Whether the thresholds of characters should start higher than those of objects. Recommended: measure first.
