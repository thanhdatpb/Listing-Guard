# ADR-118: a gallery of logos pictures are compared with

Status: proposed, 2026-12-22. Extends [ADR-112](ADR-112-listed-objects-drawn-in-a-picture.md) and [ADR-117](ADR-117-picture-list-with-characters-and-operator-thresholds.md).

## Context

Checked in the code: the catalog holds words only. `hf-convert` drops marks that are only a drawing (`logo_only`), the dataset has no drawing, and the text read
from a picture finds a logo only when it contains its name. A swoosh or a crest on a design is seen by nobody but the person who looks.

The sidecar already makes one vector for each of fourteen parts of a picture (SigLIP2, pinned) to score the listed objects. The same vector can be compared
with the vector of another picture.

## Decision

### 1. An operator chooses the logos

- `hf-convert --logo-candidates=<owners.txt>` writes `serial,owner,classes,status` of the live marks with drawing code 2 or 3 of the listed owners: the latest
  record of a mark, its latest party, the whole name compared without punctuation, case and legal suffix. It says counts and line numbers, never an owner.
- The one-shot job `logo-gallery` reads `catalogs/raw/logos/logos.csv` and one picture for each serial number. With `--live` it asks
  `https://tsdrapi.uspto.gov/ts/cd/rawImage/{serial}` for the drawings that are missing: the address is from the USPTO's FAQ, the type and the size of the answer
  are unverified, and an answer that is no JPEG or PNG within the limits is refused. It runs under the settings, the key, the lock and the pace of `tsdr-status`,
  at most 200 a run, and believes a `404` only when the same run proved the key.

### 2. Vectors, not pictures

- `logo_gallery` (V112) holds serial, label, owner, classes, SHA-256, model and vector, not the drawing. It is the same for every client, like the catalog. The
  vector is of the drawing without the empty paper around it, in a square.
- `POST /internal/look?vectors=true` returns the vector of every part besides the scores; `POST /internal/logo` the one of a logo. The objects are scored on the
  same fourteen parts as before. Without the flag the sidecar is asked what it was asked before.
- `workspace_picture_vector` (V112) keeps the vectors of a picture and its ten nearest logos. So a logo added later, or another threshold, needs no new look at
  any picture: only a comparison in the database. A picture of 14 parts takes about 43 KB, of 55 parts about 170 KB.
- The search is exact. Vectors are compared only with vectors of the same model: a logo of another model is refused, and pictures of another model count as not
  compared.

### 3. What a person sees

- From the threshold: "Có thể giống logo {nhãn}", "Nên xem", with the USPTO page and one question. Yes: "Cần sửa ngay". No: "Ổn" for that logo and that picture.
  At most three a picture, the likest first. It is no finding of an audit and blocks nothing.
- The threshold is in the operator's file (ADR-117), section `logos`, for all or for one serial number. It starts at 0.85.
- With an empty gallery the screen says that logos are not checked, and the level of the picture does not change for it. While there are logos and the picture was
  not compared yet, it is "Nên xem" and says so.
- The owner is never shown or logged, because it can be a person. No text says that a picture is free of logos.

## Measurements

`ai-sidecar/measure_logos.py`, 2026-12-22, on a developer machine: 40 invented logos in the gallery, 10 of them looked for, each drawn on a plain design with
words and other shapes at four widths, and ten designs without any logo. "Reported" is at the starting threshold 0.85.

| Width of the logo | Parts | Right logo first | Right logo reported | Score of the right logo, lowest / median | Another logo reported too |
| --- | --- | --- | --- | --- | --- |
| 5% of the picture | 14 (`standard`) | 5 of 10 | 1 of 10 | 0.673 / 0.797 | 1 of 10 |
| 5% | 55 (`fine`) | 9 of 10 | 8 of 10 | 0.758 / 0.875 | 2 of 10 |
| 10% | 14 | 9 of 10 | 9 of 10 | 0.813 / 0.907 | 2 of 10 |
| 10% | 55 | 10 of 10 | 10 of 10 | 0.884 / 0.940 | 4 of 10 |
| 20% | 14 | 10 of 10 | 10 of 10 | 0.900 / 0.949 | 3 of 10 |
| 20% | 55 | 10 of 10 | 10 of 10 | 0.900 / 0.965 | 6 of 10 |
| 40% | 14 | 10 of 10 | 10 of 10 | 0.898 / 0.967 | 4 of 10 |
| 40% | 55 | 10 of 10 | 10 of 10 | 0.898 / 0.967 | 7 of 10 |
| no logo | 14 | | | best score of the gallery: 0.789 median, 0.841 highest | 0 of 10 |
| no logo | 55 | | | best score of the gallery: 0.832 median, 0.896 highest | 3 of 10 |

Time per picture with two threads: 3.6 to 4.0 s with 14 parts, which is what the look for objects costs without logos, and 15.2 to 15.9 s with 55 parts. Peak
memory 1,109 MB with either. The comparison in the database was not measured with a large gallery.

These are clean, flat, invented shapes. They show what size and grid change. **How often a real logo on a real design is found is unknown**, and so is how many
false likenesses a gallery of real logos brings.

## Open questions

1. Is `standard` or `fine` right for the server? Recommendation: `standard` first, `fine` if the time per picture is acceptable there; small marks on a sleeve or
   a chest are what it is for.
2. The threshold 0.85 is a guess from invented logos. Recommendation: fill the gallery, run it for two weeks, then raise it for every logo people keep answering
   "Không" to.
3. The label is the operator's own word. Recommendation: the brand and what is drawn ("Zorvexa, ngôi sao"), so that a person knows what to look for.
4. A likeness blocks nothing, also after a person said yes. Recommendation: keep; the design review (ADR-107) is where a person decides.
