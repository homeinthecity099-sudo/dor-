-- ============================================================================
-- Study Prep Attendance v4.0 — Incremental, Idempotent, Non-Destructive Upgrade
-- ============================================================================
--
-- IMPORTANT — MANUAL DEPLOYMENT INSTRUCTIONS:
--   1. Prerequisite: Ensure supabase_setup.sql and supabase_upgrade_v2.sql
--      have already been applied in your Supabase project.
--   2. Back up your Supabase database before running migrations (Dashboard ->
--      Database -> Backups, or pg_dump).
--   3. Open Supabase Dashboard -> SQL Editor -> New Query.
--   4. Paste this entire file and click Run.
--   5. This script is strictly additive and idempotent: it does NOT drop tables,
--      does NOT delete/reset existing users, students, attendance, departures,
--      or disruption history, and preserves compatibility with installed v2/v3
--      Android clients.
--   6. Verify tables and RLS policies in Table Editor -> Authentication/Policies.
--   7. Do NOT expose service_role keys in the Android app.
--
-- NOTE ON PARENT PHONE PRIVACY:
--   Parent and emergency phone columns are stored on public.students for
--   authorized in-app contact views only (Admin-editable; authenticated dial).
--   They are never included in audit_logs, admin_notifications, or general
--   attendance/departure/behavior views.
-- ============================================================================

begin;

-- ----------------------------------------------------------------------------
-- 1. PARENT / EMERGENCY CONTACT COLUMNS ON public.students
-- ----------------------------------------------------------------------------

alter table public.students
  add column if not exists father_name text not null default '',
  add column if not exists father_phone text not null default '',
  add column if not exists mother_name text not null default '',
  add column if not exists mother_phone text not null default '',
  add column if not exists emergency_contact_name text not null default '',
  add column if not exists emergency_contact_phone text not null default '',
  add column if not exists emergency_contact_relation text not null default '';

-- ----------------------------------------------------------------------------
-- 2. ENABLE/DISABLE FLAG ON public.departure_schedules (Mon-Sun AM/PM)
-- ----------------------------------------------------------------------------

alter table public.departure_schedules
  add column if not exists is_enabled boolean not null default true;

-- Backward-compatible 4-arg RPC (keeps existing 3-arg v2 RPC working via default)
create or replace function public.upsert_departure_schedule(
  p_day_of_week integer,
  p_session text,
  p_scheduled_time text,
  p_is_enabled boolean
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

  if v_existing.id is not null
     and v_existing.scheduled_time = v_new_time
     and v_existing.is_enabled = coalesce(p_is_enabled, true) then
    return v_existing;
  end if;

  insert into public.departure_schedules (
    day_of_week, session, scheduled_time, is_enabled, updated_by, updated_by_name, updated_at
  )
  values (
    p_day_of_week, p_session, v_new_time, coalesce(p_is_enabled, true), v_actor_id, v_actor_name, v_now
  )
  on conflict (day_of_week, session)
  do update set
    scheduled_time = excluded.scheduled_time,
    is_enabled = excluded.is_enabled,
    updated_by = excluded.updated_by,
    updated_by_name = excluded.updated_by_name,
    updated_at = v_now
  returning * into v_result;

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
    coalesce(v_existing.scheduled_time, ''),
    v_new_time || case when coalesce(p_is_enabled, true) then '' else ' (disabled)' end,
    'Day ' || p_day_of_week::text || ' ' || p_session || ' schedule updated (historical records preserved)',
    'SCHEDULE',
    'day=' || p_day_of_week::text || ', session=' || p_session || ', time=' || v_new_time || ', enabled=' || coalesce(p_is_enabled, true)::text,
    false
  );

  return v_result;
end;
$$;

-- ----------------------------------------------------------------------------
-- 3. ENRICHED AUDIT LOG COLUMNS (device_time, correction_reason)
-- ----------------------------------------------------------------------------

alter table public.audit_logs
  add column if not exists device_time timestamptz,
  add column if not exists correction_reason text not null default '';

-- ----------------------------------------------------------------------------
-- 4. BEHAVIOR CATEGORIES (Дафтари рафтор — 6 negative + 6 positive seeded)
-- ----------------------------------------------------------------------------

create table if not exists public.behavior_categories (
  id text primary key,
  code text not null,
  name_en text not null default '',
  name_tj text not null default '',
  classification text not null check (classification in ('NEGATIVE', 'POSITIVE')),
  is_enabled boolean not null default true,
  sort_order integer not null default 0,
  updated_at timestamptz not null default now()
);

drop trigger if exists trg_behavior_categories_updated_at on public.behavior_categories;
create trigger trg_behavior_categories_updated_at
  before update on public.behavior_categories
  for each row execute function public.touch_updated_at();

insert into public.behavior_categories (id, code, name_en, name_tj, classification, is_enabled, sort_order)
values
  ('neg_disrespect',  'DISRESPECT',           'Disrespect to staff or peers',       'Беэҳтиромӣ нисбат ба мураббӣ ё ҳамсинфон',             'NEGATIVE', true, 1),
  ('neg_fighting',    'FIGHTING',             'Fighting / Aggression',              'Ҷанҷол / Зӯроварӣ',                                    'NEGATIVE', true, 2),
  ('neg_property',    'PROPERTY_DAMAGE',      'Property damage',                    'Зарар расондан ба амволи хобгоҳ',                      'NEGATIVE', true, 3),
  ('neg_cleanliness', 'ROOM_DISORDER',        'Unclean room / Disorder',            'Бетартибӣ ва риоя накардани тозагии ҳуҷра',            'NEGATIVE', true, 4),
  ('neg_phone_rule',  'PHONE_VIOLATION',      'Unauthorized phone / device use',    'Истифодаи беиҷозати телефон дар вақти номувофиқ',      'NEGATIVE', true, 5),
  ('neg_dorm_rules',  'RULE_VIOLATION',       'Dormitory rule violation',           'Вайрон кардани қоидаҳои дохилии хобгоҳ',               'NEGATIVE', true, 6),
  ('pos_helpful',     'HELPFULNESS',          'Helping peers or staff',             'Кӯмак ба ҳамсинфон ё мураббиён',                       'POSITIVE', true, 1),
  ('pos_cleanliness', 'EXEMPLARY_CLEANLINESS','Exemplary room cleanliness',         'Тозагии намунавии ҳуҷра',                              'POSITIVE', true, 2),
  ('pos_study_focus', 'STUDY_DEDICATION',     'Focused study preparation',          'Масъулиятшиносӣ дар дарстайёркунӣ',                    'POSITIVE', true, 3),
  ('pos_leadership',  'LEADERSHIP',           'Positive leadership / Responsibility','Пешсафии мусбат ва масъулият',                         'POSITIVE', true, 4),
  ('pos_respect',     'POLITENESS',           'Exemplary politeness & respect',     'Одоб ва эҳтироми намунавӣ',                            'POSITIVE', true, 5),
  ('pos_activity',    'DORM_INITIATIVE',      'Active dormitory contribution',      'Иштироки фаъолона дар корҳои хобгоҳ',                  'POSITIVE', true, 6)
on conflict (id) do nothing;

-- ----------------------------------------------------------------------------
-- 5. BEHAVIOR RECORDS (Immutable for teachers; Admin correction/void w/ audit)
-- ----------------------------------------------------------------------------

create table if not exists public.behavior_records (
  id uuid primary key default gen_random_uuid(),
  client_record_id text not null unique,
  student_id uuid not null references public.students(id) on delete restrict,
  category_id text not null references public.behavior_categories(id) on delete restrict,
  category_label text not null,
  classification text not null check (classification in ('NEGATIVE', 'POSITIVE')),
  date date not null,
  incident_time text not null default '00:00' check (incident_time ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
  notes text not null default '',
  recorded_by uuid references public.profiles(id) on delete set null,
  recorded_by_name text not null default '',
  recorded_at_local timestamptz not null default now(),
  server_synced_at timestamptz not null default now(),
  is_finalized boolean not null default true,
  is_voided boolean not null default false,
  void_reason text not null default '',
  correction_notes text not null default '',
  corrected_by uuid references public.profiles(id) on delete set null,
  corrected_by_name text not null default '',
  corrected_at timestamptz,
  updated_at timestamptz not null default now()
);

create index if not exists idx_behavior_records_student on public.behavior_records(student_id);
create index if not exists idx_behavior_records_date on public.behavior_records(date desc);
create index if not exists idx_behavior_records_class on public.behavior_records(classification);

drop trigger if exists trg_behavior_records_updated_at on public.behavior_records;
create trigger trg_behavior_records_updated_at
  before update on public.behavior_records
  for each row execute function public.touch_updated_at();

create or replace function public.prevent_behavior_record_delete()
returns trigger
language plpgsql
as $$
begin
  raise exception 'Behavior records are immutable and cannot be deleted. Use admin_amend_behavior to void with reason.' using errcode = '42501';
end;
$$;

drop trigger if exists trg_behavior_records_no_delete on public.behavior_records;
create trigger trg_behavior_records_no_delete
  before delete on public.behavior_records
  for each row execute function public.prevent_behavior_record_delete();

-- RPC: Idempotent teacher/admin creation of behavior record
create or replace function public.record_behavior(
  p_client_record_id text,
  p_student_id uuid,
  p_category_id text,
  p_category_label text,
  p_classification text,
  p_date date,
  p_incident_time text,
  p_notes text,
  p_recorded_at_local timestamptz default now()
)
returns public.behavior_records
language plpgsql
security definer
set search_path = public
as $$
declare
  v_actor_id uuid;
  v_actor_name text;
  v_existing public.behavior_records;
  v_student_name text;
  v_result public.behavior_records;
  v_class text := upper(btrim(coalesce(p_classification, 'NEGATIVE')));
  v_time text := btrim(coalesce(p_incident_time, '00:00'));
  v_label text := btrim(coalesce(p_category_label, ''));
begin
  select actor_id, actor_name into v_actor_id, v_actor_name from public.require_active_actor();

  if not public.is_admin() and not public.teacher_can_access_student(p_student_id) then
    raise exception 'Not authorized to record behavior for this student.' using errcode = '42501';
  end if;
  if coalesce(btrim(p_client_record_id), '') = '' then
    raise exception 'client_record_id is required.' using errcode = '22023';
  end if;
  if v_class not in ('NEGATIVE', 'POSITIVE') then
    raise exception 'Invalid classification: %', v_class using errcode = '22023';
  end if;
  if v_time !~ '^([01][0-9]|2[0-3]):[0-5][0-9]$' then
    v_time := '00:00';
  end if;

  select full_name into v_student_name from public.students where id = p_student_id;
  if v_student_name is null then
    raise exception 'Student not found: %', p_student_id using errcode = 'P0002';
  end if;

  select * into v_existing
  from public.behavior_records
  where client_record_id = p_client_record_id
  for update;

  if v_existing.id is not null then
    if v_existing.student_id <> p_student_id or v_existing.date <> p_date then
      raise exception 'Conflict: client_record_id already belongs to another student/date.' using errcode = '23505';
    end if;
    return v_existing;
  end if;

  insert into public.behavior_records (
    client_record_id, student_id, category_id, category_label, classification,
    date, incident_time, notes, recorded_by, recorded_by_name,
    recorded_at_local, server_synced_at, is_finalized
  ) values (
    p_client_record_id, p_student_id, p_category_id, v_label, v_class,
    p_date, v_time, coalesce(p_notes, ''), v_actor_id, v_actor_name,
    coalesce(p_recorded_at_local, now()), now(), true
  )
  returning * into v_result;

  insert into public.audit_logs (
    date, student_id, student_name, actor_id, actor_name, action,
    previous_status, new_status, detail, record_type, recorded_values,
    synced_from_offline, device_time
  ) values (
    p_date, p_student_id, v_student_name, v_actor_id, v_actor_name, 'BEHAVIOR_RECORDED',
    '', v_class, v_label || case when coalesce(p_notes, '') <> '' then ' — ' || p_notes else '' end,
    'BEHAVIOR', 'category=' || p_category_id || ', time=' || v_time,
    true, p_recorded_at_local
  );

  return v_result;
end;
$$;

-- RPC: Admin-only void / correction note preserving original values & audit trail
create or replace function public.admin_amend_behavior(
  p_client_record_id text,
  p_is_voided boolean,
  p_void_reason text,
  p_correction_notes text
)
returns public.behavior_records
language plpgsql
security definer
set search_path = public
as $$
declare
  v_actor_id uuid;
  v_actor_name text;
  v_existing public.behavior_records;
  v_student_name text;
  v_result public.behavior_records;
  v_void_reason text := btrim(coalesce(p_void_reason, ''));
  v_corr_notes text := btrim(coalesce(p_correction_notes, ''));
begin
  select actor_id, actor_name into v_actor_id, v_actor_name from public.require_active_actor();

  if not public.is_admin() then
    raise exception 'Only an active Admin can void or amend behavior records.' using errcode = '42501';
  end if;

  select * into v_existing
  from public.behavior_records
  where client_record_id = p_client_record_id
  for update;

  if v_existing.id is null then
    raise exception 'Behavior record not found: %', p_client_record_id using errcode = 'P0002';
  end if;

  if coalesce(p_is_voided, false) and v_void_reason = '' then
    raise exception 'Void reason is required.' using errcode = '22023';
  end if;

  update public.behavior_records
  set is_voided = coalesce(p_is_voided, is_voided),
      void_reason = case when coalesce(p_is_voided, false) then v_void_reason else void_reason end,
      correction_notes = case when v_corr_notes <> '' then v_corr_notes else correction_notes end,
      corrected_by = v_actor_id,
      corrected_by_name = v_actor_name,
      corrected_at = now()
  where id = v_existing.id
  returning * into v_result;

  select full_name into v_student_name from public.students where id = v_existing.student_id;

  insert into public.audit_logs (
    date, student_id, student_name, actor_id, actor_name, action,
    previous_status, new_status, detail, record_type, recorded_values,
    synced_from_offline, correction_reason
  ) values (
    v_existing.date, v_existing.student_id, coalesce(v_student_name, ''),
    v_actor_id, v_actor_name,
    case when coalesce(p_is_voided, false) then 'BEHAVIOR_VOIDED' else 'BEHAVIOR_CORRECTED' end,
    case when v_existing.is_voided then 'VOIDED' else 'ACTIVE' end,
    case when v_result.is_voided then 'VOIDED' else 'ACTIVE' end,
    'Original preserved: ' || v_existing.category_label,
    'BEHAVIOR',
    'orig_category=' || v_existing.category_label || ', orig_notes=' || v_existing.notes,
    false,
    coalesce(nullif(v_void_reason, ''), v_corr_notes)
  );

  return v_result;
end;
$$;

-- ----------------------------------------------------------------------------
-- 6. LEAVE RECORDS (Рухсатии хонандагон)
-- ----------------------------------------------------------------------------

create table if not exists public.leave_records (
  id uuid primary key default gen_random_uuid(),
  client_record_id text not null unique,
  student_id uuid not null references public.students(id) on delete restrict,
  start_date date not null,
  expected_return_date date not null,
  actual_return_date date,
  reason text not null default '',
  recorded_by uuid references public.profiles(id) on delete set null,
  recorded_by_name text not null default '',
  recorded_at_local timestamptz not null default now(),
  server_synced_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  constraint chk_leave_dates check (expected_return_date >= start_date)
);

create index if not exists idx_leave_records_student on public.leave_records(student_id);
create index if not exists idx_leave_records_dates on public.leave_records(start_date desc, expected_return_date desc);

drop trigger if exists trg_leave_records_updated_at on public.leave_records;
create trigger trg_leave_records_updated_at
  before update on public.leave_records
  for each row execute function public.touch_updated_at();

-- ----------------------------------------------------------------------------
-- 7. ALERT RULES & ADMIN NOTIFICATIONS (Огоҳиҳо — NO parent phone numbers!)
-- ----------------------------------------------------------------------------

create table if not exists public.alert_rules (
  id text primary key,
  category text not null check (category in (
    'LATE_DEPARTURE_COUNT',
    'LATE_DEPARTURE_MINUTES',
    'DISRUPTION_COUNT',
    'ABSENCE_COUNT',
    'NEGATIVE_BEHAVIOR_COUNT'
  )),
  title text not null,
  threshold integer not null check (threshold >= 1),
  period text not null check (period in ('DAILY', 'WEEKLY', 'MONTHLY')),
  is_enabled boolean not null default true,
  updated_at timestamptz not null default now()
);

drop trigger if exists trg_alert_rules_updated_at on public.alert_rules;
create trigger trg_alert_rules_updated_at
  before update on public.alert_rules
  for each row execute function public.touch_updated_at();

insert into public.alert_rules (id, category, title, threshold, period, is_enabled)
values
  ('rule_late_count_weekly',  'LATE_DEPARTURE_COUNT',    'Late Departures (Weekly Count)',       3,  'WEEKLY', true),
  ('rule_late_min_weekly',    'LATE_DEPARTURE_MINUTES',  'Total Late Minutes (Weekly)',          30, 'WEEKLY', true),
  ('rule_disruption_weekly',  'DISRUPTION_COUNT',        'Study Disruptions X (Weekly)',         5,  'WEEKLY', true),
  ('rule_absence_weekly',     'ABSENCE_COUNT',           'Unexcused Absences (Weekly)',          3,  'WEEKLY', true),
  ('rule_neg_behavior_weekly','NEGATIVE_BEHAVIOR_COUNT', 'Negative Behavior Incidents (Weekly)', 3,  'WEEKLY', true)
on conflict (id) do nothing;

create table if not exists public.admin_notifications (
  id uuid primary key default gen_random_uuid(),
  dedupe_key text not null unique,
  rule_id text not null references public.alert_rules(id) on delete cascade,
  student_id uuid references public.students(id) on delete set null,
  student_name text not null default '',
  grade_class text not null default '',
  room text not null default '',
  category text not null,
  incident_count integer not null default 0,
  period_key text not null default '',
  message text not null,
  is_read boolean not null default false,
  created_at timestamptz not null default now()
);

create index if not exists idx_admin_notifications_created on public.admin_notifications(created_at desc);
create index if not exists idx_admin_notifications_read on public.admin_notifications(is_read);

-- Server-side idempotent alert evaluator (generates Tajik messages, zero phone data)
create or replace function public.evaluate_dorm_alerts(p_anchor_date date default current_date)
returns integer
language plpgsql
security definer
set search_path = public
as $$
declare
  v_rule public.alert_rules;
  v_start date;
  v_end date;
  v_period_key text;
  v_inserted integer := 0;
  v_rec record;
  v_msg text;
  v_dedupe text;
begin
  if not public.is_active_user() then
    raise exception 'Active account required.' using errcode = '42501';
  end if;

  for v_rule in select * from public.alert_rules where is_enabled = true loop
    if v_rule.period = 'DAILY' then
      v_start := p_anchor_date;
      v_end := p_anchor_date;
      v_period_key := to_char(p_anchor_date, 'YYYY-MM-DD');
    elsif v_rule.period = 'MONTHLY' then
      v_start := date_trunc('month', p_anchor_date)::date;
      v_end := (date_trunc('month', p_anchor_date) + interval '1 month - 1 day')::date;
      v_period_key := to_char(p_anchor_date, 'YYYY-MM');
    else
      v_start := date_trunc('week', p_anchor_date)::date;
      v_end := (date_trunc('week', p_anchor_date) + interval '6 days')::date;
      v_period_key := to_char(v_start, 'YYYY-MM-DD') || '_' || to_char(v_end, 'YYYY-MM-DD');
    end if;

    for v_rec in
      select s.id as student_id, s.full_name, s.grade_class, s.room,
        case v_rule.category
          when 'LATE_DEPARTURE_COUNT' then (
            select count(*)::integer from public.departure_records d
            where d.student_id = s.id and d.date between v_start and v_end and d.late_minutes > 0
          )
          when 'LATE_DEPARTURE_MINUTES' then (
            select coalesce(sum(d.late_minutes), 0)::integer from public.departure_records d
            where d.student_id = s.id and d.date between v_start and v_end and d.late_minutes > 0
          )
          when 'DISRUPTION_COUNT' then (
            select count(*)::integer from public.disruption_records x
            where x.student_id = s.id and x.date between v_start and v_end
          )
          when 'ABSENCE_COUNT' then (
            select count(*)::integer from public.attendance_records a
            where a.student_id = s.id and a.date between v_start and v_end and a.status = 'A'
          )
          when 'NEGATIVE_BEHAVIOR_COUNT' then (
            select count(*)::integer from public.behavior_records b
            where b.student_id = s.id and b.date between v_start and v_end
              and b.classification = 'NEGATIVE' and b.is_voided = false
          )
          else 0
        end as metric_count
      from public.students s
      where s.is_archived = false
    loop
      if v_rec.metric_count >= v_rule.threshold then
        v_dedupe := v_rule.id || '|' || v_rec.student_id::text || '|' || v_period_key;
        v_msg := v_rec.full_name || ' — ' || v_rule.title || ': ' || v_rec.metric_count::text
          || ' (ҳад: ' || v_rule.threshold::text || ') [' || v_period_key || ']';
        insert into public.admin_notifications (
          dedupe_key, rule_id, student_id, student_name, grade_class, room,
          category, incident_count, period_key, message, is_read
        ) values (
          v_dedupe, v_rule.id, v_rec.student_id, v_rec.full_name, v_rec.grade_class, v_rec.room,
          v_rule.category, v_rec.metric_count, v_period_key, v_msg, false
        )
        on conflict (dedupe_key) do nothing;
        if found then
          v_inserted := v_inserted + 1;
        end if;
      end if;
    end loop;
  end loop;

  return v_inserted;
end;
$$;

-- ----------------------------------------------------------------------------
-- 8. ROW LEVEL SECURITY (RLS) & LEAST-PRIVILEGE GRANTS
-- ----------------------------------------------------------------------------

alter table public.behavior_categories enable row level security;
alter table public.behavior_records enable row level security;
alter table public.leave_records enable row level security;
alter table public.alert_rules enable row level security;
alter table public.admin_notifications enable row level security;

-- Behavior categories: active users read, only active Admins write
drop policy if exists behavior_categories_select on public.behavior_categories;
create policy behavior_categories_select on public.behavior_categories
  for select to authenticated using (public.is_active_user());

drop policy if exists behavior_categories_admin_write on public.behavior_categories;
create policy behavior_categories_admin_write on public.behavior_categories
  for all to authenticated using (public.is_admin()) with check (public.is_admin());

-- Behavior records: scoped SELECT; writes go exclusively through RPCs
drop policy if exists behavior_records_select on public.behavior_records;
create policy behavior_records_select on public.behavior_records
  for select to authenticated
  using (public.is_admin() or (public.is_active_user() and public.teacher_can_access_student(student_id)));

-- Leave records: scoped SELECT/INSERT/UPDATE for active users
drop policy if exists leave_records_select on public.leave_records;
create policy leave_records_select on public.leave_records
  for select to authenticated
  using (public.is_admin() or (public.is_active_user() and public.teacher_can_access_student(student_id)));

drop policy if exists leave_records_insert on public.leave_records;
create policy leave_records_insert on public.leave_records
  for insert to authenticated
  with check (public.is_admin() or (public.is_active_user() and public.teacher_can_access_student(student_id)));

drop policy if exists leave_records_update on public.leave_records;
create policy leave_records_update on public.leave_records
  for update to authenticated
  using (public.is_admin() or (public.is_active_user() and public.teacher_can_access_student(student_id)))
  with check (public.is_admin() or (public.is_active_user() and public.teacher_can_access_student(student_id)));

-- Alert rules: active users read, only active Admins write
drop policy if exists alert_rules_select on public.alert_rules;
create policy alert_rules_select on public.alert_rules
  for select to authenticated using (public.is_active_user());

drop policy if exists alert_rules_admin_write on public.alert_rules;
create policy alert_rules_admin_write on public.alert_rules
  for all to authenticated using (public.is_admin()) with check (public.is_admin());

-- Admin notifications: only active Admins read/update/insert
drop policy if exists admin_notifications_admin_all on public.admin_notifications;
create policy admin_notifications_admin_all on public.admin_notifications
  for all to authenticated using (public.is_admin()) with check (public.is_admin());

-- Revoke all anon access explicitly
revoke all on public.behavior_categories from anon;
revoke all on public.behavior_records from anon;
revoke all on public.leave_records from anon;
revoke all on public.alert_rules from anon;
revoke all on public.admin_notifications from anon;

-- Least-privilege table grants for authenticated users
grant select, insert, update on public.behavior_categories to authenticated;
grant select on public.behavior_records to authenticated;
grant select, insert, update on public.leave_records to authenticated;
grant select, insert, update on public.alert_rules to authenticated;
grant select, insert, update on public.admin_notifications to authenticated;

-- RPC execution grants (authenticated only)
revoke all on function public.upsert_departure_schedule(integer, text, text, boolean) from public, anon;
grant execute on function public.upsert_departure_schedule(integer, text, text, boolean) to authenticated;

revoke all on function public.record_behavior(text, uuid, text, text, text, date, text, text, timestamptz) from public, anon;
grant execute on function public.record_behavior(text, uuid, text, text, text, date, text, text, timestamptz) to authenticated;

revoke all on function public.admin_amend_behavior(text, boolean, text, text) from public, anon;
grant execute on function public.admin_amend_behavior(text, boolean, text, text) to authenticated;

revoke all on function public.evaluate_dorm_alerts(date) from public, anon;
grant execute on function public.evaluate_dorm_alerts(date) to authenticated;

commit;
