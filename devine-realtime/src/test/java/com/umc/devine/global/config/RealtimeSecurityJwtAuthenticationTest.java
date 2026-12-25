package com.umc.devine.global.config;

import com.umc.devine.domain.chat.entity.ChatRoom;
import com.umc.devine.domain.chat.repository.ChatRoomRepository;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.global.exception.GeneralErrorReason;
import com.umc.devine.global.security.CustomAuthenticationEntryPoint;
import com.umc.devine.support.IntegrationTestSupport;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.HashMap;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Bearer 토큰 → JWT 디코딩 → ClerkJwtAuthenticationConverter → {@code @CurrentMember}로 이어지는
 * realtime의 실제 보안 체인을 검증한다.
 *
 * <p>다른 채팅 테스트는 principal을 직접 넣어 JWT 처리를 거치지 않는다. 여기서는 서명 검증(JwtDecoder)만
 * 가짜로 바꾸고 RealtimeSecurityConfig의 체인과 변환기는 실제 빈을 그대로 쓴다.
 * 등록되지 않은 토큰은 디코딩 실패(BadJwtException)로 처리한다.
 */
@AutoConfigureMockMvc
class RealtimeSecurityJwtAuthenticationTest extends IntegrationTestSupport {

    private static final String UNAUTHORIZED_CODE = GeneralErrorReason.UNAUTHORIZED.getCode();

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @MockitoSpyBean
    private CustomAuthenticationEntryPoint authenticationEntryPoint;

    @Autowired private MockMvc mockMvc;
    @Autowired private MemberRepository memberRepository;
    @Autowired private ChatRoomRepository chatRoomRepository;
    @Autowired private EntityManager em;

    private final Map<String, Jwt> issuedTokens = new HashMap<>();

    @BeforeEach
    void setUpDecoder() {
        issuedTokens.clear();
        given(jwtDecoder.decode(anyString())).willAnswer(invocation -> {
            Jwt jwt = issuedTokens.get(invocation.<String>getArgument(0));
            if (jwt == null) {
                throw new BadJwtException("invalid token");
            }
            return jwt;
        });
    }

    /** 주어진 sub(clerkId)로 JWT를 발급한 것처럼 등록하고 토큰 문자열을 돌려준다. */
    private String issueToken(String sub) {
        String token = "token-" + sub;
        issuedTokens.put(token, Jwt.withTokenValue(token)
                .header("alg", "RS256")
                .subject(sub)
                .claim("email", sub + "@devine.com")
                .build());
        return token;
    }

    /** 401이 컨트롤러 예외 처리가 아니라 보안 체인의 엔트리포인트에서 나왔는지 확인한다. */
    private void verifyRejectedByEntryPoint() throws Exception {
        verify(authenticationEntryPoint).commence(any(), any(), any());
    }

    @Test
    @DisplayName("유효한 JWT로 채팅 API를 호출하면 sub(clerkId)의 회원으로 처리된다")
    void validJwt_chatApiResolvesMemberBySub() throws Exception {
        Member me = memberRepository.save(Member.builder()
                .clerkId("clerk_rt_jwt_me").nickname("rtjwtme")
                .mainType(MemberMainType.PM).used(MemberStatus.ACTIVE).build());
        Member other = memberRepository.save(Member.builder()
                .clerkId("clerk_rt_jwt_other").nickname("rtjwtother")
                .mainType(MemberMainType.DEVELOPER).used(MemberStatus.ACTIVE).build());
        ChatRoom room = chatRoomRepository.save(ChatRoom.builder().member1(me).member2(other).build());
        em.flush();

        // 토큰의 sub로 회원이 조회되어야 그 회원의 채팅방이 보인다.
        mockMvc.perform(get("/api/v1/chat/rooms")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + issueToken(me.getClerkId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isSuccess").value(true))
                .andExpect(jsonPath("$.result.rooms.length()").value(1))
                .andExpect(jsonPath("$.result.rooms[0].roomId").value(room.getId()))
                .andExpect(jsonPath("$.result.rooms[0].otherMember.nickname").value("rtjwtother"));
    }

    @Test
    @DisplayName("Authorization 헤더 없이 채팅 API를 호출하면 401과 공통 오류 응답을 받는다")
    void noAuthorizationHeader_chatApiReturns401() throws Exception {
        mockMvc.perform(get("/api/v1/chat/rooms"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.isSuccess").value(false))
                .andExpect(jsonPath("$.code").value(UNAUTHORIZED_CODE));
        verifyRejectedByEntryPoint();
    }

    @Test
    @DisplayName("디코딩에 실패하는 토큰으로 채팅 API를 호출하면 401과 공통 오류 응답을 받는다")
    void undecodableToken_chatApiReturns401() throws Exception {
        mockMvc.perform(get("/api/v1/chat/rooms")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer forged-token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.isSuccess").value(false))
                .andExpect(jsonPath("$.code").value(UNAUTHORIZED_CODE));
        verifyRejectedByEntryPoint();
    }

    @Test
    @DisplayName("토큰 없이 SSE를 구독하면 401과 공통 오류 응답을 받는다")
    void noAuthorizationHeader_sseSubscribeReturns401() throws Exception {
        mockMvc.perform(get("/sse/v1/subscribe").accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.isSuccess").value(false))
                .andExpect(jsonPath("$.code").value(UNAUTHORIZED_CODE));
        verifyRejectedByEntryPoint();
    }
}
