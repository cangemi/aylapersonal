# Matriz Local AI First

| Requisito | Status | Implementação / arquivos | Teste ou limitação |
|---|---|---|---|
| Fast path determinístico | Implementado | `LocalTurnRouter`, `ChatService` | Testes de roteamento e frontend |
| Conversação simples compacta | Implementado | `compactSystem`, `simpleHistory`, `LocalModelClient` | Compilação; benchmark real depende de Ollama |
| Contexto seletivo em ferramentas | Implementado parcialmente | `toolBase`, `boundedHistory`, `LocalTools.candidates` | Mantém fallback completo para mensagens ambíguas |
| Schemas sob demanda | Implementado | `LocalTools.definitions(selectedTools)` | Fluxo existente + seleção lexical |
| Memória seletiva | Implementado anteriormente | FTS PostgreSQL em `PersonalMemoryService` | Sem embeddings obrigatórios |
| Chunks de histórico/documentos | Parcial | Limites por mensagens e caracteres; `DocumentText` ainda usa extração limitada | Indexação semântica de documentos pendente |
| `num_ctx`/`num_predict` adaptativos | Implementado parcialmente | Compacto: 4096/220; voz: 8192/110; ferramentas mantêm orçamentos maiores | Cache do Ollama precisa benchmark ARM real |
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
| Observabilidade sem dados sensíveis | Parcial | `AiUsageService`, `provider_inference_events` | TTFT/áudio precisam campos adicionais e hooks reais |

O objetivo não é considerar a arquitetura concluída enquanto STT especializado e streaming textual geral não tiverem uma implementação validada no ARM real.
