package io.github.vinnyyv.queryforge.memory;

import io.github.vinnyyv.queryforge.config.AgentProperties;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Conversation memory: persisted in MySQL with a sliding window.
 * Each turn stores only the user question and the final assistant answer; when injecting into the model the most recent
 * windowSize messages are used and older history is dropped (window truncation). Summarisation is left as a future improvement.
 */
@Service
public class ConversationService {

    private final ConversationRepository conversationRepository;
    private final ChatMessageRepository messageRepository;
    private final AgentProperties props;

    public ConversationService(ConversationRepository conversationRepository,
                               ChatMessageRepository messageRepository,
                               AgentProperties props) {
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.props = props;
    }

    /** Creates a conversation when the id is empty or unknown (title = first 32 characters of the first question) and returns its id */
    @Transactional
    public String getOrCreate(String conversationId, String firstQuestion) {
        if (conversationId != null && !conversationId.isBlank()
                && conversationRepository.existsById(conversationId)) {
            return conversationId;
        }
        String title = firstQuestion.length() > 32 ? firstQuestion.substring(0, 32) : firstQuestion;
        ConversationEntity conversation = new ConversationEntity(UUID.randomUUID().toString(), title);
        conversationRepository.save(conversation);
        return conversation.getId();
    }

    /** Loads the most recent windowSize messages as Spring AI messages (oldest first) for the ReAct loop */
    @Transactional(readOnly = true)
    public List<Message> loadHistory(String conversationId) {
        List<ChatMessageEntity> recent = messageRepository.findByConversationIdOrderByIdDesc(
                conversationId, PageRequest.of(0, props.memory().windowSize()));
        Collections.reverse(recent);
        List<Message> messages = new ArrayList<>(recent.size());
        for (ChatMessageEntity m : recent) {
            messages.add("user".equals(m.getRole())
                    ? new org.springframework.ai.chat.messages.UserMessage(m.getContent())
                    : new AssistantMessage(m.getContent()));
        }
        return messages;
    }

    /** Saves the question and answer as a pair after a turn and refreshes the conversation's update time */
    @Transactional
    public void appendTurn(String conversationId, String question, String answer) {
        messageRepository.save(new ChatMessageEntity(conversationId, "user", question));
        messageRepository.save(new ChatMessageEntity(conversationId, "assistant", answer));
        conversationRepository.findById(conversationId).ifPresent(c -> {
            c.touch();
            conversationRepository.save(c);
        });
    }
}
