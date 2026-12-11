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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 채팅 REST API에서 클라이언트의 잘못된 요청이 catch-all(500)로 떨어지지 않고 4xx로 응답되는지 실제 요청 경로로 확인한다. */
@AutoConfigureMockMvc
class ChatControllerClientErrorTest extends IntegrationTestSupport {

    @Autowired private MockMvc mockMvc;
    @Autowired private MemberRepository memberRepository;
    @Autowired private ChatRoomRepository chatRoomRepository;
    @Autowired private ChatMessageRepository chatMessageRepository;

    private Member me;
    private Member other;
    private Authentication auth;

    @BeforeEach
    void setUp() {
        me = memberRepository.save(Member.builder()
                .clerkId("clerk_chat_err_me").nickname("chaterrme")
                .mainType(MemberMainType.PM).used(MemberStatus.ACTIVE).build());
        other = memberRepository.save(Member.builder()
                .clerkId("clerk_chat_err_other").nickname("chaterrother")
                .mainType(MemberMainType.DEVELOPER).used(MemberStatus.ACTIVE).build());
        auth = new UsernamePasswordAuthenticationToken(
                new ClerkPrincipal(me.getClerkId(), null, null, null), null, List.of());
    }

    @Test
    @DisplayName("깨진 JSON 본문은 400을 응답하고 파서 내부 정보는 노출하지 않는다")
    void malformedJsonBody() throws Exception {
        mockMvc.perform(post("/api/v1/chat/rooms").with(authentication(auth))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"targetClerkId\": "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.isSuccess").value(false))
                .andExpect(jsonPath("$.code").value("COMMON400_1"))
                .andExpect(jsonPath("$.result").value("요청 본문을 읽을 수 없습니다. JSON 형식을 확인해주세요."))
                .andExpect(content().string(not(containsString("com.umc.devine"))))
                .andExpect(content().string(not(containsString("JSON parse error"))));
    }

    @Test
    @DisplayName("숫자 경로 변수에 문자가 오면 400을 응답하고 내부 클래스 이름은 노출하지 않는다")
    void pathVariableTypeMismatch() throws Exception {
        mockMvc.perform(get("/api/v1/chat/rooms/abc/messages").with(authentication(auth)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON400_1"))
                .andExpect(jsonPath("$.result").value("요청 파라미터 'roomId'의 값이 올바르지 않습니다."))
                .andExpect(content().string(not(containsString("java.lang"))));
    }

    @Test
    @DisplayName("지원하지 않는 HTTP 메서드는 405와 허용 메서드를 응답한다")
    void methodNotSupported() throws Exception {
        mockMvc.perform(put("/api/v1/chat/rooms").with(authentication(auth)))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string(HttpHeaders.ALLOW, containsString("GET")))
                .andExpect(header().string(HttpHeaders.ALLOW, containsString("POST")))
                .andExpect(jsonPath("$.code").value("COMMON405_1"))
                .andExpect(jsonPath("$.result").value("허용 메서드: GET, POST"));
    }

    @Test
    @DisplayName("존재하지 않는 경로는 404를 응답한다")
    void noResourceFound() throws Exception {
        mockMvc.perform(get("/api/v1/chat/no-such-path").with(authentication(auth)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("COMMON404_1"))
                .andExpect(jsonPath("$.result").doesNotExist());
    }

    @Test
    @DisplayName("존재하지 않는 정렬 필드를 보내도 500이 아니라 메시지를 최신순으로 응답한다")
    void unknownSortField_isIgnored() throws Exception {
        ChatRoom room = chatRoomRepository.save(ChatRoom.builder().member1(me).member2(other).build());
        ChatMessage older = saveMessage(room, "먼저 보낸 메시지");
        ChatMessage newer = saveMessage(room, "나중에 보낸 메시지");

        mockMvc.perform(get("/api/v1/chat/rooms/{roomId}/messages", room.getId()).with(authentication(auth))
                        .param("sort", "foo"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.messages.length()").value(2))
                .andExpect(jsonPath("$.result.messages[0].messageId").value(newer.getId()))
                .andExpect(jsonPath("$.result.messages[1].messageId").value(older.getId()));
    }

    @Test
    @DisplayName("방을 나갔다 돌아온 회원이 존재하지 않는 정렬 필드를 보내도 나간 뒤의 메시지를 최신순으로 응답한다")
    void unknownSortField_isIgnored_afterLeaving() throws Exception {
        ChatRoom room = chatRoomRepository.save(ChatRoom.builder().member1(me).member2(other).build());
        saveMessage(room, "나가기 전 메시지");
        room.leave(me.getId());
        chatRoomRepository.saveAndFlush(room);
        // 돌아와도 leftAt은 남아 있어, 나가기 전 메시지는 계속 보이지 않아야 한다.
        room.rejoin(me.getId());
        chatRoomRepository.saveAndFlush(room);
        ChatMessage older = saveMessage(room, "나간 뒤 첫 메시지");
        ChatMessage newer = saveMessage(room, "나간 뒤 둘째 메시지");

        mockMvc.perform(get("/api/v1/chat/rooms/{roomId}/messages", room.getId()).with(authentication(auth))
                        .param("page", "0").param("size", "1").param("sort", "foo,desc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.messages.length()").value(1))
                .andExpect(jsonPath("$.result.messages[0].messageId").value(newer.getId()))
                .andExpect(jsonPath("$.result.hasNext").value(true));

        mockMvc.perform(get("/api/v1/chat/rooms/{roomId}/messages", room.getId()).with(authentication(auth))
                        .param("page", "1").param("size", "1").param("sort", "foo,desc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.messages[0].messageId").value(older.getId()))
                .andExpect(jsonPath("$.result.hasNext").value(false));
    }

    private ChatMessage saveMessage(ChatRoom room, String content) {
        return chatMessageRepository.saveAndFlush(
                ChatMessage.builder().chatRoom(room).sender(other).content(content).build());
    }
}
