package ayla.voice;

import java.security.Principal;
import java.util.List;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import ayla.chat.dto.ChatAudio;
import ayla.chat.session.ChatIdentity;
import ayla.localmodel.AgentSettings;
import ayla.localmodel.ChatProviderSettings;
import ayla.localmodel.LocalModelClient;
import ayla.localmodel.LocalModelException;

@RestController
@RequestMapping("/api/v1/me/agent")
@Tag(name = "Ayla", description = "Provedor do chat, personalidade e voz do usuário autenticado.")
public class MyAgentController {
    public static final String AUTHORIZED_AUDIO_STREAM = MyAgentController.class.getName()+".authorizedAudioStream";
    private final AgentSettings settings;
    private final VoiceSettingsService voice;
    private final LocalModelClient model;
    private final LocalAudioClient audio;
    private final ChatIdentity identity;
    private final SpeechText speechText;
    private final ChatProviderSettings providers;

    public MyAgentController(AgentSettings settings, VoiceSettingsService voice, LocalModelClient model,
                             LocalAudioClient audio, ChatIdentity identity, SpeechText speechText, ChatProviderSettings providers) {
        this.settings = settings;
        this.voice = voice;
        this.model = model;
        this.audio = audio;
        this.identity = identity;
        this.speechText = speechText;
        this.providers = providers;
    }

    public record Configuration(String provider, String model, String instructions) {}
    public record Update(@jakarta.validation.constraints.Size(max=4000) String instructions) {}

    @GetMapping("/configuration")
    public Configuration configuration(@Parameter(hidden = true) Principal p) {
        String user = identity.resolve(p);
        return configuration(settings.instructions(user));
    }

    @PutMapping("/configuration")
    public Configuration update(@Valid @RequestBody Update request, @Parameter(hidden = true) Principal p) {
        String user = identity.resolve(p);
        return configuration(settings.update(user, request.instructions()));
    }

    private Configuration configuration(String instructions) {
        return new Configuration("ollama", model.model(), instructions);
    }

    public record ProviderUpdate(String provider, String model,
                                 @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.WRITE_ONLY)
                                 String apiKey, boolean removeKey) {
        @Override public String toString() { return "ProviderUpdate[provider=" + provider + "]"; }
    }

    @GetMapping("/provider")
    public ChatProviderSettings.Status provider(@Parameter(hidden = true) Principal p) {
        return providers.localStatus(identity.resolve(p));
    }

    @PutMapping("/provider")
    public ChatProviderSettings.Status updateProvider(@RequestBody ProviderUpdate request, @Parameter(hidden = true) Principal p) {
        if (!"ollama".equals(request.provider()) || request.apiKey() != null)
            throw new LocalModelException(400, "O chat usa somente modelos locais do Ollama.");
        String user = identity.resolve(p);
        if (request.removeKey()) providers.save(user, "ollama", null, null, true);
        return providers.localStatus(user);
    }

    @GetMapping("/voice")
    public VoiceSettings voice(@Parameter(hidden = true) Principal p) { return voice.get(identity.resolve(p)); }
    @PutMapping("/voice")
    public VoiceSettings updateVoice(@Valid @RequestBody VoiceSettings request, @Parameter(hidden = true) Principal p) {
        return voice.update(identity.resolve(p), request);
    }
    public record Voice(String id, String name, String gender, String locale) {}

    @GetMapping("/voice/voices")
    public List<Voice> voices() {
        return List.of(new Voice(VoiceSettings.DEFAULT_VOICE, "Francisca · Edge TTS", "Female", "pt-BR"),
                new Voice("pt-BR-ThalitaMultilingualNeural", "Thalita · Edge TTS", "Female", "pt-BR"),
                new Voice("pt-BR-AntonioNeural", "Antônio · Edge TTS", "Male", "pt-BR"),
                new Voice("female-portuguese", "Feminina · Português · LFM3", "Female", "pt-BR"),
                new Voice("male-portuguese", "Masculina · Português · LFM3", "Male", "pt-BR"),
                new Voice("female-american-english", "Feminina · Inglês (EUA) · LFM3", "Female", "en-US"),
                new Voice("male-american-english", "Masculina · Inglês (EUA) · LFM3", "Male", "en-US"),
                new Voice("female-french", "Feminina · Francês · LFM3", "Female", "fr"),
                new Voice("male-french", "Masculina · Francês · LFM3", "Male", "fr"));
    }
    @PostMapping("/voice/preview")
    public ChatAudio preview(@Valid @RequestBody(required = false) VoiceSettings request, @Parameter(hidden = true) Principal p) {
        var settings = request == null ? voice.get(identity.resolve(p)) : request;
        String sample = settings.voice().endsWith("-american-english") ? "Hi! I'm Ayla. How does my voice sound?"
                : settings.voice().endsWith("-french") ? "Bonjour ! Je suis Ayla. Comment trouvez-vous ma voix ?"
                : "Oi! Que bom conversar com você. Vamos deixar essa voz do seu jeito?";
        return audio.speak(sample, settings, false);
    }
    public record SpeechRequest(@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max=6000) String text,
                                VoiceEmotion emotion) {}
    @PostMapping("/voice/speech")
    public ChatAudio speech(@Valid @RequestBody SpeechRequest request, @Parameter(hidden = true) Principal p) {
        String user=identity.resolve(p);
        return audio.speak(spokenText(request), spokenSettings(user, request.emotion()), false);
    }
    @PostMapping(path="/voice/speech-stream",produces="application/octet-stream")
    public org.springframework.http.ResponseEntity<org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody>
    speechStream(@Valid @RequestBody SpeechRequest request, @Parameter(hidden = true) Principal p,
                 jakarta.servlet.http.HttpServletRequest servletRequest) {
        String user=identity.resolve(p);
        String text=spokenText(request);
        servletRequest.setAttribute(AUTHORIZED_AUDIO_STREAM,Boolean.TRUE);
        org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody body=output->{
            var voice=spokenSettings(user, request.emotion());
            // Sentence-sized synthesis starts playback after the first
            // complete phrase and avoids one 70–90s synthesis request.
            for(String part:text.split("(?<=[.!?])\\s+")) {
                if(part.isBlank()) continue;
                try(var input=audio.pcm(part.strip(),voice)){
                    var buffer=new byte[4096];
                    for(int size;(size=input.read(buffer))!=-1;){
                        output.write(buffer,0,size);
                        output.flush();
                    }
                }
            }
        };
        return org.springframework.http.ResponseEntity.ok()
                .contentType(org.springframework.http.MediaType.APPLICATION_OCTET_STREAM)
                .header("X-Accel-Buffering","no").header("Cache-Control","no-store").body(body);
    }
    private VoiceSettings spokenSettings(String user, VoiceEmotion emotion) {
        return java.util.Objects.requireNonNullElse(emotion, VoiceEmotion.NEUTRAL).apply(voice.get(user));
    }

    private String spokenText(SpeechRequest request) {
        String text=SpeechText.withoutVoiceCues(request.text())
                .replaceAll("[\\p{So}\\p{Sk}\\uFE0E\\uFE0F\\u200D\\u20E3]","").strip();
        if(text.isBlank())throw new LocalModelException(400,"Informe um texto para falar.");
        return speechText.format(text);
    }
}
