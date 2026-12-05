package ayla.chat.session;

import java.util.Map;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import ayla.localmodel.LocalModelException;

@org.springframework.stereotype.Service
public class ConversationContextBridge {
    private final ConversationContext context;
    public ConversationContextBridge(ConversationContext context){this.context=context;}
    public record Search(@NotBlank @Size(max=300) String query) {}
    public Object history(String session,@Valid Search input){
        var scope=context.requireCollect(session);
        ayla.monitoring.MonitoringContext.user(scope.userId());
        return Map.of("items",context.history(scope,input.query()),"referenceOnly",true);
    }
    public Object search(String session,
                         @Valid Search input) {
        var scope=context.requirePrimary(session);
        ayla.monitoring.MonitoringContext.user(scope.userId());
        return Map.of("items",context.search(scope,input.query()));
    }
}
