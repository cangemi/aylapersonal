package ayla.localmodel;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.assertj.core.api.Assertions.*;

@Testcontainers(disabledWithoutDocker = true)
class ChatProviderSettingsDatabaseTest {
    @Container static final PostgreSQLContainer database = new PostgreSQLContainer("postgres:17-alpine");

    @Test void keepsCredentialsScopedAndAllowsReturningToLocal() throws Exception {
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword()));
        jdbc.execute("create table chat_users(user_id varchar(255) primary key)");
        try (var migration = getClass().getResourceAsStream("/db/migration/V64__account_chat_provider.sql")) {
            jdbc.execute(new String(migration.readAllBytes(), StandardCharsets.UTF_8));
        }
        var settings = new ChatProviderSettings(jdbc, Base64.getEncoder().encodeToString(new byte[32]));
        String alice = "provider-" + UUID.randomUUID(), bob = "provider-" + UUID.randomUUID();
        jdbc.update("insert into chat_users(user_id) values (?),(?)", alice, bob);
        settings.save(alice, "openai", "gpt-test", "sk-alice-test", false);
        assertThat(settings.connection(alice).key).isEqualTo("sk-alice-test");
        assertThat(settings.connection(bob)).isNull();
        assertThat(settings.status(bob).keySaved()).isFalse();
        assertThatThrownBy(() -> settings.save(bob, "openai", "gpt-test", "", false))
                .isInstanceOf(LocalModelException.class);

        settings.save(bob, "openai", "gpt-test", "sk-bob-test", false);
        var cipher = jdbc.queryForObject("select openai_key_encrypted from account_chat_provider where user_id=?",
                String.class, alice);
        assertThat(cipher).doesNotContain("sk-alice-test");
        jdbc.update("update account_chat_provider set openai_key_encrypted=? where user_id=?", cipher, bob);
        assertThatThrownBy(() -> settings.connection(bob)).isInstanceOf(LocalModelException.class);

        assertThat(settings.save(alice, "ollama", null, null, false).keySaved()).isTrue();
        assertThat(settings.connection(alice)).isNull();
        assertThat(settings.save(alice, "ollama", null, null, true).keySaved()).isFalse();
    }
}
