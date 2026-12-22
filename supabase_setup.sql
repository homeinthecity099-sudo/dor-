-- ============================================================================
-- Study Prep Attendance — Complete Supabase PostgreSQL Setup Script
-- Run this entire script inside your Supabase Dashboard -> SQL Editor.
-- Safe to re-run (uses IF NOT EXISTS and CREATE OR REPLACE where possible).
-- ============================================================================

create extension if not exists pgcrypto;

-- 1. PROFILES (linked to Supabase Auth users)
create table if not exists public.profiles (
  id uuid primary key references auth.users(id) on delete cascade,
  email text unique not null,
  full_name text not null default '',
  role text not null default 'teacher' check (role in ('admin', 'teacher')),
  is_active boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

-- 2. DORMITORY ROOMS
create table if not exists public.rooms (
  id uuid primary key default gen_random_uuid(),
  room_number text unique not null,
  floor text not null default '',
  capacity integer not null default 4 check (capacity >= 0),
  notes text not null default '',
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

-- 3. STUDENTS
create table if not exists public.students (
  id uuid primary key default gen_random_uuid(),
  student_code text unique not null,
  full_name text not null,
  grade_class text not null default '',
  group_name text not null default '',
  room text not null default '',
  date_added date not null default current_date,
  is_archived boolean not null default false,
  notes text not null default '',
  created_by uuid references public.profiles(id) on delete set null,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create index if not exists idx_students_class on public.students(grade_class);
create index if not exists idx_students_room on public.students(room);
create index if not exists idx_students_group on public.students(group_name);

-- 4. TEACHER ASSIGNMENTS (controls which students each Teacher can view/mark)
-- A row can match by specific student_id, OR by group_name, grade_class, or room.
create table if not exists public.teacher_assignments (
  id uuid primary key default gen_random_uuid(),
  teacher_id uuid not null references public.profiles(id) on delete cascade,
  student_id uuid references public.students(id) on delete cascade,
  group_name text not null default '',
  grade_class text not null default '',
  room text not null default '',
  created_at timestamptz not null default now(),
  constraint chk_assignment_target check (
    student_id is not null
    or nullif(btrim(group_name), '') is not null
    or nullif(btrim(grade_class), '') is not null
    or nullif(btrim(room), '') is not null
  )
);

create index if not exists idx_assignments_teacher on public.teacher_assignments(teacher_id);
create index if not exists idx_assignments_student on public.teacher_assignments(student_id);

-- 5. SESSION DATES
create table if not exists public.session_dates (
  date date primary key,
  note text not null default '',
  created_by uuid references public.profiles(id) on delete set null,
  created_at timestamptz not null default now()
);

-- 6. ATTENDANCE RECORDS (strict unique key prevents duplicates!)
create table if not exists public.attendance_records (
  id uuid primary key default gen_random_uuid(),
  student_id uuid not null references public.students(id) on delete cascade,
  date date not null,
  shift integer not null check (shift in (1, 2)),
  period integer not null check (period in (1, 2, 3)),
  status text not null check (status in ('P', 'L', 'A', 'E', 'S', 'O')),
  late_minutes integer not null default 0 check (late_minutes >= 0),
  reason text not null default '',
  notes text not null default '',
  recorded_by uuid references public.profiles(id) on delete set null,
  recorded_by_name text not null default '',
  client_updated_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  constraint uq_attendance_slot unique (student_id, date, shift, period)
);

create index if not exists idx_attendance_date on public.attendance_records(date);
create index if not exists idx_attendance_student on public.attendance_records(student_id);
create index if not exists idx_attendance_teacher on public.attendance_records(recorded_by);
create index if not exists idx_attendance_status on public.attendance_records(status);

-- 7. AUDIT LOGS
create table if not exists public.audit_logs (
  id uuid primary key default gen_random_uuid(),
  event_time timestamptz not null default now(),
  date date not null default current_date,
  shift integer not null default 0,
  period integer not null default 0,
  student_id uuid references public.students(id) on delete set null,
  student_name text not null default '',
  actor_id uuid references public.profiles(id) on delete set null,
  actor_name text not null default '',
  action text not null,
  previous_status text not null default '',
  new_status text not null default '',
  detail text not null default ''
);

-- ============================================================================
-- SECURITY HELPER FUNCTIONS (SECURITY DEFINER with locked search_path)
-- ============================================================================

create or replace function public.is_admin()
returns boolean
language sql
stable
security definer
set search_path = public
as $$
  select exists (
    select 1
    from public.profiles
    where id = auth.uid()
      and role = 'admin'
      and is_active = true
  );
$$;

create or replace function public.teacher_can_access_student(p_student_id uuid)
returns boolean
language sql
stable
security definer
set search_path = public
as $$
  select public.is_admin()
  or exists (
    select 1
    from public.students s
    join public.teacher_assignments ta on ta.teacher_id = auth.uid()
    join public.profiles p on p.id = auth.uid() and p.is_active = true
    where s.id = p_student_id
      and (
        ta.student_id = s.id
        or (nullif(btrim(ta.group_name), '') is not null and lower(btrim(ta.group_name)) = lower(btrim(s.group_name)))
        or (nullif(btrim(ta.grade_class), '') is not null and lower(btrim(ta.grade_class)) = lower(btrim(s.grade_class)))
        or (nullif(btrim(ta.room), '') is not null and lower(btrim(ta.room)) = lower(btrim(s.room)))
      )
  );
$$;

-- ============================================================================
-- TRIGGERS: Auto-create teacher profile & prevent self-role-escalation
-- ============================================================================

create or replace function public.handle_new_user()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
begin
  -- ALWAYS assign 'teacher' on self-signup; ignore any client-supplied role metadata!
  insert into public.profiles (id, email, full_name, role, is_active)
  values (
    new.id,
    coalesce(new.email, ''),
    coalesce(nullif(btrim(new.raw_user_meta_data ->> 'full_name'), ''), split_part(coalesce(new.email, 'User'), '@', 1)),
    'teacher',
    true
  )
  on conflict (id) do nothing;
  return new;
end;
$$;

drop trigger if exists on_auth_user_created on auth.users;
create trigger on_auth_user_created
  after insert on auth.users
  for each row execute function public.handle_new_user();

create or replace function public.prevent_role_self_elevation()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
begin
  -- Allow service role / SQL Editor (auth.uid() is null) or verified Admins
  if auth.uid() is not null and not public.is_admin() then
    if new.role is distinct from old.role then
      raise exception 'Only an Admin can change user roles.';
    end if;
    if new.is_active is distinct from old.is_active then
      raise exception 'Only an Admin can activate or deactivate accounts.';
    end if;
  end if;
  new.updated_at := now();
  return new;
end;
$$;

drop trigger if exists trg_prevent_role_self_elevation on public.profiles;
create trigger trg_prevent_role_self_elevation
  before update on public.profiles
  for each row execute function public.prevent_role_self_elevation();

-- Updated_at helper trigger
create or replace function public.touch_updated_at()
returns trigger
language plpgsql
as $$
begin
  new.updated_at := now();
  return new;
end;
$$;

drop trigger if exists trg_students_updated_at on public.students;
create trigger trg_students_updated_at
  before update on public.students
  for each row execute function public.touch_updated_at();

drop trigger if exists trg_rooms_updated_at on public.rooms;
create trigger trg_rooms_updated_at
  before update on public.rooms
  for each row execute function public.touch_updated_at();

-- ============================================================================
-- CONFLICT-SAFE ATTENDANCE UPSERT RPC (Last-Write-Wins + duplicate prevention)
-- ============================================================================

create or replace function public.upsert_attendance_record(
  p_student_id uuid,
  p_date date,
  p_shift integer,
  p_period integer,
  p_status text,
  p_late_minutes integer,
  p_reason text,
  p_notes text,
  p_client_updated_at timestamptz
)
returns public.attendance_records
language plpgsql
security definer
set search_path = public
as $$
declare
  v_actor_id uuid := auth.uid();
  v_actor_name text;
  v_existing public.attendance_records;
  v_result public.attendance_records;
begin
  if v_actor_id is null then
    raise exception 'Authentication required.';
  end if;

  if not public.teacher_can_access_student(p_student_id) then
    raise exception 'Not authorized to record attendance for this student.';
  end if;

  if p_status not in ('P', 'L', 'A', 'E', 'S', 'O') then
    raise exception 'Invalid attendance status: %', p_status;
  end if;

  select full_name into v_actor_name from public.profiles where id = v_actor_id;

  select * into v_existing
  from public.attendance_records
  where student_id = p_student_id
    and date = p_date
    and shift = p_shift
    and period = p_period;

  if v_existing.id is not null and v_existing.client_updated_at > p_client_updated_at then
    -- Existing record is newer; preserve it to resolve offline conflict cleanly
    return v_existing;
  end if;

  insert into public.attendance_records (
    student_id, date, shift, period, status, late_minutes, reason, notes,
    recorded_by, recorded_by_name, client_updated_at, updated_at
  )
  values (
    p_student_id, p_date, p_shift, p_period, p_status, greatest(coalesce(p_late_minutes, 0), 0),
    coalesce(p_reason, ''), coalesce(p_notes, ''),
    v_actor_id, coalesce(v_actor_name, ''), p_client_updated_at, now()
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
    updated_at = now()
  where public.attendance_records.client_updated_at <= excluded.client_updated_at
  returning * into v_result;

  return coalesce(v_result, v_existing);
end;
$$;

grant execute on function public.upsert_attendance_record(uuid, date, integer, integer, text, integer, text, text, timestamptz) to authenticated;

-- ============================================================================
-- ENABLE ROW LEVEL SECURITY ON ALL TABLES
-- ============================================================================

alter table public.profiles enable row level security;
alter table public.rooms enable row level security;
alter table public.students enable row level security;
alter table public.teacher_assignments enable row level security;
alter table public.session_dates enable row level security;
alter table public.attendance_records enable row level security;
alter table public.audit_logs enable row level security;

-- PROFILES policies
drop policy if exists "profiles_select_self_or_admin" on public.profiles;
create policy "profiles_select_self_or_admin" on public.profiles
  for select to authenticated
  using (id = auth.uid() or public.is_admin());

drop policy if exists "profiles_update_self_or_admin" on public.profiles;
create policy "profiles_update_self_or_admin" on public.profiles
  for update to authenticated
  using (id = auth.uid() or public.is_admin())
  with check (id = auth.uid() or public.is_admin());

-- ROOMS policies
drop policy if exists "rooms_select_authenticated" on public.rooms;
create policy "rooms_select_authenticated" on public.rooms
  for select to authenticated
  using (true);

drop policy if exists "rooms_admin_write" on public.rooms;
create policy "rooms_admin_write" on public.rooms
  for all to authenticated
  using (public.is_admin())
  with check (public.is_admin());

-- STUDENTS policies
drop policy if exists "students_select_authorized" on public.students;
create policy "students_select_authorized" on public.students
  for select to authenticated
  using (public.teacher_can_access_student(id));

drop policy if exists "students_admin_insert" on public.students;
create policy "students_admin_insert" on public.students
  for insert to authenticated
  with check (public.is_admin());

drop policy if exists "students_admin_update" on public.students;
create policy "students_admin_update" on public.students
  for update to authenticated
  using (public.is_admin())
  with check (public.is_admin());

drop policy if exists "students_admin_delete" on public.students;
create policy "students_admin_delete" on public.students
  for delete to authenticated
  using (public.is_admin());

-- TEACHER ASSIGNMENTS policies
drop policy if exists "assignments_select_own_or_admin" on public.teacher_assignments;
create policy "assignments_select_own_or_admin" on public.teacher_assignments
  for select to authenticated
  using (teacher_id = auth.uid() or public.is_admin());

drop policy if exists "assignments_admin_write" on public.teacher_assignments;
create policy "assignments_admin_write" on public.teacher_assignments
  for all to authenticated
  using (public.is_admin())
  with check (public.is_admin());

-- SESSION DATES policies
drop policy if exists "session_dates_select_authenticated" on public.session_dates;
create policy "session_dates_select_authenticated" on public.session_dates
  for select to authenticated
  using (true);

drop policy if exists "session_dates_insert_authenticated" on public.session_dates;
create policy "session_dates_insert_authenticated" on public.session_dates
  for insert to authenticated
  with check (true);

drop policy if exists "session_dates_admin_manage" on public.session_dates;
create policy "session_dates_admin_manage" on public.session_dates
  for update to authenticated
  using (public.is_admin())
  with check (public.is_admin());

drop policy if exists "session_dates_admin_delete" on public.session_dates;
create policy "session_dates_admin_delete" on public.session_dates
  for delete to authenticated
  using (public.is_admin());

-- ATTENDANCE RECORDS policies
drop policy if exists "attendance_select_authorized" on public.attendance_records;
create policy "attendance_select_authorized" on public.attendance_records
  for select to authenticated
  using (public.teacher_can_access_student(student_id));

drop policy if exists "attendance_insert_authorized" on public.attendance_records;
create policy "attendance_insert_authorized" on public.attendance_records
  for insert to authenticated
  with check (
    public.teacher_can_access_student(student_id)
    and recorded_by = auth.uid()
  );

drop policy if exists "attendance_update_authorized" on public.attendance_records;
create policy "attendance_update_authorized" on public.attendance_records
  for update to authenticated
  using (public.teacher_can_access_student(student_id))
  with check (
    public.teacher_can_access_student(student_id)
    and (recorded_by = auth.uid() or public.is_admin())
  );

drop policy if exists "attendance_delete_authorized" on public.attendance_records;
create policy "attendance_delete_authorized" on public.attendance_records
  for delete to authenticated
  using (public.is_admin() or (public.teacher_can_access_student(student_id) and recorded_by = auth.uid()));

-- AUDIT LOGS policies
drop policy if exists "audit_logs_admin_select" on public.audit_logs;
create policy "audit_logs_admin_select" on public.audit_logs
  for select to authenticated
  using (public.is_admin() or actor_id = auth.uid());

drop policy if exists "audit_logs_insert_own" on public.audit_logs;
create policy "audit_logs_insert_own" on public.audit_logs
  for insert to authenticated
  with check (actor_id = auth.uid() or public.is_admin());

-- ============================================================================
-- ADMIN DORMITORY OVERVIEW VIEW (respects RLS via security_invoker)
-- ============================================================================

drop view if exists public.admin_attendance_overview;
create view public.admin_attendance_overview
with (security_invoker = true) as
select
  a.id as attendance_id,
  a.date,
  a.shift,
  a.period,
  a.status,
  a.late_minutes,
  a.reason,
  a.notes,
  a.updated_at,
  s.id as student_id,
  s.student_code,
  s.full_name as student_name,
  s.grade_class,
  s.group_name,
  s.room,
  a.recorded_by,
  coalesce(nullif(a.recorded_by_name, ''), p.full_name, '') as teacher_name
from public.attendance_records a
join public.students s on s.id = a.student_id
left join public.profiles p on p.id = a.recorded_by;

-- ============================================================================
-- FIRST ADMIN SETUP (Run manually AFTER creating your account in the app!)
-- Replace the email below with your real Admin email:
--
--   update public.profiles
--   set role = 'admin', is_active = true
--   where lower(email) = lower('your-admin-email@example.com');
-- ============================================================================
