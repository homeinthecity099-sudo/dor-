-- ============================================================================
-- Study Prep Attendance — Android App Updates Migration (v1.0)
-- Run this script in your Supabase Dashboard -> SQL Editor AFTER supabase_setup.sql.
-- Safe to re-run (idempotent; preserves all existing tables, users, and records).
-- ============================================================================

-- ----------------------------------------------------------------------------
-- 1. DEDICATED RESTRICTED RELEASE PUBLISHERS TABLE
--    Allows a dedicated CI account (e.g., GitHub Actions) to upload APKs and
--    publish release metadata WITHOUT granting service_role or Admin access
--    to students, attendance, or user profiles.
-- ----------------------------------------------------------------------------
create table if not exists public.release_publishers (
  user_id uuid primary key references auth.users(id) on delete cascade,
  label text not null default 'github-actions-publisher',
  is_enabled boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

alter table public.release_publishers enable row level security;

-- Lock down release_publishers completely: manage only via Supabase SQL Editor / Admin.
revoke all on table public.release_publishers from public, anon, authenticated;

-- Helper: true for active Admins OR enabled dedicated release publisher accounts.
create or replace function public.is_release_publisher()
returns boolean
language sql
stable
security definer
set search_path = public
as $$
  select public.is_admin()
  or exists (
    select 1
    from public.release_publishers rp
    where rp.user_id = auth.uid()
      and rp.is_enabled = true
  );
$$;

revoke all on function public.is_release_publisher() from public, anon;
grant execute on function public.is_release_publisher() to authenticated;

-- ----------------------------------------------------------------------------
-- 2. APP RELEASES METADATA TABLE
-- ----------------------------------------------------------------------------
create table if not exists public.app_releases (
  id uuid primary key default gen_random_uuid(),
  version_code integer not null unique check (version_code > 0),
  version_name text not null check (length(btrim(version_name)) between 1 and 64),
  apk_path text not null unique check (
    apk_path ~ '^releases/[A-Za-z0-9._-]+\.apk$'
    and position('..' in apk_path) = 0
  ),
  sha256 text not null check (sha256 ~ '^[0-9a-f]{64}$'),
  file_size_bytes bigint not null default 0 check (file_size_bytes >= 0),
  release_notes text not null default '' check (length(release_notes) <= 4000),
  is_published boolean not null default true,
  published_by uuid references auth.users(id) on delete set null,
  published_at timestamptz not null default now(),
  created_at timestamptz not null default now()
);

create index if not exists idx_app_releases_published_version
  on public.app_releases (is_published, version_code desc);

alter table public.app_releases enable row level security;

-- Explicit least-privilege table grants: no direct writes from clients!
revoke all on table public.app_releases from public, anon, authenticated;
grant select on table public.app_releases to authenticated;

drop policy if exists "app_releases_select_published" on public.app_releases;
create policy "app_releases_select_published"
  on public.app_releases
  for select
  to authenticated
  using (
    (is_published = true and public.is_active_user())
    or public.is_release_publisher()
  );

-- ----------------------------------------------------------------------------
-- 3. PRIVATE STORAGE BUCKET FOR APKS (`app-updates`)
--    public = false -> unauthenticated downloads are strictly blocked.
-- ----------------------------------------------------------------------------
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values (
  'app-updates',
  'app-updates',
  false,
  157286400, -- 150 MB max APK size
  array['application/vnd.android.package-archive', 'application/octet-stream']
)
on conflict (id) do update
set
  public = false,
  file_size_limit = excluded.file_size_limit,
  allowed_mime_types = excluded.allowed_mime_types;

drop policy if exists "app_updates_storage_select" on storage.objects;
create policy "app_updates_storage_select"
  on storage.objects
  for select
  to authenticated
  using (
    bucket_id = 'app-updates'
    and (public.is_active_user() or public.is_release_publisher())
  );

drop policy if exists "app_updates_storage_insert_publisher" on storage.objects;
create policy "app_updates_storage_insert_publisher"
  on storage.objects
  for insert
  to authenticated
  with check (
    bucket_id = 'app-updates'
    and public.is_release_publisher()
    and name ~ '^releases/[A-Za-z0-9._-]+\.apk$'
    and position('..' in name) = 0
  );

drop policy if exists "app_updates_storage_update_publisher" on storage.objects;
create policy "app_updates_storage_update_publisher"
  on storage.objects
  for update
  to authenticated
  using (
    bucket_id = 'app-updates'
    and public.is_release_publisher()
  )
  with check (
    bucket_id = 'app-updates'
    and public.is_release_publisher()
    and name ~ '^releases/[A-Za-z0-9._-]+\.apk$'
    and position('..' in name) = 0
  );

drop policy if exists "app_updates_storage_delete_admin" on storage.objects;
create policy "app_updates_storage_delete_admin"
  on storage.objects
  for delete
  to authenticated
  using (
    bucket_id = 'app-updates'
    and public.is_admin()
  );

-- ----------------------------------------------------------------------------
-- 4. SECURE RPCS FOR READING & PUBLISHING RELEASES
-- ----------------------------------------------------------------------------
create or replace function public.get_latest_app_release()
returns table (
  version_code integer,
  version_name text,
  apk_path text,
  sha256 text,
  file_size_bytes bigint,
  release_notes text,
  published_at timestamptz
)
language sql
stable
security definer
set search_path = public
as $$
  select
    r.version_code,
    r.version_name,
    r.apk_path,
    r.sha256,
    r.file_size_bytes,
    r.release_notes,
    r.published_at
  from public.app_releases r
  where r.is_published = true
    and (public.is_active_user() or public.is_release_publisher())
  order by r.version_code desc
  limit 1;
$$;

revoke all on function public.get_latest_app_release() from public, anon;
grant execute on function public.get_latest_app_release() to authenticated;

create or replace function public.publish_app_release(
  p_version_code integer,
  p_version_name text,
  p_apk_path text,
  p_sha256 text,
  p_release_notes text default '',
  p_file_size_bytes bigint default 0
)
returns public.app_releases
language plpgsql
security definer
set search_path = public, storage
as $$
declare
  v_uid uuid := auth.uid();
  v_name text := btrim(coalesce(p_version_name, ''));
  v_path text := btrim(coalesce(p_apk_path, ''));
  v_hash text := lower(btrim(coalesce(p_sha256, '')));
  v_notes text := left(coalesce(p_release_notes, ''), 4000);
  v_size bigint := coalesce(p_file_size_bytes, 0);
  v_actor_name text := 'Release Publisher';
  v_actor_profile uuid := null;
  v_row public.app_releases;
begin
  if v_uid is null or not public.is_release_publisher() then
    raise exception 'Forbidden: only authorized release publishers or admins may publish updates.'
      using errcode = '42501';
  end if;

  if p_version_code is null or p_version_code <= 0 then
    raise exception 'Invalid version_code: must be a positive integer.'
      using errcode = '22023';
  end if;

  if length(v_name) = 0 or length(v_name) > 64 then
    raise exception 'Invalid version_name: must be between 1 and 64 characters.'
      using errcode = '22023';
  end if;

  if v_path !~ '^releases/[A-Za-z0-9._-]+\.apk$' or position('..' in v_path) > 0 then
    raise exception 'Invalid apk_path: must match releases/<filename>.apk.'
      using errcode = '22023';
  end if;

  if v_hash !~ '^[0-9a-f]{64}$' then
    raise exception 'Invalid sha256: must be a 64-character lowercase hex digest.'
      using errcode = '22023';
  end if;

  if v_size < 0 or v_size > 157286400 then
    raise exception 'Invalid file_size_bytes.'
      using errcode = '22023';
  end if;

  if exists (select 1 from public.app_releases where version_code = p_version_code) then
    raise exception 'Release version_code % already exists. Bump versionCode before publishing.', p_version_code
      using errcode = '23505';
  end if;

  -- Verify the APK object was actually uploaded to the private app-updates bucket
  if not exists (
    select 1
    from storage.objects
    where bucket_id = 'app-updates'
      and name = v_path
  ) then
    raise exception 'APK object % not found in private bucket app-updates.', v_path
      using errcode = 'P0002';
  end if;

  insert into public.app_releases (
    version_code,
    version_name,
    apk_path,
    sha256,
    file_size_bytes,
    release_notes,
    is_published,
    published_by,
    published_at
  )
  values (
    p_version_code,
    v_name,
    v_path,
    v_hash,
    v_size,
    v_notes,
    true,
    v_uid,
    now()
  )
  returning * into v_row;

  -- Best-effort immutable audit log entry
  select p.id, coalesce(nullif(btrim(p.full_name), ''), p.email)
  into v_actor_profile, v_actor_name
  from public.profiles p
  where p.id = v_uid;

  insert into public.audit_logs (
    event_time,
    date,
    shift,
    period,
    student_id,
    student_name,
    actor_id,
    actor_name,
    action,
    previous_status,
    new_status,
    detail
  )
  values (
    now(),
    current_date,
    0,
    0,
    null,
    '',
    v_actor_profile,
    coalesce(v_actor_name, 'Release Publisher'),
    'PUBLISH_APP_RELEASE',
    '',
    v_name,
    format('Published v%s (code %s) sha256=%s path=%s', v_name, p_version_code, v_hash, v_path)
  );

  return v_row;
end;
$$;

revoke all on function public.publish_app_release(integer, text, text, text, text, bigint) from public, anon;
grant execute on function public.publish_app_release(integer, text, text, text, text, bigint) to authenticated;

create or replace function public.set_app_release_published(
  p_version_code integer,
  p_is_published boolean
)
returns public.app_releases
language plpgsql
security definer
set search_path = public
as $$
declare
  v_row public.app_releases;
begin
  if not public.is_admin() then
    raise exception 'Forbidden: only admins may publish or unpublish existing releases.'
      using errcode = '42501';
  end if;

  update public.app_releases
  set is_published = coalesce(p_is_published, false)
  where version_code = p_version_code
  returning * into v_row;

  if v_row.id is null then
    raise exception 'Release version_code % not found.', p_version_code
      using errcode = 'P0002';
  end if;

  return v_row;
end;
$$;

revoke all on function public.set_app_release_published(integer, boolean) from public, anon;
grant execute on function public.set_app_release_published(integer, boolean) to authenticated;

-- ============================================================================
-- ONE-TIME SETUP: AUTHORIZE YOUR DEDICATED GITHUB ACTIONS PUBLISHER USER
-- ============================================================================
-- 1. In Supabase Dashboard -> Authentication -> Users -> Add user:
--    Create a dedicated account, e.g. ci-publisher@yourdomain.com
--    Use a strong random password and confirm email ("Auto Confirm User").
-- 2. KEEP its public.profiles.role = 'teacher' and public.profiles.is_active = false
--    so this CI account CANNOT read students, attendance, or profiles!
-- 3. Run the statement below (replace the email with your publisher account):
--
--    insert into public.release_publishers (user_id, label, is_enabled)
--    select id, 'github-actions-publisher', true
--    from auth.users
--    where lower(email) = lower('ci-publisher@yourdomain.com')
--    on conflict (user_id) do update set is_enabled = true, updated_at = now();
--
-- 4. Verify bucket privacy & releases:
--    select id, public from storage.buckets where id = 'app-updates';
--    select version_code, version_name, apk_path, sha256, is_published, published_at
--    from public.app_releases order by version_code desc;
-- ============================================================================
