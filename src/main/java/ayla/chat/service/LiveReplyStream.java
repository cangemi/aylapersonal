package ayla.chat.service;

import ayla.voice.VoiceEmotion;
import ayla.voice.SpeechText;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/** Releases complete sentences after the model explicitly chooses the conversation path. */
final class LiveReplyStream {
    private static final Pattern HEADER = Pattern.compile("FALAR (NEUTRAL|WARM|HAPPY|GENTLE|CURIOUS|SURPRISED|SERIOUS)( RISO)?");
    private static final Pattern SENTENCE_END = Pattern.compile("[.!?]+(?=\\s)|\\n");
    private final String message;
    private final Consumer<LocalTurnRouter.SpeechChunk> output;
    private final StringBuilder pending = new StringBuilder();
    private final StringBuilder delivered = new StringBuilder();
    private VoiceEmotion tone;
    private boolean rejected;
    private boolean tool;
    private boolean laughPending;
    private boolean laughed;

    LiveReplyStream(String message, Consumer<LocalTurnRouter.SpeechChunk> output) {
        this.message = message;
        this.output = output;
    }

    void accept(String token) {
        if (rejected) return;
        pending.append(token);
        if (tone == null) {
            int end = pending.indexOf("\n");
            if (end < 0 && pending.length() <= 40) return;
            String header = end < 0 ? pending.toString().strip() : pending.substring(0, end).strip();
            var directive = HEADER.matcher(header);
            if (end < 0 || !directive.matches()) {
                tool = header.equals("FERRAMENTA");
                rejected = true;
                return;
            }
            tone = VoiceEmotion.valueOf(directive.group(1));
            laughPending = directive.group(2) != null;
            pending.delete(0, end + 1);
        }
        var boundary = SENTENCE_END.matcher(pending);
        while (!rejected && boundary.find()) {
            emit(pending.substring(0, boundary.end()));
            pending.delete(0, boundary.end());
            boundary.reset(pending);
        }
    }

    LocalTurnRouter.Decision finish(boolean complete) {
        if (tone != null && complete && !rejected) emit(pending.toString());
        if (tool || pending.toString().strip().equals("FERRAMENTA"))
            return new LocalTurnRouter.Decision(false, LocalTurnRouter.holdFor(message), null);
        if (!delivered.isEmpty()) return new LocalTurnRouter.Decision(true, null, delivered.toString());
        return new LocalTurnRouter.Decision(false, null, null);
    }

    private void emit(String part) {
        laughPending |= SpeechText.hasLaughCue(part);
        String text = VoiceReplyText.withoutToolCues(SpontaneousVoice.clean(SpeechText.withoutVoiceCues(part)));
        if (text.isBlank()) return;
        if (!LocalTurnRouter.routable(message,text)) {
            tool = true;
            rejected = true;
            return;
        }
        boolean lighthearted = SpontaneousVoice.lighthearted(message, text);
        var emotion = VoiceEmotion.fromReply("[[AYLA_TONE:" + tone.name() + "]]",
                lighthearted);
        boolean chuckle = laughPending && !laughed && lighthearted;
        output.accept(new LocalTurnRouter.SpeechChunk(VoiceReplyText.split(text).speech(), emotion, chuckle));
        laughed |= chuckle;
        laughPending=false;
        if (!delivered.isEmpty()) delivered.append(' ');
        delivered.append(text);
    }
}
