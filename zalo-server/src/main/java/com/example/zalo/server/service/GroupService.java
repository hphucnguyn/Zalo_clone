package com.example.zalo.server.service;

import com.example.zalo.common.model.ConversationDto;
import com.example.zalo.common.model.UserDto;
import com.example.zalo.common.util.TimeUtil;
import com.example.zalo.server.repository.ConversationRepository;
import com.example.zalo.server.repository.UserRepository;
import com.example.zalo.server.security.InputValidator;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Group membership rules: creator owns the group; only the owner may add or remove others. */
public final class GroupService {

    private final ConversationRepository conversations;
    private final UserRepository users;

    public GroupService(ConversationRepository conversations, UserRepository users) {
        this.conversations = Objects.requireNonNull(conversations, "conversations must not be null");
        this.users = Objects.requireNonNull(users, "users must not be null");
    }

    public ConversationDto create(UserDto owner, String name) {
        String validName = validateName(name);
        long id = conversations.createGroup(owner.id(), validName, TimeUtil.nowEpochMillis());
        return new ConversationDto(id, "GROUP", validName, null, List.of(new ConversationDto.Member(owner, "OWNER")));
    }

    public ConversationDto create(UserDto owner, String name, List<Long> memberIds) {
        String validName = validateName(name);
        Set<Long> selected = Set.copyOf(memberIds);
        if (validName.length() > 60 || selected.size() < 2 || selected.size() != memberIds.size()
                || selected.contains(owner.id())) {
            throw new IllegalArgumentException("A group requires a name of up to 60 characters and at least two distinct friends");
        }
        List<UserDto> friends = users.findFriends(owner.id()).stream().filter(user -> selected.contains(user.id())).toList();
        if (friends.size() != selected.size()) {
            throw new IllegalArgumentException("All initial members must be friends of the group creator");
        }
        long id = conversations.createGroup(owner.id(), validName, TimeUtil.nowEpochMillis(), memberIds);
        List<ConversationDto.Member> members = new ArrayList<>();
        members.add(new ConversationDto.Member(owner, "OWNER"));
        friends.forEach(friend -> members.add(new ConversationDto.Member(friend, "MEMBER")));
        return new ConversationDto(id, "GROUP", validName, null, members);
    }

    public UserDto addMember(UserDto actor, long groupId, String username) {
        requireOwner(actor, groupId);
        UserDto member = users.findPublicByUsername(InputValidator.username(username))
                .orElseThrow(() -> new IllegalArgumentException("User was not found"));
        if (!conversations.addGroupMember(groupId, member.id(), TimeUtil.nowEpochMillis())) {
            throw new IllegalArgumentException("User is already a group member");
        }
        return member;
    }

    public void removeMember(UserDto actor, long groupId, long userId) {
        requireOwner(actor, groupId);
        if (userId == actor.id()) throw new IllegalArgumentException("Owner cannot remove themselves; use leave after ownership transfer");
        if (!conversations.removeGroupMember(groupId, userId)) {
            throw new IllegalArgumentException("Not a group member");
        }
    }

    public void leave(UserDto member, long groupId) {
        if (!conversations.isGroup(groupId) || conversations.isOwner(groupId, member.id())
                || !conversations.removeGroupMember(groupId, member.id())) {
            throw new IllegalArgumentException("Cannot leave this group");
        }
    }

    private void requireOwner(UserDto actor, long groupId) {
        if (!conversations.isGroup(groupId) || !conversations.isOwner(groupId, actor.id())) {
            throw new UnauthorizedGroupException();
        }
    }

    private static String validateName(String name) {
        String valid = name == null ? "" : name.trim();
        if (valid.isEmpty() || valid.length() > 100) throw new IllegalArgumentException("Invalid group name");
        return valid;
    }

    public static final class UnauthorizedGroupException extends RuntimeException { }
}
