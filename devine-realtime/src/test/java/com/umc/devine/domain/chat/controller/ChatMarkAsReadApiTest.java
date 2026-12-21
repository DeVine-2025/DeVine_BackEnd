package com.umc.devine.domain.chat.controller;

import com.umc.devine.domain.chat.entity.ChatMessage;
import com.umc.devine.domain.chat.entity.ChatRoom;
import com.umc.devine.domain.chat.repository.ChatMessageRepository;
import com.umc.devine.domain.chat.repository.ChatRoomRepository;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.global.security.ClerkPrincipal;
import com.umc.devine.support.IntegrationTestSupport;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** PATCH /api/v1/chat/rooms/{roomId}/read 가 상대가 보낸 메시지만 읽음 처리하고 남은 안 읽은 방 수를 응답하는지 확인한다. */
@AutoConfigureMockMvc
class ChatMarkAsReadApiTest extends IntegrationTestSupport {

    private static final long NO_SUCH_ROOM_ID = Long.MAX_VALUE;

    @Autowired private MockMvc mockMvc;
    @Autowired private MemberRepository memberRepository;
    @Autowired private ChatRoomRepository chatRoomRepository;
    @Autowired private ChatMessageRepository chatMessageRepository;
    @Autowired private EntityManager em;

    private Member me;
    private Member other;
    private Member third;
    private Authentication myAuth;

    @BeforeEach
    void setUp() {
        me = saveMember("clerk_chat_read_me", "chatreadme", MemberMainType.PM);
        other = saveMember("clerk_chat_read_other", "chatreadother", MemberMainType.DEVELOPER);
        third = saveMember("clerk_chat_read_third", "chatreadthird", MemberMainType.DEVELOPER);
        myAuth = authOf(me);
    }

    @Test
    @DisplayName("상대가 보낸 안 읽은 메시지만 읽음 처리되고, 내가 보낸 메시지는 그대로다")
    void marksOnlyOtherMembersMessages() throws Exception {
        ChatRoom room = saveRoom(me, other);
        ChatMessage fromOther1 = saveMessage(room, other, "상대 메시지 1");
        ChatMessage fromOther2 = saveMessage(room, other, "상대 메시지 2");
        ChatMessage fromMe = saveMessage(room, me, "내 메시지");

        mockMvc.perform(patch("/api/v1/chat/rooms/{roomId}/read", room.getId()).with(authentication(myAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("CHAT200_3"));

        assertThat(reload(fromOther1).getIsRead()).isTrue();
        assertThat(reload(fromOther1).getReadAt()).isNotNull();
        assertThat(reload(fromOther2).getIsRead()).isTrue();
        assertThat(reload(fromMe).getIsRead()).isFalse();
        assertThat(reload(fromMe).getReadAt()).isNull();
    }

    @Test
    @DisplayName("다른 방의 안 읽은 메시지는 그대로 두고, 응답의 unreadRoomCount는 남은 안 읽은 방 수와 같다")
    void respondsRemainingUnreadRoomCount() throws Exception {
        ChatRoom readRoom = saveRoom(me, other);
        ChatRoom unreadRoom = saveRoom(me, third);
        saveMessage(readRoom, other, "읽을 방 메시지");
        // 상대가 아직 안 읽은 내 메시지는 내 안 읽은 방 수에 들어가지 않는다.
        saveMessage(readRoom, me, "내가 보낸 메시지");
        ChatMessage untouched = saveMessage(unreadRoom, third, "안 읽을 방 메시지");
        // 메시지 수가 아니라 방 수를 세는지 구분되도록, 한 방에 안 읽은 메시지를 두 개 둔다.
        saveMessage(unreadRoom, third, "안 읽을 방 메시지 2");
        // 내가 속하지 않은 방의 안 읽은 메시지도 세지 않는다.
        saveMessage(saveRoom(other, third), third, "다른 사람들 방 메시지");

        mockMvc.perform(get("/api/v1/chat/unread-count").with(authentication(myAuth)))
                .andExpect(jsonPath("$.result.unreadRoomCount").value(2));

        mockMvc.perform(patch("/api/v1/chat/rooms/{roomId}/read", readRoom.getId()).with(authentication(myAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.unreadRoomCount").value(1));

        assertThat(reload(untouched).getIsRead()).isFalse();
        mockMvc.perform(get("/api/v1/chat/unread-count").with(authentication(myAuth)))
                .andExpect(jsonPath("$.result.unreadRoomCount").value(1));

        mockMvc.perform(patch("/api/v1/chat/rooms/{roomId}/read", unreadRoom.getId()).with(authentication(myAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.unreadRoomCount").value(0));
    }

    @Test
    @DisplayName("없는 방이면 404 CHAT_ROOM_NOT_FOUND를 응답한다")
    void roomNotFound() throws Exception {
        mockMvc.perform(patch("/api/v1/chat/rooms/{roomId}/read", NO_SUCH_ROOM_ID).with(authentication(myAuth)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.isSuccess").value(false))
                .andExpect(jsonPath("$.code").value("CHAT404_1"));
    }

    @Test
    @DisplayName("방 멤버가 아니면 403 NOT_CHAT_ROOM_MEMBER를 응답하고 메시지는 읽음 처리되지 않는다")
    void notRoomMember() throws Exception {
        ChatRoom othersRoom = saveRoom(other, third);
        ChatMessage message = saveMessage(othersRoom, third, "둘만의 메시지");

        mockMvc.perform(patch("/api/v1/chat/rooms/{roomId}/read", othersRoom.getId()).with(authentication(myAuth)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.isSuccess").value(false))
                .andExpect(jsonPath("$.code").value("CHAT403_1"));

        assertThat(reload(message).getIsRead()).isFalse();
    }

    private Member saveMember(String clerkId, String nickname, MemberMainType mainType) {
        return memberRepository.save(Member.builder()
                .clerkId(clerkId).nickname(nickname)
                .mainType(mainType).used(MemberStatus.ACTIVE).build());
    }

    private ChatRoom saveRoom(Member a, Member b) {
        Member member1 = a.getId() < b.getId() ? a : b;
        Member member2 = a.getId() < b.getId() ? b : a;
        return chatRoomRepository.save(ChatRoom.builder().member1(member1).member2(member2).build());
    }

    private ChatMessage saveMessage(ChatRoom room, Member sender, String content) {
        return chatMessageRepository.saveAndFlush(
                ChatMessage.builder().chatRoom(room).sender(sender).content(content).build());
    }

    /** 읽음 처리는 벌크 UPDATE라 영속성 컨텍스트를 비우므로 DB에서 다시 읽는다. */
    private ChatMessage reload(ChatMessage message) {
        em.flush();
        em.clear();
        return chatMessageRepository.findById(message.getId()).orElseThrow();
    }

    private static Authentication authOf(Member member) {
        return new UsernamePasswordAuthenticationToken(
                new ClerkPrincipal(member.getClerkId(), null, null, null), null, List.of());
    }
}
