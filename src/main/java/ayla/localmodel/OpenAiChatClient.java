package ayla.localmodel;

import ayla.monitoring.AiUsageService;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.core.ParameterizedTypeReference;
import ayla.chat.queue.ChatJobContext;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

class OpenAiChatClient {
    private static final ParameterizedTypeReference<Map<String, Object>> TYPE = new ParameterizedTypeReference<>() {};
    private final AiUsageService usage;
    private final RestClient http;

    OpenAiChatClient(AiUsageService usage, RestClient http) {
        this.usage = usage;
        this.http = http;
    }

    Map<?,?> answer(ChatProviderSettings.Connection account, List<Map<String,Object>> messages, List<?> tools, String user) {
        var body = Map.of("model", account.model, "messages", messages, "tools", tools,
                "parallel_tool_calls", false, "max_completion_tokens", 2048, "store", false);
        int status = 502;
        var counts = new HashMap<String,Object>();
        long started = System.nanoTime();
        try {
            var result = ChatJobContext.modelRequest(() -> http.post().uri("/v1/chat/completions")
                    .headers(headers -> headers.setBearerAuth(account.key)).body(body).retrieve().body(TYPE));
            if (result != null && result.get("usage") instanceof Map<?,?> tokens) {
                counts.put("prompt_eval_count", tokens.get("prompt_tokens"));
                counts.put("eval_count", tokens.get("completion_tokens"));
            }
            if (result == null || !(result.get("choices") instanceof List<?> choices) || choices.isEmpty()
                    || !(choices.getFirst() instanceof Map<?,?> choice) || !(choice.get("message") instanceof Map<?,?> message))
                throw new LocalModelException(502, "A OpenAI retornou uma resposta inválida.");
            status = 200;
            return message;
        } catch (java.util.concurrent.CancellationException cancelled) {
            status = 499;
            throw cancelled;
        } catch (RestClientResponseException error) {
            status = error.getStatusCode().value();
            throw switch (status) {
                case 401, 403 -> new LocalModelException(502, "A OpenAI recusou a chave. Confira sua configuração.");
                case 400, 404 -> new LocalModelException(502, "A OpenAI recusou o pedido. Confira se o modelo escolhido aceita ferramentas.");
                case 429 -> new LocalModelException(503, "A OpenAI atingiu um limite da sua conta. Confira a cota ou tente mais tarde.");
                default -> new LocalModelException(502, "A OpenAI não conseguiu responder agora.");
            };
        } catch (ResourceAccessException error) {
            status = 503;
            throw new LocalModelException(503, "Não consegui conectar à OpenAI agora.");
        } catch (RestClientException error) {
            throw new LocalModelException(502, "Não consegui ler a resposta da OpenAI.");
        } finally {
            usage.record(user, "openai", account.model, "CHAT", counts, status, (System.nanoTime() - started) / 1_000_000);
        }
    }
}
