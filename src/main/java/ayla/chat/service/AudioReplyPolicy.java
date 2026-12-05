package ayla.chat.service;

import ayla.chat.dto.ChatRequest;
import java.text.Normalizer;
import java.util.Locale;

/** A format preference for this turn; never inferred from earlier conversation turns. */
public final class AudioReplyPolicy {
    private AudioReplyPolicy() {}
    public static boolean wantsAudio(ChatRequest request,String currentMessage) {
        if(request.audioReply()!=null) return request.audioReply();
        String text=Normalizer.normalize(currentMessage,Normalizer.Form.NFD).replaceAll("\\p{M}","").toLowerCase(Locale.ROOT);
        if(textOnly(text)) return false;
        var context=request.whatsappContext();
        boolean hasReference=context!=null && (context.referenceAudio() || context.referenceAudioIndex()!=null);
        if(request.audios().size()>(hasReference?1:0)) return true;
        if(text.matches("(?s).*\\bcomo\\s+(?:eu\\s+)?(?:enviar|envio|mandar|gravar)\\b.*")) return false;
        return text.matches("(?s).*\\b(?:manda|mande|mandar|envia|envie|enviar|responde|responda|responder|fala|fale|falar|quero|gostaria|grave|grava|gravar)\\b[^.!?\\n]{0,65}\\b(?:audio|voz)\\b.*")
                || text.matches("(?s).*\\b(?:reply|respond|answer) (?:with|by|in|as) (?:an? )?(?:audio|voice)\\b.*")
                || text.matches("(?s).*\\bsend (?:me )?(?:an? )?(?:audio(?: (?:message|note|reply))?|voice (?:message|note|reply))\\b.*")
                || text.matches("(?s).*\\b(?:reponds|repondez|repondre) (?:en|par) (?:un )?(?:audio|vocal|message vocal)\\b.*")
                || text.matches("(?s).*\\b(?:envoie|envoyez|envoyer)(?:-moi)? un (?:audio|vocal|message vocal)\\b.*");
    }
    public static boolean allowsSpontaneous(ChatRequest request,String message) {
        String text=Normalizer.normalize(message,Normalizer.Form.NFD).replaceAll("\\p{M}","").toLowerCase(Locale.ROOT);
        return !Boolean.FALSE.equals(request.audioReply()) && !textOnly(text);
    }
    private static boolean textOnly(String text) {
        return text.matches("(?s).*\\b(?:nao|sem|evite)\\b[^.!?\\n]{0,60}\\b(?:audio|voz)\\b.*")
                || text.matches("(?s).*\\b(?:responda|responde|mande|manda|envie|prefiro|quero)\\b[^.!?\\n]{0,35}\\b(?:texto|por escrito)\\b.*")
                || text.matches("(?s).*\\b(?:text only|only (?:in|by) text|(?:reply|respond|answer) (?:in|by) text|no (?:audio|voice (?:messages?|notes?)))\\b.*")
                || text.matches("(?s).*\\b(?:do not|don['’]t) (?:send|reply|respond|answer)\\b[^.!?\\n]{0,40}\\b(?:audio|voice)\\b.*")
                || text.matches("(?s).*\\b(?:(?:reponds|repondez|repondre) (?:seulement )?(?:par (?:ecrit|texte)|en texte)|(?:pas|sans) d['’ ](?:audio|enregistrement)|sans (?:audio|message vocal))\\b.*");
    }

}
