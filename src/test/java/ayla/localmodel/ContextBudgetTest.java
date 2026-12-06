package ayla.localmodel;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.*;
import org.junit.jupiter.api.Test;

class ContextBudgetTest {
    @Test
    void keepsCurrentUserAndBoundsAllSerializedContext() {
        var input = new ArrayList<Map<String,Object>>();
        input.add(Map.of("role", "system", "content", "S".repeat(12_000)));
        for (int i = 0; i < 12; i++)
            input.add(Map.of("role", i % 2 == 0 ? "user" : "assistant", "content", ("H" + i).repeat(900)));
        input.add(Map.of("role", "user", "content", "pedido atual"));

        var result = ContextBudget.apply(input, 16_000, "test");
        int bytes=result.stream().mapToInt(item -> Objects.toString(item.get("content"), "")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8).length).sum();
        assertThat(bytes).isLessThanOrEqualTo(16_000);
        assertThat(result.getLast().get("content")).isEqualTo("pedido atual");
        assertThat(result.getFirst().get("role")).isEqualTo("system");
    }
}
