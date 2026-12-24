-- ============================================================================
-- Study Prep Attendance — Hardened Supabase PostgreSQL Setup Script (v2.1)
-- Run this entire script inside your Supabase Dashboard -> SQL Editor.
-- Safe to re-run (idempotent; preserves all existing rows and tables).
-- ============================================================================

create extension if not exists pgcrypto;

-- ----------------------------------------------------------------------------
-- 1. TABLES
-- ----------------------------------------------------------------------------

-- PROFILES (linked 1:1 to Supabase Auth users)
-- Newly registered teachers start with is_active = false (Admin approval required).
create table if not exists public.profiles (
  id uuid primary key references auth.users(id) on delete cascade,
  email text unique not null,
  full_name text not null default '',
  role text not null default 'teacher' check (role in ('admin', 'teacher')),
  is_active boolean not null default false,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

-- DORMITORY ROOMS
create table if not exists public.rooms (
  id uuid primary key default gen_random_uuid(),
  room_number text unique not null,
  floor text not null default '',
  capacity integer not null default 4 check (capacity >= 0),
  notes text not null default '',
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

-- STUDENTS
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
create index if not exists idx_students_archived on public.students(is_archived);

-- TEACHER ASSIGNMENTS (controls which students each Teacher can view/mark)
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

-- SESSION DATES
create table if not exists public.session_dates (
  date date primary key,
  note text not null default '',
  created_by uuid references public.profiles(id) on delete set null,
  created_at timestamptz not null default now()
);

-- ATTENDANCE RECORDS (strict unique slot prevents duplicates; writes ONLY via RPC!)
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
create index if not exists idx_attendance_date_shift_period on public.attendance_records(date, shift, period);
create index if not exists idx_attendance_student on public.attendance_records(student_id);
create index if not exists idx_attendance_teacher on public.attendance_records(recorded_by);
create index if not exists idx_attendance_status on public.attendance_records(status);

-- IMMUTABLE AUDIT LOGS (written exclusively by server-side SECURITY DEFINER RPCs/triggers)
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

create index if not exists idx_audit_logs_event_time on public.audit_logs(event_time desc);
create index if not exists idx_audit_logs_date on public.audit_logs(date);
create index if not exists idx_audit_logs_actor on public.audit_logs(actor_id);

-- ----------------------------------------------------------------------------
-- 2. SECURITY HELPER FUNCTIONS (SECURITY DEFINER, locked search_path)
-- ----------------------------------------------------------------------------

create or replace function public.is_active_user()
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
      and is_active = true
  );
$$;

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
    join public.profiles p on p.id = auth.uid() and p.is_active = true
    join public.teacher_assignments ta on ta.teacher_id = auth.uid()
    where s.id = p_student_id
      and (
        ta.student_id = s.id
        or (nullif(btrim(ta.group_name), '') is not null and lower(btrim(ta.group_name)) = lower(btrim(s.group_name)))
        or (nullif(btrim(ta.grade_class), '') is not null and lower(btrim(ta.grade_class)) = lower(btrim(s.grade_class)))
        or (nullif(btrim(ta.room), '') is not null and lower(btrim(ta.room)) = lower(btrim(s.room)))
      )
  );
$$;

-- ----------------------------------------------------------------------------
-- 3. TRIGGERS: Approval-gated teacher signup, role lock, server audit logs
-- ----------------------------------------------------------------------------

-- New self-registered accounts ALWAYS start as unapproved 'teacher' (is_active = false).
-- An Admin must explicitly approve them in the Admin Panel or SQL Editor.
create or replace function public.handle_new_user()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
  v_name text;
begin
  v_name := coalesce(
    nullif(btrim(new.raw_user_meta_data ->> 'full_name'), ''),
    split_part(coalesce(new.email, 'User'), '@', 1)
  );

  insert into public.profiles (id, email, full_name, role, is_active)
  values (new.id, coalesce(new.email, ''), v_name, 'teacher', false)
  on conflict (id) do nothing;

  insert into public.audit_logs (date, actor_id, actor_name, action, detail)
  values (current_date, new.id, v_name, 'TEACHER_REGISTERED_PENDING', coalesce(new.email, ''));

  return new;
end;
$$;

drop trigger if exists on_auth_user_created on auth.users;
create trigger on_auth_user_created
  after insert on auth.users
  for each row execute function public.handle_new_user();

-- Block any non-Admin from modifying role, is_active, email, or created_at.
-- Log Admin role/approval changes on the server automatically.
create or replace function public.prevent_role_self_elevation()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
  v_actor_name text;
begin
  if auth.uid() is not null and not public.is_admin() then
    if new.role is distinct from old.role then
      raise exception 'Only an active Admin can change user roles.';
    end if;
    if new.is_active is distinct from old.is_active then
      raise exception 'Only an active Admin can approve or deactivate accounts.';
    end if;
    if new.email is distinct from old.email then
      raise exception 'Email cannot be changed directly.';
    end if;
    if new.id is distinct from old.id then
      raise exception 'Profile ID cannot be changed.';
    end if;
  end if;

  if (new.role is distinct from old.role) or (new.is_active is distinct from old.is_active) then
    select coalesce(full_name, email, 'SQL Admin') into v_actor_name
    from public.profiles where id = auth.uid();

    insert into public.audit_logs (date, actor_id, actor_name, action, previous_status, new_status, detail)
    values (
      current_date,
      auth.uid(),
      coalesce(v_actor_name, 'SQL Editor'),
      'PROFILE_PERMISSION_CHANGED',
      old.role || ':' || case when old.is_active then 'active' else 'inactive' end,
      new.role || ':' || case when new.is_active then 'active' else 'inactive' end,
      coalesce(new.email, '')
    );
  end if;

  new.updated_at := now();
  return new;
end;
$$;

drop trigger if exists trg_prevent_role_self_elevation on public.profiles;
create trigger trg_prevent_role_self_elevation
  before update on public.profiles
  for each row execute function public.prevent_role_self_elevation();

create or replace function public.touch_updated_at()
returns trigger
language plpgsql
security definer
set search_path = public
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

-- Server-side audit trigger for admin student mutations
create or replace function public.audit_student_changes()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
  v_actor_name text;
begin
  select coalesce(full_name, email, 'System') into v_actor_name
  from public.profiles where id = auth.uid();

  if tg_op = 'INSERT' then
    insert into public.audit_logs (date, student_id, student_name, actor_id, actor_name, action, detail)
    values (current_date, new.id, new.full_name, auth.uid(), coalesce(v_actor_name, 'System'), 'STUDENT_CREATED',
      new.student_code || ' | ' || new.grade_class || ' | R' || new.room);
    return new;
  elsif tg_op = 'UPDATE' then
    insert into public.audit_logs (date, student_id, student_name, actor_id, actor_name, action, detail)
    values (current_date, new.id, new.full_name, auth.uid(), coalesce(v_actor_name, 'System'),
      case when new.is_archived <> old.is_archived then
        case when new.is_archived then 'STUDENT_ARCHIVED' else 'STUDENT_RESTORED' end
      else 'STUDENT_UPDATED' end,
      new.student_code || ' | ' || new.grade_class || ' | R' || new.room);
    return new;
  elsif tg_op = 'DELETE' then
    insert into public.audit_logs (date, student_id, student_name, actor_id, actor_name, action, detail)
    values (current_date, null, old.full_name, auth.uid(), coalesce(v_actor_name, 'System'), 'STUDENT_DELETED',
      old.student_code || ' | ' || old.grade_class || ' | R' || old.room);
    return old;
  end if;
  return null;
end;
$$;

drop trigger if exists trg_audit_students on public.students;
create trigger trg_audit_students
  after insert or update or delete on public.students
  for each row execute function public.audit_student_changes();

-- ----------------------------------------------------------------------------
-- 4. SECURE SYNCHRONIZATION RPCs (Only path to write/correct/delete attendance!)
-- ----------------------------------------------------------------------------

-- 4a. Upsert / Correct attendance record with server identity, LWW conflict guard & audit log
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
  v_actor_active boolean;
  v_student_name text;
  v_existing public.attendance_records;
  v_result public.attendance_records;
  v_safe_minutes integer := greatest(coalesce(p_late_minutes, 0), 0);
  v_safe_ts timestamptz := coalesce(p_client_updated_at, now());
begin
  if v_actor_id is null then
    raise exception 'Authentication required.';
  end if;

  select coalesce(nullif(btrim(full_name), ''), email, 'Teacher'), is_active
    into v_actor_name, v_actor_active
  from public.profiles
  where id = v_actor_id;

  if not coalesce(v_actor_active, false) then
    raise exception 'Account is pending Admin approval or has been deactivated.';
  end if;

  if p_shift not in (1, 2) then
    raise exception 'Invalid shift: %', p_shift;
  end if;
  if p_period not in (1, 2, 3) then
    raise exception 'Invalid period: %', p_period;
  end if;
  if p_status not in ('P', 'L', 'A', 'E', 'S', 'O') then
    raise exception 'Invalid attendance status: %', p_status;
  end if;

  if not public.teacher_can_access_student(p_student_id) then
    raise exception 'Not authorized to record attendance for this student.';
  end if;

  select full_name into v_student_name from public.students where id = p_student_id;
  if v_student_name is null then
    raise exception 'Student not found.';
  end if;

  -- Prevent client timestamps far in the future from poisoning conflict resolution
  if v_safe_ts > (now() + interval '5 minutes') then
    v_safe_ts := now();
  end if;

  select * into v_existing
  from public.attendance_records
  where student_id = p_student_id
    and date = p_date
    and shift = p_shift
    and period = p_period
  for update;

  -- Conflict protection: ignore stale offline writes and log the conflict
  if v_existing.id is not null and v_existing.client_updated_at > v_safe_ts then
    insert into public.audit_logs (
      date, shift, period, student_id, student_name, actor_id, actor_name,
      action, previous_status, new_status, detail
    ) values (
      p_date, p_shift, p_period, p_student_id, v_student_name, v_actor_id, v_actor_name,
      'CONFLICT_IGNORED', v_existing.status, p_status,
      'Kept newer mark from ' || coalesce(v_existing.recorded_by_name, 'another user')
    );
    return v_existing;
  end if;

  if p_status <> 'L' then
    v_safe_minutes := 0;
  end if;

  insert into public.attendance_records (
    student_id, date, shift, period, status, late_minutes, reason, notes,
    recorded_by, recorded_by_name, client_updated_at, updated_at
  )
  values (
    p_student_id, p_date, p_shift, p_period, p_status, v_safe_minutes,
    btrim(coalesce(p_reason, '')), btrim(coalesce(p_notes, '')),
    v_actor_id, v_actor_name, v_safe_ts, now()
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

  -- Ensure date exists in session_dates automatically
  insert into public.session_dates (date, created_by)
  values (p_date, v_actor_id)
  on conflict (date) do nothing;

  -- Server-generated immutable audit record
  insert into public.audit_logs (
    date, shift, period, student_id, student_name, actor_id, actor_name,
    action, previous_status, new_status, detail
  ) values (
    p_date, p_shift, p_period, p_student_id, v_student_name, v_actor_id, v_actor_name,
    case when v_existing.id is null then 'ATTENDANCE_CREATED' else 'ATTENDANCE_CORRECTED' end,
    coalesce(v_existing.status, ''),
    p_status,
    trim(concat(
      case when p_status = 'L' and v_safe_minutes > 0 then v_safe_minutes::text || 'm ' else '' end,
      coalesce(nullif(btrim(p_reason), ''), ''),
      case when nullif(btrim(p_notes), '') is not null then ' | ' || btrim(p_notes) else '' end
    ))
  );

  return coalesce(v_result, v_existing);
end;
$$;

-- 4b. Delete / Clear attendance record securely with LWW conflict protection & audit history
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
  v_actor_id uuid := auth.uid();
  v_actor_name text;
  v_actor_active boolean;
  v_student_name text;
  v_existing public.attendance_records;
  v_safe_ts timestamptz := coalesce(p_client_updated_at, now());
begin
  if v_actor_id is null then
    raise exception 'Authentication required.';
  end if;

  select coalesce(nullif(btrim(full_name), ''), email, 'Teacher'), is_active
    into v_actor_name, v_actor_active
  from public.profiles
  where id = v_actor_id;

  if not coalesce(v_actor_active, false) then
    raise exception 'Account is pending Admin approval or has been deactivated.';
  end if;

  if not public.teacher_can_access_student(p_student_id) then
    raise exception 'Not authorized to delete attendance for this student.';
  end if;

  if v_safe_ts > (now() + interval '5 minutes') then
    v_safe_ts := now();
  end if;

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

  -- LWW conflict protection: do not delete if server holds a newer correction!
  if v_existing.client_updated_at > v_safe_ts then
    insert into public.audit_logs (
      date, shift, period, student_id, student_name, actor_id, actor_name,
      action, previous_status, new_status, detail
    ) values (
      p_date, p_shift, p_period, p_student_id, coalesce(v_student_name, ''), v_actor_id, v_actor_name,
      'DELETE_CONFLICT_IGNORED', v_existing.status, v_existing.status,
      'Kept newer mark from ' || coalesce(v_existing.recorded_by_name, 'another user')
    );
    return jsonb_build_object(
      'deleted', false,
      'conflict', true,
      'winner', to_jsonb(v_existing)
    );
  end if;

  delete from public.attendance_records where id = v_existing.id;

  insert into public.audit_logs (
    date, shift, period, student_id, student_name, actor_id, actor_name,
    action, previous_status, new_status, detail
  ) values (
    p_date, p_shift, p_period, p_student_id, coalesce(v_student_name, ''), v_actor_id, v_actor_name,
    'ATTENDANCE_DELETED', v_existing.status, '',
    btrim(coalesce(nullif(p_reason, ''), 'Cleared by ' || v_actor_name))
  );

  return jsonb_build_object('deleted', true, 'conflict', false, 'previous_status', v_existing.status);
end;
$$;

-- 4c. Admin daily overview RPC including ALL UNMARKED students as well as marked students
create or replace function public.get_admin_daily_overview(
  p_date date,
  p_shift integer default null,
  p_period integer default null
)
returns table (
  student_id uuid,
  student_code text,
  student_name text,
  grade_class text,
  group_name text,
  room text,
  date date,
  shift integer,
  period integer,
  status text,
  late_minutes integer,
  reason text,
  notes text,
  recorded_by uuid,
  teacher_name text,
  updated_at timestamptz
)
language sql
stable
security definer
set search_path = public
as $$
  with slots as (
    select sh.shift, pr.period
    from unnest(case when p_shift in (1, 2) then array[p_shift] else array[1, 2] end) as sh(shift)
    cross join unnest(case when p_period in (1, 2, 3) then array[p_period] else array[1, 2, 3] end) as pr(period)
  )
  select
    s.id as student_id,
    s.student_code,
    s.full_name as student_name,
    s.grade_class,
    s.group_name,
    s.room,
    p_date as date,
    sl.shift,
    sl.period,
    coalesce(a.status, 'UNMARKED') as status,
    coalesce(a.late_minutes, 0) as late_minutes,
    coalesce(a.reason, '') as reason,
    coalesce(a.notes, '') as notes,
    a.recorded_by,
    coalesce(nullif(a.recorded_by_name, ''), p.full_name, '') as teacher_name,
    a.updated_at
  from public.students s
  cross join slots sl
  left join public.attendance_records a
    on a.student_id = s.id
    and a.date = p_date
    and a.shift = sl.shift
    and a.period = sl.period
  left join public.profiles p on p.id = a.recorded_by
  where s.is_archived = false
    and public.is_admin()
  order by
    case coalesce(a.status, 'UNMARKED')
      when 'A' then 0
      when 'L' then 1
      when 'S' then 2
      when 'E' then 3
      when 'O' then 4
      when 'UNMARKED' then 5
      when 'P' then 6
      else 7
    end,
    s.full_name asc,
    sl.shift asc,
    sl.period asc;
$$;

-- ----------------------------------------------------------------------------
-- 5. VIEW (Read-only marked overview; respects caller RLS via security_invoker)
-- ----------------------------------------------------------------------------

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

-- ----------------------------------------------------------------------------
-- 6. ENABLE ROW LEVEL SECURITY & STRICT POLICIES ON ALL TABLES
-- ----------------------------------------------------------------------------

alter table public.profiles enable row level security;
alter table public.rooms enable row level security;
alter table public.students enable row level security;
alter table public.teacher_assignments enable row level security;
alter table public.session_dates enable row level security;
alter table public.attendance_records enable row level security;
alter table public.audit_logs enable row level security;

-- PROFILES: users can always view their own profile (to see pending approval state);
-- only active Admins can view or update all profiles; role/is_active locked by trigger.
drop policy if exists "profiles_select_self_or_admin" on public.profiles;
create policy "profiles_select_self_or_admin" on public.profiles
  for select to authenticated
  using (id = auth.uid() or public.is_admin());

drop policy if exists "profiles_update_self_or_admin" on public.profiles;
create policy "profiles_update_self_or_admin" on public.profiles
  for update to authenticated
  using ((id = auth.uid() and is_active = true) or public.is_admin())
  with check ((id = auth.uid() and is_active = true) or public.is_admin());

-- ROOMS: active users can read; only active Admins can write
drop policy if exists "rooms_select_authenticated" on public.rooms;
create policy "rooms_select_authenticated" on public.rooms
  for select to authenticated
  using (public.is_active_user());

drop policy if exists "rooms_admin_write" on public.rooms;
create policy "rooms_admin_write" on public.rooms
  for all to authenticated
  using (public.is_admin())
  with check (public.is_admin());

-- STUDENTS: active Admins see/manage all; active Teachers see ONLY assigned students
drop policy if exists "students_select_authorized" on public.students;
create policy "students_select_authorized" on public.students
  for select to authenticated
  using (public.is_active_user() and public.teacher_can_access_student(id));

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

-- TEACHER ASSIGNMENTS: active Teachers read only own; only active Admins write
drop policy if exists "assignments_select_own_or_admin" on public.teacher_assignments;
create policy "assignments_select_own_or_admin" on public.teacher_assignments
  for select to authenticated
  using ((teacher_id = auth.uid() and public.is_active_user()) or public.is_admin());

drop policy if exists "assignments_admin_write" on public.teacher_assignments;
create policy "assignments_admin_write" on public.teacher_assignments
  for all to authenticated
  using (public.is_admin())
  with check (public.is_admin());

-- SESSION DATES: active users can read/insert; only active Admins can update/delete
drop policy if exists "session_dates_select_authenticated" on public.session_dates;
create policy "session_dates_select_authenticated" on public.session_dates
  for select to authenticated
  using (public.is_active_user());

drop policy if exists "session_dates_insert_authenticated" on public.session_dates;
create policy "session_dates_insert_authenticated" on public.session_dates
  for insert to authenticated
  with check (public.is_active_user());

drop policy if exists "session_dates_admin_manage" on public.session_dates;
create policy "session_dates_admin_manage" on public.session_dates
  for update to authenticated
  using (public.is_admin())
  with check (public.is_admin());

drop policy if exists "session_dates_admin_delete" on public.session_dates;
create policy "session_dates_admin_delete" on public.session_dates
  for delete to authenticated
  using (public.is_admin());

-- ATTENDANCE RECORDS: SELECT ONLY! Direct INSERT/UPDATE/DELETE policies removed so
-- ALL mutations MUST pass through upsert_attendance_record / delete_attendance_record RPCs.
drop policy if exists "attendance_select_authorized" on public.attendance_records;
create policy "attendance_select_authorized" on public.attendance_records
  for select to authenticated
  using (public.is_active_user() and public.teacher_can_access_student(student_id));

drop policy if exists "attendance_insert_authorized" on public.attendance_records;
drop policy if exists "attendance_update_authorized" on public.attendance_records;
drop policy if exists "attendance_delete_authorized" on public.attendance_records;

-- AUDIT LOGS: SELECT ONLY! Written exclusively by server-side SECURITY DEFINER RPCs/triggers.
drop policy if exists "audit_logs_admin_select" on public.audit_logs;
create policy "audit_logs_admin_select" on public.audit_logs
  for select to authenticated
  using (public.is_admin() or (actor_id = auth.uid() and public.is_active_user()));

drop policy if exists "audit_logs_insert_own" on public.audit_logs;

-- ----------------------------------------------------------------------------
-- 7. EXPLICIT LEAST-PRIVILEGE GRANTS & REVOKE ANONYMOUS ACCESS
-- ----------------------------------------------------------------------------

-- Revoke schema, table, sequence, and function privileges from public and anon
revoke all on schema public from public, anon;
revoke all on all tables in schema public from public, anon, authenticated;
revoke all on all sequences in schema public from public, anon, authenticated;
revoke all on all functions in schema public from public, anon, authenticated;

-- Ensure future objects never inherit open permissions for public or anon
alter default privileges in schema public revoke all on tables from public, anon;
alter default privileges in schema public revoke all on sequences from public, anon;
alter default privileges in schema public revoke all on functions from public, anon;

-- Allow only authenticated users to resolve objects in schema public
grant usage on schema public to authenticated;

-- Explicit table grants (least privilege)
grant select on public.profiles to authenticated;
grant update (full_name, role, is_active) on public.profiles to authenticated;

grant select, insert, update, delete on public.rooms to authenticated;
grant select, insert, update, delete on public.students to authenticated;
grant select, insert, update, delete on public.teacher_assignments to authenticated;
grant select, insert, update, delete on public.session_dates to authenticated;

-- attendance_records & audit_logs: READ-ONLY for direct API calls!
-- Writes happen exclusively through audited SECURITY DEFINER RPCs and triggers.
grant select on public.attendance_records to authenticated;
grant select on public.audit_logs to authenticated;
grant select on public.admin_attendance_overview to authenticated;

-- Explicit function execute grants (trigger functions remain uncallable directly)
grant execute on function public.is_active_user() to authenticated;
grant execute on function public.is_admin() to authenticated;
grant execute on function public.teacher_can_access_student(uuid) to authenticated;
grant execute on function public.upsert_attendance_record(uuid, date, integer, integer, text, integer, text, text, timestamptz) to authenticated;
grant execute on function public.delete_attendance_record(uuid, date, integer, integer, timestamptz, text) to authenticated;
grant execute on function public.get_admin_daily_overview(date, integer, integer) to authenticated;

-- ============================================================================
-- FIRST ADMIN BOOTSTRAP (Run manually AFTER registering your Admin account)
-- Replace with your real email address:
--
--   update public.profiles
--   set role = 'admin', is_active = true
--   where lower(email) = lower('your-admin-email@example.com');
--
-- VERIFICATION QUERIES (Optional — run to confirm security configuration):
--   -- 1. Confirm anon has zero access to attendance_records:
--   select has_table_privilege('anon', 'public.attendance_records', 'SELECT'); -- false
--   -- 2. Confirm authenticated cannot directly INSERT into attendance_records:
--   select has_table_privilege('authenticated', 'public.attendance_records', 'INSERT'); -- false
--   -- 3. Confirm authenticated cannot directly INSERT into audit_logs:
--   select has_table_privilege('authenticated', 'public.audit_logs', 'INSERT'); -- false
--   -- 4. Confirm RLS is enabled on every public table:
--   select tablename, rowsecurity from pg_tables where schemaname = 'public';
-- ============================================================================
