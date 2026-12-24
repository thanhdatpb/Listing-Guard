# Designs that were taken down

Off by default ([ADR-119](adr/ADR-119-designs-that-were-taken-down.md)). When a marketplace takes a listing or a design down, a lead says so once. From then on the
same picture anywhere in the company is "Cần sửa ngay", and one that looks like it is "Nên xem".

## Say that something was taken down

Open the pictures of the listing (`/listings/{id}/images`) or the design in "Kiểm thiết kế". In the block "Đã bị gỡ" choose the reason and the day, check the
marketplace, write a short note if it helps, and for a listing tick the pictures that were taken down. Do not paste the notice itself.

- The designs of a listing are ticked to begin with. In a listing without a picture of the kind "Design" nothing is ticked, and the form is refused until you
  tick one.
- "Ảnh này đang có ở {n} listing khác" beside a picture says how many other listings of the company use the same file. It is only a number, without names, and
  also counts projects you do not see. A picture you tick blocks the export of all of them: leave a shared size chart out, unless it is what was taken down.
- Only a lead of the project or an owner can do it. Everyone who may see the listing or the design sees what was recorded.
- Nothing is overwritten. "Rút lại" (take back) adds a line; the first one stays readable.

## What people see

| Picture | Level | Text | "Ready to export" |
| --- | --- | --- | --- |
| the same file | "Cần sửa ngay" | "Giống thiết kế đã bị gỡ ngày {ngày}" | blocked |
| looks like it, also mirrored, smaller, recompressed or in other colours | "Nên xem" | "Gần giống thiết kế đã bị gỡ ngày {ngày}" | not blocked |

The listings with such a picture count as not checked at once, and a job has them audited again within about a quarter of a minute (the queue of the audit decides when
they are done). The same happens when a takedown is taken back.

The link to the old listing or design is there only for a person who may see it. Other clients are never compared.

A picture without such a line was only not found to be like a recorded design. A design with one tint over all colours or cropped by 5% is missed most often (10 to
17 of 100 drawn copies), and a design on a mockup is not found at all. The numbers are in the ADR; they are from drawn designs, not from real ones.

## Turn it on

```text
LISTING_GUARD_WORKSPACE_ASSETS_ENABLED=true
LISTING_GUARD_WORKSPACE_TAKEDOWNS_ENABLED=true
```

On a server with Docker Compose, `scripts/vps/trademark-setup.sh takedowns on` sets the second line after `designs on` or `preview on`
([the server guide](deploy-vps.md#9-catalog-trademark)); neither needs the AI sidecar. `pictures off` leaves it on. `designs off` and `preview off` keep the picture store while it is on.

It needs the pictures and no AI sidecar. After the start a job reads the kept pictures one at a time and stores a hash of 64 bits for each; until a picture has its
hash, a design check says that it was not compared yet. How long the job takes on the server was not measured.

`LISTING_GUARD_WORKSPACE_TAKEDOWNS_NEAR_DISTANCE` (0 to 20, 8 to begin with) is in how many of the 64 bits two pictures may differ and still look alike. Lower it when
"Gần giống" is often wrong. A change needs a restart and no new hash.

## Data

`workspace_takedown`, `workspace_takedown_picture` and `workspace_picture_hash` (V113) belong to one client and go with `workspace purge`. They hold the reason, the
day, the note, who recorded it, checksums and hashes; no picture and no notice. Logs name ids only.
