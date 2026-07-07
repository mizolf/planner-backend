package com.mcesnik.planner_backend.mapper;

import com.mcesnik.planner_backend.model.ChatMessage;
import com.mcesnik.planner_backend.responses.ChatMessageResponse;
import org.springframework.stereotype.Component;

@Component
public class ChatMessageMapper {

    public ChatMessageResponse toResponse(ChatMessage m) {
        // sender is null when the author's account has been deleted;
        // the frontend renders a "Deleted user" placeholder
        return ChatMessageResponse.builder()
                .id(m.getId())
                .senderId(m.getSender() != null ? m.getSender().getId() : null)
                .senderName(m.getSender() != null ? m.getSender().getFullName() : null)
                .content(m.getContent())
                .createdAt(m.getCreatedAt())
                .edited(m.isEdited())
                .build();
    }
}
