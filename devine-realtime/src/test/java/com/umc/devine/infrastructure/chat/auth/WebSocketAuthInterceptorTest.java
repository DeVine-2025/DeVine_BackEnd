package com.umc.devine.infrastructure.chat.auth;

import com.umc.devine.domain.chat.exception.ChatException;
import com.umc.devine.domain.chat.exception.code.ChatErrorReason;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.support.IntegrationTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import java.security.Principal;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * STOMP CONNECT 시 {@link WebSocketAuthInterceptor}의 인증을 검증한다.
 *
 * <p>이 인터셉터는 탈퇴·정지 회원의 채팅 접속을 막는 유일한 지점이므로({@code used = 'ACTIVE'} 조건)
 * 회원 조회는 실제 DB(Testcontainers)로 하고 서명 검증(JwtDecoder)만 가짜로 바꾼다.
 * 등록되지 않은 토큰은 디코딩 실패(BadJwtException)로 처리한다.
 */
class WebSocketAuthInterceptorTest extends IntegrationTestSupport {

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private MemberRepository memberRepository;

    private final JwtDecoder jwtDecoder = mock(JwtDecoder.class);
    private final MessageChannel channel = mock(MessageChannel.class);
    private final Map<String, Jwt> issuedTokens = new HashMap<>();

    private WebSocketAuthInterceptor interceptor;

    @BeforeEach
    void setUp() {
        interceptor = new WebSocketAuthInterceptor(jwtDecoder, jdbcTemplate);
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
        issuedTokens.put(token, Jwt.withTokenValue(token).header("alg", "RS256").subject(sub).build());
        return token;
    }

    /** 인터셉터의 JdbcTemplate 조회가 볼 수 있도록 회원을 저장하고 바로 flush한다. */
    private Member saveMember(String clerkId, String nickname, MemberStatus status) {
        return memberRepository.saveAndFlush(Member.builder()
                .clerkId(clerkId).nickname(nickname)
                .mainType(MemberMainType.DEVELOPER).used(status).build());
    }

    private Message<byte[]> stompMessage(StompCommand command, String authorization) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        if (authorization != null) {
            accessor.addNativeHeader("Authorization", authorization);
        }
        // 실제 STOMP 디코더처럼 헤더를 변경 가능한 상태로 둬야 인터셉터가 세션 사용자를 설정할 수 있다.
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private Message<?> connect(String authorization) {
        return interceptor.preSend(stompMessage(StompCommand.CONNECT, authorization), channel);
    }

    @Test
    @DisplayName("ACTIVE 회원의 유효한 토큰으로 CONNECT하면 ChatPrincipal(clerkId, memberId)이 세션 사용자로 설정된다")
    void connect_activeMember_setsChatPrincipal() {
        Member member = saveMember("clerk_ws_auth_active", "wsauthactive", MemberStatus.ACTIVE);

        Message<?> result = connect("Bearer " + issueToken(member.getClerkId()));

        Principal user = SimpMessageHeaderAccessor.getUser(result.getHeaders());
        assertThat(user).isInstanceOfSatisfying(ChatPrincipal.class, principal -> {
            assertThat(principal.getClerkId()).isEqualTo("clerk_ws_auth_active");
            assertThat(principal.getMemberId()).isEqualTo(member.getId());
            assertThat(principal.getName()).isEqualTo("clerk_ws_auth_active");
        });
    }

    @ParameterizedTest(name = "Authorization: {0}")
    @NullSource
    @ValueSource(strings = {"token-clerk_ws_auth_active", "Basic dXNlcjpwYXNz"})
    @DisplayName("Authorization 헤더가 없거나 Bearer 접두어가 없으면 토큰을 디코딩하지 않고 WEBSOCKET_MISSING_AUTH_HEADER로 거부된다")
    void connect_missingBearerHeader_rejected(String authorization) {
        assertThatThrownBy(() -> connect(authorization))
                .isInstanceOf(ChatException.class)
                .extracting("reason").isEqualTo(ChatErrorReason.WEBSOCKET_MISSING_AUTH_HEADER);
        verifyNoInteractions(jwtDecoder);
    }

    @Test
    @DisplayName("디코딩에 실패하는 토큰이면 WEBSOCKET_AUTH_FAILED로 거부된다")
    void connect_undecodableToken_rejected() {
        assertThatThrownBy(() -> connect("Bearer forged-token"))
                .isInstanceOf(ChatException.class)
                .extracting("reason").isEqualTo(ChatErrorReason.WEBSOCKET_AUTH_FAILED);
    }

    @Test
    @DisplayName("토큰의 sub에 해당하는 회원이 없으면 WEBSOCKET_MEMBER_NOT_FOUND로 거부된다")
    void connect_unknownMember_rejected() {
        String token = issueToken("clerk_ws_auth_unknown");

        assertThatThrownBy(() -> connect("Bearer " + token))
                .isInstanceOf(ChatException.class)
                .extracting("reason").isEqualTo(ChatErrorReason.WEBSOCKET_MEMBER_NOT_FOUND);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = MemberStatus.class, mode = EnumSource.Mode.EXCLUDE, names = "ACTIVE")
    @DisplayName("ACTIVE가 아닌 회원(탈퇴·정지 등)은 유효한 토큰이어도 WEBSOCKET_MEMBER_NOT_FOUND로 거부된다")
    void connect_nonActiveMember_rejected(MemberStatus status) {
        Member member = saveMember("clerk_ws_auth_" + status.name().toLowerCase(), "wsauth" + status.ordinal(), status);
        String token = issueToken(member.getClerkId());

        assertThatThrownBy(() -> connect("Bearer " + token))
                .isInstanceOf(ChatException.class)
                .extracting("reason").isEqualTo(ChatErrorReason.WEBSOCKET_MEMBER_NOT_FOUND);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = StompCommand.class, names = {"SEND", "SUBSCRIBE"})
    @DisplayName("CONNECT가 아닌 명령은 Authorization 헤더 없이도 검사 없이 그대로 통과한다")
    void nonConnectCommand_passesThroughWithoutCheck(StompCommand command) {
        Message<byte[]> message = stompMessage(command, null);

        Message<?> result = interceptor.preSend(message, channel);

        assertThat(result).isSameAs(message);
        assertThat(SimpMessageHeaderAccessor.getUser(result.getHeaders())).isNull();
        verifyNoInteractions(jwtDecoder);
    }
}
