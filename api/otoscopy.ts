/**
 * api/otoscopy.ts — ponto de integração do classificador de otoscopia.
 *
 * HOJE: stub. classifyOtoscopy() sempre retorna null — o endpoint
 * /api/interpret funciona normalmente e devolve `otoscopy: null`.
 *
 * POR QUÊ: os dois projetos de pesquisa avaliados (ver
 * docs/otoscopy-models.md) são CÓDIGO DE PESQUISA, não APIs hospedadas
 * e não publicam pesos pré-treinados prontos para inferência:
 *  - microsoft/otoscope-img.data-bias-eval-and-activelabeling
 *  - anas2908/Sumotosima
 * Sem pesos publicados, não há como classificar sem treinar do zero
 * (dataset de ~500–1.842 imagens, GPU, semanas de trabalho) — e treinar
 * um classificador médico em cima de dados tão pequenos seria
 * irresponsável como "segunda opinião" num app pessoal.
 *
 * QUANDO PLUGAR: se um dos projetos (ou outro) publicar pesos
 * (.pth/.onnx) + script de inferência, implemente aqui:
 *  1. Carregue o modelo num serviço com GPU/CPU (ex.: Hugging Face Space
 *     ou uma segunda serverless function com o modelo empacotado).
 *  2. Faça classifyOtoscopy(image) chamar esse serviço e devolver:
 *        { category, confidence, model, note }
 *     Ex. de categoria: "Cerumen Impaction", "Normal",
 *     "Acute Otitis Media", "Chronic Otitis Media", "Myringosclerosis".
 *  3. Em api/interpret.ts, troque `const otoscopy = null` por
 *     `const otoscopy = await classifyOtoscopy(image)` — o campo já
 *     existe na resposta JSON. O resultado é SEMPRE um sinal auxiliar,
 *     junto com a interpretação do provedor principal, NUNCA sozinho
 *     e NUNCA como diagnóstico.
 *
 * NÃO copie código vendor para este repo sem checar a licença de cada
 * projeto (ver docs/otoscopy-models.md).
 */

export type OtoscopyResult = {
  category: string;
  confidence: number; // 0 a 1
  model: string;
  note: string;
} | null;

/**
 * Segunda opinião por classificador treinado em imagens otoscópicas.
 * Hoje: indisponível (sem pesos publicados) — retorna null.
 */
export async function classifyOtoscopy(
  _image: { bytes: Buffer; mime: string },
): Promise<OtoscopyResult> {
  // TODO: plugar quando houver pesos pré-treinados publicados.
  // Ver docs/otoscopy-models.md para a avaliação completa.
  return null;
}
