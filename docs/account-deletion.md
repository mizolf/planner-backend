# Account Deletion

Design documentation for letting a user permanently delete their own account.

## Motivation

A user can change their password and preferences, but there is no way to
delete an account. Trips are collaborative, so deletion cannot simply cascade:
co-travellers must keep their trips, and the chat history must stay readable
for the members who remain. The design goal is: **the user's data disappears,
shared data survives.**

## The Rules

1. Deletion requires **password confirmation** in the request body.
2. The `users` row is **hard-deleted** — no soft-delete flag, no anonymized
   zombie row.
3. For every trip where the user is **EDITOR or VIEWER**, the membership is
   removed, exactly like a voluntary leave (`docs/leave-trip.md`).
4. For every trip where the user is **OWNER**, ownership is transferred down a
   succession chain: the **longest-standing EDITOR** (earliest
   `UserTrip.joinedAt`), else the **longest-standing VIEWER**, else — the user
   was the only member — the **trip is deleted** via the existing
   `TripService.deleteTrip` (which also removes the trip image from Supabase
   storage).
5. **Chat messages remain.** `chat_messages.sender_id` becomes nullable with
   `ON DELETE SET NULL`; the frontend renders a "Deleted user" placeholder for
   messages whose sender is `null`.
6. **Trip events remain.** `trip_events.actor_id` already has
   `ON DELETE SET NULL`, and the human-readable `actor_name` is stored as
   plain text at write time, so the feed keeps showing who did what.
7. **Invites on surviving trips remain valid.** Their `inviter_id`,
   `accepted_user_id` and `revoked_by_id` references are set to `NULL`.
8. The caller's **JWT is blacklisted** after deletion, the same as logout, so
   the token cannot be replayed against HTTP or WebSocket endpoints.

## Endpoint

```
DELETE /users/me   body: { "password": "..." }   → 204 No Content
```

Added to the existing `UserController`, following its `/me` convention — the
target account is always taken from the JWT, never from the path.

```java
@DeleteMapping("/me")
public ResponseEntity<Void> deleteAccount(@Valid @RequestBody DeleteAccountDTO dto,
                                          @RequestHeader("Authorization") String authHeader) {
    accountDeletionService.deleteAccount(currentUser(), dto.getPassword());
    authenticationService.logout(authHeader.substring(7));
    return ResponseEntity.noContent().build();
}
```

`DeleteAccountDTO` is a one-field DTO (`@NotBlank String password`), mirroring
`ChangePasswordDTO`. A wrong password throws the existing
`InvalidPasswordException`, handled as **400** with code
`INVALID_CURRENT_PASSWORD` — the same contract the change-password endpoint
already uses.

The blacklist call reuses `AuthenticationService.logout(token)`; both the HTTP
`JwtAuthenticationFilter` and the STOMP `StompAuthChannelInterceptor` consult
`TokenBlacklistService`, so a deleted user's live WebSocket connection cannot
outlive the account either.

## Service: `AccountDeletionService`

A new service rather than a method on `UserService`: deletion orchestrates
memberships, ownership succession, trip deletion, storage cleanup and feed
events. Wiring all of that into `UserService` (today a thin
password/preferences service) would drag half the application in as
dependencies. `TripMemberService` is likewise scoped to members *within one
trip*, not across a whole account.

```java
@Service
public class AccountDeletionService {
    // UserRepository, UserTripRepository, TripService,
    // PasswordEncoder, ApplicationEventPublisher

    @Transactional
    public void deleteAccount(User user, String rawPassword) {
        if (!passwordEncoder.matches(rawPassword, user.getPassword())) {
            throw new InvalidPasswordException("Password is incorrect");
        }

        for (UserTrip membership : userTripRepository.findByUserId(user.getId())) {
            if (membership.getRole() == TripRole.OWNER) {
                handleOwnedTrip(membership, user);
            } else {
                leave(membership, user);   // MEMBER_LEFT event + delete row
            }
        }

        userRepository.delete(user);
    }
}
```

`handleOwnedTrip` picks the successor from the trip's other members
(`findByTripId` already eager-loads users):

1. Filter out the deleting user.
2. Take the EDITOR with the earliest `joinedAt` (tie-break on `id` for
   determinism); if there is no EDITOR, the earliest-joined VIEWER.
3. **Successor found** → set their role to `OWNER`, publish
   `MEMBER_ROLE_CHANGED` for the successor and `MEMBER_LEFT` for the deleting
   user, delete the user's membership row.
4. **No other members** → `tripService.deleteTrip(tripId, user)` — the caller
   *is* the owner, so its owner check passes, and its best-effort Supabase
   image cleanup runs.

Both event types already exist in `TripEventType` **and** in the
`trip_events_event_type_check` CHECK constraint, so no event-type migration is
needed (the trap documented in `docs/leave-trip.md`).

### Ordering subtleties

- **Memberships are deleted before the user.** `User.userTrips` carries
  `cascade = ALL, orphanRemoval = true`; by the time `userRepository.delete`
  runs, the collection is already empty and the cascade is a no-op. Deleting
  the user first would instead fail on the `user_trips.user_id` FK, which has
  no `ON DELETE` action.
- **Events survive the actor's deletion.** `TripEventListener` persists events
  at `BEFORE_COMMIT`, and Hibernate flushes inserts before deletes, so the
  `trip_events` rows are inserted while the user still exists; the subsequent
  `DELETE` on `users` then nulls `actor_id` via the FK, while the denormalized
  `actor_name` text keeps the feed readable.

## Migration `V13__user_deletion_fks.sql`

Full inventory of foreign keys referencing `users`, and what deletion does:

| FK | Today | After V13 |
|----|-------|-----------|
| `user_trips.user_id` | no action | unchanged — rows deleted in code before the user |
| `user_interests.user_id` | no action | unchanged — element collection, deleted by JPA with the user |
| `trip_events.actor_id` | `SET NULL` | unchanged |
| `chat_messages.sender_id` | `NOT NULL`, no action | **nullable + `ON DELETE SET NULL`** |
| `trip_invites.inviter_id` | no action | **`ON DELETE SET NULL`** |
| `trip_invites.accepted_user_id` | no action | **`ON DELETE SET NULL`** |
| `trip_invites.revoked_by_id` | no action | **`ON DELETE SET NULL`** |

```sql
ALTER TABLE public.chat_messages
    ALTER COLUMN sender_id DROP NOT NULL;

ALTER TABLE public.chat_messages
    DROP CONSTRAINT fk_chat_messages_sender,
    ADD CONSTRAINT fk_chat_messages_sender
        FOREIGN KEY (sender_id) REFERENCES public.users(id) ON DELETE SET NULL;

ALTER TABLE public.trip_invites
    DROP CONSTRAINT fkt98fgfbqwose8pl64odwm81b3,
    ADD CONSTRAINT fk_trip_invites_inviter
        FOREIGN KEY (inviter_id) REFERENCES public.users(id) ON DELETE SET NULL;

-- same drop/re-add for accepted_user_id (fkr0pntm8ixywy6ce2jy8m8d1oa)
-- and revoked_by_id (fkovrh7b5ydj59rk3l77xb8317d)
```

The `trip_invites` constraints still carry their Hibernate-generated names
from the V1 baseline; the migration drops them by those names and re-adds them
with readable ones.

### Entity changes

- `ChatMessage.sender` — drop `optional = false` / `nullable = false`, add
  `@OnDelete(action = OnDeleteAction.SET_NULL)` (same pattern as
  `TripEvent.actor`).
- `TripInvite.inviter` / `acceptedUser` / `revokedBy` — add
  `@OnDelete(action = OnDeleteAction.SET_NULL)`.

## Chat Display

`ChatMessageMapper` currently dereferences the sender unconditionally and
would NPE on a deleted sender. It becomes null-safe:

```java
.senderId(m.getSender() != null ? m.getSender().getId() : null)
.senderName(m.getSender() != null ? m.getSender().getFullName() : null)
```

**API impact:** `senderId` and `senderName` in `ChatMessageResponse` are now
nullable. A `null` sender means "account deleted"; the frontend renders a
placeholder ("Deleted user") and should not treat the message as its own
(`senderId === currentUserId` comparisons are unaffected — `null` never
matches). `docs/trip-chat.md` gets a note about the nullable sender.

## API Impact

- **Success**: `204 No Content`; the submitted JWT is dead afterwards.
- **Wrong password**: `400 Bad Request`:

  ```json
  { "status": 400, "code": "INVALID_CURRENT_PASSWORD", "message": "Password is incorrect" }
  ```

- **Chat responses**: `senderId` / `senderName` may be `null` from now on.

## Edge Cases

- **Several solo trips** — each is deleted, each trip image is cleaned up.
- **`lastReadMessageId`** — lives on the membership row, dies with it.
- **Pending invites sent by the deleted user** to trips that survive remain
  claimable; only the `inviter` reference is lost.
- **Open WebSocket sessions** — the blacklisted token is rejected by
  `StompAuthChannelInterceptor` on the next inbound frame.

## Tests

Unit tests for `AccountDeletionService`, mocking the repositories,
`TripService`, `PasswordEncoder` and `ApplicationEventPublisher`:

| Case | Expectation |
|------|-------------|
| Wrong password | `InvalidPasswordException`, nothing deleted, no events |
| EDITOR/VIEWER membership | membership deleted, `MEMBER_LEFT` published |
| Owner, trip has editors | oldest EDITOR promoted, `MEMBER_ROLE_CHANGED` + `MEMBER_LEFT` published |
| Owner, only viewers | oldest VIEWER promoted |
| Owner, sole member | `TripService.deleteTrip` invoked, no promotion events |
| Always | `userRepository.delete(user)` runs last |

## Files Touched

| File | Change |
|------|--------|
| `DTO/DeleteAccountDTO.java` | **new** — `@NotBlank String password` |
| `controller/UserController.java` | add `DELETE /me` mapping |
| `service/AccountDeletionService.java` | **new** — orchestration described above |
| `db/migration/V13__user_deletion_fks.sql` | **new** — FK/nullability changes |
| `model/ChatMessage.java` | nullable `sender` + `@OnDelete(SET_NULL)` |
| `model/TripInvite.java` | `@OnDelete(SET_NULL)` on three user references |
| `mapper/ChatMessageMapper.java` | null-safe sender mapping |
| `service/TripInviteService.java` | reject `OWNER`-role invites — closes a hole in the single-owner invariant the succession logic relies on |
| `docs/trip-chat.md` | note the nullable sender in chat responses |

## Design Decisions

1. **Hard delete over anonymization** — a soft-deleted, anonymized row would
   satisfy the FKs with zero migrations, but every future query would have to
   remember those rows exist, and "delete my account" would not actually
   delete anything. The database precedent (`trip_events.actor_id SET NULL` +
   denormalized name) shows the schema was already headed toward surviving
   real deletions.

2. **No `sender_name` denormalization for chat** — unlike `trip_events`, chat
   messages show a placeholder instead of preserving the author's name. This
   was a deliberate product choice: less schema surface, and removing the name
   from old messages is arguably what someone deleting their account wants.

3. **Succession chain EDITOR → VIEWER → delete** — a trip survives whenever
   *anyone* is left in it, regardless of role. Deleting a trip that still has
   viewers would destroy shared history to spare one role promotion.

4. **A dedicated `AccountDeletionService`** — account deletion is the only
   operation that spans users, memberships, trips, storage and the activity
   feed at once; giving it its own service keeps that blast radius explicit
   and `UserService` thin.

5. **Existing event types reused** — the feed tells the story with
   `MEMBER_ROLE_CHANGED` and `MEMBER_LEFT`, which are already in the DB CHECK
   constraint. A dedicated `OWNERSHIP_TRANSFERRED` type was not worth a
   constraint migration plus frontend wording for an event the feed can
   already express.

6. **Invites stay valid with a `NULL` inviter** — an invite's meaning is
   "this email may join this trip"; who sent it is provenance, not
   authorization. Revoking a departed user's pending invites would silently
   break links already sitting in recipients' inboxes.
