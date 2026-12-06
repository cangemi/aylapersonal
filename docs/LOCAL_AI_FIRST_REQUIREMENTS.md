# Matriz Local AI First

| Requisito | Status | Implementação / arquivos | Teste ou limitação |
|---|---|---|---|
| Fast path determinístico | Implementado | `LocalTurnRouter`, `ChatService` | Testes de roteamento e frontend |
| Conversação simples compacta | Implementado | `compactSystem`, `simpleHistory`, `LocalModelClient` | Compilação; benchmark real depende de Ollama |
| Contexto seletivo em ferramentas | Implementado | `toolBase`, `boundedHistory`, `LocalTools.candidates`, `ContextBudget`, contratos compactos por capacidade | Uma capacidade usa contrato reduzido; planos múltiplos preservam regras detalhadas |
| Schemas sob demanda | Implementado | `LocalTools.definitions(selectedTools)` | Fluxo existente + seleção lexical |
| Memória seletiva | Implementado anteriormente | FTS PostgreSQL em `PersonalMemoryService` | Sem embeddings obrigatórios |
| Chunks de histórico/documentos | Parcial | Limites por mensagens e caracteres; `DocumentText` ainda usa extração limitada | Indexação semântica de documentos pendente |
| Orçamento adaptativo de contexto | Implementado parcialmente | `ContextBudget.adaptiveChars`: chat 6k, voz 5k, ferramenta única 10k, plano múltiplo 16k; proteção global configurável | Estimativa UTF-8/4; tokenizer real e template do modelo precisam benchmark ARM |
| `num_ctx`/`num_predict` adaptativos | Implementado parcialmente | `LocalModelClient`; compacto: 4096/220; voz: 8192/110 | Alternância 4096/8192 e cache ainda precisam benchmark ARM correlacionado |
| Concorrência global de inferência | Implementado | `ClusterOperations.inference`, `LocalModelClient` | Usa advisory lock PostgreSQL entre réplicas |
| TTS desacoplado por padrão | Implementado para voz Edge | `docker/local-audio/server.py`, Francisca Edge por padrão | LFM3 Audio continua opção selecionável |
| TTS incremental por frases | Implementado | `MyAgentController.speechStream` | Cada frase ainda é sintetizada integralmente antes do chunk |
| Validação de áudio HTTP 200 | Implementado | `LocalAudioClient.validateAudio` | Valida WAV/OGG/PCM |
| STT local especializado | Pendente | Fluxo atual usa LFM3 Audio no Ollama | Whisper.cpp/Vosk exigem benchmark, binário e modelo ARM versionados |
| Piper local | Pendente | Nenhum artefato/modelo incluído | Não adicionado sem medir tamanho/qualidade |
| Streaming textual geral | Parcial | Streaming PCM/voz existente; chat textual usa job durável | Endpoint NDJSON textual para respostas sem ferramentas ainda pendente |
| Benchmark Ollama | Implementado | `scripts/benchmark_local_ai.py` | Requer Ollama ativo |
| Benchmark API Ayla | Implementado | `scripts/benchmark_ayla_api.py` | Requer token, conversa e API ativos |
| Benchmarks de WhatsApp/voz/precisão | Pendente | Scripts dependem de contas/áudio reais | Não executar sem ambiente de produção autorizado |
| Observabilidade sem dados sensíveis | Implementado parcialmente | `MonitoringFilter`, `AiUsageService`, `ToolCallTrace`, `ContextBudget`, logs RemoteAuth | Eventos de áudio/lock/TTFT ainda precisam hooks de produção e correlação por inferenceId |

## Diagnóstico complementar

Os prompts de 3.457 e 5.021 tokens são compatíveis com o caminho de agente/ferramentas: instruções base, contrato de execução, regras do grupo de ferramentas, histórico, memória/contexto dinâmico e resultados de ferramentas são concatenados antes de cada rodada. A partir desta revisão, `ContextBudget` é a barreira comum e registra bytes por categoria com `requestId`, sem persistir conteúdo.

Ainda não é possível afirmar qual mensagem de produção gerou cada prompt sem a correlação `requestId`/`inferenceId` nos logs antigos. Os próximos testes devem consultar `provider_inference_events` e `ai_usage_events` após esta versão.

O objetivo não é considerar a arquitetura concluída enquanto STT especializado e streaming textual geral não tiverem uma implementação validada no ARM real.
