package ayla.localmodel;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class ChatProviderSettings {
    private final JdbcTemplate jdbc;
    private final SecretKeySpec encryptionKey;
    private final SecureRandom random = new SecureRandom();

    public ChatProviderSettings(JdbcTemplate jdbc, @Value("${ayla.openai.encryption-key:}") String key) {
        this.jdbc = jdbc;
        byte[] decoded = Base64.getDecoder().decode(key.strip());
        if (decoded.length != 0 && decoded.length != 32)
            throw new IllegalArgumentException("AYLA_OPENAI_ENCRYPTION_KEY deve conter 32 bytes em Base64.");
        encryptionKey = decoded.length == 0 ? null : new SecretKeySpec(decoded, "AES");
    }

    public record Status(String provider, String openaiModel, boolean keySaved, boolean available) {}

    // Keep credentials out of record toString(), public DTOs and telemetry.
    static final class Connection {
        final String model;
        final String key;

        Connection(String model, String key) {
            this.model = model;
            this.key = key;
        }
    }

    public Status status(String user) {
        return jdbc.query("select openai_enabled,openai_model from account_chat_provider where user_id=?",
                (row, n) -> new Status(row.getBoolean(1) ? "openai" : "ollama", row.getString(2), true, encryptionKey != null), user)
                .stream().findFirst().orElse(new Status("ollama", "", false, encryptionKey != null));
    }

    public Status localStatus(String user) {
        return new Status("ollama", "", status(user).keySaved(), false);
    }

    public Status save(String user, String provider, String model, String apiKey, boolean removeKey) {
        if ("ollama".equals(provider)) {
            if (removeKey) jdbc.update("delete from account_chat_provider where user_id=?", user);
            else jdbc.update("update account_chat_provider set openai_enabled=false where user_id=?", user);
            return status(user);
        }
        if (!"openai".equals(provider) || removeKey || model == null || !model.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,149}"))
            throw new LocalModelException(400, "Escolha um modelo válido para a OpenAI.");
        if (encryptionKey == null) throw unavailable();
        if (apiKey == null || apiKey.isBlank()) {
            int saved = jdbc.update("update account_chat_provider set openai_enabled=true,openai_model=? where user_id=?", model, user);
            if (saved == 0) throw new LocalModelException(400, "Informe a chave de API da sua conta OpenAI.");
        } else {
            String secret = apiKey.strip();
            if (!secret.matches("[A-Za-z0-9_-]{10,512}"))
                throw new LocalModelException(400, "Confira o formato da sua chave da OpenAI.");
            jdbc.update("""
                    insert into account_chat_provider(user_id,openai_enabled,openai_model,openai_key_encrypted)
                    values (?,true,?,?)
                    on conflict (user_id) do update set openai_enabled=true,
                    openai_model=excluded.openai_model,openai_key_encrypted=excluded.openai_key_encrypted
                    """, user, model, seal(user, secret));
        }
        return status(user);
    }

    Connection connection(String user) {
        return jdbc.query("""
                select openai_model,openai_key_encrypted from account_chat_provider
                where user_id=? and openai_enabled=true
                """, (row,n) -> new Connection(row.getString(1), open(user, row.getString(2))), user)
                .stream().findFirst().orElse(null);
    }

    private String seal(String user, String secret) {
        byte[] iv = new byte[12];
        random.nextBytes(iv);
        try {
            byte[] ciphertext = cipher(Cipher.ENCRYPT_MODE, user, iv).doFinal(secret.getBytes(StandardCharsets.UTF_8));
            byte[] packed = Arrays.copyOf(iv, iv.length + ciphertext.length);
            System.arraycopy(ciphertext, 0, packed, iv.length, ciphertext.length);
            return Base64.getEncoder().encodeToString(packed);
        } catch (GeneralSecurityException error) {
            throw unavailable();
        }
    }

    private String open(String user, String secret) {
        if (encryptionKey == null) throw unavailable();
        try {
            byte[] packed = Base64.getDecoder().decode(secret);
            return new String(cipher(Cipher.DECRYPT_MODE, user, Arrays.copyOf(packed, 12))
                    .doFinal(packed, 12, packed.length - 12), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException error) {
            throw new LocalModelException(503, "Não consegui abrir a chave da OpenAI. Cadastre a chave novamente.");
        }
    }

    private Cipher cipher(int mode, String user, byte[] iv) throws GeneralSecurityException {
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, encryptionKey, new GCMParameterSpec(128, iv));
        cipher.updateAAD(user.getBytes(StandardCharsets.UTF_8));
        return cipher;
    }

    private static LocalModelException unavailable() {
        return new LocalModelException(503, "A integração com a OpenAI precisa ser ativada no servidor.");
    }
}
