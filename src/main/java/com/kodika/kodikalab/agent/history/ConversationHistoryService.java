package com.kodika.kodikalab.agent.history;

import com.kodika.kodikalab.agent.app.dto.AgentResponse;
import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.users.User;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Historial de conversaciones por persona. Toda lectura y escritura filtra por el dueño: la conversación de otra
 * persona se comporta como si no existiera (404), sin revelar que existe.
 */
@Service
public class ConversationHistoryService {
    private static final Logger log = LoggerFactory.getLogger(ConversationHistoryService.class);
    static final int MAX_TITLE = 120;
    private static final int TITLE_FROM_MESSAGE = 60;
    static final int MAX_PAGE_SIZE = 50;
    /** One long answer must not eat the whole budget of the history sent to the model. */
    private static final int MAX_CHARS_PER_MESSAGE = 1500;
    private static final String NOT_FOUND = "La conversación no existe";

    private final AgentConversationRepository conversations;
    private final AgentMessageRepository messages;
    private final ObjectMapper objectMapper;
    private final int turns;
    private final int maxChars;

    public ConversationHistoryService(AgentConversationRepository conversations, AgentMessageRepository messages,
                                      ObjectMapper objectMapper,
                                      @Value("${kodikalab.agent.history.turns:10}") int turns,
                                      @Value("${kodikalab.agent.history.max-chars:6000}") int maxChars) {
        this.conversations = conversations;
        this.messages = messages;
        this.objectMapper = objectMapper;
        this.turns = turns;
        this.maxChars = maxChars;
    }

    /** Parses an identifier from the client; anything that is not a UUID cannot name a conversation. */
    public static UUID parse(String id) {
        try {
            return UUID.fromString(id);
        } catch (IllegalArgumentException | NullPointerException invalid) {
            throw new NotFoundException(NOT_FOUND);
        }
    }

    @Transactional(readOnly = true)
    public ConversationDtos.Page list(User user, int page, int size) {
        var result = conversations.findByUserIdOrderByUpdatedAtDescIdDesc(user.getId(),
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE)));
        return new ConversationDtos.Page(result.getContent().stream().map(ConversationHistoryService::summary)
                .toList(), result.getNumber(), result.getSize(), result.getTotalElements(), result.getTotalPages());
    }

    @Transactional(readOnly = true)
    public ConversationDtos.Detail detail(User user, UUID id) {
        AgentConversation conversation = owned(user, id);
        List<ConversationDtos.MessageView> views = messages.findByConversationIdOrderByIdAsc(id).stream()
                .map(message -> new ConversationDtos.MessageView(message.getId(), message.getRole(),
                        message.getContent(), readPayload(message), message.getCreatedAt())).toList();
        return new ConversationDtos.Detail(conversation.getId(), conversation.getTitle(),
                conversation.getCreatedAt(), conversation.getUpdatedAt(), views);
    }

    @Transactional
    public ConversationDtos.Summary rename(User user, UUID id, String title) {
        AgentConversation conversation = owned(user, id);
        conversation.setTitle(title);
        return summary(conversations.save(conversation));
    }

    @Transactional
    public void delete(User user, UUID id) {
        AgentConversation conversation = owned(user, id);
        messages.deleteByConversationId(id);
        conversations.delete(conversation);
    }

    /** Fails with 404 when the conversation is not the user's, before any provider call is made. */
    @Transactional(readOnly = true)
    public void requireOwned(User user, UUID id) {
        owned(user, id);
    }

    /**
     * The last turns of a conversation, oldest first, as messages for the model. Bounded by turns and by characters,
     * dropping the oldest first.
     */
    @Transactional(readOnly = true)
    public List<Message> recentContext(UUID id) {
        List<AgentMessage> newestFirst = messages.findByConversationIdOrderByIdDesc(id,
                PageRequest.of(0, turns * 2));
        List<Message> context = new ArrayList<>();
        int budget = maxChars;
        for (AgentMessage stored : newestFirst) {
            String text = stored.getContent().length() > MAX_CHARS_PER_MESSAGE
                    ? stored.getContent().substring(0, MAX_CHARS_PER_MESSAGE) + "…" : stored.getContent();
            if (text.length() > budget) {
                break;
            }
            budget -= text.length();
            context.add(stored.getRole() == MessageRole.USER ? new UserMessage(text) : new AssistantMessage(text));
        }
        Collections.reverse(context);
        // A history must open with a user turn, or an orphan answer would confuse the model.
        while (!context.isEmpty() && !(context.getFirst() instanceof UserMessage)) {
            context.removeFirst();
        }
        return List.copyOf(context);
    }

    /** Saves one exchange, creating the conversation when {@code id} is new. */
    @Transactional
    public void record(User user, UUID id, String userMessage, AgentResponse response) {
        OffsetDateTime now = OffsetDateTime.now();
        AgentConversation conversation = conversations.findByIdAndUserId(id, user.getId()).orElse(null);
        if (conversation == null) {
            conversation = new AgentConversation();
            conversation.setId(id);
            conversation.setUser(user);
            conversation.setTitle(titleFrom(userMessage));
            conversation.setCreatedAt(now);
        }
        conversation.setUpdatedAt(now);
        conversations.save(conversation);
        messages.save(message(conversation, MessageRole.USER, userMessage, null, now));
        messages.save(message(conversation, MessageRole.ASSISTANT, response.message(), writePayload(response), now));
    }

    static String titleFrom(String message) {
        String flat = message.replaceAll("\\s+", " ").strip();
        return flat.length() <= TITLE_FROM_MESSAGE ? flat : flat.substring(0, TITLE_FROM_MESSAGE).stripTrailing() + "…";
    }

    private AgentConversation owned(User user, UUID id) {
        return conversations.findByIdAndUserId(id, user.getId()).orElseThrow(() -> new NotFoundException(NOT_FOUND));
    }

    private static AgentMessage message(AgentConversation conversation, MessageRole role, String content,
                                        String payload, OffsetDateTime at) {
        AgentMessage message = new AgentMessage();
        message.setConversation(conversation);
        message.setRole(role);
        message.setContent(content);
        message.setPayload(payload);
        message.setCreatedAt(at);
        return message;
    }

    private static ConversationDtos.Summary summary(AgentConversation conversation) {
        return new ConversationDtos.Summary(conversation.getId(), conversation.getTitle(),
                conversation.getCreatedAt(), conversation.getUpdatedAt());
    }

    private String writePayload(AgentResponse response) {
        return objectMapper.writeValueAsString(response);
    }

    private AgentResponse readPayload(AgentMessage message) {
        if (message.getPayload() == null) {
            return null;
        }
        try {
            return objectMapper.readValue(message.getPayload(), AgentResponse.class);
        } catch (RuntimeException unreadable) {
            log.warn("A stored assistant payload could not be read; the text is returned alone");
            return null;
        }
    }
}
