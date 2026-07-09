# Template Cover Images

> Gives trip styles and trip templates real cover images, stored in a dedicated public Supabase Storage bucket. Applying a template copies the image into the trip's own bucket so trips stay independent of the template catalogue.

**Goal:** Fill the existing (always-`null`) `imageUrl` fields of styles and templates in `templates.json`, and make `applyTemplate` give the new trip its **own copy** of the image instead of sharing the template's file.

## Decisions locked in (from design discussion)

- **Own storage, not hotlinks.** Template images live in a second public bucket `template-images`, uploaded manually via the Supabase dashboard. No third-party URLs → no link rot, no hotlink blocking.
- **Separate bucket, not a `templates/` prefix in `trip-images`.** All mutating storage code (upload/copy/delete) is scoped to `trip-images`, so nothing in the app can ever touch a template image — safety by construction rather than by convention.
- **`templates.json` stores bare filenames** (e.g. `"imageUrl": "ibiza.jpg"`). `SUPABASE_URL` is environment-specific (env var), so full URLs would tie a versioned resource file to one Supabase project. The seeder expands filenames to full template-bucket public URLs at seed time; values starting with `http` pass through verbatim, so full/external URLs still work if ever needed.
- **Copy-on-apply.** `applyTemplate` copies `template-images/{file}` → `trip-images/trips/{tripId}/{uuid}.{ext}` after the trip is saved, and stores the resulting public URL on the trip. Consequences:
  - Replacing or deleting a template image in the catalogue can never break existing trips.
  - The user replacing/deleting their trip's image deletes only the trip's own copy.
  - Cloning a trip created from a template already works — the image is a regular `trip-images` object, handled by the existing `cloneImageUrl`.
- **Best-effort, like clone.** If the storage copy fails, the trip is created without an image and a warning is logged; applying a template never fails because of the image.
- If a template's `imageUrl` is not from the template bucket (a genuinely external URL), the URL string is shared as-is — cleanup only ever deletes objects in `trip-images`, so sharing is safe.

## Storage layout

| Bucket | Public | Written by | Contents |
|--------|--------|-----------|----------|
| `trip-images` | yes | app (upload/copy/delete) | `trips/{tripId}/{uuid}.{ext}` — one cover per trip |
| `template-images` | yes | manually via dashboard | `{name}.jpg` at the bucket root — 8 template covers (styles have no images yet) |

Copy across buckets uses the Supabase Storage copy endpoint's `destinationBucket` field:
`POST /storage/v1/object/copy` — JSON `{"bucketId","sourceKey","destinationBucket","destinationKey"}`.

## Changes

- `SupabaseStorageProperties` — new `templateBucket` property (`supabase.storage.template-bucket=template-images`).
- `SupabaseStorageService` — bucket-aware internals: `templatePublicUrl(path)`, `extractTemplateObjectPath(url)`, `copyFromTemplateBucket(sourceKey, destKey)`. The copy destination is always `trip-images`; nothing writes to the template bucket.
- `TripTemplateSeeder` — `resolveImageUrl(ref)`: `null` → `null`, `http…` → verbatim, anything else → `templatePublicUrl(ref)`. Applied to both styles and templates.
- `TripTemplateService.applyTemplate` — no longer copies the URL string at build time; after save, `copyTemplateImage(template.getImageUrl(), trip.getId())` performs the storage copy (mirrors `TripService.cloneImageUrl`).
- `templates.json` — all 12 `imageUrl` fields set to `{slug}.jpg`.

## One-time manual Supabase setup (done)

1. **Storage → New bucket** → name `template-images`, **Public bucket ON**.
2. Upload template covers to the bucket root and reference them by filename in `templates.json`. Currently: `ibiza.jpg`, `berlin.jpg`, `maldives.jpg`, `bali.jpg`, `prague.jpg`, `como.jpg`, `iceland.jpg`, `marakech.jpg`. Style images can be added the same way later (`imageUrl` is `null` for all four styles for now).

## Verification (manual smoke test)

1. Start the app — seeder logs `Seeded 4 styles with 8 templates`; `GET /explore/styles` returns non-null `imageUrl`s pointing at `template-images`.
2. Apply a template — response `imageUrl` points at `trip-images/trips/{id}/…`, and the object exists in the bucket.
3. Delete that trip's image — the template image still loads.
4. Apply a template whose image file is missing from the bucket — trip is created, warning logged, `imageUrl` null. (Copy of a non-existent object fails → best-effort path.)
