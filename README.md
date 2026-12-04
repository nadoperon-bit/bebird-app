# Bebird App — foto do ouvido, interpretação automática

App Android + backend na Vercel para o **Bebird R3** (Smart visual ear-clean Rod, New Version, branco).

**A ideia, em uma frase:** você tira a foto do ouvido com o Bebird, e a interpretação aparece automaticamente, **de graça, sem cartão** — o backend usa modelos de visão gratuitos, nesta ordem: **Groq** (primário) → **OpenRouter `:free`** (fallback) → **Gemini** (último fallback, porque o Leonardo já usa o Gemini em outro projeto).

> ⚠️ **Isto não é um diagnóstico médico.** O app descreve o que se vê na
> imagem (cera, canal, vermelhidão, etc.) em linguagem simples. Se algo
> parecer fora do normal, mostre a foto a um médico.

## Como funciona (v1)

```
Foto do ouvido
   ↓  (1) app oficial Bebird → foto salva na galeria
   ↓  (2) este app: Share / escolher da galeria  ← MODO GARANTIDO
   ↓  (3) ou viewer ao vivo experimental         ← MODO EXPERIMENTAL
   ↓
Backend na Vercel (/api/interpret)
   ├─ chama um modelo de visão gratuito: Groq → OpenRouter :free → Gemini
   │   (para no primeiro que responder; o JSON diz qual foi usado)
   └─ salva no Supabase (opcional — funciona sem ele)
   ↓
App mostra a interpretação na hora
```

### Modo garantido — galeria / Share (sempre funciona)

1. Ligue o Bebird, conecte o celular na rede dele (`bebird-XXXX`) e abra o **app oficial Bebird**.
2. Tire a foto do ouvido no app oficial (ela vai para a galeria).
3. Neste app, toque em **Enviar foto para interpretar**, escolha a foto — com o envio automático ligado, a interpretação já começa sozinha.
4. Ou, direto da galeria: **Compartilhar → Bebird App**.

### Modo experimental — viewer ao vivo (pode não funcionar no R3)

O app tenta falar direto com o Bebird por Wi-Fi, sem o app oficial.

- **Protocolo Bebird (tentativa principal):** documentado em
  [`aaronsb/bebird-viewer`](https://github.com/aaronsb/bebird-viewer) (testado
  com o modelo **ES**, firmware 4.0.24.997). Câmera em `192.168.5.1`, vídeo
  UDP na porta `58080` (START `20 36`, STOP `20 37`), comandos na `58090`,
  keepalive com consulta de bateria (`66 3A`) 1× por segundo. SSID
  `bebird-ES-XXXXXX`.
- **Protocolo UseeEar (alternativa):** [`rom1504/ear_camera_reverse_engineer`](https://github.com/rom1504/ear_camera_reverse_engineer)
  (MIT, testado com câmera `UseeEar-*`). Câmera em `192.168.1.1`, JPEG
  fragmentado por UDP, controle nas portas `10005`/`10006`.

**O R3 nunca foi testado com nenhum dos dois.** O SSID do R3 é
`bebird-XXXX`, diferente de `UseeEar-*`, e o modelo testado do outro
repositório é o ES, não o R3. Por isso o viewer é **experimental**: se ele
não mostrar imagem em ~10 segundos, use o modo galeria — ele sempre funciona.

#### Teste de 10 minutos no R3

1. Ligue o Bebird e veja o nome exato da rede Wi-Fi que ele anuncia no celular.
2. Conecte o celular nessa rede (`bebird-XXXX`).
3. Neste app, abra **Ao vivo (experimental)**, deixe o protocolo em
   **Bebird** e o IP em `192.168.5.1`, toque em **Conectar**.
4. Se a imagem aparecer, toque em **Capturar frame** — o frame vai para interpretação.
5. Se não aparecer, troque o protocolo para **UseeEar** e o IP para
   `192.168.1.1` e tente de novo.
6. Se nenhum dos dois funcionar, o R3 usa outro protocolo — use o modo
   galeria e anote o SSID exato para investigarmos depois.

## Instalar o APK

- **Pelo GitHub Actions:** a cada push na `main`, o workflow
  `.github/workflows/android.yml` compila o APK (`assembleDebug`) e publica
  como artefato. Baixe em **Actions → último run → Artifacts → app-debug**.
- **No PC, com Android Studio:** abra a pasta `android/`, sincronize o
  Gradle e rode no celular (`Run`). Requer JDK 17 e Android SDK plataforma 35.
- **No celular:** instale o APK e permita "instalar apps desconhecidos" se o Android pedir.

### Correção do build (04/12/2026)

Os 6 primeiros runs do Actions falharam no passo "Set up Android SDK":
a ação `android-actions/setup-android@v3` está desatualizada/quebrada e
morre em ~12s, antes do Gradle rodar. O workflow atual
(`.github/workflows/android.yml`) não usa mais essa ação: ele baixa o
`commandlinetools` do Google e instala o SDK com `sdkmanager`
(`platform-tools`, `platforms;android-35`, `build-tools;35.0.0`).

De quebra, o `compileSdk`/`targetSdk` baixou de **36 para 35**: o AGP
8.5.2 não suporta o SDK 36 (ele pede AGP 8.6+), e o código não usa nada
da API 36. Também foi criado o `android/app/proguard-rules.pro`
(referenciado no build release, mas o arquivo não existia).

> ⚠️ O arquivo `.github/workflows/android.yml` **não pode ser enviado
> pela API do GitHub** (a integração não tem permissão de workflow). Para
> atualizar o workflow, edite o arquivo direto no site do GitHub
> (ou cole o conteúdo novo por cima do antigo) — o push dispara o build
> sozinho.

## Configurar o backend na Vercel

O backend é uma serverless function em `api/interpret.ts`. Ele interpreta
**de graça, sem cartão** — mas precisa de pelo menos UMA chave gratuita.
Sem nenhuma chave, o endpoint responde `503` (esperado, não é erro de deploy).

### 1. As chaves gratuitas (basta uma — o backend tenta nesta ordem)

> ⚠️ **Os tokens do Muse NÃO servem aqui.** Os 1 bilhão de tokens do Muse
> são créditos de uso do app Muse. A interpretação usa APIs gratuitas de
> terceiros, cada uma com sua própria chave gratuita, sem cartão.

**1º — Groq (primário, recomendado)**
- Modelo: `qwen/qwen3.8-27b` (visão; único modelo de visão no free tier da Groq).
- Limites relatados (verificados set/2026): 30 req/min, 1.000 req/dia,
  8K tokens/min, 200K tokens/dia, até 3 imagens por request.
- Crie a chave em: https://console.groq.com/keys (só conta Google/GitHub, sem cartão).
- Na Vercel, projeto `bebird-app` → **Settings → Environment Variables**:
  `GROQ_API_KEY` = a chave (Production, Preview e Development).

**2º — OpenRouter `:free` (fallback automático)**
- Modelos: `google/gemma-4-31b-it:free` e depois
  `nvidia/nemotron-3.5-super-vl:free` (os dois aceitam imagem).
- Limites: 20 req/min, **50 req/dia** sem comprar créditos (sobe para
  1.000/dia se você comprar 10 créditos uma vez — **não é obrigatório**).
  A lista de modelos `:free` muda com frequência; se um sumir, o backend
  tenta o próximo.
- Crie a chave em: https://openrouter.ai/keys (sem cartão).
- Na Vercel: `OPENROUTER_API_KEY` = a chave.

**3º — Gemini (último fallback)**
- Modelos: `gemini-2.5-flash` → `gemini-3-flash` → `gemini-3.5-flash-lite`.
- Chave gratuita no Google AI Studio: https://aistudio.google.com/apikey
  (sem cartão; o limite por dia varia por projeto — confira no AI Studio).
- O Leonardo **já usa o Gemini em outro projeto** — por isso ele é só o
  último fallback aqui, para não gastar a cota dele.
- Na Vercel: `GEMINI_API_KEY` = a chave.

Depois de criar a(s) chave(s), faça um **Redeploy**
(Deployments → ⋯ → Redeploy).

> Aviso de privacidade: no free tier, os provedores podem usar as imagens
> enviadas para melhorar os modelos deles (é o "preço" do gratuito).
> Não envie fotos que você não queira compartilhar com o provedor.

### 2. Testar o endpoint

```bash
# Sem chave configurada, a resposta esperada é 503 (não 404):
curl https://bebird-app.vercel.app/api/interpret
# {"ok":true,"groqConfigured":false,"openrouterConfigured":false,"geminiConfigured":false,...}

# Com chave, envie uma imagem (base64):
curl -X POST https://bebird-app.vercel.app/api/interpret \
  -H 'Content-Type: application/json' \
  -d '{"image":"data:image/jpeg;base64,/9j/4AAQ..."}'
# {"ok":true,"interpretation":"...","warnings":["..."],"provider":"groq","model":"qwen/qwen3.8-27b","fallbackUsed":false,"otoscopy":null}
```

O app Android também aceita `multipart/form-data` com o campo `image`.

### 3. URL do backend no app

No app, abra **Configurar backend** e cole a URL base do deploy
(ex.: `https://bebird-app.vercel.app` — este é o deploy atual). Ela fica salva no celular.

## Supabase (opcional)

O backend **funciona sem Supabase**: se as variáveis abaixo não existirem,
ele só não salva nada — não quebra.

Para guardar foto + interpretação:

1. Crie um projeto no Supabase.
2. Rode `supabase/schema.sql` no SQL Editor (cria a tabela `captures`).
3. (Opcional) crie um bucket Storage chamado `captures` (público ou privado).
4. Na Vercel, crie as variáveis:
   - `SUPABASE_URL` = URL do projeto
   - `SUPABASE_SERVICE_ROLE_KEY` = chave service_role (**nunca** a `anon` pública
     para escrita no servidor; e nunca commite nenhuma chave no repo)
5. Redeploy.

## Classificador de otoscopia (segunda opinião) — ainda não integrado

O Leonardo pediu para integrar modelos de otoscopia do GitHub (inclusive
um da Microsoft). Investigamos os dois principais — **nenhum é
integrável agora**, e a avaliação honesta está em
[`docs/otoscopy-models.md`](docs/otoscopy-models.md):

- **Microsoft** (`otoscope-img.data-bias-eval-and-activelabeling`,
  arXiv:2507.18842): o repositório indicado no paper está **inacessível
  (404)** em 2026-12-04 — sem código, pesos ou licença verificáveis.
- **Sumotosima** (`anas2908/Sumotosima`): só tem o **código de treino**
  (ResNet18, 500 imagens, 5 categorias). Não há pesos publicados, não
  há script de inferência, não há o código de resumo/laudo do paper, e
  **não há licença** (all rights reserved por padrão).

Para integrar de verdade seria preciso treinar do zero + validar com
fotos reais do Bebird — e um classificador treinado em 500 imagens
clínicas não é uma "segunda opinião" confiável para fotos de um
aparelho de consumidor. O ponto de integração já está pronto
(`api/otoscopy.ts`, campo `otoscopy` na resposta, hoje `null`): se um
projeto publicar pesos + inferência, é só plugar.

## Estrutura do repositório

```
bebird-app/
├── android/                  # app Kotlin (Jetpack Compose)
│   └── app/src/main/java/com/leonardo/bebird/
│       ├── MainActivity.kt   # telas: galeria/share + ao vivo + config
│       ├── BackendClient.kt  # envio da foto p/ /api/interpret
│       └── proto/
│           ├── BebirdClient.kt    # protocolo Bebird (ES, experimental)
│           └── UseeEarClient.kt   # protocolo UseeEar (rom1504, experimental)
├── api/
│   ├── interpret.ts          # backend Vercel: Groq → OpenRouter :free → Gemini + Supabase opcional
│   └── otoscopy.ts           # stub do classificador de otoscopia (ver docs/otoscopy-models.md)
├── docs/
│   └── otoscopy-models.md    # avaliação honesta dos modelos de otoscopia (Microsoft + Sumotosima)
├── supabase/
│   └── schema.sql            # tabela captures
├── .github/workflows/
│   └── android.yml           # build do APK a cada push
├── .env.example              # variáveis — copiar para .env, nunca commitar
└── README.md
```

## Privacidade e segurança

- Nenhuma chave é commitada no repo (`.env` está no `.gitignore`).
- As chaves gratuitas ficam **só na Vercel** (variáveis de ambiente) e nunca
  dentro do APK.
- As fotos do ouvido são enviadas ao backend só quando você toca em enviar
  (ou liga o envio automático). Nada é enviado sozinho em segundo plano.
- O viewer ao vivo fala direto com o Bebird na rede local — a imagem não
  passa por nenhum servidor até você capturar e enviar.

## Licenças e créditos

- Protocolo Bebird documentado por
  [`aaronsb/bebird-viewer`](https://github.com/aaronsb/bebird-viewer)
  (GPL-3.0-or-later). Este projeto **não copia** o código dele: o cliente
  aqui foi escrito do zero a partir da documentação pública do protocolo.
- Protocolo UseeEar de
  [`rom1504/ear_camera_reverse_engineer`](https://github.com/rom1504/ear_camera_reverse_engineer)
  (MIT). Idem: implementação própria a partir da documentação do protocolo.
- Use somente com o aparelho que você possui.
