package ayla.chat.session;

import ayla.localmodel.LocalModelException;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Service;

@Service
public class ConversationHistory {
    private final ConversationService conversations;
    private final ProactiveMessageService history;

    public ConversationHistory(ConversationService conversations, ProactiveMessageService history) {
        this.conversations = conversations;
        this.history = history;
    }
    public record Attachment(String name,String kind) {}
    public record Message(String id,String role,String text,List<Attachment> files,Instant createdAt,UUID jobId,Map<String,Object> availability,boolean retryable) {
        public Message(String id,String role,String text,List<Attachment> files,Instant createdAt,UUID jobId){this(id,role,text,files,createdAt,jobId,null,false);}
        public Message(String id,String role,String text,List<Attachment> files) { this(id,role,text,files,null,null); }
        public Message(String id,String role,String text,List<Attachment> files,Instant createdAt) { this(id,role,text,files,createdAt,null); }
    }
    public record Page(List<Message> items,boolean hasMore,int nextOffset) {}
    public Page list(String user, UUID conversation, int limit, int offset) {
        if (limit < 1 || limit > 200 || offset < 0 || offset > 1_000_000)
            throw new LocalModelException(400, "Paginação de mensagens inválida.");
        conversations.resolve(user, conversation.toString(), null);
        var messages = history.page(user, conversation, limit + 1, offset);
        int count = Math.min(limit, messages.size());
        return new Page(List.copyOf(messages.subList(0, count).reversed()), messages.size() > limit, offset + count);
    }
}
