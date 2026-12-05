package ayla.chat.controller;

import ayla.chat.dto.ChatAudio;
import ayla.chat.dto.ChatResponse;
import ayla.chat.dto.ChatRequest;
import ayla.chat.dto.TurnPreview;
import ayla.chat.service.LocalTurnRouter;
import ayla.chat.service.SpontaneousVoice;
import ayla.chat.service.VoiceReplyText;
import ayla.voice.LocalMediaService;
import ayla.localmodel.LocalModelException;
import ayla.voice.VoiceEmotion;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.http.ResponseEntity;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/v1/chat")
@Tag(name = "Chat", description = "Converse com a Ayla e use suas ferramentas.")
public class TurnPreviewController {
    public static final String AUTHORIZED_STREAM = TurnPreviewController.class.getName() + ".authorizedStream";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ayla.chat.session.ChatIdentity identity;
    private final ayla.chat.session.ConversationService conversations;
    private final LocalMediaService media;
    public TurnPreviewController(ayla.chat.session.ChatIdentity identity,
                                 ayla.chat.session.ConversationService conversations, LocalMediaService media) {
        this.identity = identity;
        this.conversations = conversations;
        this.media = media;
    }

    @PostMapping("/turn-preview")
    @Operation(summary = "Tenta responder sem ferramentas no modelo local",
            description = "Papo comum é respondido na hora pelo modelo local; pedidos com ferramentas devolvem uma frase de espera contextual e seguem pela fila normal.")
    public TurnPreview preview(@Valid @RequestBody ChatRequest request,
                               @Parameter(hidden = true) java.security.Principal principal,
                               @RequestParam(name = "deferSpeech", defaultValue = "false") boolean deferSpeech) {
        return prepare(request, identity.resolve(principal), null);
    }

    @PostMapping(path="/voice-stream", produces="application/x-ndjson")
    public ResponseEntity<StreamingResponseBody> stream(@Valid @RequestBody ChatRequest request,
                                                         java.security.Principal principal,
                                                         HttpServletRequest servletRequest) {
        String user = identity.resolve(principal);
        if (!Boolean.TRUE.equals(request.liveVoice())) throw new LocalModelException(400,"Ative a conversa por voz.");
        servletRequest.setAttribute(AUTHORIZED_STREAM, Boolean.TRUE);
        StreamingResponseBody body = output -> {
            try {
                var preview = prepare(request, user, text -> write(output, Map.of("transcript",text)));
                write(output, Map.of("preview", preview));
            } catch (UncheckedIOException disconnected) {
                // The microphone session was closed while this response was being read.
            } catch (LocalModelException failure) {
                write(output, Map.of("status", failure.status(), "error", failure.getMessage()));
            }
        };
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_NDJSON).header("X-Accel-Buffering","no")
                .header("Cache-Control","no-store").body(body);
    }

    private static void write(OutputStream output, Object event) {
        try {
            output.write(JSON.writeValueAsBytes(event));
            output.write('\n');
            output.flush();
        } catch (IOException disconnected) {
            throw new UncheckedIOException(disconnected);
        }
    }

    private TurnPreview prepare(ChatRequest request, String user, Consumer<String> transcribed) {
        ayla.monitoring.MonitoringContext.user(user);
        boolean live = Boolean.TRUE.equals(request.liveVoice());
        var selected = conversations.resolve(user, request.conversationId(), request.sessionId());
        String transcript = null;
        if (live) {
            if (media == null || request.audios() == null || request.audios().size() != 1)
                return fallback(selected.conversationId(), null);
            transcript = media.transcribeVoiceTurn(request.audios().getFirst());
            if (transcribed != null) transcribed.accept(transcript);
        }
        return fallback(selected.conversationId(), transcript);
    }

    private static TurnPreview fallback(UUID conversation, String transcript) {
        return new TurnPreview(false, conversation == null ? null : conversation.toString(), transcript,
                null, null, null, null, null);
    }
}
