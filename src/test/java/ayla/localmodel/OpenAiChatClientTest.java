package ayla.localmodel;

import ayla.monitoring.AiUsageService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class OpenAiChatClientTest {
    @Test void sendsEachAccountsOwnKeyAndRecordsOnlyUsage() {
        var builder = RestClient.builder().baseUrl("https://api.openai.com");
        var server = MockRestServiceServer.bindTo(builder).build();
        var usage = mock(AiUsageService.class);
        var client = new OpenAiChatClient(usage, builder.build());
        for (String user : List.of("alice", "bob")) {
            String key = "sk-test-" + user;
            server.expect(requestTo("https://api.openai.com/v1/chat/completions"))
                    .andExpect(header("Authorization", "Bearer " + key))
                    .andExpect(request -> {
                        String body = ((org.springframework.mock.http.client.MockClientHttpRequest) request).getBodyAsString();
                        assertThat(body).contains("\"model\":\"model-" + user + "\"", "\"store\":false").doesNotContain(key);
                    })
                    .andRespond(withSuccess("""
                            {"choices":[{"message":{"role":"assistant","content":"Oi!"}}],
                             "usage":{"prompt_tokens":12,"completion_tokens":3}}
                            """, MediaType.APPLICATION_JSON));
        }
        for (String user : List.of("alice", "bob")) {
            var response = client.answer(new ChatProviderSettings.Connection("model-" + user, "sk-test-" + user),
                    List.of(Map.of("role", "user", "content", "Oi")), List.of(), user);
            assertThat(response.get("content")).isEqualTo("Oi!");
            verify(usage).record(eq(user), eq("openai"), eq("model-" + user), eq("CHAT"),
                    eq(Map.of("prompt_eval_count", 12, "eval_count", 3)), eq(200), anyLong());
        }
        server.verify();
    }
}
