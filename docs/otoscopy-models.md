# Modelos de otoscopia — avaliação honesta (v2, 4 dez 2026)

O usuário pediu: *"encontra uns modelos aí no GitHub que eu sei que existem
para interpretação de fotos de otoscopia e integra (eu sei que tem vários,
até um da Microsoft)"*.

Investigamos os dois principais. **Veredito geral: nenhum dos dois é
integrável agora.** Os dois são código de pesquisa, sem pesos
pré-treinados publicados e sem API hospedada. O classificador de
otoscopia continua como stub em `api/otoscopy.ts` (o campo `otoscopy`
do `/api/interpret` devolve `null`) — e é melhor assim do que fingir
que existe uma "segunda opinião" que não existe.

A interpretação principal continua sendo o modelo de visão gratuito
(Groq → OpenRouter :free → Gemini), que descreve a foto em linguagem
simples. Isso não é diagnóstico médico — e nenhum classificador abaixo
seria, mesmo se integrado.

---

## 1. Microsoft — otoscope-img.data-bias-eval-and-activelabeling

- Repo: https://github.com/microsoft/otoscope-img.data-bias-eval-and-activelabeling
- Paper: arXiv:2507.18842 (AI for Good Lab, Microsoft); versão publicada:
  PLOS ONE 21(5): e0338867, DOI 10.1371/journal.pone.0338867
- O que o paper descreve: classificação **binária normal vs. anormal**
  (não subtipos de otite — as subclasses originais são colapsadas em
  "anormal"), com 3 datasets: Chile (880 imagens, Firefly DE500), Ohio
  EUA (454 imagens, JEDMED HORUS+) e Turquia (956 imagens) — 2.290
  brutas, 2.123 após exclusões. O número "1.842 imagens" é do paper
  anterior do grupo (Habib et al., *Sci Rep* 2023). Arquiteturas:
  ResNet-50, DenseNet-161, ViT-B-16 e ViT-B-16-384; treino em 1× Nvidia
  V100, 100 épocas, sem tuning.

**Veredito: NÃO INTEGRÁVEL.**
Verificado em 2026-12-04 por 3 vias (clone, curl e GitHub MCP
autenticado): o repositório indicado no paper está **inacessível
(404)** — busca por repositórios retorna 0 resultados e o Wayback não
tem nenhum snapshot da página. Não foi possível ler README, licença,
script de inferência, releases ou pesos. A versão da PLOS ONE também
**não menciona GitHub** no texto — só o arXiv traz o link.

Pesos pré-treinados: **nenhum encontrado em lugar nenhum.** Busca no
Hugging Face por "otoscope" retorna vazio. O único achado foi
`adbik/otitis` (não-Microsoft, sem relação com o paper): só um
`first.pth` de 44,8 MB, sem model card, sem classes documentadas, 0
downloads — **não usar como substituto**.

Datasets-fonte: Chile no Figshare, Ohio no Zenodo; **Turquia: link
público expirou e os autores declaram não ter direito de
redistribuição** (acesso só via comitê de ética da universidade).

Licença: **desconhecida / não verificável** — não assumir MIT. A
licença CC-BY da PLOS cobre o artigo, não o código.

Limitações honestas (documentadas nos próprios papers):
- AUC interno médio **0,95** vs. **externo 0,76** (2023) — a
  generalização para outro dataset já é fraca.
- Com a membrana timpânica **totalmente mascarada**, o modelo ainda
  acerta internamente (AUC > 0,90 em Chile/Ohio) — ou seja, aprende
  **artefatos, não clínica**. Na Turquia (menos enviesada), o AUC cai
  de 0,86 para 0,65 com o mascaramento.
- Uma regressão logística usando **só o desvio-padrão da saturação
  (HSV)** — feature clinicamente irrelevante, dependente de luz/câmara
  — atinge AUC 0,89 interno e **0,87 externo**: a luz/câmara vazam o
  rótulo.
- Chile tem 145 conjuntos de *near-duplicates* = **61% do dataset**;
  52% do teste tem cópia quase idêntica no treino, inflando o AUC interno.
- **Domain shift total para o Bebird R3:** nenhum dos 3 datasets usou
  câmara de limpeza de ouvido de consumo; os aparelhos eram Firefly
  DE500, JEDMED HORUS+ e otoscópio turco, com iluminação, enquadramento
  e idade dos pacientes diferentes. E o modelo é só binário: não
  distingue AOM vs. OME vs. COM vs. cerume, nem diz gravidade/conduta.

O que faltaria para um endpoint: baixar Chile (Figshare) + Ohio
(Zenodo), treinar do zero (receita do paper, GPU, ~100 épocas, split
**por paciente**, deduplicação, validação externa), empacotar o
checkpoint (ex.: ResNet-50 + FastAPI) e **validar em imagens Bebird
rotuladas por especialista antes de qualquer uso** — o AUC 0,76
externo do paper já é o teto otimista. Saída natural seria binária:

```json
{
  "label": "abnormal",
  "probability_abnormal": 0.83,
  "probability_normal": 0.17,
  "threshold": 0.5,
  "model": "resnet50-otoscopy (treinado por nós — sem pesos Microsoft disponíveis)",
  "warning": "Triagem experimental, não é diagnóstico. AUC externo reportado 0,76; validar em imagens Bebird."
}
```

---

## 2. Sumotosima — anas2908/Sumotosima

- Repo: https://github.com/anas2908/Sumotosima
- Paper: arXiv:2408.06755 ("work in progress")
- O que promete: classificação + resumo/laudo de imagens otoscópicas,
  500 imagens, 5 categorias (Acute Otitis Media, Cerumen Impaction,
  Chronic Otitis Media, Myringosclerosis, Normal). O paper relata
  98,03% de acurácia na classificação e um resumo com Multimodal BART
  que superaria GPT-4o e LLaVA em ROUGE.

**Veredito: NÃO INTEGRÁVEL SEM TREINO/PESOS.**

O que existe de fato no repo (verificado 2026-12-04, commit único
`fe3fd80`, ago/2024, 23 MB):
- `sumotosima_classification(ce+trp).py` — **só o treino** da
  classificação: ResNet18 com embedding 128-d + classificador linear,
  cross-entropy + triplet, 5-fold CV, 100 épocas/fold.
- `classification_baselines.py` — baselines (ResNet18 + Random Forest /
  SVM / k-NN).
- `Sumotosima Data.zip` (11,9 MB) — o dataset OCASD (500 imagens).
- **Não existe código de resumo/laudo.** O Multimodal BART citado no
  paper não aparece em nenhum arquivo.

Pesos pré-treinados: **não existem em lugar nenhum.** Nenhum
`.pth`/`.pt` no repo, nenhum release no GitHub, nada no Hugging Face.
Um `Info.txt` no repo diz *"Soon will be uploaded ! --> codes -->
model weights"* — prometido em ago/2024 e nunca entregue. O script de
treino salvaria os pesos no Google Drive pessoal do autor.

Script de inferência: **não há.** Nenhuma função `predict`, nenhum
`argparse`, nenhum `requirements.txt`, nenhum `Dockerfile`. Os scripts
têm caminhos hardcoded do autor (`/content/drive/MyDrive/...` e
`C:\Users\Anas Khan\...`).

Licença: **ausente.** Sem arquivo `LICENSE`, o padrão do GitHub é
*all rights reserved* — ver o código é permitido, mas não há
permissão explícita para usar ou incorporar, nem num app pessoal.
Seria preciso pedir autorização ao autor.

Limitações honestas:
- Dataset minúsculo: 500 imagens (~100 por classe). 98,03% em
  5-fold CV equivale a ~1–2 erros por fold — a incerteza é grande e
  o número é do próprio autor, sem replicação externa.
- Viés de domínio: o OCASD é de imagens otoscópicas clínicas; a foto
  do Bebird R3 é outro domínio (ótica de consumidor, cera no campo de
  visão). Nada garante que o desempenho se transfira — seria preciso
  validar com fotos reais do Bebird.
- Sem validação clínica, sem calibração de confiança. O resumo
  "patient-friendly" não tem código nem pesos.

O que faltaria para um endpoint `/api/otoscopy-classify`:
1. Treinar do zero (extrair o zip, corrigir caminhos, rodar ~5×100
   épocas em GPU/Colab) e guardar o melhor `.pth`.
2. Escrever o script de inferência (carregar o modelo, softmax,
   mapear índice → categoria).
3. Empacotar como serviço (FastAPI + torch em CPU, ou HF Space) e
   expor o endpoint.
4. Validar com fotos reais do Bebird antes de mostrar qualquer
   resultado, com disclaimer de que não é diagnóstico.
5. Resolver a licença com o autor.

Campo de saída, se um dia for integrado:

```json
{
  "category": "Cerumen Impaction",
  "confidence": 0.87,
  "probabilities": {
    "Acute Otitis Media": 0.02,
    "Cerumen Impaction": 0.87,
    "Chronic Otitis Media": 0.05,
    "Myringosclerosis": 0.01,
    "Normal": 0.05
  },
  "model": "sumotosima-resnet18",
  "note": "Triagem experimental, não é diagnóstico médico."
}
```

---

## 3. Segunda rodada — outros repositórios (4 dez 2026, 16:47)

O Leonardo perguntou: *"certeza que não tem nenhum outro repositório
para a gente explorar? seria bem legal integrar"*. Investigamos mais 7
candidatos (clone/leitura de README, verificação de pesos, inferência,
licença e API). **Veredito: há UM integrável de verdade — o
fikbaba/otitis-ai — e dois quase-integráveis. O resto é só treino,
proposta ou não é classificador de imagem.**

Ordem de "mais integrável primeiro":

### 3.1 fikbaba/otitis-ai — ⭐ O MAIS INTEGRÁVEL (único com API + pesos)

- Space: https://huggingface.co/spaces/fikbaba/otitis-ai (Docker, FastAPI)
- Licença: **MIT** (research/educational, não é uso clínico)
- O que classifica: **4 categorias — CSOM, Earwax, Myringosclerosis,
  Normal** (mesmo dataset Chile de 880 imagens que o zcomert/Microsoft).
- Pesos: **SIM, publicados no próprio Space** — 5 modelos:
  ConvNeXt Base (334 MB), Swin-B (331 MB), ViT (327 MB), ResNet50
  (90 MB), VGG16 (512 MB), cada um com `.pth` + classification report
  + confusion matrix + history. Notebooks de treino e de load incluídos.
- API: **SIM, documentada** — `GET /health`, `GET /models`,
  `POST /analyze` (multipart `images` + `selected_models`, ex.:
  `convnext,vit,resnet`), resposta JSON com predições, confiança e
  **ensemble** dos modelos.
- Estado verificado 2026-12-04: Space **SLEEPING** (acorda sob demanda)
  e o README avisa que rodar todos os modelos pede **16 GB de RAM** —
  o tier gratuito CPU-basic do HF dificilmente roda o ensemble
  completo; o **ResNet50 sozinho (90 MB) é o caminho realista**.
- Como integrar: (a) chamar `POST /analyze` do Space quando acordado;
  ou (b) baixar `resnet50.pth` + `main.py` e rodar o FastAPI num
  servidor próprio / duplicar o Space com só o ResNet50. Saída:
  categoria + probabilidades por modelo + ensemble.
- Limitações: mesmas do dataset Chile (Firefly DE500, clínico, 880
  imagens, 4 classes, sem AOM/OME/otite externa). Acurácias dos reports
  são internas ao dataset — **não transferir para foto Bebird sem
  validar**. Não é diagnóstico.

### 3.2 Fu-chiang/bit-50-Otisis-binary — pesos existem, rótulos não documentados

- Modelo: https://huggingface.co/Fu-chiang/bit-50-Otisis-binary
  (BiT, `BitForImageClassification`, Transformers/PyTorch)
- Licença: **Apache-2.0**. Pesos: `pytorch_model.bin` (~94 MB),
  `config.json`, 14 downloads/mês. Tag `endpoints_compatible`, mas
  **nenhum Inference Provider implantado** — não dá para chamar por API
  pronta; é preciso carregar com `transformers` e servir.
- O que classifica: **binário** (o nome diz "binary"; o README está
  vazio e o `id2label` não foi possível confirmar nesta VM — os
  downloads de arquivo do HF retornaram erro de autenticação).
  Presumivelmente normal vs. otite, **não confirmado** — verificar o
  `config.json` antes de usar.
- Space: https://huggingface.co/spaces/Fu-chiang/Bit-50-Otitis-media
  — verificado 2026-12-04: **runtime error, workload evicted, storage
  limit exceeded (50G)**. Não funciona hoje.
- Como integrar: baixar pesos, carregar via `AutoModelForImageClassification`,
  confirmar os 2 rótulos, servir como microserviço. Esforço médio,
  incerteza sobre os rótulos e sobre o dataset de treino (não documentado).

### 3.3 headneckml.com/tympanic (Tsutsumi et al. 2021) — site AO VIVO, mas sem API/código

- Site: https://headneckml.com/tympanic.html — verificado AO VIVO em
  2026-12-04, com dropzone funcional no navegador.
- O que classifica: **5 classes — Normal, AOM, otite externa, CSOM,
  cerume** (MobileNetV2, 400 imagens). Binário normal vs. anormal:
  AUC-ROC **0,902**; multiclasse: macro-AUC 0,91 mas **acurácia só 66%**
  — o número honesto é o multiclasse, e ele é bem mais modesto que os
  90%+ dos outros papers.
- API/código/pesos: **não publicados.** O formulário faz POST para
  `/upload/` no servidor deles; um POST de teste a partir desta VM
  retornou vazio e GET `/upload/` dá 404 — o endpoint pode estar fora
  do ar ou exigir o fluxo do navegador. **Não há licença nem código** —
  integrar seria raspar o site deles sem permissão. Não fazer.
- Uso prático: bom como **benchmark manual** — subir uma foto Bebird
  lá e comparar o que ele diz com o VLM. Não como dependência do app.

### 3.4 zcomert/otitis-media (+ omnet) — dataset útil, sem modelo

- Repo: https://github.com/zcomert/otitis-media — verificado por clone:
  **só `Readme.md` + `images/`**. Sem código, sem pesos, sem licença.
- O que há de valor: o **dataset Chile completo no repo** — 880 imagens
  (720 treino + 160 teste), 4 classes balanceadas (COM, miringosclerose,
  cera, normal), Firefly DE500, 640×480, ROI 420×380. É o mesmo dataset
  do fikbaba/Microsoft/Sumotosima.
- O paper associado (ViT + SVM, *Neural Comput Appl* 2024) não publica
  pesos. O repo-irmão citado no paper, `zcomert/omnet`, existe mas
  contém **arquivos `BREASTNET_FOLD_*.h5` (câncer de mama) e um notebook
  solto** — upload errado, sem pesos de otite, sem README/licença.
- Como aproveitar: se um dia treinarmos nosso próprio classificador,
  **este é o dataset** (junto com o OCASD do Sumotosima). Não é
  integração pronta.

### 3.5 marianaisaw/MiddleEarClassifier — pesos reais, mas fracos e iOS-only

- Repo: https://github.com/marianaisaw/MiddleEarClassifier (Swift +
  CreateML, sem licença)
- Pesos: **SIM — `earClassifier.mlmodel` (129 KB, CoreML)** dentro do
  app, treinado em 2025-04-21. Classes extraídas do binário:
  `chornic, earventulation, earwax, foreign, normal, otitExterna,
  pseduo, tympanos` (8, com erros de digitação — é o dataset Kaggle de
  956 imagens, muito desbalanceado: 535 normal vs. 3 corpos estranhos).
- Desempenho declarado pela própria autora: treino 74,6%, **validação
  66,7%** — e ela mesma chama o dataset de *"cursed"* e o modelo de
  enviesado. É o pior desempenho desta lista, e honesto.
- Como integrar: **só iOS nativo** (CoreML). No Android precisaria
  converter para ONNX/TFLite via `coremltools` — esforço real, para um
  modelo de 66,7%. Não recomendado como segunda opinião; no máximo
  como referência de que classificador pequeno e on-device é possível.

### 3.6 Wu et al. (Laryngoscope 2021, pediátrico) — o mais próximo do uso em casa, sem código

- Paper: Wu et al., *Laryngoscope* 131:E2344–E2351, 2021.
  Xception / MobileNetV2, 3 classes (AOM, OME, normal), treino com
  10.703 imagens do Shenzhen Children's Hospital (dataset **privado**).
- Por que importa: é o **único estudo com teste prospectivo em otoscópio
  Wi-Fi de smartphone** — 102 fotos de aparelho doméstico. Xception:
  **97,45% clínico → 90,66% nas fotos de smartphone**; MobileNetV2:
  95,72% → 88,56%. Ou seja: **o domain shift casa→clínica custa ~7
  pontos** — a melhor evidência quantitativa que temos de que nenhum
  número de paper sobrevive intacto numa foto Bebird.
- Código/pesos: **nenhum encontrado** (busca por repo/dataset não
  retornou nada; dataset privado do hospital). Não integrável — serve
  como referência de teto realista (~90% no melhor caso, em 3 classes
  pediátricas) e como argumento para validar tudo em foto Bebird real.

### 3.7 DeepORL / Deep4ORL — só README (proposta)

- Repo: https://github.com/ErtonyBashil/DeepORL_ear_pathologies —
  verificado por clone: **só `README.md` (9 KB)**. Sem código, sem
  pesos, sem dataset, sem API — apesar de o README prometer AlexNet
  com 12 patologias, heatmaps e "integração por REST API". Licença:
  ausente. **Não é integrável; é um plano, não um modelo.**

### 3.8 YOLO de otoscopia (Chavez et al., mAP@0.5 0,95) — paper sem artefato

- Paper no ResearchGate (Chavez, Dela Cruz, Comia): detecção one-stage
  em 5 categorias (AOM, COM, cerume, miringosclerose, normal),
  mAP@0.5 0,95, precisão 0,95, recall 0,93, "deploy no Hugging Face
  Spaces". **Nenhum link de Space ou repo foi encontrado** (busca no
  HF por "otoscopy"/"otitis" e no GitHub não retornou o artefato).
  Sem código/pesos, não é verificável nem integrável. O YOLO de 2020
  (Başaran et al.) é só **detecção da região do tímpano (93%)**, não
  classificação de doença, também sem código.

### 3.9 Falsos positivos da busca (não são classificadores de imagem)

- `abq97/lor-patient-otitis` (HF Space): **chatbot de treino para
  estudantes de medicina** (casos de ORL em russo, Gradio, sem imagem).
- `adbik/otitis` (HF, já citado na v2): um `first.pth` de 44 MB, sem
  model card, sem classes, 0 downloads — não usar.

## 5. v3 — ResNet50 INTEGRADO como sinal primário (4 dez 2026, 17:00)

O Leonardo pediu para integrar o ResNet50 **como primário, para dar
mais contexto à API**. Implementado em `api/otoscopy.ts` +
`api/interpret.ts` (commit local, no ar na Vercel após redeploy):

- **Como funciona:** o `/api/interpret` roda PRIMEIRO o `classifyOtoscopy()`
  (POST `https://fikbaba-otitis-ai.hf.space/analyze`, multipart `images` +
  form `selected_models=resnet`) e passa o resultado — categoria,
  confiança e probabilidades — como contexto no prompt do VLM (Groq →
  OpenRouter → Gemini). O VLM pondera o sinal junto com o que ele vê e
  pode discordar dele; o classificador nunca aparece sozinho como
  diagnóstico.
- **Resposta:** `otoscopy: { label, confidence, probabilities, model:
  "resnet50", source: "fikbaba/otitis-ai" }` ou `otoscopy: null` +
  `otoscopyReason` quando o Space dormiu ou a imagem não é de ouvido.
- **Segurança:** se o VLM disser que a imagem não é de ouvido (o
  backend pede que ele comece a resposta com `[NAO-OUVIDO]`, removido
  antes de exibir), o resultado do classificador é **descartado**.
- **Space dormindo:** a function tem `maxDuration` 60 s, então não dá
  para esperar os ~30–70 s do cold start numa única request. O desenho
  é: health (6 s) → analyze (30 s); se dormindo, tenta acordar (15 s)
  e devolve null com o motivo — o VLM responde sozinho e a PRÓXIMA
  chamada (Space acordado) já traz o classificador.
- **Testes reais (4 dez 2026, Space acordado, inferência ~0,1 s):**

  | Imagem (dataset Chile, teste) | Esperado | ResNet50 | Confiança |
  |---|---|---|---|
  | `images/test/Chronic otitis media/o1.jpg` | csom | **CSOM** | 93,55% |
  | `images/test/Normal/n1.jpg` | normal | **Normal** | 77,37% |
  | `images/test/Earwax plug/e1.jpg` | earwax | **Earwax** | 92,43% |

  3/3 certos no dataset Chile. **Isso NÃO prova nada sobre foto
  Bebird R3** — é o mesmo domínio de treino (Firefly DE500, clínico).
- **Limites que continuam valendo:** acurácia interna ao dataset Chile
  (880 imagens, 4 classes, sem AOM/OME/otite externa); domain shift
  total para foto de aparelho de consumo; Space gratuito dorme e pode
  demorar; sem validação ainda em foto Bebird R3 real.
- **O que falta:** validar com fotos reais do R3 do Leonardo (é o
  próximo passo — quando ele testar o app, comparar o `otoscopy.label`
  com o que o VLM descreve e com o que um médico diria). Alternativa
  futura, se o Space dormir demais: duplicar o Space só com o ResNet50
  (precisa de conta HF do usuário) ou empacotar o `.pth` (90 MB) como
  serviço próprio — ver §4.

## 4. O que fazer em vez disso (por enquanto)

- A interpretação por VLM gratuito (Groq/OpenRouter/Gemini) já
  descreve cera, canal, vermelhidão etc. em linguagem simples — é a
  "segunda opinião" prática que existe hoje, sem treino.
- **Próximo passo concreto (novo, 4 dez 2026): o fikbaba/otitis-ai é o
  único candidato com API + pesos + licença MIT.** O plano é: baixar o
  `resnet50.pth` (90 MB) e o `main.py`, rodar o FastAPI como serviço
  próprio (ou duplicar o Space com só o ResNet50) e plugar no
  `api/otoscopy.ts` — saída: categoria (CSOM / Earwax /
  Myringosclerosis / Normal) + confiança, como sinal auxiliar junto
  com o VLM. Antes de mostrar qualquer resultado, validar com fotos
  reais do Bebird R3 (o teto realista, pelo estudo Wu 2021, é ~90% em
  foto de aparelho doméstico, e os números internos do dataset Chile
  não valem para o Bebird).
- Se um dos projetos acima (ou outro) publicar pesos pré-treinados
  + inferência, o ponto de integração já está pronto:
  `api/otoscopy.ts` → `classifyOtoscopy()` e o campo `otoscopy`
  da resposta do `/api/interpret`. O resultado entraria como sinal
  auxiliar (categoria + confiança), sempre junto com a interpretação
  do VLM e com o aviso de que não é diagnóstico.
- Não treine um classificador médico em 500 imagens para usar como
  "segunda opinião" sem validação com fotos reais do Bebird — o risco
  de dar falsa segurança (ou falso alarme) é maior que o benefício.
