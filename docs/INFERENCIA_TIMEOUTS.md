# Diagnóstico de timeout e duplicidade

## Camadas observadas

| Camada | Conexão | Primeiro token | Inatividade | Total | Retry |
|---|---:|---:|---:|---:|---|
| Cliente Java → Ollama | 3 s | não separado pelo `RestClient` síncrono | leitura do socket | 300 s | nenhum |
| Cliente Java streaming | 3 s | não interrompe antes do primeiro chunk | 30 s entre chunks | sem deadline total | nenhum |
| Spring MVC | — | — | — | 210 s da requisição assíncrona | nenhum |
| Nginx | — | — | 600 s | 600 s | nenhum |
| HAProxy | 5 s | — | 610 s | 610 s | somente falha de conexão antes do envio |
| WhatsApp Node | — | — | polling 15 s | POST inicial 30 s | não repete inferência |

O corte observado exatamente em 60 s vinha de `JdkClientHttpRequestFactory.setReadTimeout` em `LocalModelClient`, não do HAProxy, Nginx ou Spring. O `readTimeout` do cliente síncrono funcionava como deadline efetivo da resposta inteira. Os nomes novos deixam isso explícito; o streaming usa o mesmo mecanismo como inatividade entre chunks.

## Origem provável da segunda chamada

O worker Java não reencaminha automaticamente um job depois de `dispatched_at`: falha após despacho vira `NEEDS_REVIEW`. O retry persistente só é permitido por ação explícita e somente quando a chamada remota não foi despachada. O HAProxy só pode redistribuir em falha de conexão, antes de uma requisição ser enviada.

Portanto, `task 82` seguido de `task 86` não é explicado por um retry interno seguro da fila. Deve ser correlacionado por `request_key`, `job_id`, `requestId` e `provider_inference_events`. As fontes restantes são um novo POST do cliente/bridge, uma chave de idempotência nova ou uma chamada adicional intencional de correção do agente. O frontend agora cria uma chave por mensagem e a reutiliza; o bridge WhatsApp já deriva a chave dos IDs da mensagem.

## Contexto

Saudações triviais não passam mais pelo agente. O caminho retorna antes de compor instruções, perfil, memória, histórico e schemas de ferramentas, evitando que uma mensagem curta envie milhares de tokens ao Ollama. O histórico persistido não é apagado.

## Validação de produção

O benchmark final deve medir, para a mesma mensagem e `Idempotency-Key`, `requestId`, `job_id`, `prompt_eval_count`, `eval_count`, TTFT, duração total, status e quantidade de jobs. Repetir o POST com a mesma chave deve retornar o mesmo job; repetir com chave diferente é uma nova mensagem e não pode ser usado como teste de retry.
