package ayla.voice;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.regex.Pattern;

/** Adjustments relative to the voice, speed and pitch selected by the account. */
public enum VoiceEmotion {
    NEUTRAL(100, 0), WARM(97, 3), HAPPY(106, 8), GENTLE(92, -4),
    CURIOUS(101, 5), SURPRISED(105, 9), SERIOUS(96, -5);

    private final int speedPercent;
    private final int pitchOffset;

    VoiceEmotion(int speedPercent, int pitchOffset) {
        this.speedPercent = speedPercent;
        this.pitchOffset = pitchOffset;
    }

    private static final Pattern MARKER = Pattern.compile(
            "\\[{1,2}\\h*AYLA_TONE\\h*:\\h*([A-Z]+)\\h*\\]{1,2}", Pattern.CASE_INSENSITIVE);
    public static VoiceEmotion fromReply(String reply, boolean lighthearted) {
        var marker = MARKER.matcher(reply.stripLeading());
        if (!marker.lookingAt()) return NEUTRAL;
        try {
            var emotion = valueOf(marker.group(1).toUpperCase(Locale.ROOT));
            return !lighthearted && (emotion == HAPPY || emotion == SURPRISED) ? NEUTRAL : emotion;
        } catch (IllegalArgumentException unknown) {
            return NEUTRAL;
        }
    }

    public static String clean(String reply) {
        return MARKER.matcher(reply).replaceAll("").strip();
    }

    public VoiceSettings apply(VoiceSettings settings) {
        if (this == NEUTRAL || settings == null || settings.speed() == null || settings.pitchHz() == null)
            return settings;
        var speed = settings.speed().multiply(BigDecimal.valueOf(speedPercent, 2))
                .setScale(2, RoundingMode.HALF_UP).max(new BigDecimal("0.75")).min(new BigDecimal("1.50"));
        return new VoiceSettings(settings.voice(), speed, Math.clamp(settings.pitchHz() + pitchOffset, -50, 50));
    }
}
