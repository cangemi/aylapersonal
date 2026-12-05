package ayla.chat.session;

import ayla.localmodel.LocalModelException;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ConversationService {
    public record Selection(UUID conversationId, String sessionId) {}
    public record View(UUID conversationId, String sessionId, String title, java.time.Instant createdAt, boolean current) {}
    private final ChatUserRepository users;
    private final ChatConversationRepository conversations;
    public ConversationService(ChatUserRepository users, ChatConversationRepository conversations) {
        this.users = users; this.conversations = conversations;
    }
    @Transactional
    public Selection resolve(String userId, String conversationId, String sessionId) {
        ChatUser user = lock(userId);
        ChatConversation conversation;
        if (conversationId != null) {
            conversation = owned(userId, parseId(conversationId));
            if (sessionId != null && !sessionId.equals(conversation.getSessionId()))
                throw new LocalModelException(400, "conversationId e sessionId pertencem a conversas diferentes.");
        } else if (sessionId != null) {
            conversation = conversations.findBySessionIdAndUserId(sessionId, userId)
                    .orElseThrow(ConversationService::notFound);
        } else if (user.getCurrentConversationId() != null) {
            conversation = owned(userId, user.getCurrentConversationId());
        } else {
            conversation = create(user, "Conversa principal");
        }
        return new Selection(conversation.getId(),conversation.getSessionId());
    }
    @Transactional
    public View newConversation(String userId, String title) {
        var user = lock(userId);
        return view(create(user, title == null || title.isBlank() ? "Nova conversa" : title.trim()), user);
    }
    @Transactional
    public View newDetachedConversation(String userId, String title) {
        var user=lock(userId);
        var conversation=conversations.saveAndFlush(new ChatConversation(user.getUserId(),title));
        return view(conversation,user);
    }
    @Transactional
    public View activate(String userId, UUID id) {
        var user = lock(userId);
        var conversation = owned(userId, id);
        user.setCurrentConversationId(id);
        return view(conversation, user);
    }
    @Transactional
    public List<View> list(String userId) {
        var user = lock(userId);
        return conversations.findByUserIdOrderByCreatedAtDesc(userId).stream().map(c -> view(c, user)).toList();
    }
    private ChatUser lock(String userId) {
        users.ensureUser(userId);
        return users.lockUser(userId).orElseThrow(() -> new IllegalStateException("Usuário não encontrado após criação."));
    }
    private ChatConversation create(ChatUser user, String title) {
        var conversation = conversations.saveAndFlush(new ChatConversation(user.getUserId(), title));
        user.setCurrentConversationId(conversation.getId());
        return conversation;
    }
    private ChatConversation owned(String userId, UUID id) {
        return conversations.findByIdAndUserId(id, userId).orElseThrow(ConversationService::notFound);
    }
    private View view(ChatConversation conversation, ChatUser user) {
        return new View(conversation.getId(), conversation.getSessionId(), conversation.getTitle(),
                conversation.getCreatedAt(), conversation.getId().equals(user.getCurrentConversationId()));
    }
    private static UUID parseId(String id) {
        try { return UUID.fromString(id); }
        catch (IllegalArgumentException e) { throw new LocalModelException(400, "conversationId inválido."); }
    }
    private static LocalModelException notFound() { return new LocalModelException(404, "Conversa não encontrada para este usuário."); }
}
