package ayla.chat.queue;

import ayla.chat.service.ChatService;
import ayla.chat.session.ConversationService;
import ayla.cluster.ClusterOperations;
import ayla.cluster.OperationBusyException;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;

class ChatQueueSessionRecoveryTest {
    @Test void onlyReleasesReviewedConversationsWithoutAnActiveWorker(){
        var store=mock(ChatQueueStore.class);var cluster=mock(ClusterOperations.class);
        UUID paused=UUID.randomUUID(),ready=UUID.randomUUID();
        when(store.blockedConversations()).thenReturn(List.of(
            Map.of("user_id","alice","conversation_id",paused),
            Map.of("user_id","alice","conversation_id",ready)));
        when(cluster.exclusive(eq("chat:"+paused),any())).thenThrow(new OperationBusyException(409,"Busy"));
        when(cluster.exclusive(eq("chat:"+ready),any()))
            .thenAnswer(call->((java.util.function.Supplier<?>)call.getArgument(1)).get());
        var service=new ChatQueueService(store,mock(ConversationService.class),mock(ChatService.class),1);
        service.setCluster(cluster);
        try {
            service.maintain();
            verify(store,never()).releaseReviewed("alice",paused);
            verify(store).releaseReviewed("alice",ready);
        } finally {service.shutdown();}
    }
}
