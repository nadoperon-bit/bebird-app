/**
 * POST /api/interpret — interpreta uma foto do ouvido.
 *
 * PASSO 1 (PRIMÁRIO): classificador ResNet50 do fikbaba/otitis-ai
 * (Hugging Face Space, MIT) — ver api/otoscopy.ts. Ele roda ANTES do
 * VLM e o resultado (categoria + confiança + probabilidades) entra
 * como contexto no prompt do VLM, para dar mais contexto à API. Se o
 * Space estiver dormindo, ele devolve null e o VLM responde sozinho.
 *
 * PASSO 2: VLM gratuito, nesta ordem (para no primeiro que responder):
 *
 *  1. Groq (PRIMÁRIO) — env GROQ_API_KEY, modelo qwen/qwen3.8-27b
 *     (único modelo de visão no free tier da Groq; limites relatados:
 *     30 req/min, 1.000 req/dia, 8K tokens/min, 200K tokens/dia, até
 *     3 imagens por request, 2.048 tokens por imagem).
 *     Chave gratuita no console Groq: https://console.groq.com/keys
 *  2. OpenRouter :free (FALLBACK) — env OPENROUTER_API_KEY, modelos
 *     google/gemma-4-31b-it:free e nvidia/nemotron-3.5-super-vl:free
 *     (20 req/min, 50 req/dia sem comprar créditos; 1.000/dia após
 *     comprar 10 créditos uma vez — comprar NÃO é obrigatório).
 *     Chave gratuita: https://openrouter.ai/keys
 *  3. Gemini (ÚLTIMO fallback) — env GEMINI_API_KEY, modelos
 *     gemini-2.5-flash → gemini-3-flash → gemini-3.5-flash-lite.
 *     Chave gratuita no Google AI Studio: https://aistudio.google.com/apikey
 *     Limite por dia varia por projeto — confira no AI Studio.
 *
 * A Meta Model API (paga) foi REMOVIDA da v2: nada aqui depende dela.
 * TUDO GRATUITO, sem cartão. O classificador também é gratuito.
 *
 * Entrada (uma das duas):
 *  - multipart/form-data, campo `image` (arquivo JPEG/PNG)
 *  - JSON { "image": "data:image/jpeg;base64,..." } ou { "image": "<base64 puro>", "mime": "image/jpeg" }
 *
 * Saída: { "ok": true, "interpretation": "...", "warnings": [...],
 *          "provider": "groq", "model": "qwen/qwen3.8-27b",
 *          "fallbackUsed": false,
 *          "otoscopy": { "label": "Earwax", "confidence": 0.92,
 *                        "probabilities": {...}, "model": "resnet50",
 *                        "source": "fikbaba/otitis-ai" },
 *          "otoscopyReason": null }
 * Se o classificador não respondeu (Space dormindo) ou a imagem não
 * for de ouvido, `otoscopy` é null e `otoscopyReason` explica o porquê.
 * Erros:  503 quando NENHUMA chave está configurada; 400 sem imagem;
 *         429 quando todos os provedores configurados estouraram a cota
 *         do dia; 502 quando os provedores falharam por outro motivo.
 *
 * As chaves são lidas SOMENTE de process.env — nunca commite chave.
 * Supabase é OPCIONAL: sem SUPABASE_URL/SUPABASE_SERVICE_ROLE_KEY o endpoint
 * funciona normalmente, só não salva o histórico.
 * O classificador é um sinal AUXILIAR: nunca é diagnóstico sozinho e,
 * se a imagem não for de ouvido, o resultado dele é descartado.
 */

import { classifyOtoscopy } from "./otoscopy.js";
import type { OtoscopyResult } from "./otoscopy.js";

const SYSTEM_PROMPT = [
  "Você é um assistente que descreve fotos do interior do ouvido em português,",
  "com linguagem simples, para uma pessoa leiga.",
  "Descreva o que é visível na imagem: presença e aspecto da cera (cerume),",
  "o canal auditivo, a pele ao redor, vermelhidão, inchaço, secreção ou qualquer",
  "coisa que pareça fora do normal.",
  "NÃO faça diagnóstico médico, NÃO afirme doenças e NÃO prescreva tratamento.",
  "Se algo parecer fora do normal, diga apenas que vale a pena mostrar a foto",
  "a um médico (otorrinolaringologista).",
  "Se a imagem não mostrar um ouvido ou estiver escura/desfocada demais para",
  "avaliar, diga isso claramente e peça uma foto melhor.",
  "IMPORTANTE: se a imagem NÃO mostrar o interior de um ouvido (por exemplo,",
  "foto de uma caixa, de um objeto ou de uma pessoa), comece a sua resposta",
  "com exatamente [NAO-OUVIDO] e depois explique brevemente o que a imagem",
  "mostra. Esse marcador será removido antes de a resposta ser exibida —",
  "nunca escreva [NAO-OUVIDO] no meio ou no fim da resposta.",
  "Responda em no máximo 6 frases curtas.",
].join(" ");

const USER_PROMPT =
  "Descreva o que você vê nesta foto do interior do ouvido, em linguagem simples. Sem diagnóstico médico.";

const OTOSCOPY_CONTEXT_HEADER =
  "Sinal auxiliar de um classificador treinado em imagens otoscópicas " +
  "(ResNet50, dataset Chile, 4 categorias: CSOM, Earwax, Myringosclerosis, Normal). " +
  "Pondere esse sinal junto com o que VOCÊ vê na imagem, mas NÃO o repita como " +
  "diagnóstico: se o que você vê contradiz o classificador, descreva o que você vê " +
  "e diga que o sinal do classificador parece não bater com a imagem. " +
  "Se a imagem não mostrar um ouvido, ignore COMPLETAMENTE esse sinal.";

const DISCLAIMER =
  "Isto não é um diagnóstico médico. Se algo parecer fora do normal, mostre a foto a um médico.";

const NO_KEYS_ERROR =
  "Nenhuma chave de interpretação configurada na Vercel. Crie uma chave gratuita " +
  "(1º: Groq em console.groq.com/keys) e configure GROQ_API_KEY em Settings → Environment Variables, " +
  "depois faça Redeploy. Sem nenhuma chave, não há como interpretar.";

type ImageInput = { bytes: Buffer; mime: string };

type Attempt = { provider: string; model: string; status: number; error: string };

/**
 * Monta o prompt do usuário com o sinal do classificador (quando há).
 * `otoscopy` é null quando o Space dormiu ou a imagem não é de ouvido.
 */
function buildUserPrompt(otoscopy: OtoscopyResult): string {
  if (!otoscopy) return USER_PROMPT;
  const probs = Object.entries(otoscopy.probabilities)
    .map(([k, v]) => `${k}: ${Math.round(v * 100)}%`)
    .join(", ");
  return (
    `${USER_PROMPT}\n\n${OTOSCOPY_CONTEXT_HEADER}\n` +
    `Classificador ResNet50: categoria mais provável "${otoscopy.label}" ` +
    `(confiança ${Math.round(otoscopy.confidence * 100)}%). ` +
    `Probabilidades: ${probs}.`
  );
}

/** Detecta se o VLM disse que a imagem não é de ouvido. */
function isNotEarPhoto(text: string): boolean {
  if (/\[NAO-OUVIDO\]/i.test(text)) return true;
  return /não mostra (o interior d)?o ouvido|não é (uma )?foto d[eo] ouvido|não é um ouvido|apenas a embalagem|só a embalagem/i.test(
    text,
  );
}

function json(res: any, status: number, body: unknown) {
  res.status(status).setHeader("Content-Type", "application/json");
  res.json(body);
}

/** Extrai o JPEG/PNG de um multipart/form-data (campo `image`). Sem dependências. */
function parseMultipartImage(body: Buffer, contentType: string): ImageInput | null {
  const boundaryMatch = /boundary=(?:"([^"]+)"|([^;]+))/.exec(contentType);
  if (!boundaryMatch) return null;
  const boundary = Buffer.from(`--${(boundaryMatch[1] ?? boundaryMatch[2]).trim()}`);
  let start = body.indexOf(boundary);
  while (start !== -1) {
    const headerEnd = body.indexOf("\r\n\r\n", start);
    if (headerEnd === -1) break;
    const headers = body.subarray(start, headerEnd).toString("latin1");
    const nextBoundary = body.indexOf(boundary, headerEnd);
    if (nextBoundary === -1) break;
    const dataEnd = nextBoundary - 2; // tira o \r\n antes do boundary
    const data = body.subarray(headerEnd + 4, dataEnd);
    const isImagePart =
      /name="image"/.test(headers) && /filename="/.test(headers);
    if (isImagePart && data.length > 0) {
      const mime = /Content-Type:\s*([^\r\n]+)/i.exec(headers)?.[1]?.trim() || "image/jpeg";
      return { bytes: Buffer.from(data), mime };
    }
    start = nextBoundary;
  }
  return null;
}

async function readBody(req: any): Promise<Buffer> {
  const chunks: Buffer[] = [];
  for await (const chunk of req) chunks.push(Buffer.from(chunk));
  return Buffer.concat(chunks);
}

function parseImage(req: any, raw: Buffer): ImageInput | null {
  const contentType = String(req.headers["content-type"] ?? "");
  if (contentType.includes("multipart/form-data")) {
    return parseMultipartImage(raw, contentType);
  }
  try {
    const parsed = JSON.parse(raw.toString("utf8"));
    const value = typeof parsed?.image === "string" ? parsed.image : null;
    if (!value) return null;
    const dataUrl = /^data:([^;]+);base64,(.+)$/s.exec(value);
    const mime = dataUrl ? dataUrl[1] : String(parsed.mime ?? "image/jpeg");
    const b64 = dataUrl ? dataUrl[2] : value;
    return { bytes: Buffer.from(b64.replace(/\s/g, ""), "base64"), mime };
  } catch {
    return null;
  }
}

/** Salva no Supabase quando configurado. Falha aqui NUNCA quebra a resposta. */
async function saveToSupabase(imagePath: string | null, interpretation: string) {
  const url = process.env.SUPABASE_URL;
  const key = process.env.SUPABASE_SERVICE_ROLE_KEY ?? process.env.SUPABASE_KEY;
  if (!url || !key) return;
  try {
    await fetch(`${url.replace(/\/$/, "")}/rest/v1/captures`, {
      method: "POST",
      headers: {
        apikey: key,
        Authorization: `Bearer ${key}`,
        "Content-Type": "application/json",
        Prefer: "return=minimal",
      },
      body: JSON.stringify({ image_path: imagePath, interpretation }),
    });
  } catch (err) {
    console.error("supabase save failed (ignorado):", err);
  }
}

function extractOpenAIText(payload: any): string {
  const content = payload?.choices?.[0]?.message?.content;
  if (typeof content === "string") return content.trim();
  if (Array.isArray(content)) {
    return content.map((p: any) => p?.text ?? "").join("").trim();
  }
  return "";
}

/**
 * Chamada OpenAI-compatible (Groq e OpenRouter): POST {base}/chat/completions
 * com image_url em data URL. Retorna o texto ou lança {status, message}.
 */
async function callOpenAICompatible(
  base: string,
  apiKey: string,
  model: string,
  dataUrl: string,
  userPrompt: string,
  timeoutMs = 55_000,
  extraHeaders: Record<string, string> = {},
): Promise<string> {
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const response = await fetch(`${base.replace(/\/$/, "")}/chat/completions`, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${apiKey}`,
        "Content-Type": "application/json",
        ...extraHeaders,
      },
      body: JSON.stringify({
        model,
        max_tokens: 800,
        messages: [
          { role: "system", content: SYSTEM_PROMPT },
          {
            role: "user",
            content: [
              { type: "text", text: userPrompt },
              { type: "image_url", image_url: { url: dataUrl } },
            ],
          },
        ],
      }),
      signal: controller.signal,
    });
    if (!response.ok) {
      const detail = await response.text().catch(() => "");
      const err: any = new Error(
        `HTTP ${response.status}: ${detail.slice(0, 300)}`,
      );
      err.status = response.status;
      throw err;
    }
    const payload = await response.json();
    const text = extractOpenAIText(payload);
    if (!text) {
      const err: any = new Error("O provedor não devolveu texto.");
      err.status = 502;
      throw err;
    }
    return text;
  } catch (err: any) {
    if (err?.name === "AbortError") {
      const e: any = new Error("A interpretação demorou demais.");
      e.status = 504;
      throw e;
    }
    if (typeof err?.status === "number") throw err;
    const e: any = new Error(`Falha de rede: ${err?.message ?? "erro desconhecido"}`);
    e.status = 502;
    throw e;
  } finally {
    clearTimeout(timeout);
  }
}

/**
 * Gemini: POST generativelanguage.googleapis.com/v1beta/models/{model}:generateContent
 * com x-goog-api-key. Modelos tentados em ordem até um responder.
 */
async function callGemini(
  apiKey: string,
  model: string,
  image: ImageInput,
  userPrompt: string,
  timeoutMs = 55_000,
): Promise<string> {
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const response = await fetch(
      `https://generativelanguage.googleapis.com/v1beta/models/${model}:generateContent`,
      {
        method: "POST",
        headers: {
          "x-goog-api-key": apiKey,
          "Content-Type": "application/json",
        },
        body: JSON.stringify({
          system_instruction: { parts: [{ text: SYSTEM_PROMPT }] },
          contents: [
            {
              parts: [
                { text: userPrompt },
                {
                  inline_data: {
                    mime_type: image.mime,
                    data: image.bytes.toString("base64"),
                  },
                },
              ],
            },
          ],
          generationConfig: { maxOutputTokens: 800, temperature: 0.2 },
        }),
        signal: controller.signal,
      },
    );
    if (!response.ok) {
      const detail = await response.text().catch(() => "");
      const err: any = new Error(
        `HTTP ${response.status}: ${detail.slice(0, 300)}`,
      );
      err.status = response.status;
      throw err;
    }
    const payload: any = await response.json();
    const parts = payload?.candidates?.[0]?.content?.parts;
    const text = Array.isArray(parts)
      ? parts.map((p: any) => p?.text ?? "").join("").trim()
      : "";
    if (!text) {
      const err: any = new Error("O Gemini não devolveu texto.");
      err.status = 502;
      throw err;
    }
    return text;
  } catch (err: any) {
    if (err?.name === "AbortError") {
      const e: any = new Error("A interpretação demorou demais.");
      e.status = 504;
      throw e;
    }
    if (typeof err?.status === "number") throw err;
    const e: any = new Error(`Falha de rede: ${err?.message ?? "erro desconhecido"}`);
    e.status = 502;
    throw e;
  } finally {
    clearTimeout(timeout);
  }
}

const GROQ_MODELS = ["qwen/qwen3.8-27b"];
const OPENROUTER_MODELS = [
  "google/gemma-4-31b-it:free",
  "nvidia/nemotron-3.5-super-vl:free",
];
const GEMINI_MODELS = ["gemini-2.5-flash", "gemini-3-flash", "gemini-3.5-flash-lite"];

/**
 * Tenta os provedores em ordem: Groq → OpenRouter → Gemini.
 * Dentro de cada provedor, tenta os modelos em ordem.
 * - 401/403 (chave inválida): pula o provedor inteiro, a chave está errada.
 * - 404 (modelo não existe mais): tenta o próximo modelo do provedor.
 * - 429 (cota do dia): tenta o próximo modelo/provedor (a cota é por modelo).
 * - outros erros: tenta o próximo modelo, depois o próximo provedor.
 */
async function interpretWithFallbacks(
  image: ImageInput,
  userPrompt: string,
  timeoutMs = 55_000,
): Promise<{
  text: string;
  provider: string;
  model: string;
  fallbackUsed: boolean;
  attempts: Attempt[];
}> {
  const dataUrl = `data:${image.mime};base64,${image.bytes.toString("base64")}`;
  const attempts: Attempt[] = [];
  const groqKey = process.env.GROQ_API_KEY;
  const openrouterKey = process.env.OPENROUTER_API_KEY;
  const geminiKey = process.env.GEMINI_API_KEY;

  const record = (provider: string, model: string, err: any) =>
    attempts.push({
      provider,
      model,
      status: typeof err?.status === "number" ? err.status : 0,
      error: String(err?.message ?? "erro desconhecido").slice(0, 200),
    });

  // 1. Groq (primário)
  if (groqKey) {
    for (const model of GROQ_MODELS) {
      try {
        const text = await callOpenAICompatible(
          "https://api.groq.com/openai/v1",
          groqKey,
          model,
          dataUrl,
          userPrompt,
          timeoutMs,
        );
        return { text, provider: "groq", model, fallbackUsed: attempts.length > 0, attempts };
      } catch (err: any) {
        record("groq", model, err);
        if (err?.status === 401 || err?.status === 403) break; // chave inválida: não adianta trocar de modelo
      }
    }
  }

  // 2. OpenRouter :free
  if (openrouterKey) {
    for (const model of OPENROUTER_MODELS) {
      try {
        const text = await callOpenAICompatible(
          "https://openrouter.ai/api/v1",
          openrouterKey,
          model,
          dataUrl,
          userPrompt,
          timeoutMs,
          {
            "HTTP-Referer": "https://bebird-app.vercel.app",
            "X-Title": "Bebird App",
          },
        );
        return { text, provider: "openrouter", model, fallbackUsed: true, attempts };
      } catch (err: any) {
        record("openrouter", model, err);
        if (err?.status === 401 || err?.status === 403) break;
      }
    }
  }

  // 3. Gemini (último fallback)
  if (geminiKey) {
    for (const model of GEMINI_MODELS) {
      try {
        const text = await callGemini(geminiKey, model, image, userPrompt, timeoutMs);
        return { text, provider: "gemini", model, fallbackUsed: true, attempts };
      } catch (err: any) {
        record("gemini", model, err);
        if (err?.status === 401 || err?.status === 403) break;
      }
    }
  }

  const all429 = attempts.length > 0 && attempts.every((a) => a.status === 429);
  const err: any = new Error(
    all429
      ? "Todos os provedores configurados recusaram por limite de uso gratuito (limite por minuto ou cota do dia). Espere ~1 minuto e tente de novo; se persistir, tente amanhã ou configure outra chave gratuita."
      : "Todos os provedores configurados falharam. Verifique se as chaves estão certas na Vercel.",
  );
  err.status = all429 ? 429 : 502;
  err.attempts = attempts;
  throw err;
}

export default async function handler(req: any, res: any) {
  if (req.method === "GET") {
    return json(res, 200, {
      ok: true,
      service: "bebird-app",
      provider: "groq",
      model: GROQ_MODELS[0],
      fallbacks: ["openrouter", "gemini"],
      groqConfigured: Boolean(process.env.GROQ_API_KEY),
      openrouterConfigured: Boolean(process.env.OPENROUTER_API_KEY),
      geminiConfigured: Boolean(process.env.GEMINI_API_KEY),
      supabaseConfigured: Boolean(
        process.env.SUPABASE_URL &&
          (process.env.SUPABASE_SERVICE_ROLE_KEY ?? process.env.SUPABASE_KEY),
      ),
      otoscopy: {
        available: true,
        model: "resnet50",
        source: "fikbaba/otitis-ai",
        labels: ["CSOM", "Earwax", "Myringosclerosis", "Normal"],
        note: "Classificador ResNet50 (Hugging Face Space, MIT) — roda antes do VLM e entra como contexto no prompt. O Space dorme quando inativo: a primeira chamada pode devolver otoscopy null e a seguinte já traz o resultado. Treinado no dataset Chile (880 imagens, Firefly DE500); sem validação ainda em foto Bebird R3. Não é diagnóstico.",
      },
    });
  }
  if (req.method !== "POST") {
    res.setHeader("Allow", "GET, POST");
    return json(res, 405, { ok: false, error: "Método não permitido. Use POST." });
  }

  const raw = await readBody(req);
  const image = parseImage(req, raw);
  if (!image || image.bytes.length < 100) {
    return json(res, 400, {
      ok: false,
      error: "Envie uma imagem JPEG/PNG no campo 'image' (multipart) ou em JSON {\"image\": \"data:image/jpeg;base64,...\"}.",
    });
  }

  if (
    !process.env.GROQ_API_KEY &&
    !process.env.OPENROUTER_API_KEY &&
    !process.env.GEMINI_API_KEY
  ) {
    return json(res, 503, { ok: false, error: NO_KEYS_ERROR });
  }

  // PASSO 1 (PRIMÁRIO): classificador ResNet50 — roda antes do VLM e
  // entra como contexto no prompt. Nunca quebra a request: se o Space
  // estiver dormindo, otoscopy é null e o VLM responde sozinho.
  // A function tem maxDuration 60 s (vercel.json): o classificador tem
  // orçamento de 40 s e o VLM fica com o restante (mín. 10 s).
  const startedAt = Date.now();
  const otoscopyOutcome = await classifyOtoscopy(image);
  let otoscopy: OtoscopyResult = otoscopyOutcome.result;
  let otoscopyReason: string | null = otoscopyOutcome.reason;
  const elapsedMs = Date.now() - startedAt;
  const vlmTimeoutMs = Math.max(10_000, Math.min(55_000, 57_000 - elapsedMs));

  let result;
  try {
    result = await interpretWithFallbacks(
      image,
      buildUserPrompt(otoscopy),
      vlmTimeoutMs,
    );
  } catch (err: any) {
    const status = typeof err?.status === "number" ? err.status : 502;
    console.error("interpret failed", JSON.stringify(err?.attempts ?? []));
    return json(res, status, {
      ok: false,
      error: err?.message ?? "Falha ao interpretar a imagem. Tente de novo.",
      attempts: err?.attempts ?? [],
      otoscopy,
      otoscopyReason,
    });
  }

  // Se o VLM diz que a imagem não é de ouvido, o sinal do classificador
  // é descartado — ele nunca pode ser exibido como se fosse do ouvido.
  let interpretation = result.text.replace(/\[NAO-OUVIDO\]\s*/i, "").trim();
  if (isNotEarPhoto(result.text)) {
    if (otoscopy) {
      otoscopyReason =
        "A imagem não mostra o interior do ouvido — o sinal do classificador foi descartado.";
    }
    otoscopy = null;
  }

  await saveToSupabase(null, interpretation);
  return json(res, 200, {
    ok: true,
    interpretation,
    warnings: [DISCLAIMER],
    provider: result.provider,
    model: result.model,
    fallbackUsed: result.fallbackUsed,
    otoscopy,
    otoscopyReason,
  });
}
