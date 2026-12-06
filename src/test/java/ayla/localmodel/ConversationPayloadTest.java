package ayla.localmodel;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;
import tools.jackson.databind.json.JsonMapper;

class ConversationPayloadTest {
    @Test void naturalConversationAndPlanningUseSeparateWireContracts() throws Exception {
        var captured=new AtomicReference<Map>();
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/api/chat", exchange->{
            captured.set(JsonMapper.builder().build().readValue(exchange.getRequestBody().readAllBytes(),Map.class));
            byte[] response="{\"message\":{\"content\":\"Tudo bem!\"}}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type","application/json");
            exchange.sendResponseHeaders(200,response.length);
            exchange.getResponseBody().write(response);exchange.close();
        });
        server.start();
        try {
            var cluster=mock(ayla.cluster.ClusterOperations.class);
            when(cluster.inference(any())).thenAnswer(call->((Supplier<?>)call.getArgument(0)).get());
            var client=new LocalModelClient("http://127.0.0.1:"+server.getAddress().getPort(),"lfm3:1.7b","lfm3:1.7b","",4096,8192,16000,3,30,30,"30m",
                    mock(LocalTools.class),mock(ToolCallTrace.class),mock(ayla.monitoring.AiUsageService.class),cluster);
            assertThat(client.converse("user","Responda em texto simples.",List.of(),"Tudo bem?")).isEqualTo("Tudo bem!");
            assertThat(captured.get()).doesNotContainKeys("format","tools","tool_choice");
            client.complete("user","Classifique em JSON.",List.of(),"Oi",false);
            assertThat(captured.get()).containsEntry("format","json");
            var turn=client.start("Sistema",List.of(),"Quanto gastei?","user","session",null,false);
            var request=turn.getClass().getDeclaredMethod("request",List.class,int.class);
            request.setAccessible(true);
            assertThatCode(()->request.invoke(turn,List.of(Map.of("role","user","content","Consulta")),64)).doesNotThrowAnyException();
        } finally {server.stop(0);}
    }
}
