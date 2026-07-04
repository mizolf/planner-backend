# Trip Image Upload — Implementation Plan

> Adds a single uploaded cover image per trip, stored in Supabase Storage. Community trips (public `Trip` rows) inherit the image through their DTOs; clones get their own copy of the file; applying a template copies the template's `imageUrl` onto the new trip.

**Goal:** `POST /trips/{tripId}/image` (multipart) uploads a cover image → backend validates it, stores the file in a public Supabase Storage bucket, saves the public URL in `trips.image_url`. `DELETE /trips/{tripId}/image` removes it.

**Architecture:** New `SupabaseStorageService` (low-level REST client, no trip knowledge) + `TripImageService` (validation, authorization, orchestration), mirroring the existing `GeocodingConfig`/`GeocodingProperties`/`GeocodingService` RestClient trio. `TripService` gains only two small hooks (clone copy, delete cleanup); `TripTemplateService.applyTemplate` gains one line.

**Tech stack:** Spring Boot 4, Spring Data JPA, Flyway, Lombok, Postgres (Supabase), Supabase Storage REST API via `RestClient`.

**Decisions locked in (from design discussion):**
- User uploads a file (multipart); backend proxies to Supabase Storage — no presigned URLs
- Public bucket `trip-images`; the **full public URL** is stored in `trips.image_url` (matches the `TripTemplate.imageUrl` precedent; frontend consumes it directly)
- Object key scheme `trips/{tripId}/{uuid}.{ext}` — fresh UUID per upload avoids stale CDN cache on replace
- Permission: `TripAuthorizationService.validateEditorOrOwner` (image is a trip attribute like any other)
- Clone **copies the file** in the bucket (own URL — replacing/deleting the original can never break the clone)
- Replace and trip-delete clean up the old file **best-effort** (log a warning, never fail the request)
- Validation: `image/jpeg`, `image/png`, `image/webp`; max 5 MB; magic-byte sniff (no Tika dependency); extension derived from the validated type, never from the client filename
- Template/style image *data* (populating `templates.json`) is a separate later task — the plumbing already exists
- No tests in this PR; verification is the manual smoke test below

**Supabase Storage REST API (verified):**

| Operation | Request |
|-----------|---------|
| Upload | `POST {SUPABASE_URL}/storage/v1/object/{bucket}/{path}` — raw bytes body, `Content-Type: <image mime>`, headers `Authorization: Bearer <service-key>` + `apikey: <service-key>` |
| Copy | `POST {SUPABASE_URL}/storage/v1/object/copy` — JSON `{"bucketId","sourceKey","destinationKey"}` |
| Delete | `DELETE {SUPABASE_URL}/storage/v1/object/{bucket}/{path}` |
| Public URL | `{SUPABASE_URL}/storage/v1/object/public/{bucket}/{path}` (no auth for downloads; writes always need the service key) |

---

## Task 0: One-time manual Supabase setup

In the Supabase dashboard: **Storage → New bucket** → name `trip-images`, **Public bucket ON**. Optionally set bucket-level limits (5 MB, allowed MIME types) as defense-in-depth. Copy the project URL and service key from **Settings → API**.

## Task 1: Config (`.env` + `application.properties`)

**Why:** Pure additive foundation; nothing compiles against it yet.

**Files:**
- Modify: `.env` (local only, not committed)
- Modify: `src/main/resources/application.properties`

`.env` additions:
```
SUPABASE_URL=https://<project-ref>.supabase.co
SUPABASE_SERVICE_KEY=<service key>
```

`application.properties` additions:
```properties
# Supabase Storage
supabase.storage.url=${SUPABASE_URL}
supabase.storage.service-key=${SUPABASE_SERVICE_KEY}
supabase.storage.bucket=trip-images

# Multipart limits
spring.servlet.multipart.max-file-size=5MB
spring.servlet.multipart.max-request-size=6MB
```

## Task 2: Migration + entity field

**Why:** `ddl-auto=validate` — the column must exist before the entity field.

**Files:**
- Create: `src/main/resources/db/migration/V12__add_trip_image.sql`
- Modify: `src/main/java/com/mcesnik/planner_backend/model/Trip.java`

```sql
-- Single cover image per trip, stored as the full Supabase Storage public URL.
ALTER TABLE public.trips
    ADD COLUMN image_url character varying(512);
```

Entity: `@Column(name = "image_url") private String imageUrl;`

## Task 3: Supabase config trio

**Why:** Mirrors the established `GeocodingProperties`/`GeocodingConfig` pattern.

**Files:**
- Create: `src/main/java/com/mcesnik/planner_backend/config/SupabaseStorageProperties.java` — `@ConfigurationProperties(prefix = "supabase.storage")` record `(String url, String serviceKey, String bucket)`
- Create: `src/main/java/com/mcesnik/planner_backend/config/SupabaseStorageConfig.java` — `@EnableConfigurationProperties` + a `RestClient supabaseStorageRestClient` bean: `baseUrl(props.url())`, default headers `Authorization: Bearer <key>` and `apikey: <key>`

Multiple `RestClient` beans already coexist (`photonRestClient`, Gemini) — injection resolves by parameter name.

## Task 4: Exceptions

**Files:**
- Create: `src/main/java/com/mcesnik/planner_backend/exception/InvalidFileException.java` → handled as **400** `INVALID_FILE`
- Create: `src/main/java/com/mcesnik/planner_backend/exception/ImageStorageException.java` → **502** `IMAGE_UPLOAD_FAILED` (mirror the `AIGenerationException` handler)
- Modify: `GlobalExceptionHandler.java` — the two above, plus `MaxUploadSizeExceededException` → **413** in the project's `ErrorResponse` shape (default ProblemDetail body would be inconsistent with the rest of the API)

## Task 5: `SupabaseStorageService`

**Why:** Isolated low-level client — testable, no trip knowledge.

**Files:**
- Create: `src/main/java/com/mcesnik/planner_backend/service/SupabaseStorageService.java`

Methods:
- `String upload(String objectPath, byte[] bytes, MediaType contentType)` — POST raw bytes, wrap failures in `ImageStorageException`, return `publicUrl(objectPath)`
- `void copy(String sourceKey, String destinationKey)` — JSON body via a local record `CopyRequest(String bucketId, String sourceKey, String destinationKey)`
- `void delete(String objectPath)` — **best-effort**: try/catch, log warning, never throw
- `String publicUrl(String objectPath)` — `url + "/storage/v1/object/public/" + bucket + "/" + objectPath`
- `Optional<String> extractObjectPath(String imageUrl)` — the path only if the URL starts with our public prefix; empty for null/external URLs. This is what makes cleanup safely skip template-inherited or external URLs.

**Gotcha (upload URI):** string-concatenate the path — `.uri("/storage/v1/object/" + bucket + "/" + objectPath)`. Passing `objectPath` as a URI template variable would encode its `/` as `%2F`. Safe because generated keys are `[a-z0-9./-]` only.

```java
restClient.post()
        .uri("/storage/v1/object/" + props.bucket() + "/" + objectPath)
        .contentType(contentType)
        .body(bytes)
        .retrieve()
        .toBodilessEntity();
```

## Task 6: `TripImageService`

**Files:**
- Create: `src/main/java/com/mcesnik/planner_backend/service/TripImageService.java`

Inject `TripRepository`, `TripAuthorizationService`, `SupabaseStorageService`, `TripMapper`. Constants: `MAX_BYTES = 5 * 1024 * 1024`; allowed types `{image/jpeg→jpg, image/png→png, image/webp→webp}`.

- `uploadImage(Long tripId, MultipartFile file, User currentUser)`:
  1. `validateEditorOrOwner` (nonexistent trip → 404, VIEWER → 403 — existing behavior)
  2. Validate: non-null/non-empty, size ≤ 5 MB, declared content type in allowlist, **magic bytes match** (JPEG `FF D8 FF`, PNG `89 50 4E 47`, WebP `RIFF….WEBP`) → else `InvalidFileException`
  3. Upload to `trips/{tripId}/{uuid}.{ext}`, set + save `imageUrl`
  4. Best-effort delete of the old file via `extractObjectPath(oldUrl)`
  5. Return `TripResponse`
- `deleteImage(Long tripId, User currentUser)`: validate → capture old URL → `setImageUrl(null)` + save → best-effort file delete → return `TripResponse` (idempotent when no image)

**Ordering rule:** upload new → save DB → delete old **last**. Worst case is an orphaned file, never a broken URL.

## Task 7: Controller endpoints

**Files:**
- Modify: `src/main/java/com/mcesnik/planner_backend/controller/TripController.java`

```java
@PostMapping(value = "/{tripId}/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
ResponseEntity<TripResponse> uploadImage(@PathVariable Long tripId, @RequestParam("file") MultipartFile file)

@DeleteMapping("/{tripId}/image")
ResponseEntity<TripResponse> deleteImage(@PathVariable Long tripId)
```

No `SecurityConfiguration` change — `/trips/**` is already `authenticated()`.

## Task 8: DTOs + mappers

**Files:**
- Modify: `responses/TripResponse.java` — add `imageUrl` (`TripDetailResponse` extends it, so it inherits the field)
- Modify: `responses/PublicTripSummaryResponse.java`, `responses/PublicTripDetailResponse.java` — add `imageUrl`
- Modify: `mapper/TripMapper.java` — `.imageUrl(...)` in `toResponse`, `setImageUrl(...)` in `toDetailResponse`
- Modify: `mapper/PublicTripMapper.java` — `.imageUrl(...)` in `toSummary` and `toDetail`

The `PublicTripMapper` change is all community trips need.

## Task 9: Clone, delete-trip, apply-template hooks

**Files:**
- Modify: `src/main/java/com/mcesnik/planner_backend/service/TripService.java` (inject `SupabaseStorageService`)
- Modify: `src/main/java/com/mcesnik/planner_backend/service/TripTemplateService.java`

- **`cloneTrip`** (after the clone is saved, so its id exists): if the source image is in our bucket (`extractObjectPath` present) → `copy(srcKey, "trips/{cloneId}/{uuid}.{ext}")` in try/catch (on failure: log, clone stays imageless — never fail the clone) → set the copied file's public URL. If the source URL is external → copy the string as-is (safe: cleanup never deletes external URLs).
- **`deleteTrip`**: capture `imageUrl` before deleting, best-effort file delete after.
- **`applyTemplate`**: add `.imageUrl(template.getImageUrl())` to the `Trip.builder()` chain. That is the entire template-side change.

---

## Edge cases

| Case | Behavior |
|------|----------|
| Trip without image | `imageUrl: null` in all DTOs |
| Upload to nonexistent trip / non-member | 404 (`ResourceNotFoundException` via membership check) |
| VIEWER uploads | 403 `ForbiddenException` |
| File > 5 MB | Multipart limit fires before the controller → **413** (grossly oversized bodies may get a Tomcat connection reset instead — expected, `maxSwallowSize`) |
| Wrong/spoofed content type | Magic-byte check → **400** `INVALID_FILE` |
| Supabase down during upload/copy | **502** `IMAGE_UPLOAD_FAILED` |
| Supabase down during cleanup delete | Logged warning; request succeeds |

## Smoke test

1. Create the bucket (Task 0), fill `.env`, `./gradlew bootRun` → Flyway applies V12, schema validation passes.
2. Login → JWT; create a trip → `tripId`.
3. `curl -i -X POST localhost:8080/trips/$ID/image -H "Authorization: Bearer $JWT" -F "file=@photo.jpg;type=image/jpeg"` → 200 with `imageUrl`; the URL renders in a browser.
4. Upload a second image → different URL; old object gone from the bucket.
5. Negatives: `.txt` → 400; > 5 MB → 413/reset; random tripId → 404.
6. `PATCH /trips/$ID/visibility` → PUBLIC; `GET /trips/public` includes `imageUrl`; clone as another user → clone has its **own** URL (second object under `trips/{cloneId}/`).
7. `DELETE /trips/$ID/image` → `imageUrl: null`; `DELETE /trips/$ID` → file removed from the bucket.
8. Apply a template → the new trip's `imageUrl` equals the template's (currently null — mechanism ready).

## Out of scope (deferred)

- Populating template/style images in `templates.json` (separate data task)
- User avatars, multiple images per trip, private bucket / signed URLs
