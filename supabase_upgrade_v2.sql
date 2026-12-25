-- ============================================================================
-- Study Prep Attendance — Hardened Upgrade Migration v2.1
-- (Dormitory Departure, Schedule History & Validation, Disruptions (X),
--  Safe Student Archiving, Idempotent Finalized Immutability & Audit History)
--
-- Run this script inside Supabase Dashboard -> SQL Editor AFTER
-- supabase_setup.sql (and supabase_app_updates.sql if installed).
--
-- SAFE & NON-DESTRUCTIVE:
--   * Idempotent (safe to re-run on live databases).
--   * Preserves ALL existing users, roles, students, attendance records,
--     departure/disruption history, audit logs, app_releases, and
--     release_publishers. Never drops tables or deletes existing data.
--   * Replaces cascading student deletion FKs with ON DELETE RESTRICT and
--     installs database-level triggers blocking deletion of students with
--     records and blocking mutation/deletion of finalized records.
--   * Maintains full RPC signature compatibility with installed Android APKs.
-- ============================================================================

create extension if not exists pgcrypto;

-- ----------------------------------------------------------------------------
-- 1. NON-DESTRUCTIVE ALTERATIONS TO EXISTING TABLES
-- ----------------------------------------------------------------------------

alter table public.attendance_records
  add column if not exists is_finalized boolean not null default false,
  add column if not exists finalized_at timestamptz,
  add column if not exists finalized_by uuid references public.profiles(id) on delete set null,
  add column if not exists finalized_by_name text not null default '',
  add column if not exists recorded_at_local timestamptz,
  add column if not exists server_synced_at timestamptz not null default now();

alter table public.audit_logs
  add column if not exists record_type text not null default '',
  add column if not exists recorded_values text not null default '',
  add column if not exists synced_from_offline boolean not null default false;

-- Backfill record_type on existing rows without overwriting anything non-empty
update public.audit_logs
set record_type = case
  when action like 'ATTENDANCE%' or action like '%CONFLICT%' then 'ATTENDANCE'
  when action like 'DEPARTURE%' then 'DEPARTURE'
  when action like 'DISRUPTION%' then 'DISRUPTION'
  when action like 'SCHEDULE%' or action like 'DEPARTURE_SCHEDULE%' then 'SCHEDULE'
  when action like 'STUDENT%' then 'STUDENT'
  when action like 'PROFILE%' or action like 'TEACHER%' then 'AUTH'
  else 'SYSTEM'
end
where record_type = '';

create index if not exists idx_attendance_finalized on public.attendance_records(is_finalized);
create index if not exists idx_audit_logs_record_type on public.audit_logs(record_type);

-- ----------------------------------------------------------------------------
-- 2. TIME HELPER FUNCTION (Pure IMMUTABLE HH:mm -> minutes)
-- ----------------------------------------------------------------------------

create or replace function public.hhmm_to_minutes(p_time text)
returns integer
language plpgsql
immutable
set search_path = public
as $$
declare
  v_clean text := btrim(coalesce(p_time, ''));
begin
  if v_clean !~ '^([01][0-9]|2[0-3]):[0-5][0-9]$' then
    raise exception 'Invalid time format (expected HH:mm): %', p_time using errcode = '22023';
  end if;
  return (split_part(v_clean, ':', 1)::integer * 60) + split_part(v_clean, ':', 2)::integer;
end;
$$;

-- ----------------------------------------------------------------------------
-- 3. DEPARTURE SCHEDULES & APPEND-ONLY SCHEDULE HISTORY
--    (Admin-controlled, ISO day_of_week Mon=1 .. Sun=7, AM & PM)
-- ----------------------------------------------------------------------------

create table if not exists public.departure_schedules (
  id uuid primary key default gen_random_uuid(),
  day_of_week integer not null check (day_of_week between 1 and 7),
  session text not null check (session in ('MORNING', 'EVENING')),
  scheduled_time text not null check (scheduled_time ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
  updated_by uuid references public.profiles(id) on delete set null,
  updated_by_name text not null default '',
  updated_at timestamptz not null default now(),
  constraint uq_departure_schedule_day_session unique (day_of_week, session)
);

-- Seed defaults ONLY where missing so Admin edits are always preserved
insert into public.departure_schedules (day_of_week, session, scheduled_time, updated_by_name)
values
  (1, 'MORNING', '07:00', 'Default'), (1, 'EVENING', '21:00', 'Default'),
  (2, 'MORNING', '07:00', 'Default'), (2, 'EVENING', '21:00', 'Default'),
  (3, 'MORNING', '07:00', 'Default'), (3, 'EVENING', '21:00', 'Default'),
  (4, 'MORNING', '07:00', 'Default'), (4, 'EVENING', '21:00', 'Default'),
  (5, 'MORNING', '07:00', 'Default'), (5, 'EVENING', '21:00', 'Default'),
  (6, 'MORNING', '07:00', 'Default'), (6, 'EVENING', '21:00', 'Default'),
  (7, 'MORNING', '07:00', 'Default'), (7, 'EVENING', '21:00', 'Default')
on conflict (day_of_week, session) do nothing;

-- Append-only history preserves every Admin-configured schedule window so
-- legitimate offline departure records recorded before a schedule change
-- remain valid when synced later, while arbitrary/spoofed times are rejected.
create table if not exists public.departure_schedule_history (
  id uuid primary key default gen_random_uuid(),
  day_of_week integer not null check (day_of_week between 1 and 7),
  session text not null check (session in ('MORNING', 'EVENING')),
  scheduled_time text not null check (scheduled_time ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
  effective_from timestamptz not null default now(),
  effective_to timestamptz,
  changed_by uuid references public.profiles(id) on delete set null,
  changed_by_name text not null default '',
  created_at timestamptz not null default now(),
  constraint chk_departure_schedule_history_window check (effective_to is null or effective_to >= effective_from)
);

create unique index if not exists uq_departure_schedule_history_active
  on public.departure_schedule_history (day_of_week, session)
  where effective_to is null;

create index if not exists idx_departure_schedule_history_lookup
  on public.departure_schedule_history (day_of_week, session, effective_from desc);

-- Seed baseline history rows ONLY for (day_of_week, session) slots that have
-- no history yet. effective_from = '-infinity' ensures legitimate offline
-- records captured prior to this migration validate cleanly.
insert into public.departure_schedule_history (
  day_of_week, session, scheduled_time, effective_from, effective_to, changed_by, changed_by_name
)
select
  ds.day_of_week,
  ds.session,
  ds.scheduled_time,
  '-infinity'::timestamptz,
  null,
  ds.updated_by,
  coalesce(nullif(ds.updated_by_name, ''), 'Baseline')
from public.departure_schedules ds
where not exists (
  select 1
  from public.departure_schedule_history h
  where h.day_of_week = ds.day_of_week
    and h.session = ds.session
);

-- ----------------------------------------------------------------------------
-- 4. LATE STUDENTS / DORMITORY DEPARTURE RECORDS (Дермондагон)
--    * ON DELETE RESTRICT prevents cascading wipe when deleting students.
--    * UNIQUE (student_id, date, session) prevents duplicate AM/PM records.
--    * Stores BOTH scheduled_time and actual_time at recording moment so
--      future schedule changes NEVER retroactively alter historical lateness.
-- ----------------------------------------------------------------------------

create table if not exists public.departure_records (
  id uuid primary key default gen_random_uuid(),
  client_record_id text unique not null,
  student_id uuid not null references public.students(id) on delete restrict,
  date date not null,
  session text not null check (session in ('MORNING', 'EVENING')),
  scheduled_time text not null check (scheduled_time ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
  actual_time text not null check (actual_time ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
  late_minutes integer not null default 0 check (late_minutes >= 0),
  reason text not null default '',
  notes text not null default '',
  recorded_by uuid references public.profiles(id) on delete set null,
  recorded_by_name text not null default '',
  recorded_at_local timestamptz not null default now(),
  server_synced_at timestamptz not null default now(),
  is_finalized boolean not null default false,
  finalized_at timestamptz,
  finalized_by uuid references public.profiles(id) on delete set null,
  finalized_by_name text not null default '',
  updated_at timestamptz not null default now(),
  constraint uq_departure_student_date_session unique (student_id, date, session)
);

create index if not exists idx_departure_records_date on public.departure_records(date);
create index if not exists idx_departure_records_student on public.departure_records(student_id);
create index if not exists idx_departure_records_session on public.departure_records(session);
create index if not exists idx_departure_records_finalized on public.departure_records(is_finalized);

-- Non-destructively enforce UNIQUE (student_id, date, session) on pre-existing tables.
-- Never deletes rows automatically: fails loudly if duplicates already exist.
do $$
declare
  v_dup_groups integer;
  v_has_unique boolean;
begin
  select exists (
    select 1
    from pg_index i
    join pg_class t on t.oid = i.indrelid
    join pg_namespace n on n.oid = t.relnamespace
    where n.nspname = 'public'
      and t.relname = 'departure_records'
      and i.indisunique
      and i.indpred is null
      and (
        select array_agg(a.attname::text order by k.ord)
        from unnest(i.indkey) with ordinality as k(attnum, ord)
        join pg_attribute a on a.attrelid = t.oid and a.attnum = k.attnum
      ) = array['student_id', 'date', 'session']
  ) into v_has_unique;

  if not v_has_unique then
    select count(*) into v_dup_groups
    from (
      select 1
      from public.departure_records
      group by student_id, date, session
      having count(*) > 1
    ) d;

    if v_dup_groups > 0 then
      raise exception
        'Migration halted safely: found % duplicate (student_id, date, session) group(s) in public.departure_records. Review and resolve them manually before re-running. No rows were deleted.',
        v_dup_groups
        using errcode = '23505';
    end if;

    alter table public.departure_records
      add constraint uq_departure_student_date_session unique (student_id, date, session);
  end if;
end;
$$;

-- ----------------------------------------------------------------------------
-- 5. STUDY PREPARATION DISRUPTIONS — X (Халал расондан)
--    * ON DELETE RESTRICT prevents cascading wipe when deleting students.
--    * Completely separate from attendance status (a present student can have X).
-- ----------------------------------------------------------------------------

create table if not exists public.disruption_records (
  id uuid primary key default gen_random_uuid(),
  client_record_id text unique not null,
  student_id uuid not null references public.students(id) on delete restrict,
  date date not null,
  shift integer not null default 1 check (shift in (1, 2)),
  period integer not null default 1 check (period in (1, 2, 3)),
  reason text not null default '',
  notes text not null default '',
  recorded_by uuid references public.profiles(id) on delete set null,
  recorded_by_name text not null default '',
  recorded_at_local timestamptz not null default now(),
  server_synced_at timestamptz not null default now(),
  is_finalized boolean not null default false,
  finalized_at timestamptz,
  finalized_by uuid references public.profiles(id) on delete set null,
  finalized_by_name text not null default '',
  updated_at timestamptz not null default now()
);

create index if not exists idx_disruption_records_date on public.disruption_records(date);
create index if not exists idx_disruption_records_student on public.disruption_records(student_id);
create index if not exists idx_disruption_records_slot on public.disruption_records(date, shift, period);
create index if not exists idx_disruption_records_finalized on public.disruption_records(is_finalized);

-- ----------------------------------------------------------------------------
-- 6. SAFE STUDENT ARCHIVING & FINALIZED RECORD PROTECTION (FK + Triggers)
-- ----------------------------------------------------------------------------

-- Dynamically convert any non-RESTRICT student_id FK (e.g. ON DELETE CASCADE
-- from earlier migrations) to ON DELETE RESTRICT across all 3 record tables.
do $$
declare
  v_table text;
  v_target_name text;
  v_fk record;
  v_has_restrict boolean;
begin
  foreach v_table in array array['attendance_records', 'departure_records', 'disruption_records']
  loop
    v_target_name := 'fk_' || v_table || '_student_id';
    v_has_restrict := false;

    for v_fk in
      select c.conname, c.confdeltype
      from pg_constraint c
      join pg_class rel on rel.oid = c.conrelid
      join pg_namespace nsp on nsp.oid = rel.relnamespace
      join pg_class ref on ref.oid = c.confrelid
      join pg_namespace refnsp on refnsp.oid = ref.relnamespace
      join pg_attribute att on att.attrelid = rel.oid and att.attnum = c.conkey[1]
      where nsp.nspname = 'public'
        and rel.relname = v_table
        and refnsp.nspname = 'public'
        and ref.relname = 'students'
        and c.contype = 'f'
        and array_length(c.conkey, 1) = 1
        and att.attname = 'student_id'
    loop
      if v_fk.confdeltype = 'r' then
        v_has_restrict := true;
      else
        execute format('alter table public.%I drop constraint %I', v_table, v_fk.conname);
      end if;
    end loop;

    if not v_has_restrict then
      execute format(
        'alter table public.%I add constraint %I foreign key (student_id) references public.students(id) on delete restrict',
        v_table,
        v_target_name
      );
    end if;
  end loop;
end;
$$;

-- Block deleting any student who has attendance, departure, or disruption history.
-- Direct Admins to archive the student instead (UPDATE students SET is_archived = true).
create or replace function public.prevent_student_delete_with_records()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
begin
  if exists (select 1 from public.attendance_records where student_id = old.id and is_finalized = true)
    or exists (select 1 from public.departure_records where student_id = old.id and is_finalized = true)
    or exists (select 1 from public.disruption_records where student_id = old.id and is_finalized = true)
  then
    raise exception
      'Cannot delete student "%" because finalized attendance, departure, or disruption records exist. Archive the student instead (is_archived = true).',
      old.full_name
      using errcode = '42501';
  end if;

  if exists (select 1 from public.attendance_records where student_id = old.id)
    or exists (select 1 from public.departure_records where student_id = old.id)
    or exists (select 1 from public.disruption_records where student_id = old.id)
  then
    raise exception
      'Cannot delete student "%" because attendance, departure, or disruption records exist. Archive the student instead (is_archived = true).',
      old.full_name
      using errcode = '23503';
  end if;

  return old;
end;
$$;

drop trigger if exists trg_prevent_student_delete_with_records on public.students;
create trigger trg_prevent_student_delete_with_records
  before delete on public.students
  for each row execute function public.prevent_student_delete_with_records();

-- Defense-in-depth: block deleting ANY finalized row even via direct SQL/service role.
create or replace function public.prevent_finalized_record_delete()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
begin
  if old.is_finalized then
    raise exception
      'Cannot delete finalized record from public.% (id=%). Finalized records are permanently preserved.',
      tg_table_name,
      old.id
      using errcode = '42501';
  end if;
  return old;
end;
$$;

drop trigger if exists trg_prevent_finalized_attendance_delete on public.attendance_records;
create trigger trg_prevent_finalized_attendance_delete
  before delete on public.attendance_records
  for each row execute function public.prevent_finalized_record_delete();

drop trigger if exists trg_prevent_finalized_departure_delete on public.departure_records;
create trigger trg_prevent_finalized_departure_delete
  before delete on public.departure_records
  for each row execute function public.prevent_finalized_record_delete();

drop trigger if exists trg_prevent_finalized_disruption_delete on public.disruption_records;
create trigger trg_prevent_finalized_disruption_delete
  before delete on public.disruption_records
  for each row execute function public.prevent_finalized_record_delete();

-- Defense-in-depth: block mutating ANY finalized record's immutable data columns.
create or replace function public.prevent_finalized_record_mutation()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
begin
  if not old.is_finalized then
    return new;
  end if;

  if tg_table_name = 'attendance_records' then
    if new.student_id is distinct from old.student_id
      or new.date is distinct from old.date
      or new.shift is distinct from old.shift
      or new.period is distinct from old.period
      or new.status is distinct from old.status
      or new.late_minutes is distinct from old.late_minutes
      or new.reason is distinct from old.reason
      or new.notes is distinct from old.notes
      or new.is_finalized is distinct from old.is_finalized
      or new.recorded_by is distinct from old.recorded_by
      or new.recorded_by_name is distinct from old.recorded_by_name
      or new.finalized_at is distinct from old.finalized_at
      or new.finalized_by is distinct from old.finalized_by
      or new.finalized_by_name is distinct from old.finalized_by_name
      or new.client_updated_at is distinct from old.client_updated_at
      or new.recorded_at_local is distinct from old.recorded_at_local
    then
      raise exception 'Finalized attendance record (id=%) is immutable and cannot be modified.', old.id
        using errcode = '42501';
    end if;
  elsif tg_table_name = 'departure_records' then
    if new.client_record_id is distinct from old.client_record_id
      or new.student_id is distinct from old.student_id
      or new.date is distinct from old.date
      or new.session is distinct from old.session
      or new.scheduled_time is distinct from old.scheduled_time
      or new.actual_time is distinct from old.actual_time
      or new.late_minutes is distinct from old.late_minutes
      or new.reason is distinct from old.reason
      or new.notes is distinct from old.notes
      or new.is_finalized is distinct from old.is_finalized
      or new.recorded_by is distinct from old.recorded_by
      or new.recorded_by_name is distinct from old.recorded_by_name
      or new.finalized_at is distinct from old.finalized_at
      or new.finalized_by is distinct from old.finalized_by
      or new.finalized_by_name is distinct from old.finalized_by_name
      or new.recorded_at_local is distinct from old.recorded_at_local
    then
      raise exception 'Finalized departure record (id=%) is immutable and cannot be modified.', old.id
        using errcode = '42501';
    end if;
  elsif tg_table_name = 'disruption_records' then
    if new.client_record_id is distinct from old.client_record_id
      or new.student_id is distinct from old.student_id
      or new.date is distinct from old.date
      or new.shift is distinct from old.shift
      or new.period is distinct from old.period
      or new.reason is distinct from old.reason
      or new.notes is distinct from old.notes
      or new.is_finalized is distinct from old.is_finalized
      or new.recorded_by is distinct from old.recorded_by
      or new.recorded_by_name is distinct from old.recorded_by_name
      or new.finalized_at is distinct from old.finalized_at
      or new.finalized_by is distinct from old.finalized_by
      or new.finalized_by_name is distinct from old.finalized_by_name
      or new.recorded_at_local is distinct from old.recorded_at_local
    then
      raise exception 'Finalized disruption record (id=%) is immutable and cannot be modified.', old.id
        using errcode = '42501';
    end if;
  end if;

  return new;
end;
$$;

drop trigger if exists trg_prevent_finalized_attendance_mutation on public.attendance_records;
create trigger trg_prevent_finalized_attendance_mutation
  before update on public.attendance_records
  for each row execute function public.prevent_finalized_record_mutation();

drop trigger if exists trg_prevent_finalized_departure_mutation on public.departure_records;
create trigger trg_prevent_finalized_departure_mutation
  before update on public.departure_records
  for each row execute function public.prevent_finalized_record_mutation();

drop trigger if exists trg_prevent_finalized_disruption_mutation on public.disruption_records;
create trigger trg_prevent_finalized_disruption_mutation
  before update on public.disruption_records
  for each row execute function public.prevent_finalized_record_mutation();

-- ----------------------------------------------------------------------------
-- 7. INTERNAL SECURITY & SCHEDULE VALIDATION HELPERS
-- ----------------------------------------------------------------------------

create or replace function public.require_active_actor(out actor_id uuid, out actor_name text)
language plpgsql
stable
security definer
set search_path = public
as $$
declare
  v_active boolean;
begin
  actor_id := auth.uid();
  if actor_id is null then
    raise exception 'Authentication required.' using errcode = '42501';
  end if;

  select coalesce(nullif(btrim(full_name), ''), email, 'Teacher'), is_active
    into actor_name, v_active
  from public.profiles
  where id = actor_id;

  if not coalesce(v_active, false) then
    raise exception 'Account is pending Admin approval or has been deactivated.' using errcode = '42501';
  end if;
end;
$$;

-- Validates a departure's scheduled_time against the Admin-controlled schedule.
-- * Accepts the current schedule for (day_of_week, session).
-- * Accepts a historical schedule from departure_schedule_history when an
--   offline record's local timestamp falls inside that schedule's active window
--   (with +/- 5 min skew tolerance, and bounded no earlier than p_date - 1 day
--   so retired schedules from distant dates cannot be abused on new records).
-- * Accepts a recently replaced schedule within a 5-minute online grace window
--   so concurrent Admin edits do not disrupt an in-flight teacher submission.
-- * Rejects arbitrary or spoofed scheduled_time values.
create or replace function public.resolve_valid_departure_schedule(
  p_date date,
  p_session text,
  p_requested_time text,
  p_recorded_at_local timestamptz,
  p_is_offline boolean
)
returns text
language plpgsql
stable
security definer
set search_path = public
as $$
declare
  v_dow integer := extract(isodow from p_date)::integer;
  v_clean text := nullif(btrim(coalesce(p_requested_time, '')), '');
  v_current text;
begin
  select scheduled_time into v_current
  from public.departure_schedules
  where day_of_week = v_dow
    and session = p_session;

  if v_current is null then
    raise exception 'No administrator-configured departure schedule exists for day % (%).', v_dow, p_session
      using errcode = '22023';
  end if;

  -- If client omitted scheduled_time, default strictly to the server's active schedule
  if v_clean is null then
    return v_current;
  end if;

  perform public.hhmm_to_minutes(v_clean);

  if v_clean = v_current then
    return v_clean;
  end if;

  -- Legitimate offline record captured while a prior Admin schedule was active
  if p_is_offline then
    if p_recorded_at_local >= (p_date::timestamptz - interval '1 day')
      and exists (
        select 1
        from public.departure_schedule_history h
        where h.day_of_week = v_dow
          and h.session = p_session
          and h.scheduled_time = v_clean
          and h.effective_from <= p_recorded_at_local
          and (h.effective_to is null or h.effective_to >= (p_recorded_at_local - interval '5 minutes'))
      )
    then
      return v_clean;
    end if;
  else
    -- Short grace window for online submissions racing an Admin schedule edit
    if exists (
      select 1
      from public.departure_schedule_history h
      where h.day_of_week = v_dow
        and h.session = p_session
        and h.scheduled_time = v_clean
        and h.effective_to is not null
        and h.effective_to >= (now() - interval '5 minutes')
    ) then
      return v_clean;
    end if;
  end if;

  raise exception
    'Scheduled time "%" does not match the administrator-controlled % schedule for day % (current: "%").',
    v_clean, p_session, v_dow, v_current
    using errcode = '22023';
end;
$$;

-- ----------------------------------------------------------------------------
-- 8. UPDATED ATTENDANCE RPCs (Idempotent Finalized Sync + Offline Audit Flag)
-- ----------------------------------------------------------------------------

drop function if exists public.upsert_attendance_record(
  uuid, date, integer, integer, text, integer, text, text, timestamptz
);
drop function if exists public.upsert_attendance_record(
  uuid, date, integer, integer, text, integer, text, text, timestamptz, boolean, timestamptz
);

create or replace function public.upsert_attendance_record(
  p_student_id uuid,
  p_date date,
  p_shift integer,
  p_period integer,
  p_status text,
  p_late_minutes integer,
  p_reason text,
  p_notes text,
  p_client_updated_at timestamptz,
  p_is_finalized boolean default false,
  p_recorded_at_local timestamptz default null
)
returns public.attendance_records
language plpgsql
security definer
set search_path = public
as $$
declare
  v_actor_id uuid;
  v_actor_name text;
  v_student_name text;
  v_existing public.attendance_records;
  v_result public.attendance_records;
  v_norm_minutes integer := case when p_status = 'L' then greatest(coalesce(p_late_minutes, 0), 0) else 0 end;
  v_norm_reason text := btrim(coalesce(p_reason, ''));
  v_norm_notes text := btrim(coalesce(p_notes, ''));
  v_req_finalized boolean := coalesce(p_is_finalized, false);
  v_safe_ts timestamptz := coalesce(p_client_updated_at, now());
  v_local_ts timestamptz := coalesce(p_recorded_at_local, v_safe_ts);
  v_offline boolean;
begin
  select actor_id, actor_name into v_actor_id, v_actor_name from public.require_active_actor();

  if p_shift not in (1, 2) then raise exception 'Invalid shift: %', p_shift using errcode = '22023'; end if;
  if p_period not in (1, 2, 3) then raise exception 'Invalid period: %', p_period using errcode = '22023'; end if;
  if p_status not in ('P', 'L', 'A', 'E', 'S', 'O') then
    raise exception 'Invalid attendance status: %', p_status using errcode = '22023';
  end if;

  if not public.teacher_can_access_student(p_student_id) then
    raise exception 'Not authorized to record attendance for this student.' using errcode = '42501';
  end if;

  select full_name into v_student_name from public.students where id = p_student_id;
  if v_student_name is null then raise exception 'Student not found.' using errcode = '22023'; end if;

  if v_safe_ts > (now() + interval '5 minutes') then v_safe_ts := now(); end if;
  if v_local_ts > (now() + interval '5 minutes') then v_local_ts := now(); end if;
  v_offline := (v_local_ts < (now() - interval '2 minutes'));

  select * into v_existing
  from public.attendance_records
  where student_id = p_student_id
    and date = p_date
    and shift = p_shift
    and period = p_period
  for update;

  -- IDEMPOTENT FINALIZED IMMUTABILITY:
  -- * Identical retry succeeds cleanly and writes NO duplicate audit log.
  -- * Any conflicting change (status, late_minutes, reason, notes) is rejected.
  if v_existing.id is not null and v_existing.is_finalized then
    if v_existing.status = p_status
      and v_existing.late_minutes = v_norm_minutes
      and btrim(coalesce(v_existing.reason, '')) = v_norm_reason
      and btrim(coalesce(v_existing.notes, '')) = v_norm_notes
    then
      return v_existing;
    end if;

    -- Raising an exception rolls back the transaction cleanly (no partial write
    -- or duplicate audit row is persisted).
    raise exception 'This attendance record is finalized and cannot be edited or deleted.' using errcode = '42501';
  end if;

  -- Unfinalized identical retry: return existing row without spamming audit logs
  if v_existing.id is not null
    and not v_existing.is_finalized
    and not v_req_finalized
    and v_existing.status = p_status
    and v_existing.late_minutes = v_norm_minutes
    and btrim(coalesce(v_existing.reason, '')) = v_norm_reason
    and btrim(coalesce(v_existing.notes, '')) = v_norm_notes
  then
    return v_existing;
  end if;

  -- Last-Write-Wins guard for stale conflicting offline edits on unfinalized rows
  if v_existing.id is not null and v_existing.client_updated_at > v_safe_ts then
    insert into public.audit_logs (
      date, shift, period, student_id, student_name, actor_id, actor_name,
      action, previous_status, new_status, detail, record_type, recorded_values, synced_from_offline
    ) values (
      p_date, p_shift, p_period, p_student_id, v_student_name, v_actor_id, v_actor_name,
      'CONFLICT_IGNORED', v_existing.status, p_status,
      'Kept newer mark from ' || coalesce(v_existing.recorded_by_name, 'another user'),
      'ATTENDANCE',
      'kept=' || v_existing.status || ', incoming=' || p_status,
      v_offline
    );
    return v_existing;
  end if;

  insert into public.attendance_records (
    student_id, date, shift, period, status, late_minutes, reason, notes,
    recorded_by, recorded_by_name, client_updated_at, updated_at,
    recorded_at_local, server_synced_at,
    is_finalized, finalized_at, finalized_by, finalized_by_name
  ) values (
    p_student_id, p_date, p_shift, p_period, p_status, v_norm_minutes,
    v_norm_reason, v_norm_notes,
    v_actor_id, v_actor_name, v_safe_ts, now(),
    v_local_ts, now(),
    v_req_finalized,
    case when v_req_finalized then now() else null end,
    case when v_req_finalized then v_actor_id else null end,
    case when v_req_finalized then v_actor_name else '' end
  )
  on conflict (student_id, date, shift, period)
  do update set
    status = excluded.status,
    late_minutes = excluded.late_minutes,
    reason = excluded.reason,
    notes = excluded.notes,
    recorded_by = excluded.recorded_by,
    recorded_by_name = excluded.recorded_by_name,
    client_updated_at = excluded.client_updated_at,
    updated_at = now(),
    recorded_at_local = coalesce(public.attendance_records.recorded_at_local, excluded.recorded_at_local),
    server_synced_at = now(),
    is_finalized = (public.attendance_records.is_finalized or excluded.is_finalized),
    finalized_at = case
      when not public.attendance_records.is_finalized and excluded.is_finalized then now()
      else public.attendance_records.finalized_at end,
    finalized_by = case
      when not public.attendance_records.is_finalized and excluded.is_finalized then excluded.finalized_by
      else public.attendance_records.finalized_by end,
    finalized_by_name = case
      when not public.attendance_records.is_finalized and excluded.is_finalized then excluded.finalized_by_name
      else public.attendance_records.finalized_by_name end
  where not public.attendance_records.is_finalized
    and public.attendance_records.client_updated_at <= excluded.client_updated_at
  returning * into v_result;

  -- Handle concurrent race where another transaction inserted/finalized first
  if v_result.id is null then
    select * into v_existing
    from public.attendance_records
    where student_id = p_student_id
      and date = p_date
      and shift = p_shift
      and period = p_period
    for update;

    if v_existing.is_finalized then
      if v_existing.status = p_status
        and v_existing.late_minutes = v_norm_minutes
        and btrim(coalesce(v_existing.reason, '')) = v_norm_reason
        and btrim(coalesce(v_existing.notes, '')) = v_norm_notes
      then
        return v_existing;
      end if;
      raise exception 'This attendance record is finalized and cannot be edited or deleted.' using errcode = '42501';
    end if;

    return v_existing;
  end if;

  insert into public.session_dates (date, created_by)
  values (p_date, v_actor_id)
  on conflict (date) do nothing;

  insert into public.audit_logs (
    date, shift, period, student_id, student_name, actor_id, actor_name,
    action, previous_status, new_status, detail, record_type, recorded_values, synced_from_offline
  ) values (
    p_date, p_shift, p_period, p_student_id, v_student_name, v_actor_id, v_actor_name,
    case
      when v_req_finalized then 'ATTENDANCE_FINALIZED'
      when v_existing.id is null then 'ATTENDANCE_CREATED'
      else 'ATTENDANCE_CORRECTED'
    end,
    coalesce(v_existing.status, ''),
    p_status,
    trim(concat(
      case when p_status = 'L' and v_norm_minutes > 0 then v_norm_minutes::text || 'm ' else '' end,
      coalesce(nullif(v_norm_reason, ''), ''),
      case when nullif(v_norm_notes, '') is not null then ' | ' || v_norm_notes else '' end
    )),
    'ATTENDANCE',
    'status=' || p_status
      || case when p_status = 'L' then ', late=' || v_norm_minutes::text || 'm' else '' end
      || case when v_req_finalized then ', FINALIZED' else '' end,
    v_offline
  );

  return v_result;
end;
$$;

drop function if exists public.delete_attendance_record(
  uuid, date, integer, integer, timestamptz, text
);

create or replace function public.delete_attendance_record(
  p_student_id uuid,
  p_date date,
  p_shift integer,
  p_period integer,
  p_client_updated_at timestamptz,
  p_reason text default ''
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_actor_id uuid;
  v_actor_name text;
  v_student_name text;
  v_existing public.attendance_records;
  v_safe_ts timestamptz := coalesce(p_client_updated_at, now());
  v_offline boolean;
begin
  select actor_id, actor_name into v_actor_id, v_actor_name from public.require_active_actor();

  if not public.teacher_can_access_student(p_student_id) then
    raise exception 'Not authorized to delete attendance for this student.' using errcode = '42501';
  end if;

  if v_safe_ts > (now() + interval '5 minutes') then v_safe_ts := now(); end if;
  v_offline := (v_safe_ts < (now() - interval '2 minutes'));

  select full_name into v_student_name from public.students where id = p_student_id;

  select * into v_existing
  from public.attendance_records
  where student_id = p_student_id
    and date = p_date
    and shift = p_shift
    and period = p_period
  for update;

  if v_existing.id is null then
    return jsonb_build_object('deleted', true, 'conflict', false, 'reason', 'already_absent');
  end if;

  if v_existing.is_finalized then
    raise exception 'This attendance record is finalized and cannot be deleted.' using errcode = '42501';
  end if;

  if v_existing.client_updated_at > v_safe_ts then
    insert into public.audit_logs (
      date, shift, period, student_id, student_name, actor_id, actor_name,
      action, previous_status, new_status, detail, record_type, recorded_values, synced_from_offline
    ) values (
      p_date, p_shift, p_period, p_student_id, coalesce(v_student_name, ''), v_actor_id, v_actor_name,
      'DELETE_CONFLICT_IGNORED', v_existing.status, v_existing.status,
      'Kept newer mark from ' || coalesce(v_existing.recorded_by_name, 'another user'),
      'ATTENDANCE',
      'kept=' || v_existing.status,
      v_offline
    );
    return jsonb_build_object('deleted', false, 'conflict', true, 'winner', to_jsonb(v_existing));
  end if;

  delete from public.attendance_records where id = v_existing.id;

  insert into public.audit_logs (
    date, shift, period, student_id, student_name, actor_id, actor_name,
    action, previous_status, new_status, detail, record_type, recorded_values, synced_from_offline
  ) values (
    p_date, p_shift, p_period, p_student_id, coalesce(v_student_name, ''), v_actor_id, v_actor_name,
    'ATTENDANCE_DELETED', v_existing.status, '',
    btrim(coalesce(nullif(p_reason, ''), 'Cleared by ' || v_actor_name)),
    'ATTENDANCE',
    'deleted=' || v_existing.status,
    v_offline
  );

  return jsonb_build_object('deleted', true, 'conflict', false, 'previous_status', v_existing.status);
end;
$$;

create or replace function public.finalize_attendance_record(
  p_student_id uuid,
  p_date date,
  p_shift integer,
  p_period integer
)
returns public.attendance_records
language plpgsql
security definer
set search_path = public
as $$
declare
  v_actor_id uuid;
  v_actor_name text;
  v_student_name text;
  v_existing public.attendance_records;
  v_result public.attendance_records;
begin
  select actor_id, actor_name into v_actor_id, v_actor_name from public.require_active_actor();

  if not public.teacher_can_access_student(p_student_id) then
    raise exception 'Not authorized to finalize attendance for this student.' using errcode = '42501';
  end if;

  select * into v_existing
  from public.attendance_records
  where student_id = p_student_id
    and date = p_date
    and shift = p_shift
    and period = p_period
  for update;

  if v_existing.id is null then
    raise exception 'No attendance record exists to finalize.' using errcode = '22023';
  end if;

  if v_existing.is_finalized then
    return v_existing;
  end if;

  select full_name into v_student_name from public.students where id = p_student_id;

  update public.attendance_records
  set is_finalized = true,
      finalized_at = now(),
      finalized_by = v_actor_id,
      finalized_by_name = v_actor_name,
      updated_at = now()
  where id = v_existing.id
  returning * into v_result;

  insert into public.audit_logs (
    date, shift, period, student_id, student_name, actor_id, actor_name,
    action, previous_status, new_status, detail, record_type, recorded_values, synced_from_offline
  ) values (
    p_date, p_shift, p_period, p_student_id, coalesce(v_student_name, ''), v_actor_id, v_actor_name,
    'ATTENDANCE_FINALIZED', v_existing.status, v_existing.status,
    'Record finalized by ' || v_actor_name,
    'ATTENDANCE',
    'status=' || v_existing.status || ', FINALIZED',
    false
  );

  return v_result;
end;
$$;

-- ----------------------------------------------------------------------------
-- 9. DEPARTURE SCHEDULE RPC (Admin-ONLY writes + Append-Only History)
-- ----------------------------------------------------------------------------

create or replace function public.upsert_departure_schedule(
  p_day_of_week integer,
  p_session text,
  p_scheduled_time text
)
returns public.departure_schedules
language plpgsql
security definer
set search_path = public
as $$
declare
  v_actor_id uuid;
  v_actor_name text;
  v_new_time text := btrim(coalesce(p_scheduled_time, ''));
  v_existing public.departure_schedules;
  v_result public.departure_schedules;
  v_now timestamptz := now();
begin
  select actor_id, actor_name into v_actor_id, v_actor_name from public.require_active_actor();

  if not public.is_admin() then
    raise exception 'Only an active Admin can modify departure schedules.' using errcode = '42501';
  end if;
  if p_day_of_week not between 1 and 7 then
    raise exception 'Invalid day_of_week (must be 1=Mon..7=Sun): %', p_day_of_week using errcode = '22023';
  end if;
  if p_session not in ('MORNING', 'EVENING') then
    raise exception 'Invalid session (must be MORNING or EVENING): %', p_session using errcode = '22023';
  end if;
  perform public.hhmm_to_minutes(v_new_time);

  select * into v_existing
  from public.departure_schedules
  where day_of_week = p_day_of_week and session = p_session
  for update;

  -- Idempotent no-op if time is unchanged (avoids duplicate history & audit logs)
  if v_existing.id is not null and v_existing.scheduled_time = v_new_time then
    return v_existing;
  end if;

  insert into public.departure_schedules (day_of_week, session, scheduled_time, updated_by, updated_by_name, updated_at)
  values (p_day_of_week, p_session, v_new_time, v_actor_id, v_actor_name, v_now)
  on conflict (day_of_week, session)
  do update set
    scheduled_time = excluded.scheduled_time,
    updated_by = excluded.updated_by,
    updated_by_name = excluded.updated_by_name,
    updated_at = v_now
  returning * into v_result;

  -- Close prior open history window and open the new active window atomically
  update public.departure_schedule_history
  set effective_to = v_now
  where day_of_week = p_day_of_week
    and session = p_session
    and effective_to is null;

  insert into public.departure_schedule_history (
    day_of_week, session, scheduled_time, effective_from, effective_to, changed_by, changed_by_name, created_at
  ) values (
    p_day_of_week, p_session, v_new_time, v_now, null, v_actor_id, v_actor_name, v_now
  );

  insert into public.audit_logs (
    date, actor_id, actor_name, action, previous_status, new_status, detail,
    record_type, recorded_values, synced_from_offline
  ) values (
    current_date, v_actor_id, v_actor_name, 'DEPARTURE_SCHEDULE_UPDATED',
    coalesce(v_existing.scheduled_time, ''), v_new_time,
    'Day ' || p_day_of_week::text || ' ' || p_session || ' schedule updated (historical records preserved)',
    'SCHEDULE',
    'day=' || p_day_of_week::text || ', session=' || p_session || ', time=' || v_new_time,
    false
  );

  return v_result;
end;
$$;

-- ----------------------------------------------------------------------------
-- 10. DEPARTURE RECORD RPCs
--     * Authorizes AND validates identifiers of existing client_record_id.
--     * Prevents duplicate (student_id, date, session) slots.
--     * Validates scheduled_time against server-controlled schedule history.
--     * Server-calculates late_minutes and enforces idempotent finalization.
-- ----------------------------------------------------------------------------

create or replace function public.record_departure(
  p_client_record_id text,
  p_student_id uuid,
  p_date date,
  p_session text,
  p_scheduled_time text,
  p_actual_time text,
  p_reason text default '',
  p_notes text default '',
  p_recorded_at_local timestamptz default null,
  p_is_finalized boolean default false
)
returns public.departure_records
language plpgsql
security definer
set search_path = public
as $$
declare
  v_actor_id uuid;
  v_actor_name text;
  v_student_name text;
  v_existing public.departure_records;
  v_slot_existing public.departure_records;
  v_result public.departure_records;
  v_resolved_sched text;
  v_clean_actual text := btrim(coalesce(p_actual_time, ''));
  v_clean_req_sched text := nullif(btrim(coalesce(p_scheduled_time, '')), '');
  v_norm_reason text := btrim(coalesce(p_reason, ''));
  v_norm_notes text := btrim(coalesce(p_notes, ''));
  v_req_finalized boolean := coalesce(p_is_finalized, false);
  v_sched_mins integer;
  v_actual_mins integer;
  v_late_mins integer;
  v_clean_client_id text := nullif(btrim(coalesce(p_client_record_id, '')), '');
  v_local_ts timestamptz := coalesce(p_recorded_at_local, now());
  v_offline boolean;
begin
  select actor_id, actor_name into v_actor_id, v_actor_name from public.require_active_actor();

  if v_clean_client_id is null then
    raise exception 'client_record_id is required for idempotent sync.' using errcode = '22023';
  end if;
  if p_student_id is null or p_date is null then
    raise exception 'student_id and date are required.' using errcode = '22023';
  end if;
  if p_session not in ('MORNING', 'EVENING') then
    raise exception 'Invalid session: %', p_session using errcode = '22023';
  end if;
  if not public.teacher_can_access_student(p_student_id) then
    raise exception 'Not authorized to record departure for this student.' using errcode = '42501';
  end if;

  select full_name into v_student_name from public.students where id = p_student_id;
  if v_student_name is null then raise exception 'Student not found.' using errcode = '22023'; end if;

  v_actual_mins := public.hhmm_to_minutes(v_clean_actual);
  if v_clean_req_sched is not null then
    perform public.hhmm_to_minutes(v_clean_req_sched);
  end if;

  if v_local_ts > (now() + interval '5 minutes') then v_local_ts := now(); end if;
  v_offline := (v_local_ts < (now() - interval '2 minutes'));

  select * into v_existing
  from public.departure_records
  where client_record_id = v_clean_client_id
  for update;

  -- EXISTING RECORD BY client_record_id: verify authorization & exact identifiers FIRST
  if v_existing.id is not null then
    if not public.teacher_can_access_student(v_existing.student_id) then
      raise exception 'Not authorized to access the existing departure record.' using errcode = '42501';
    end if;
    if v_existing.student_id <> p_student_id
      or v_existing.date <> p_date
      or v_existing.session <> p_session
    then
      raise exception 'client_record_id does not match the existing departure record identifiers (student_id, date, session).'
        using errcode = '42501';
    end if;

    v_resolved_sched := v_existing.scheduled_time;

    if v_existing.is_finalized then
      if v_existing.actual_time = v_clean_actual
        and (v_clean_req_sched is null or v_existing.scheduled_time = v_clean_req_sched)
        and btrim(coalesce(v_existing.reason, '')) = v_norm_reason
        and btrim(coalesce(v_existing.notes, '')) = v_norm_notes
      then
        -- Idempotent retry of the exact same finalized record (no duplicate audit log)
        return v_existing;
      end if;
      raise exception 'This departure record is finalized and cannot be edited or deleted.' using errcode = '42501';
    end if;

    -- Preserve historical scheduled_time; reject attempts to alter it
    if v_clean_req_sched is not null and v_clean_req_sched <> v_existing.scheduled_time then
      raise exception 'Cannot alter the historical scheduled_time ("%") of an existing departure record.',
        v_existing.scheduled_time
        using errcode = '22023';
    end if;

    -- Idempotent retry of an unchanged unfinalized record (no duplicate audit log)
    if not v_req_finalized
      and v_existing.actual_time = v_clean_actual
      and btrim(coalesce(v_existing.reason, '')) = v_norm_reason
      and btrim(coalesce(v_existing.notes, '')) = v_norm_notes
    then
      return v_existing;
    end if;
  else
    -- NEW client_record_id: validate scheduled_time against Admin-controlled schedule history
    v_resolved_sched := public.resolve_valid_departure_schedule(
      p_date, p_session, v_clean_req_sched, v_local_ts, v_offline
    );

    -- Prevent duplicate departure records for the same (student_id, date, session)
    select * into v_slot_existing
    from public.departure_records
    where student_id = p_student_id
      and date = p_date
      and session = p_session
    for update;

    if v_slot_existing.id is not null then
      if not public.teacher_can_access_student(v_slot_existing.student_id) then
        raise exception 'Not authorized to access the existing departure record.' using errcode = '42501';
      end if;
      if v_slot_existing.is_finalized then
        if v_slot_existing.actual_time = v_clean_actual
          and v_slot_existing.scheduled_time = v_resolved_sched
          and btrim(coalesce(v_slot_existing.reason, '')) = v_norm_reason
          and btrim(coalesce(v_slot_existing.notes, '')) = v_norm_notes
        then
          return v_slot_existing;
        end if;
        raise exception 'A finalized departure record already exists for this student, date, and session.'
          using errcode = '42501';
      end if;
      raise exception 'A departure record already exists for this student, date, and session (duplicate rejected).'
        using errcode = '23505';
    end if;
  end if;

  v_sched_mins := public.hhmm_to_minutes(v_resolved_sched);
  v_late_mins := greatest(v_actual_mins - v_sched_mins, 0);

  insert into public.departure_records (
    client_record_id, student_id, date, session, scheduled_time, actual_time,
    late_minutes, reason, notes, recorded_by, recorded_by_name,
    recorded_at_local, server_synced_at,
    is_finalized, finalized_at, finalized_by, finalized_by_name, updated_at
  ) values (
    v_clean_client_id, p_student_id, p_date, p_session,
    v_resolved_sched, v_clean_actual, v_late_mins,
    v_norm_reason, v_norm_notes,
    v_actor_id, v_actor_name, v_local_ts, now(),
    v_req_finalized,
    case when v_req_finalized then now() else null end,
    case when v_req_finalized then v_actor_id else null end,
    case when v_req_finalized then v_actor_name else '' end,
    now()
  )
  on conflict (client_record_id)
  do update set
    actual_time = excluded.actual_time,
    scheduled_time = public.departure_records.scheduled_time,
    late_minutes = greatest(public.hhmm_to_minutes(excluded.actual_time) - public.hhmm_to_minutes(public.departure_records.scheduled_time), 0),
    reason = excluded.reason,
    notes = excluded.notes,
    recorded_by = excluded.recorded_by,
    recorded_by_name = excluded.recorded_by_name,
    server_synced_at = now(),
    is_finalized = (public.departure_records.is_finalized or excluded.is_finalized),
    finalized_at = case
      when not public.departure_records.is_finalized and excluded.is_finalized then now()
      else public.departure_records.finalized_at end,
    finalized_by = case
      when not public.departure_records.is_finalized and excluded.is_finalized then excluded.finalized_by
      else public.departure_records.finalized_by end,
    finalized_by_name = case
      when not public.departure_records.is_finalized and excluded.is_finalized then excluded.finalized_by_name
      else public.departure_records.finalized_by_name end,
    updated_at = now()
  where not public.departure_records.is_finalized
    and public.departure_records.student_id = excluded.student_id
    and public.departure_records.date = excluded.date
    and public.departure_records.session = excluded.session
  returning * into v_result;

  -- Handle concurrent insert/finalization race on the same client_record_id
  if v_result.id is null then
    select * into v_existing
    from public.departure_records
    where client_record_id = v_clean_client_id
    for update;

    if v_existing.id is null then
      raise exception 'Concurrent conflict while saving departure record.' using errcode = '23505';
    end if;
    if not public.teacher_can_access_student(v_existing.student_id)
      or v_existing.student_id <> p_student_id
      or v_existing.date <> p_date
      or v_existing.session <> p_session
    then
      raise exception 'client_record_id does not match the existing departure record identifiers.' using errcode = '42501';
    end if;
    if v_existing.is_finalized
      and v_existing.actual_time = v_clean_actual
      and v_existing.scheduled_time = v_resolved_sched
      and btrim(coalesce(v_existing.reason, '')) = v_norm_reason
      and btrim(coalesce(v_existing.notes, '')) = v_norm_notes
    then
      return v_existing;
    end if;
    raise exception 'This departure record is finalized and cannot be edited or deleted.' using errcode = '42501';
  end if;

  insert into public.audit_logs (
    date, student_id, student_name, actor_id, actor_name, action,
    previous_status, new_status, detail, record_type, recorded_values, synced_from_offline
  ) values (
    p_date, p_student_id, v_student_name, v_actor_id, v_actor_name,
    case
      when v_req_finalized then 'DEPARTURE_FINALIZED'
      when v_existing.id is null then 'DEPARTURE_RECORDED'
      else 'DEPARTURE_UPDATED'
    end,
    coalesce(v_existing.actual_time, ''),
    v_clean_actual,
    coalesce(nullif(v_norm_reason, ''), p_session || ' departure'),
    'DEPARTURE',
    p_session || ' sched=' || v_result.scheduled_time
      || ' actual=' || v_clean_actual
      || ' late=' || v_result.late_minutes::text || 'm'
      || case when v_req_finalized then ' FINALIZED' else '' end,
    v_offline
  );

  return v_result;
end;
$$;

create or replace function public.finalize_departure_record(p_client_record_id text)
returns public.departure_records
language plpgsql
security definer
set search_path = public
as $$
declare
  v_actor_id uuid;
  v_actor_name text;
  v_student_name text;
  v_clean_id text := nullif(btrim(coalesce(p_client_record_id, '')), '');
  v_existing public.departure_records;
  v_result public.departure_records;
begin
  select actor_id, actor_name into v_actor_id, v_actor_name from public.require_active_actor();

  if v_clean_id is null then
    raise exception 'client_record_id is required.' using errcode = '22023';
  end if;

  select * into v_existing
  from public.departure_records
  where client_record_id = v_clean_id
  for update;

  if v_existing.id is null then raise exception 'Departure record not found.' using errcode = '22023'; end if;
  if not public.teacher_can_access_student(v_existing.student_id) then
    raise exception 'Not authorized to finalize this departure record.' using errcode = '42501';
  end if;
  if v_existing.is_finalized then return v_existing; end if;

  select full_name into v_student_name from public.students where id = v_existing.student_id;

  update public.departure_records
  set is_finalized = true,
      finalized_at = now(),
      finalized_by = v_actor_id,
      finalized_by_name = v_actor_name,
      updated_at = now()
  where id = v_existing.id
  returning * into v_result;

  insert into public.audit_logs (
    date, student_id, student_name, actor_id, actor_name, action,
    detail, record_type, recorded_values, synced_from_offline
  ) values (
    v_existing.date, v_existing.student_id, coalesce(v_student_name, ''), v_actor_id, v_actor_name,
    'DEPARTURE_FINALIZED',
    'Finalized by ' || v_actor_name,
    'DEPARTURE',
    v_existing.session || ' sched=' || v_existing.scheduled_time || ' actual=' || v_existing.actual_time
      || ' late=' || v_existing.late_minutes::text || 'm FINALIZED',
    false
  );

  return v_result;
end;
$$;

create or replace function public.delete_departure_record(p_client_record_id text)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_actor_id uuid;
  v_actor_name text;
  v_student_name text;
  v_clean_id text := nullif(btrim(coalesce(p_client_record_id, '')), '');
  v_existing public.departure_records;
begin
  select actor_id, actor_name into v_actor_id, v_actor_name from public.require_active_actor();

  if v_clean_id is null then
    raise exception 'client_record_id is required.' using errcode = '22023';
  end if;

  select * into v_existing
  from public.departure_records
  where client_record_id = v_clean_id
  for update;

  if v_existing.id is null then
    return jsonb_build_object('deleted', true);
  end if;
  if not public.teacher_can_access_student(v_existing.student_id) then
    raise exception 'Not authorized to delete this departure record.' using errcode = '42501';
  end if;
  if v_existing.is_finalized then
    raise exception 'This departure record is finalized and cannot be deleted.' using errcode = '42501';
  end if;

  select full_name into v_student_name from public.students where id = v_existing.student_id;
  delete from public.departure_records where id = v_existing.id;

  insert into public.audit_logs (
    date, student_id, student_name, actor_id, actor_name, action,
    detail, record_type, recorded_values, synced_from_offline
  ) values (
    v_existing.date, v_existing.student_id, coalesce(v_student_name, ''), v_actor_id, v_actor_name,
    'DEPARTURE_DELETED', 'Deleted unfinalized departure record',
    'DEPARTURE', v_existing.session || ' actual=' || v_existing.actual_time || ' late=' || v_existing.late_minutes::text || 'm',
    false
  );

  return jsonb_build_object('deleted', true);
end;
$$;

-- ----------------------------------------------------------------------------
-- 11. DISRUPTION RECORD RPCs (X — Халал расондан, separate from attendance)
--     * Authorizes AND validates identifiers of existing client_record_id.
--     * Idempotent finalized & unfinalized retries without duplicate audit logs.
-- ----------------------------------------------------------------------------

create or replace function public.record_disruption(
  p_client_record_id text,
  p_student_id uuid,
  p_date date,
  p_shift integer,
  p_period integer,
  p_reason text default '',
  p_notes text default '',
  p_recorded_at_local timestamptz default null,
  p_is_finalized boolean default false
)
returns public.disruption_records
language plpgsql
security definer
set search_path = public
as $$
declare
  v_actor_id uuid;
  v_actor_name text;
  v_student_name text;
  v_existing public.disruption_records;
  v_result public.disruption_records;
  v_clean_client_id text := nullif(btrim(coalesce(p_client_record_id, '')), '');
  v_norm_reason text := btrim(coalesce(p_reason, ''));
  v_norm_notes text := btrim(coalesce(p_notes, ''));
  v_req_finalized boolean := coalesce(p_is_finalized, false);
  v_local_ts timestamptz := coalesce(p_recorded_at_local, now());
  v_offline boolean;
begin
  select actor_id, actor_name into v_actor_id, v_actor_name from public.require_active_actor();

  if v_clean_client_id is null then
    raise exception 'client_record_id is required for idempotent sync.' using errcode = '22023';
  end if;
  if p_student_id is null or p_date is null then
    raise exception 'student_id and date are required.' using errcode = '22023';
  end if;
  if p_shift not in (1, 2) then raise exception 'Invalid shift: %', p_shift using errcode = '22023'; end if;
  if p_period not in (1, 2, 3) then raise exception 'Invalid period: %', p_period using errcode = '22023'; end if;
  if not public.teacher_can_access_student(p_student_id) then
    raise exception 'Not authorized to record disruption for this student.' using errcode = '42501';
  end if;

  select full_name into v_student_name from public.students where id = p_student_id;
  if v_student_name is null then raise exception 'Student not found.' using errcode = '22023'; end if;

  if v_local_ts > (now() + interval '5 minutes') then v_local_ts := now(); end if;
  v_offline := (v_local_ts < (now() - interval '2 minutes'));

  select * into v_existing
  from public.disruption_records
  where client_record_id = v_clean_client_id
  for update;

  -- EXISTING RECORD BY client_record_id: verify authorization & exact identifiers FIRST
  if v_existing.id is not null then
    if not public.teacher_can_access_student(v_existing.student_id) then
      raise exception 'Not authorized to access the existing disruption record.' using errcode = '42501';
    end if;
    if v_existing.student_id <> p_student_id
      or v_existing.date <> p_date
      or v_existing.shift <> p_shift
      or v_existing.period <> p_period
    then
      raise exception 'client_record_id does not match the existing disruption record identifiers (student_id, date, shift, period).'
        using errcode = '42501';
    end if;

    if v_existing.is_finalized then
      if btrim(coalesce(v_existing.reason, '')) = v_norm_reason
        and btrim(coalesce(v_existing.notes, '')) = v_norm_notes
      then
        -- Idempotent retry of the exact same finalized record (no duplicate audit log)
        return v_existing;
      end if;
      raise exception 'This disruption record is finalized and cannot be edited or deleted.' using errcode = '42501';
    end if;

    -- Idempotent retry of an unchanged unfinalized record (no duplicate audit log)
    if not v_req_finalized
      and btrim(coalesce(v_existing.reason, '')) = v_norm_reason
      and btrim(coalesce(v_existing.notes, '')) = v_norm_notes
    then
      return v_existing;
    end if;
  end if;

  insert into public.disruption_records (
    client_record_id, student_id, date, shift, period, reason, notes,
    recorded_by, recorded_by_name, recorded_at_local, server_synced_at,
    is_finalized, finalized_at, finalized_by, finalized_by_name, updated_at
  ) values (
    v_clean_client_id, p_student_id, p_date, p_shift, p_period,
    v_norm_reason, v_norm_notes,
    v_actor_id, v_actor_name, v_local_ts, now(),
    v_req_finalized,
    case when v_req_finalized then now() else null end,
    case when v_req_finalized then v_actor_id else null end,
    case when v_req_finalized then v_actor_name else '' end,
    now()
  )
  on conflict (client_record_id)
  do update set
    reason = excluded.reason,
    notes = excluded.notes,
    recorded_by = excluded.recorded_by,
    recorded_by_name = excluded.recorded_by_name,
    server_synced_at = now(),
    is_finalized = (public.disruption_records.is_finalized or excluded.is_finalized),
    finalized_at = case
      when not public.disruption_records.is_finalized and excluded.is_finalized then now()
      else public.disruption_records.finalized_at end,
    finalized_by = case
      when not public.disruption_records.is_finalized and excluded.is_finalized then excluded.finalized_by
      else public.disruption_records.finalized_by end,
    finalized_by_name = case
      when not public.disruption_records.is_finalized and excluded.is_finalized then excluded.finalized_by_name
      else public.disruption_records.finalized_by_name end,
    updated_at = now()
  where not public.disruption_records.is_finalized
    and public.disruption_records.student_id = excluded.student_id
    and public.disruption_records.date = excluded.date
    and public.disruption_records.shift = excluded.shift
    and public.disruption_records.period = excluded.period
  returning * into v_result;

  -- Handle concurrent insert/finalization race on the same client_record_id
  if v_result.id is null then
    select * into v_existing
    from public.disruption_records
    where client_record_id = v_clean_client_id
    for update;

    if v_existing.id is null then
      raise exception 'Concurrent conflict while saving disruption record.' using errcode = '23505';
    end if;
    if not public.teacher_can_access_student(v_existing.student_id)
      or v_existing.student_id <> p_student_id
      or v_existing.date <> p_date
      or v_existing.shift <> p_shift
      or v_existing.period <> p_period
    then
      raise exception 'client_record_id does not match the existing disruption record identifiers.' using errcode = '42501';
    end if;
    if v_existing.is_finalized
      and btrim(coalesce(v_existing.reason, '')) = v_norm_reason
      and btrim(coalesce(v_existing.notes, '')) = v_norm_notes
    then
      return v_existing;
    end if;
    raise exception 'This disruption record is finalized and cannot be edited or deleted.' using errcode = '42501';
  end if;

  insert into public.audit_logs (
    date, shift, period, student_id, student_name, actor_id, actor_name, action,
    new_status, detail, record_type, recorded_values, synced_from_offline
  ) values (
    p_date, p_shift, p_period, p_student_id, v_student_name, v_actor_id, v_actor_name,
    case
      when v_req_finalized then 'DISRUPTION_FINALIZED'
      when v_existing.id is null then 'DISRUPTION_RECORDED'
      else 'DISRUPTION_UPDATED'
    end,
    'X',
    coalesce(nullif(v_norm_reason, ''), 'Study prep disruption (X)'),
    'DISRUPTION',
    'X S' || p_shift::text || 'P' || p_period::text
      || case when nullif(v_norm_reason, '') is not null then ' ' || v_norm_reason else '' end
      || case when v_req_finalized then ' FINALIZED' else '' end,
    v_offline
  );

  return v_result;
end;
$$;

create or replace function public.finalize_disruption_record(p_client_record_id text)
returns public.disruption_records
language plpgsql
security definer
set search_path = public
as $$
declare
  v_actor_id uuid;
  v_actor_name text;
  v_student_name text;
  v_clean_id text := nullif(btrim(coalesce(p_client_record_id, '')), '');
  v_existing public.disruption_records;
  v_result public.disruption_records;
begin
  select actor_id, actor_name into v_actor_id, v_actor_name from public.require_active_actor();

  if v_clean_id is null then
    raise exception 'client_record_id is required.' using errcode = '22023';
  end if;

  select * into v_existing
  from public.disruption_records
  where client_record_id = v_clean_id
  for update;

  if v_existing.id is null then raise exception 'Disruption record not found.' using errcode = '22023'; end if;
  if not public.teacher_can_access_student(v_existing.student_id) then
    raise exception 'Not authorized to finalize this disruption record.' using errcode = '42501';
  end if;
  if v_existing.is_finalized then return v_existing; end if;

  select full_name into v_student_name from public.students where id = v_existing.student_id;

  update public.disruption_records
  set is_finalized = true,
      finalized_at = now(),
      finalized_by = v_actor_id,
      finalized_by_name = v_actor_name,
      updated_at = now()
  where id = v_existing.id
  returning * into v_result;

  insert into public.audit_logs (
    date, shift, period, student_id, student_name, actor_id, actor_name, action,
    new_status, detail, record_type, recorded_values, synced_from_offline
  ) values (
    v_existing.date, v_existing.shift, v_existing.period, v_existing.student_id,
    coalesce(v_student_name, ''), v_actor_id, v_actor_name,
    'DISRUPTION_FINALIZED', 'X',
    'Finalized by ' || v_actor_name,
    'DISRUPTION',
    'X S' || v_existing.shift::text || 'P' || v_existing.period::text || ' FINALIZED',
    false
  );

  return v_result;
end;
$$;

create or replace function public.delete_disruption_record(p_client_record_id text)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_actor_id uuid;
  v_actor_name text;
  v_student_name text;
  v_clean_id text := nullif(btrim(coalesce(p_client_record_id, '')), '');
  v_existing public.disruption_records;
begin
  select actor_id, actor_name into v_actor_id, v_actor_name from public.require_active_actor();

  if v_clean_id is null then
    raise exception 'client_record_id is required.' using errcode = '22023';
  end if;

  select * into v_existing
  from public.disruption_records
  where client_record_id = v_clean_id
  for update;

  if v_existing.id is null then return jsonb_build_object('deleted', true); end if;
  if not public.teacher_can_access_student(v_existing.student_id) then
    raise exception 'Not authorized to delete this disruption record.' using errcode = '42501';
  end if;
  if v_existing.is_finalized then
    raise exception 'This disruption record is finalized and cannot be deleted.' using errcode = '42501';
  end if;

  select full_name into v_student_name from public.students where id = v_existing.student_id;
  delete from public.disruption_records where id = v_existing.id;

  insert into public.audit_logs (
    date, shift, period, student_id, student_name, actor_id, actor_name, action,
    previous_status, detail, record_type, recorded_values, synced_from_offline
  ) values (
    v_existing.date, v_existing.shift, v_existing.period, v_existing.student_id,
    coalesce(v_student_name, ''), v_actor_id, v_actor_name,
    'DISRUPTION_DELETED', 'X', 'Deleted unfinalized disruption record',
    'DISRUPTION', 'X deleted', false
  );

  return jsonb_build_object('deleted', true);
end;
$$;

-- ----------------------------------------------------------------------------
-- 12. ROW LEVEL SECURITY (SELECT-ONLY DIRECT ACCESS; WRITES VIA RPCs ONLY)
-- ----------------------------------------------------------------------------

alter table public.departure_schedules enable row level security;
alter table public.departure_schedule_history enable row level security;
alter table public.departure_records enable row level security;
alter table public.disruption_records enable row level security;

drop policy if exists "departure_schedules_select_active" on public.departure_schedules;
create policy "departure_schedules_select_active" on public.departure_schedules
  for select to authenticated
  using (public.is_active_user());

drop policy if exists "departure_schedule_history_select_active" on public.departure_schedule_history;
create policy "departure_schedule_history_select_active" on public.departure_schedule_history
  for select to authenticated
  using (public.is_active_user());

drop policy if exists "departure_records_select_authorized" on public.departure_records;
create policy "departure_records_select_authorized" on public.departure_records
  for select to authenticated
  using (public.is_active_user() and public.teacher_can_access_student(student_id));

drop policy if exists "disruption_records_select_authorized" on public.disruption_records;
create policy "disruption_records_select_authorized" on public.disruption_records
  for select to authenticated
  using (public.is_active_user() and public.teacher_can_access_student(student_id));

-- ----------------------------------------------------------------------------
-- 13. LEAST-PRIVILEGE GRANTS (NO ANON ACCESS; NO DIRECT WRITES)
-- ----------------------------------------------------------------------------

revoke all on table public.departure_schedules from public, anon, authenticated;
revoke all on table public.departure_schedule_history from public, anon, authenticated;
revoke all on table public.departure_records from public, anon, authenticated;
revoke all on table public.disruption_records from public, anon, authenticated;

grant select on public.departure_schedules to authenticated;
grant select on public.departure_schedule_history to authenticated;
grant select on public.departure_records to authenticated;
grant select on public.disruption_records to authenticated;

-- Internal helpers & trigger functions: never directly callable by clients
revoke all on function public.prevent_student_delete_with_records() from public, anon, authenticated;
revoke all on function public.prevent_finalized_record_delete() from public, anon, authenticated;
revoke all on function public.prevent_finalized_record_mutation() from public, anon, authenticated;
revoke all on function public.require_active_actor() from public, anon, authenticated;
revoke all on function public.resolve_valid_departure_schedule(date, text, text, timestamptz, boolean) from public, anon, authenticated;

-- Public authenticated RPCs (zero anon/public access)
revoke all on function public.hhmm_to_minutes(text) from public, anon;
revoke all on function public.upsert_attendance_record(uuid, date, integer, integer, text, integer, text, text, timestamptz, boolean, timestamptz) from public, anon;
revoke all on function public.delete_attendance_record(uuid, date, integer, integer, timestamptz, text) from public, anon;
revoke all on function public.finalize_attendance_record(uuid, date, integer, integer) from public, anon;
revoke all on function public.upsert_departure_schedule(integer, text, text) from public, anon;
revoke all on function public.record_departure(text, uuid, date, text, text, text, text, text, timestamptz, boolean) from public, anon;
revoke all on function public.finalize_departure_record(text) from public, anon;
revoke all on function public.delete_departure_record(text) from public, anon;
revoke all on function public.record_disruption(text, uuid, date, integer, integer, text, text, timestamptz, boolean) from public, anon;
revoke all on function public.finalize_disruption_record(text) from public, anon;
revoke all on function public.delete_disruption_record(text) from public, anon;

grant execute on function public.hhmm_to_minutes(text) to authenticated;
grant execute on function public.upsert_attendance_record(uuid, date, integer, integer, text, integer, text, text, timestamptz, boolean, timestamptz) to authenticated;
grant execute on function public.delete_attendance_record(uuid, date, integer, integer, timestamptz, text) to authenticated;
grant execute on function public.finalize_attendance_record(uuid, date, integer, integer) to authenticated;
grant execute on function public.upsert_departure_schedule(integer, text, text) to authenticated;
grant execute on function public.record_departure(text, uuid, date, text, text, text, text, text, timestamptz, boolean) to authenticated;
grant execute on function public.finalize_departure_record(text) to authenticated;
grant execute on function public.delete_departure_record(text) to authenticated;
grant execute on function public.record_disruption(text, uuid, date, integer, integer, text, text, timestamptz, boolean) to authenticated;
grant execute on function public.finalize_disruption_record(text) to authenticated;
grant execute on function public.delete_disruption_record(text) to authenticated;

-- ============================================================================
-- VERIFICATION QUERIES (Optional — run after migration to verify security):
--   -- 1. Confirm anon has zero access to all new tables:
--   select has_table_privilege('anon', 'public.departure_records', 'SELECT');            -- false
--   select has_table_privilege('anon', 'public.departure_schedule_history', 'SELECT');   -- false
--   select has_table_privilege('anon', 'public.disruption_records', 'SELECT');           -- false
--   -- 2. Confirm authenticated cannot directly mutate schedules, history, or records:
--   select has_table_privilege('authenticated', 'public.departure_records', 'INSERT');   -- false
--   select has_table_privilege('authenticated', 'public.disruption_records', 'INSERT');  -- false
--   select has_table_privilege('authenticated', 'public.departure_schedules', 'UPDATE'); -- false
--   select has_table_privilege('authenticated', 'public.departure_schedule_history', 'INSERT'); -- false
--   -- 3. Confirm all 3 student_id FKs use ON DELETE RESTRICT ('r'):
--   select rel.relname, con.conname, con.confdeltype
--   from pg_constraint con
--   join pg_class rel on rel.oid = con.conrelid
--   join pg_attribute att on att.attrelid = rel.oid and att.attnum = con.conkey[1]
--   where rel.relname in ('attendance_records', 'departure_records', 'disruption_records')
--     and con.contype = 'f' and att.attname = 'student_id';                              -- all 'r'
--   -- 4. Confirm unique (student_id, date, session) constraint exists:
--   select conname from pg_constraint where conname = 'uq_departure_student_date_session';
--   -- 5. Confirm 14 schedule rows and >= 14 history rows exist:
--   select count(*) from public.departure_schedules;                                     -- 14
--   select count(*) from public.departure_schedule_history where effective_to is null;   -- 14
--   -- 6. Confirm RLS is enabled on every public table:
--   select tablename, rowsecurity from pg_tables where schemaname = 'public';            -- all true
-- ============================================================================
