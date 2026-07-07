-- Account deletion: users are hard-deleted, shared data survives.
-- Chat messages keep their content with a NULL sender; invites on surviving
-- trips keep working but lose their user references. (trip_events.actor_id
-- already has ON DELETE SET NULL since the V1 baseline.)

ALTER TABLE public.chat_messages
    ALTER COLUMN sender_id DROP NOT NULL;

ALTER TABLE public.chat_messages
    DROP CONSTRAINT fk_chat_messages_sender;
ALTER TABLE public.chat_messages
    ADD CONSTRAINT fk_chat_messages_sender
        FOREIGN KEY (sender_id) REFERENCES public.users(id) ON DELETE SET NULL;

-- trip_invites constraints still carry their Hibernate-generated names
-- from the V1 baseline; re-add them with readable ones.
ALTER TABLE public.trip_invites
    DROP CONSTRAINT fkt98fgfbqwose8pl64odwm81b3;
ALTER TABLE public.trip_invites
    ADD CONSTRAINT fk_trip_invites_inviter
        FOREIGN KEY (inviter_id) REFERENCES public.users(id) ON DELETE SET NULL;

ALTER TABLE public.trip_invites
    DROP CONSTRAINT fkr0pntm8ixywy6ce2jy8m8d1oa;
ALTER TABLE public.trip_invites
    ADD CONSTRAINT fk_trip_invites_accepted_user
        FOREIGN KEY (accepted_user_id) REFERENCES public.users(id) ON DELETE SET NULL;

ALTER TABLE public.trip_invites
    DROP CONSTRAINT fkovrh7b5ydj59rk3l77xb8317d;
ALTER TABLE public.trip_invites
    ADD CONSTRAINT fk_trip_invites_revoked_by
        FOREIGN KEY (revoked_by_id) REFERENCES public.users(id) ON DELETE SET NULL;
