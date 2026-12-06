package ayla.chat.service;

import java.util.Objects;
import java.util.regex.Pattern;

/** Detects tool protocol accidentally returned as user-facing text. */
final class ChatToolIntent {
    private static final Pattern INTERNAL_REPLY = Pattern.compile(
            "(?isu)<(?:/?tool_(?:call|response)|function=)|"
                    + "\\bayla_open_tools\\b|[\"](?:grupo|tool_calls|arguments|tool_name)[\"]\\s*:|"
                    + "\\b(?:abrir|carregar|abri|carreguei|abrindo|carregando)\\s+(?:(?:o|um)\\s+)?grupo\\b|"
                    + "\\b(?:finance|household|calendar|alarm|investment|personal_memory|conversation_(?:context|history))_[a-z_]+\\b");

    private ChatToolIntent() {}

    static boolean internalReply(String reply) {
        String text=Objects.toString(reply,"").strip();
        return text.startsWith("{") || text.startsWith("```json") || INTERNAL_REPLY.matcher(text).find();
    }

}
