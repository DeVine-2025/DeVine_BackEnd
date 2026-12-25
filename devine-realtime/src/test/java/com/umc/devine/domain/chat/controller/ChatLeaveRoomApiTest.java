package com.umc.devine.domain.chat.controller;

import com.umc.devine.domain.chat.entity.ChatMessage;
import com.umc.devine.domain.chat.entity.ChatRoom;
import com.umc.devine.domain.chat.exception.ChatException;
import com.umc.devine.domain.chat.exception.code.ChatErrorReason;
import com.umc.devine.domain.chat.repository.ChatMessageRepository;
import com.umc.devine.domain.chat.repository.ChatRoomRepository;
import com.umc.devine.domain.chat.service.command.ChatCommandService;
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
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DELETE /api/v1/chat/rooms/{roomId} 로 방을 나간 뒤의 동작(방 목록, 안 읽은 수, 재입장, 메시지 조회 범위)을 확인한다.
 * 메시지 전송은 WebSocket 경로라 서비스를 직접 호출한다.
 * 요청마다 커밋되는 실제 흐름처럼, 상태를 바꾼 뒤에는 flush·clear 해서 다음 요청이 DB 상태를 읽게 한다.
 */
@AutoConfigureMockMvc
class ChatLeaveRoomApiTest extends IntegrationTestSupport {

    private static final long NO_SUCH_ROOM_ID = Long.MAX_VALUE;

    @Autowired private MockMvc mockMvc;
    @Autowired private ChatCommandService chatCommandService;
    @Autowired private MemberRepository memberRepository;
    @Autowired private ChatRoomRepository chatRoomRepository;
    @Autowired private ChatMessageRepository chatMessageRepository;
    @Autowired private EntityManager em;

    private Member me;
    private Member other;
    private Member third;

    @BeforeEach
    void setUp() {
        me = saveMember("clerk_chat_leave_me", "chatleaveme", MemberMainType.PM);
        other = saveMember("clerk_chat_leave_other", "chatleaveother", MemberMainType.DEVELOPER);
        third = saveMember("clerk_chat_leave_third", "chatleavethird", MemberMainType.DEVELOPER);
    }

    @Test
    @DisplayName("나간 사용자의 방 목록과 안 읽은 방 수에서 그 방이 빠지고, 상대에게는 그대로 남는다")
    void leftRoomDisappearsOnlyForLeaver() throws Exception {
        ChatRoom leaving = saveRoom(me, other);
        ChatRoom staying = saveRoom(me, third);
        saveMessage(leaving, other, "나갈 방의 안 읽은 메시지");
        saveMessage(staying, third, "남을 방의 안 읽은 메시지");
        // 메시지 수가 아니라 방 수를 세는지 구분되도록, 한 방에 안 읽은 메시지를 두 개 둔다.
        saveMessage(staying, third, "남을 방의 안 읽은 메시지 2");

        roomIdsOf(me).andExpect(jsonPath("$.result.rooms[*].roomId",
                containsInAnyOrder(leaving.getId().intValue(), staying.getId().intValue())));
        unreadRoomCountOf(me).andExpect(jsonPath("$.result.unreadRoomCount").value(2));

        leave(me, leaving.getId())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("CHAT200_4"));
        flushAndClear();

        roomIdsOf(me).andExpect(jsonPath("$.result.rooms[*].roomId", contains(staying.getId().intValue())));
        unreadRoomCountOf(me).andExpect(jsonPath("$.result.unreadRoomCount").value(1));
        roomIdsOf(other).andExpect(jsonPath("$.result.rooms[*].roomId", contains(leaving.getId().intValue())));
    }

    @Test
    @DisplayName("없는 방이면 404 CHAT_ROOM_NOT_FOUND를 응답한다")
    void roomNotFound() throws Exception {
        leave(me, NO_SUCH_ROOM_ID)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.isSuccess").value(false))
                .andExpect(jsonPath("$.code").value("CHAT404_1"));
    }

    @Test
    @DisplayName("방 멤버가 아니면 403 NOT_CHAT_ROOM_MEMBER를 응답하고 방의 나감 상태는 바뀌지 않는다")
    void notRoomMember() throws Exception {
        ChatRoom othersRoom = saveRoom(other, third);

        leave(me, othersRoom.getId())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.isSuccess").value(false))
                .andExpect(jsonPath("$.code").value("CHAT403_1"));
        flushAndClear();

        ChatRoom reloaded = chatRoomRepository.findById(othersRoom.getId()).orElseThrow();
        assertThat(reloaded.getMember1Left()).isFalse();
        assertThat(reloaded.getMember2Left()).isFalse();
    }

    @Test
    @DisplayName("나간 뒤 상대가 메시지를 보내면 다시 입장 처리되고, 나간 시점 이후 메시지만 조회된다")
    void rejoinedByIncomingMessage_seesOnlyMessagesAfterLeaving() throws Exception {
        ChatRoom room = saveRoom(me, other);
        saveMessage(room, other, "나가기 전 상대 메시지");
        saveMessage(room, me, "나가기 전 내 메시지");

        leave(me, room.getId()).andExpect(status().isOk());
        flushAndClear();
        roomIdsOf(me).andExpect(jsonPath("$.result.rooms").isEmpty());

        chatCommandService.sendMessage(other.getId(), room.getId(), "나간 뒤 상대 메시지");
        flushAndClear();

        assertThat(chatRoomRepository.findById(room.getId()).orElseThrow().isActiveMember(me.getId())).isTrue();
        roomIdsOf(me).andExpect(jsonPath("$.result.rooms[*].roomId", contains(room.getId().intValue())));
        mockMvc.perform(get("/api/v1/chat/rooms/{roomId}/messages", room.getId()).with(authentication(authOf(me))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.messages[*].content", contains("나간 뒤 상대 메시지")));
        // 나가지 않은 상대는 전체 대화를 그대로 본다.
        mockMvc.perform(get("/api/v1/chat/rooms/{roomId}/messages", room.getId()).with(authentication(authOf(other))))
                .andExpect(jsonPath("$.result.messages.length()").value(3));
    }

    @Test
    @DisplayName("양쪽 모두 나간 방에는 어느 쪽도 메시지를 보낼 수 없다(BOTH_LEFT_ROOM)")
    void bothLeft_cannotSend() throws Exception {
        ChatRoom room = saveRoom(me, other);

        leave(me, room.getId()).andExpect(status().isOk());
        leave(other, room.getId()).andExpect(status().isOk());
        flushAndClear();

        assertThatThrownBy(() -> chatCommandService.sendMessage(other.getId(), room.getId(), "아무도 없는 방"))
                .isInstanceOf(ChatException.class)
                .extracting("reason").isEqualTo(ChatErrorReason.BOTH_LEFT_ROOM);
        assertThatThrownBy(() -> chatCommandService.sendMessage(me.getId(), room.getId(), "아무도 없는 방"))
                .isInstanceOf(ChatException.class)
                .extracting("reason").isEqualTo(ChatErrorReason.BOTH_LEFT_ROOM);
        flushAndClear();

        assertThat(chatMessageRepository.findTopByChatRoomIdOrderByCreatedAtDesc(room.getId())).isEmpty();
        ChatRoom reloaded = chatRoomRepository.findById(room.getId()).orElseThrow();
        assertThat(reloaded.isBothLeft()).isTrue();
    }

    private ResultActions leave(Member member, Long roomId) throws Exception {
        return mockMvc.perform(delete("/api/v1/chat/rooms/{roomId}", roomId).with(authentication(authOf(member))));
    }

    private ResultActions roomIdsOf(Member member) throws Exception {
        return mockMvc.perform(get("/api/v1/chat/rooms").with(authentication(authOf(member))))
                .andExpect(status().isOk());
    }

    private ResultActions unreadRoomCountOf(Member member) throws Exception {
        return mockMvc.perform(get("/api/v1/chat/unread-count").with(authentication(authOf(member))))
                .andExpect(status().isOk());
    }

    /** 앞 요청의 변경을 DB에 반영하고 영속성 컨텍스트를 비워, 다음 요청이 새로 읽게 한다. */
    private void flushAndClear() {
        em.flush();
        em.clear();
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

    private static Authentication authOf(Member member) {
        return new UsernamePasswordAuthenticationToken(
                new ClerkPrincipal(member.getClerkId(), null, null, null), null, List.of());
    }
}
