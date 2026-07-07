# Trip Image Upload — Frontend Integration

Kratki priručnik za frontend pri integraciji slike putovanja. Pokriva nove endpointe, prošireni oblik postojećih odgovora, pravila validacije i tipične tokove.

## TL;DR

- **2 nova endpointa**: `POST /trips/{tripId}/image` (multipart upload) i `DELETE /trips/{tripId}/image`. Oba vraćaju ažurirani `TripResponse`.
- **Novo polje `imageUrl`** (string ili `null`) u: `TripResponse`, `TripDetailResponse`, `PublicTripSummaryResponse`, `PublicTripDetailResponse`. Template odgovori su ga već imali.
- `imageUrl` je **trajni javni URL** — ide direktno u `<img [src]>`, bez tokena i bez isteka.
- Jedna slika po tripu; novi upload **zamjenjuje** staru.
- Dozvoljeno: **JPEG, PNG, WebP** do **5 MB** — validiraj i na frontendu prije slanja radi boljeg UX-a.

## Auth model

| Endpoint | JWT | Uloga na tripu |
|----------|-----|----------------|
| `POST /trips/{tripId}/image` | ✅ | OWNER ili EDITOR |
| `DELETE /trips/{tripId}/image` | ✅ | OWNER ili EDITOR |

VIEWER dobiva **403**. Ne-član (ili nepostojeći trip) dobiva **404** — postojanje tripa se ne otkriva.

JWT se šalje kao i drugdje:
```
Authorization: Bearer <token>
```

## Endpoint reference

### 1. Upload / zamjena slike

```
POST /trips/{tripId}/image
Content-Type: multipart/form-data
```

Datoteka se šalje u multipart polju **`file`**. U Angularu:

```typescript
uploadImage(tripId: number, file: File): Observable<TripResponse> {
  const formData = new FormData();
  formData.append('file', file);
  return this.http.post<TripResponse>(`${this.apiUrl}/trips/${tripId}/image`, formData);
}
```

> **Važno:** ne postavljaj `Content-Type` header ručno — browser ga sam postavi s ispravnim multipart boundaryjem. Ručno postavljanje je najčešći uzrok "missing boundary" grešaka.

**Response 200** — ažurirani `TripResponse`:
```json
{
  "id": 42,
  "name": "Ljeto u Lisabonu",
  "imageUrl": "https://<project>.supabase.co/storage/v1/object/public/trip-images/trips/42/3f8a....jpg",
  "...": "ostala postojeća polja nepromijenjena"
}
```

Svaki upload vraća **novi URL** (novi UUID u imenu datoteke) — stari URL prestaje vrijediti. Zamijeni vrijednost u lokalnom stanju odgovorom, ne konstruiraj URL sam.

**Greške:**

| Status | `code` | Kada | Poruka za korisnika |
|--------|--------|------|---------------------|
| 400 | `INVALID_FILE` | prazna datoteka, krivi tip, sadržaj ne odgovara tipu, >5 MB (app-check) | "Odaberite JPEG, PNG ili WebP sliku do 5 MB" |
| 403 | — | VIEWER pokušava upload | "Nemate ovlasti za uređivanje" |
| 404 | — | trip ne postoji / korisnik nije član | "Putovanje nije pronađeno" |
| 413 | `FILE_TOO_LARGE` | datoteka veća od multipart limita | "Slika je prevelika (max 5 MB)" |
| 502 | `IMAGE_UPLOAD_FAILED` | storage servis nedostupan | "Greška pri spremanju, pokušajte kasnije" |

Oblik greške (standardni `ErrorResponse`):
```json
{ "status": 400, "code": "INVALID_FILE", "message": "Only JPEG, PNG and WebP images are allowed", "timestamp": "..." }
```

> **Napomena za 413:** kod znatno prevelikih datoteka server može prekinuti konekciju usred uploada umjesto urednog 413 — hendlaj i mrežnu grešku kao "datoteka prevelika" ako je datoteka > 5 MB. Zato je frontend pre-check veličine praktički obavezan.

---

### 2. Brisanje slike

```
DELETE /trips/{tripId}/image
```

**Response 200** — `TripResponse` s `"imageUrl": null`. Poziv je **idempotentan**: brisanje kad slike nema također vraća 200.

---

## Gdje se `imageUrl` pojavljuje u postojećim odgovorima

| Endpoint | DTO | Napomena |
|----------|-----|----------|
| `GET /trips` | `TripResponse[]` | kartice "moja putovanja" |
| `GET /trips/{id}` | `TripDetailResponse` | detalj tripa |
| `GET /trips/public` | `PublicTripSummaryResponse[]` | community grid — glavna vizualna upotreba |
| `GET /trips/public/{id}` | `PublicTripDetailResponse` | community detalj |
| `POST /trips/{id}/clone` | `TripResponse` | klon dobiva **vlastitu kopiju** slike (drugačiji URL) |
| `POST /explore/.../apply` | `TripResponse` | novi trip nasljeđuje `imageUrl` template-a |

`imageUrl` je `null` dok slika nije postavljena — prikaži placeholder (npr. gradijent ili ikonu destinacije).

## Client-side validacija (preporučeno prije slanja)

```typescript
const ALLOWED_TYPES = ['image/jpeg', 'image/png', 'image/webp'];
const MAX_BYTES = 5 * 1024 * 1024;

validateImage(file: File): string | null {
  if (!ALLOWED_TYPES.includes(file.type)) {
    return 'Dozvoljeni formati: JPEG, PNG, WebP';
  }
  if (file.size > MAX_BYTES) {
    return 'Slika smije imati najviše 5 MB';
  }
  return null;
}
```

Backend svejedno sve ponovno validira (uključujući stvarni sadržaj datoteke, ne samo deklarirani tip) — frontend provjera je čisto UX optimizacija.

## Tipični tokovi

**Postavljanje slike na trip:**
1. Korisnik odabere datoteku (file input / drag-drop) → frontend validacija → `POST /trips/{id}/image`
2. Iz 200 odgovora ažuriraj trip u stanju — `imageUrl` je odmah upotrebljiv u `<img>`

**Zamjena:** identično — isti endpoint, stara slika se automatski briše na backendu.

**Community grid:** `GET /trips/public` već vraća `imageUrl` po tripu — nema dodatnih poziva. `null` → placeholder.
