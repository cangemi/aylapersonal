package ayla.localmodel;

import java.util.*;
import org.slf4j.LoggerFactory;

/**
 * Última barreira comum antes de qualquer payload enviado ao Ollama.
 * Mede bytes UTF-8 (uma aproximação estável para orçamento de tokens), nunca
 * registra o texto e mantém a mensagem atual inteira sempre que possível.
 */
final class ContextBudget {
    private ContextBudget() {}

    static List<Map<String,Object>> apply(List<Map<String,Object>> input, int budgetChars, String purpose) {
        if (input == null || input.isEmpty()) return List.of();
        int limit = Math.max(2_000, budgetChars);
        var source = new ArrayList<Map<String,Object>>(input);
        int before = size(source);
        if (before <= limit) {
            log(purpose, before, before, source, false);
            return source;
        }

        var result = new ArrayList<Map<String,Object>>();
        Map<String,Object> system = source.getFirst();
        result.add(copy(system, fit(Objects.toString(system.get("content"), ""), Math.min(10_000, limit / 2))));

        Map<String,Object> current = source.getLast();
        int reserved = size(result);
        int currentLimit = Math.max(2_000, limit - reserved);
        if (source.size() > 1) {
            String content = Objects.toString(current.get("content"), "");
            result.add(copy(current, fit(content, currentLimit)));
        }

        int used = size(result);
        // Reintroduz apenas os turnos mais recentes que couberem. Nunca inclui
        // o mesmo item que já foi usado como mensagem atual.
        var recent = new ArrayList<Map<String,Object>>();
        for (int i = source.size() - 2; i >= 1 && used < limit; i--) {
            var item = source.get(i);
            int remaining = limit - used;
            if (remaining < 300) break;
            String content = Objects.toString(item.get("content"), "");
            int allowed = Math.min(content.length(), remaining);
            if (allowed < 80) continue;
            recent.add(copy(item, fit(content, allowed)));
            used += utf8(Objects.toString(recent.getLast().get("content"), ""));
        }
        Collections.reverse(recent);
        result.addAll(1, recent);
        while (size(result) > limit && result.size() > 2) result.remove(1);
        if (size(result) > limit) {
            int excess = size(result) - limit;
            String currentText = Objects.toString(result.getLast().get("content"), "");
            result.set(result.size() - 1, copy(result.getLast(), fit(currentText, Math.max(1, currentText.length() - excess))));
        }
        log(purpose, before, size(result), result, true);
        return result;
    }

    static int adaptiveChars(int configured, String purpose, boolean complex) {
        int target = switch (purpose) {
            case "chat" -> 6_000;
            case "voice", "audio" -> 5_000;
            case "tools" -> complex ? 16_000 : 10_000;
            case "vision" -> 12_000;
            default -> configured;
        };
        return Math.min(Math.max(2_000, configured), Math.max(2_000, target));
    }

    private static Map<String,Object> copy(Map<String,Object> item, String content) {
        var copy = new LinkedHashMap<String,Object>(item);
        copy.put("content", content);
        return copy;
    }

    private static String fit(String value, int max) {
        if (value.length() <= max) return value;
        if (max < 120) return value.substring(0, max);
        int head = (max * 2) / 3;
        int tail = max - head;
        return value.substring(0, head) + "\n[… contexto reduzido …]\n" + value.substring(value.length() - tail);
    }

    private static int size(List<Map<String,Object>> messages) {
        return messages.stream().mapToInt(item -> utf8(Objects.toString(item.get("content"), ""))).sum();
    }

    private static int utf8(String value) { return value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length; }

    private static void log(String purpose, int before, int after, List<Map<String,Object>> messages, boolean reduced) {
        int system=messages.isEmpty()?0:utf8(Objects.toString(messages.getFirst().get("content"),""));
        int history=Math.max(0, after-system-(messages.isEmpty()?0:utf8(Objects.toString(messages.getLast().get("content"),""))));
        LoggerFactory.getLogger(ContextBudget.class).info(
                "local_context purpose={} reduced={} bytesBefore={} bytesAfter={} approxInputTokens={} systemBytes={} historyBytes={} userBytes={} messages={} requestId={}",
                purpose,reduced,before,after,Math.ceil(after/4.0),system,history,
                messages.isEmpty()?0:utf8(Objects.toString(messages.getLast().get("content"),"")),messages.size(),org.slf4j.MDC.get("requestId"));
    }
}
