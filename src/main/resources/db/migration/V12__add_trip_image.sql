-- Single cover image per trip, stored as the full Supabase Storage public URL.
ALTER TABLE public.trips
    ADD COLUMN image_url character varying(512);