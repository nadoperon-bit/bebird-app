/**
 * api/otoscopy.ts — classificador de otoscopia (ResNet50, fikbaba/otitis-ai).
 *
 * INTEGRADO em 2026-12-04 (v3): o Space Hugging Face
 * https://huggingface.co/spaces/fikbaba/otitis-ai (licença MIT, FastAPI)
 * publica pesos de 5 modelos treinados no dataset Chile (880 imagens,
 * Firefly DE500, 4 classes). Usamos SÓ o ResNet50 (90 MB, ~96,6% de
 * acurácia interna ao dataset Chile) via POST /analyze — o ensemble
 * completo pede 16 GB de RAM e o Space gratuito não aguenta.
 *
 * Formato exato da API (lido de main.py do Space, 2026-12-04):
 *  - GET  /health  → { status: "healthy", models: { resnet: "loaded", ... }, ... }
 *  - GET  /models  → { available_models, total_models, class_names }
 *  - POST /analyze → multipart, campo `images` (1 arquivo) + form
 *    `selected_models` = "resnet" (a chave é "resnet", não "resnet50").
 *    Resposta: { status: "success",
 *      results: [{ image_id: "image_1",
 *        models: [{ name: "RESNET", diagnosis: "csom",
 *                    confidence: 93.55,            // PERCENTUAL 0–100!
 *                    scores: { csom: 93.55, earwax: 3.18, ... } }], // também %
 *        final_diagnosis: "Csom", confidence: 93.55 }] }
 *    Classes (ear_labels.txt): csom, earwax, myringosclerosis, normal.
 *    A inferência em si é rápida (~0,1–0,3 s); a latência é acordar o
 *    Space quando ele está dormindo (~30–70 s na primeira chamada).
 *
 * LIMITE DURO: a function /api/interpret tem maxDuration 60 s na Vercel
 * (ver vercel.json), então NÃO dá para esperar 90 s pelo Space dentro de
 * uma única request. O desenho é:
 *  1. Space acordado → health (6 s) + analyze (30 s): ~1–2 s no total.
 *  2. Space dormindo → health falha, tentamos acordar com GET / (15 s)
 *     e, se acordar, analyze com o tempo restante. Se não acordar,
 *     devolvemos null com o motivo — a request NÃO trava, o VLM
 *     responde sozinho e a PRÓXIMA chamada (Space já acordado) traz o
 *     classificador. Nunca fingimos um resultado.
 *
 * O resultado é SEMPRE um sinal auxiliar, junto com a interpretação do
 * VLM, NUNCA sozinho e NUNCA como diagnóstico. Se a imagem não for de
 * ouvido, api/interpret.ts descarta o resultado (ver lá).
 *
 * NÃO copie código vendor para este repo sem checar a licença de cada
 * projeto (ver docs/otoscopy-models.md). O fikbaba/otitis-ai é MIT.
 */

export type OtoscopyResult = {
  /** "CSOM" | "Earwax" | "Myringosclerosis" | "Normal" */
  label: string;
  confidence: number; // 0 a 1
  probabilities: Record<string, number>; // 0 a 1, chaves = labels acima
  model: string; // "resnet50"
  source: string; // "fikbaba/otitis-ai"
} | null;

export type OtoscopyOutcome = {
  result: OtoscopyResult;
  /** Motivo legível quando result é null (ex.: Space dormindo). */
  reason: string | null;
};

const SPACE_URL = "https://fikbaba-otitis-ai.hf.space";
const SPACE_MODEL_KEY = "resnet"; // chave no MODELS do Space
const LABELS: Record<string, string> = {
  csom: "CSOM",
  earwax: "Earwax",
  myringosclerosis: "Myringosclerosis",
  normal: "Normal",
};

async function fetchWithTimeout(
  url: string,
  init: RequestInit,
  timeoutMs: number,
): Promise<Response> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    return await fetch(url, { ...init, signal: controller.signal });
  } finally {
    clearTimeout(timer);
  }
}

/** POST /analyze com só o ResNet50. Lança erro se o Space falhar. */
async function analyzeWithResnet(
  image: { bytes: Buffer; mime: string },
  timeoutMs: number,
): Promise<OtoscopyResult> {
  const form = new FormData();
  form.append(
    "images",
    new Blob([image.bytes as unknown as BlobPart], {
      type: image.mime || "image/jpeg",
    }),
    "photo.jpg",
  );
  form.append("selected_models", SPACE_MODEL_KEY);

  const response = await fetchWithTimeout(
    `${SPACE_URL}/analyze`,
    { method: "POST", body: form },
    timeoutMs,
  );
  if (!response.ok) {
    throw new Error(
      `Space /analyze respondeu HTTP ${response.status}`,
    );
  }
  const payload: any = await response.json();
  const first = payload?.results?.[0];
  const modelResult =
    first?.models?.find((m: any) => String(m?.name ?? "").toUpperCase() === "RESNET") ??
    first?.models?.[0];
  const rawLabel = String(modelResult?.diagnosis ?? "").toLowerCase();
  const label = LABELS[rawLabel];
  if (!label || typeof modelResult?.confidence !== "number") {
    throw new Error("Resposta do Space sem diagnóstico válido.");
  }
  const scores: Record<string, number> = {};
  for (const [key, value] of Object.entries(modelResult.scores ?? {})) {
    const display = LABELS[String(key).toLowerCase()];
    if (display && typeof value === "number") {
      scores[display] = Math.max(0, Math.min(1, value / 100)); // % → 0–1
    }
  }
  return {
    label,
    confidence: Math.max(0, Math.min(1, modelResult.confidence / 100)),
    probabilities: scores,
    model: "resnet50",
    source: "fikbaba/otitis-ai",
  };
}

/**
 * Classifica a imagem com o ResNet50 do fikbaba/otitis-ai.
 * Nunca lança erro: falha vira { result: null, reason } — o VLM
 * continua sozinho e a resposta não quebra.
 */
export async function classifyOtoscopy(
  image: { bytes: Buffer; mime: string },
  budgetMs = 40_000,
): Promise<OtoscopyOutcome> {
  const startedAt = Date.now();
  const remaining = () => Math.max(0, budgetMs - (Date.now() - startedAt));

  try {
    // 1. O Space está acordado?
    try {
      const health = await fetchWithTimeout(
        `${SPACE_URL}/health`,
        { method: "GET" },
        6_000,
      );
      if (health.ok) {
        const data: any = await health.json().catch(() => null);
        const resnetLoaded =
          data?.models?.resnet === "loaded" || !data?.models;
        if (resnetLoaded) {
          const result = await analyzeWithResnet(image, Math.min(30_000, remaining()));
          return { result, reason: null };
        }
      }
    } catch {
      // Space dormindo ou fora do ar — tenta acordar abaixo.
    }

    // 2. Tenta acordar o Space (GET / dispara o cold start do HF).
    if (remaining() > 5_000) {
      try {
        const wake = await fetchWithTimeout(
          `${SPACE_URL}/`,
          { method: "GET" },
          Math.min(15_000, remaining()),
        );
        if (wake.ok && remaining() > 8_000) {
          const result = await analyzeWithResnet(image, remaining());
          return { result, reason: null };
        }
      } catch {
        // Não acordou a tempo — cai no null com motivo abaixo.
      }
    }

    return {
      result: null,
      reason:
        "O classificador ResNet50 (Hugging Face Space) estava dormindo e não acordou a tempo — a interpretação abaixo é só do modelo de visão. Tente de novo em ~1 minuto, que o Space já estará acordado.",
    };
  } catch (err: any) {
    return {
      result: null,
      reason: `O classificador ResNet50 não respondeu (${String(err?.message ?? "erro desconhecido").slice(0, 120)}) — a interpretação abaixo é só do modelo de visão.`,
    };
  }
}
