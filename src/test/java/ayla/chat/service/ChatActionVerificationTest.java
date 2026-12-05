package ayla.chat.service;

import ayla.chat.dto.ChatRequest;
import ayla.chat.session.ConversationService;
import ayla.finance.FinanceAgentLedger;
import ayla.localmodel.*;
import ayla.cluster.ClusterOperations;
import ayla.voice.DocumentText;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ChatActionVerificationTest {
    LocalModelClient client=mock(LocalModelClient.class);
    LocalModelClient.Turn inference=mock(LocalModelClient.Turn.class);
    AgentActionReceipts receipts=mock(AgentActionReceipts.class);
    UUID turn=UUID.randomUUID(),conversation=UUID.randomUUID();
    ChatService service;
    @BeforeEach void setup(){
        var settings=mock(AgentSettings.class);
        var conversations=mock(ConversationService.class);
        var ledger=mock(FinanceAgentLedger.class);
        var cluster=mock(ClusterOperations.class);
        when(cluster.chat(anyString(),any())).thenAnswer(call->((java.util.function.Supplier<?>)call.getArgument(1)).get());
        when(conversations.resolve(eq("alice"),any(),any())).thenReturn(new ConversationService.Selection(conversation,"session-a"));
        when(ledger.begin(eq("alice"),eq(conversation),anyString())).thenReturn(turn);
        when(client.start(anyString(),anyList(),anyString(),eq("alice"),eq("session-a"),eq(turn),anyBoolean())).thenReturn(inference);
        service=new ChatService(client,settings,conversations,ledger,null,null,null,new DocumentText());
        service.setCluster(cluster);
        service.setLocalTurnRouter(mock(LocalTurnRouter.class));
        service.setActionReceipts(receipts);
    }
    LocalModelClient.Reply answer(String text){return new LocalModelClient.Reply(text,1);}
    @Test void falseSuccessGetsOnlyOneCorrectionAndCanAskForMissingRequiredData(){
        String falseSuccess="Registro de despesa concluído: R$ 10,00 gasto hoje.";
        when(inference.answer(anyString(),any())).thenReturn(answer(falseSuccess),answer("Com o que você gastou os R$ 10?"));
        when(receipts.missingDomains("alice",turn,"gastei 10 reais hj",falseSuccess)).thenReturn(Set.of("finance"));
        assertThat(service.chat(new ChatRequest("gastei 10 reais hj",null),"alice").response()).contains("Com o que");
        verify(inference,times(2)).answer(anyString(),any());
    }
    @Test void twoInventedInvestmentConfirmationsAreBlockedWithoutAnInferenceLoop(){
        String falseSuccess="Resgate concluído: R$ 200,00 entrou na caixinha.";
        when(inference.answer(anyString(),any())).thenReturn(answer(falseSuccess));
        when(receipts.missingDomains("alice",turn,"tirei 200 reais da caixinha",falseSuccess)).thenReturn(Set.of("investment"));
        assertThatThrownBy(()->service.chat(new ChatRequest("tirei 200 reais da caixinha",null),"alice")).isInstanceOf(LocalModelException.class);
        verify(inference,times(2)).answer(anyString(),any());
    }
    @Test void verifiedActionAndOrdinaryConversationNeedOnlyTheOriginalInference(){
        when(inference.answer(anyString(),any())).thenReturn(answer("Registro de despesa concluído: R$ 10,00."));
        assertThat(service.chat(new ChatRequest("gastei 10 reais com café",null),"alice").response()).contains("concluído");
        verify(inference,times(1)).answer(anyString(),any());
    }
}
