# Gallery of logos

Off by default ([ADR-118](adr/ADR-118-gallery-of-logos.md)). The parts of a picture are compared with the drawings of registered logos an operator chose. When a
part is like one of them, "Kiểm thiết kế" and the pictures of a listing say "Có thể giống logo {nhãn}", with the page of the USPTO and one question, "Logo trong
hình có phải logo {nhãn} không?".

- A likeness alone is "Nên xem". Yes is "Cần sửa ngay", no is "Ổn" for that logo and that picture. At most three logos of a picture are shown. It blocks nothing.
- Only the logos of the gallery are looked for. With an empty gallery the screen says that logos are not checked. A small, bent, half-hidden or restyled logo
  can be missed: a picture without a likeness was not cleared of logos.
- It needs the pictures, the object search and the AI sidecar ([design check](design-check.md)).

## Fill the gallery

Run from the checkout on the server; `DC` stands for `docker compose -f docker-compose.prod.yml --profile prod --profile tools`.

1. Write the owners you care about into `catalogs/raw/owners.txt`, one name a line as the register writes it (`#` starts a comment). Then list their live marks
   that have a drawing (code 2, a design without words, or 3, a design with words). This reads the downloaded dataset
   ([catalog guide](trademark-catalog.md)) and asks nobody:

   ```bash
   DC run --rm --build hf-convert --input=hf --logo-candidates=owners.txt --output=logo-candidates.csv
   ```

2. Pick the rows you want. Add a column `label`, the short name people will read, and save them as `catalogs/raw/logos/logos.csv`:

   ```text
   serial,label,owner,classes
   ```

   Copy the serial numbers from the list, never from memory.
3. Give each logo its drawing: open its page on `https://tsdr.uspto.gov`, save the drawing as `catalogs/raw/logos/<serial>.png` (or `.jpg`). Then:

   ```bash
   DC run --rm logo-gallery --dry-run
   DC run --rm logo-gallery
   ```

   Or let the job ask the USPTO for the drawings that are missing, at most 200 a run, with the key and the pace of
   [`tsdr-status`](trademark-catalog.md). It needs `TSDR_DOWNLOAD_ENABLED=true` and `LISTING_GUARD_TSDR_API_KEY`. The address comes from the USPTO's FAQ;
   what it answers was never seen, so start with one:

   ```bash
   DC run --rm logo-gallery --live --max=1
   DC run --rm logo-gallery --live
   ```

4. Set `LISTING_GUARD_WORKSPACE_LOGO_GALLERY_ENABLED=true` in `.env` and start the API again; on the server `scripts/vps/trademark-setup.sh logos on` does both. It
   refuses while the pictures, the object search or the sidecar is off, and warns when the gallery is empty. Pictures looked at before are looked at once more, in
   the background.

A logo added later needs no new look: the vectors of the pictures are kept and compared again. `--remove=<serial>` takes one logo out, `--clear` empties the
gallery (needed when the image model of the sidecar changes, because vectors of two models are never compared).

`catalogs/raw/` is git-ignored: drawings, owners and serial numbers stay on the server. The database keeps the vector and the SHA-256 of a drawing, not the
drawing. The job logs counts and serial numbers, never an owner.

## Threshold and grid

Everything starts at a likeness of 0.85, which was read off invented logos and is unverified on real ones. Change it in the file of
[your own thresholds](design-check.md#objects-and-characters-drawn-in-the-picture), without a new look:

```yaml
logos:
  default: 0.88
  "90000000": 0.92      # one logo that is reported too often, by its serial number
```

`AI_SIDECAR_LOGO_GRID=fine` cuts a picture into 55 parts instead of 14. It finds small logos more often and takes about four times as long; the numbers are in
[ADR-118](adr/ADR-118-gallery-of-logos.md#measurements). Pictures looked at before keep the parts they had.

`python measure_logos.py` in the sidecar measures both on invented logos ([sidecar](../ai-sidecar/README.md)).
