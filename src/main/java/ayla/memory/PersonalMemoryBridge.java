package ayla.memory;

import java.util.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import ayla.localmodel.LocalModelException;
import ayla.memory.PersonalMemory.Fact;

@org.springframework.stereotype.Service
public class PersonalMemoryBridge {
    private final PersonalMemoryService memory;
    private final JdbcTemplate jdbc;
    private final ayla.chat.session.ConversationContext context;
    public PersonalMemoryBridge(PersonalMemoryService memory,JdbcTemplate jdbc) {
        this.memory=memory;this.jdbc=jdbc;this.context=new ayla.chat.session.ConversationContext(jdbc);
    }
    public record Command(@Size(min=1,max=8) List<@NotNull @Valid Fact> facts,
                          @Size(max=1000) String query,UUID id) {}
    @Transactional
    public Object execute(String session,
                          String operation,@Valid Command command) {
        var scope="save".equals(operation)?context.requireCollect(session):context.requirePersonalMemory(session);
        String user=scope.userId();
        ayla.monitoring.MonitoringContext.user(user);
        return switch(operation) {
            case "save" -> {
                if(command.facts()==null || command.facts().isEmpty()) throw new LocalModelException(400,"Informe os fatos a guardar.");
                yield memory.save(user,scope.conversationId(),command.facts());
            }
            case "search" -> memory.search(user,command.query(),12);
            case "delete" -> {
                if(command.id()==null) throw new LocalModelException(400,"Consulte a lembrança antes de apagar.");
                memory.delete(user,command.id()); yield Map.of("deleted",true);
            }
            default -> throw new LocalModelException(404,"Operação não encontrada.");
        };
    }
}
