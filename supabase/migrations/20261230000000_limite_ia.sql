-- Daily AI quota: per user and for the whole project, so nobody can drain the OpenRouter credit.
create table public.ai_usage (
  user_id uuid not null references auth.users (id) on delete cascade,
  day date not null,
  requests integer not null default 0 check (requests >= 0),
  primary key (user_id, day)
);

-- Project total kept apart: deleting an account must not give its requests back.
create table public.ai_usage_total (
  day date primary key,
  requests integer not null default 0 check (requests >= 0)
);

alter table public.ai_usage enable row level security;
alter table public.ai_usage_total enable row level security;

-- Users may read their own counter; only the Edge Function (service_role) writes.
create policy "own ai usage: select" on public.ai_usage for select to authenticated using (user_id = (select auth.uid()));
revoke all on public.ai_usage, public.ai_usage_total from anon, authenticated;
grant select on public.ai_usage to authenticated;
grant select, insert, update, delete on public.ai_usage, public.ai_usage_total to service_role;

-- Atomically takes one request from both quotas. Returns 'ok', 'user_limit' or 'global_limit'.
create function public.consume_ai_quota(p_user uuid, p_user_limit integer, p_global_limit integer) returns text
language plpgsql security invoker set search_path = '' as $$
declare
  today date := (now() at time zone 'utc')::date;
begin
  -- One at a time: concurrent calls cannot slip past the limits.
  perform pg_advisory_xact_lock(hashtext('consume_ai_quota'));
  if coalesce((select requests from public.ai_usage where user_id = p_user and day = today), 0) >= p_user_limit then
    return 'user_limit';
  end if;
  if coalesce((select requests from public.ai_usage_total where day = today), 0) >= p_global_limit then
    return 'global_limit';
  end if;
  insert into public.ai_usage as u (user_id, day, requests) values (p_user, today, 1)
    on conflict (user_id, day) do update set requests = u.requests + 1;
  insert into public.ai_usage_total as t (day, requests) values (today, 1)
    on conflict (day) do update set requests = t.requests + 1;
  delete from public.ai_usage where day < today - 30;
  delete from public.ai_usage_total where day < today - 30;
  return 'ok';
end;
$$;
revoke all on function public.consume_ai_quota(uuid, integer, integer) from public, anon, authenticated;
grant execute on function public.consume_ai_quota(uuid, integer, integer) to service_role;
