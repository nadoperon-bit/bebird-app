# Supabase (opcional)

1. Crie um projeto em https://supabase.com/dashboard
2. No SQL Editor, rode o conteúdo de `schema.sql` (cria a tabela `captures`).
3. (Opcional) Em **Storage**, crie um bucket chamado `captures` para guardar
   as fotos. O backend v1 só salva a interpretação na tabela; o upload da
   imagem para o Storage é um próximo passo.
4. Na Vercel, configure as variáveis de ambiente:
   - `SUPABASE_URL` — URL do projeto (Settings → API)
   - `SUPABASE_SERVICE_ROLE_KEY` — chave `service_role` (Settings → API).
     Use a service_role, não a `anon`, porque o backend escreve no banco.
     Nunca commite nenhuma das chaves no repo.
5. Redeploy na Vercel.
