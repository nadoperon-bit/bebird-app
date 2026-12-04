-- Bebird App — histórico de capturas (opcional)
-- Rode no SQL Editor do Supabase. O backend funciona sem esta tabela:
-- se SUPABASE_URL / SUPABASE_SERVICE_ROLE_KEY não estiverem configurados,
-- ele só não salva nada.

create table if not exists public.captures (
  id uuid primary key default gen_random_uuid(),
  created_at timestamptz not null default now(),
  image_path text,
  interpretation text not null
);

-- Leitura/escria só via service_role (o backend usa a chave service_role).
-- Não crie policy pública de escrita; o app Android nunca fala direto com o Supabase.
alter table public.captures enable row level security;
