package ayla.voice;

import ayla.chat.dto.ChatAudio;
import ayla.localmodel.LocalModelException;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.json.JsonMapper;

@Component
public class LocalAudioClient {
    private static final Logger LOG = LoggerFactory.getLogger(LocalAudioClient.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final RestClient client;

    public LocalAudioClient(@Value("${ayla.voice.base-url:http://127.0.0.1:8091}") String baseUrl) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(180));
        client = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    public String transcribe(ChatAudio audio) {
        try {
            String text = postJson("/transcribe",
                    Map.of("mimeType", audio.mimeType(), "data", audio.data()), String.class);
            if (text == null || text.isBlank()) throw new LocalModelException(422, "Não consegui entender o áudio. Pode falar de novo?");
            return text.strip();
        } catch (HttpClientErrorException error) {
            if (error.getStatusCode().value() == 422)
                throw new LocalModelException(422, "Não consegui entender o áudio. Pode falar de novo?");
            throw new LocalModelException(502, "O Ollama recusou a transcrição local.");
        } catch (RestClientException error) {
            logFailure("transcrição", error);
            throw new LocalModelException(503, "A transcrição local está indisponível.");
        }
    }

    public ChatAudio speak(String text, VoiceSettings settings, boolean whatsapp) {
        return speak(text, settings, whatsapp, false);
    }

    public ChatAudio speak(String text, VoiceSettings settings, boolean whatsapp, boolean chuckle) {
        String format = whatsapp ? "ogg" : "wav";
        return new ChatAudio("audio/" + format, Base64.getEncoder().encodeToString(synthesize(text, settings, format, chuckle)));
    }

    public InputStream pcm(String text, VoiceSettings settings) {
        return new ByteArrayInputStream(synthesize(text, settings, "pcm", false));
    }

    private byte[] synthesize(String text, VoiceSettings settings, String format, boolean chuckle) {
        try {
            String safeText = text == null ? "" : SpeechText.withoutVoiceCues(text);
            if (safeText.length() > 6000) safeText = safeText.substring(0, 6000);
            String safeVoice = settings == null || settings.voice() == null ? VoiceSettings.DEFAULT_VOICE : settings.voice();
            double safeSpeed = settings == null || settings.speed() == null ? 1.0 : settings.speed().doubleValue();
            safeSpeed = Math.max(0.75, Math.min(1.50, safeSpeed));
            int safePitch = settings == null || settings.pitchHz() == null ? 0 : settings.pitchHz();
            safePitch = Math.max(-50, Math.min(50, safePitch));
            byte[] audio = postJson("/speak", Map.of("text", safeText, "voice", safeVoice,
                    "speed", safeSpeed, "pitchHz", safePitch, "format", format, "chuckle", chuckle), byte[].class);
            validateAudio(audio, format);
            return audio;
        } catch (RestClientException error) {
            logFailure("síntese", error);
            throw new LocalModelException(503, "A síntese de voz local está indisponível.");
        }
    }

    private <T> T postJson(String path, Map<String, ?> payload, Class<T> responseType) {
        // O serviço local-audio lê o corpo pelo Content-Length.
        byte[] body = JSON.writeValueAsBytes(payload);
        return client.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                .contentLength(body.length).body(body).retrieve().body(responseType);
    }

    private static void validateAudio(byte[] audio, String format) {
        if (audio == null || audio.length < 2)
            throw new LocalModelException(502, "A síntese de voz retornou um áudio vazio.");
        boolean valid=switch(format) {
            case "wav" -> audio.length>=12 && audio[0]=='R' && audio[1]=='I' && audio[2]=='F' && audio[3]=='F'
                    && audio[8]=='W' && audio[9]=='A' && audio[10]=='V' && audio[11]=='E';
            case "ogg" -> audio.length>=4 && audio[0]=='O' && audio[1]=='g' && audio[2]=='g' && audio[3]=='S';
            case "pcm" -> (audio.length&1)==0;
            default -> false;
        };
        if(!valid) throw new LocalModelException(502,"A síntese de voz retornou dados inválidos.");
    }

    private static void logFailure(String operation, RestClientException error) {
        String detail = error instanceof RestClientResponseException response
                ? "HTTP " + response.getStatusCode().value()
                : error.getMostSpecificCause().getClass().getSimpleName();
        LOG.warn("Falha de {} no serviço local-audio. detalhe={}", operation, detail);
    }
}
