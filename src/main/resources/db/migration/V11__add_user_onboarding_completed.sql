ALTER TABLE public.users
    ADD COLUMN onboarding_completed boolean NOT NULL DEFAULT false;

-- Existing users who already picked interests don't need onboarding.
UPDATE public.users u
   SET onboarding_completed = true
 WHERE EXISTS (SELECT 1 FROM public.user_interests ui WHERE ui.user_id = u.id);
