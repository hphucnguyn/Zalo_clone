package com.example.zalo.common.model;

import java.util.List;

/** Direct conversations have a counterpart. Groups have a roster with member roles. */
public record ConversationDto(long id, String type, String name, UserDto counterpart, List<Member> members) {
    public ConversationDto {
        members = members == null ? List.of() : List.copyOf(members);
    }

    public ConversationDto(long id, String type, String name, UserDto counterpart) {
        this(id, type, name, counterpart, List.of());
    }

    public record Member(UserDto user, String role) { }
}
