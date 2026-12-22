package com.umc.devine.infrastructure.chat;

import com.umc.devine.domain.chat.entity.ChatRoom;
import com.umc.devine.domain.chat.repository.ChatMessageRepository;
import com.umc.devine.domain.chat.repository.ChatRoomRepository;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.global.exception.GeneralErrorReason;
import com.umc.devine.infrastructure.chat.registry.WebSocketSessionRegistry;
import com.umc.devine.support.IntegrationTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.messaging.Message;
import org.springframework.messaging.converter.MappingJackson2MessageConverter;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.broker.AbstractBrokerMessageHandler;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.simp.broker.SubscriptionRegistry;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import java.lang.reflect.Type;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;

/**
 * 실제 내장 Tomcat에 WebSocket으로 붙어 /ws/chat의 연결 수명 주기를 검증한다.
 *
 * <p>다른 테스트는 MockMvc나 서비스 계층만 거치므로 Tomcat의 WebSocket 구현
 * (핸드셰이크, 프레임 송수신, close 처리)을 지나지 않는다. Tomcat 버전을 바꿀 때
 * 채팅 연결이 깨지지 않는지 확인하는 용도다.
 *
 * <p>서버 스레드가 테스트 데이터를 봐야 하므로 테스트 트랜잭션을 쓰지 않고
 * 커밋한 뒤 직접 지운다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = "cors.allowed-origins=http://localhost:5173")
class WebSocketConnectionIntegrationTest extends IntegrationTestSupport {

    private static final String ALLOWED_ORIGIN = "http://localhost:5173";
    private static final long TIMEOUT_SECONDS = 10;

    @LocalServerPort
    private int port;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Autowired private MemberRepository memberRepository;
    @Autowired private ChatRoomRepository chatRoomRepository;
    @Autowired private ChatMessageRepository chatMessageRepository;
    @Autowired private WebSocketSessionRegistry sessionRegistry;
    @Autowired @Qualifier("simpleBrokerMessageHandler") private AbstractBrokerMessageHandler simpleBroker;

    private final List<StompSession> openSessions = new ArrayList<>();

    private Member sender;
    private Member receiver;
    private ChatRoom room;

    @BeforeEach
    void setUp() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Member first = memberRepository.save(Member.builder()
                .clerkId("clerk_ws_a_" + suffix).nickname("wsa" + suffix)
                .mainType(MemberMainType.PM).used(MemberStatus.ACTIVE).build());
        Member second = memberRepository.save(Member.builder()
                .clerkId("clerk_ws_b_" + suffix).nickname("wsb" + suffix)
                .mainType(MemberMainType.DEVELOPER).used(MemberStatus.ACTIVE).build());
        room = chatRoomRepository.save(ChatRoom.builder().member1(first).member2(second).build());
        sender = first;
        receiver = second;

        // 토큰 값을 그대로 clerkId로 쓰는 가짜 디코더
        given(jwtDecoder.decode(anyString())).willAnswer(invocation -> {
            String token = invocation.getArgument(0);
            return Jwt.withTokenValue(token).header("alg", "none").subject(token).build();
        });
    }

    @AfterEach
    void tearDown() {
        for (StompSession session : openSessions) {
            if (session.isConnected()) {
                session.disconnect();
            }
        }
        openSessions.clear();

        Long roomId = room.getId();
        chatMessageRepository.deleteAll(chatMessageRepository.findAll().stream()
                .filter(message -> message.getChatRoom().getId().equals(roomId))
                .toList());
        chatRoomRepository.deleteById(roomId);
        memberRepository.deleteAllById(List.of(sender.getId(), receiver.getId()));

        // disconnect()가 반환돼도 서버의 세션 제거는 아직 진행 중일 수 있으므로, 레지스트리가
        // 빌 때까지 기다려 다음 테스트가 빈 레지스트리에서 시작하도록 한다.
        await().atMost(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .untilAsserted(() -> assertThat(sessionRegistry.getAllSessions()).isEmpty());
    }

    @Test
    @DisplayName("유효한 토큰으로 핸드셰이크와 STOMP CONNECT가 성공하고 세션이 등록된다")
    void connect_withValidToken() throws Exception {
        StompSession session = connect(sender.getClerkId());

        assertThat(session.isConnected()).isTrue();
        await().atMost(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .untilAsserted(() -> assertThat(sessionCountOf(sender)).isEqualTo(1));
    }

    @Test
    @DisplayName("Authorization 헤더 없이 CONNECT하면 연결이 거부된다")
    void connect_withoutToken_rejected() {
        CompletableFuture<StompSession> future = stompClient().connectAsync(
                url(), handshakeHeaders(), new StompHeaders(), new StompSessionHandlerAdapter() {});

        assertThatThrownBy(() -> future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class);
        assertThat(sessionRegistry.getAllSessions()).isEmpty();
    }

    @Test
    @DisplayName("한쪽이 보낸 메시지를 상대가 WebSocket으로 받는다")
    void sendMessage_deliveredToReceiver() throws Exception {
        StompSession receiverSession = connect(receiver.getClerkId());
        StompSession senderSession = connect(sender.getClerkId());

        LinkedBlockingQueue<Map<String, Object>> received = new LinkedBlockingQueue<>();
        receiverSession.subscribe("/user/queue/chat/" + room.getId() + "/messages", new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return Map.class;
            }

            @Override
            @SuppressWarnings("unchecked")
            public void handleFrame(StompHeaders headers, Object payload) {
                received.add((Map<String, Object>) payload);
            }
        });

        // SessionSubscribeEvent는 서버가 SUBSCRIBE를 받은 시점에 발행될 뿐, 브로커의 구독 등록
        // 완료를 보장하지 않는다. simple broker는 RECEIPT도 지원하지 않으므로, 브로커의
        // 구독 레지스트리에서 수신자의 구독이 조회될 때까지 기다린 뒤 발신한다.
        await().atMost(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .untilAsserted(() -> assertThat(
                        isSubscribedInBroker(receiver, "/queue/chat/" + room.getId() + "/messages")).isTrue());

        senderSession.send("/app/chat/" + room.getId() + "/send", Map.of("content", "안녕하세요"));

        Map<String, Object> message = received.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertThat(message).isNotNull();
        assertThat(message.get("content")).isEqualTo("안녕하세요");
        assertThat(message.get("senderClerkId")).isEqualTo(sender.getClerkId());
    }

    @Test
    @DisplayName("빈 내용을 보내면 발신자가 오류 큐로 검증 실패 코드와 필드별 안내를 받는다")
    void sendEmptyContent_validationErrorDeliveredToSender() throws Exception {
        StompSession senderSession = connect(sender.getClerkId());

        LinkedBlockingQueue<Map<String, Object>> errors = new LinkedBlockingQueue<>();
        senderSession.subscribe("/user/queue/errors", new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return Map.class;
            }

            @Override
            @SuppressWarnings("unchecked")
            public void handleFrame(StompHeaders headers, Object payload) {
                errors.add((Map<String, Object>) payload);
            }
        });
        await().atMost(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .untilAsserted(() -> assertThat(isSubscribedInBroker(sender, "/queue/errors")).isTrue());

        senderSession.send("/app/chat/" + room.getId() + "/send", Map.of("content", ""));

        Map<String, Object> error = errors.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertThat(error).isNotNull();
        assertThat(error.get("code")).isEqualTo(GeneralErrorReason.VALID_FAIL.getCode());
        assertThat(error.get("error")).isEqualTo(GeneralErrorReason.VALID_FAIL.getMessage());
        assertThat(error.get("errors")).isEqualTo(Map.of("content", "메시지는 1~1000자여야 합니다."));
        assertThat(chatMessageRepository.findAll())
                .noneMatch(message -> message.getChatRoom().getId().equals(room.getId()));
    }

    @Test
    @DisplayName("연결을 끊으면 서버 세션이 정리되고 다시 접속할 수 있다")
    void disconnect_thenReconnect() throws Exception {
        StompSession first = connect(sender.getClerkId());
        await().atMost(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .untilAsserted(() -> assertThat(sessionCountOf(sender)).isEqualTo(1));

        first.disconnect();
        await().atMost(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .untilAsserted(() -> assertThat(sessionCountOf(sender)).isZero());

        StompSession second = connect(sender.getClerkId());
        assertThat(second.isConnected()).isTrue();
        await().atMost(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .untilAsserted(() -> assertThat(sessionCountOf(sender)).isEqualTo(1));
    }

    @Test
    @DisplayName("인증 없이 핸드셰이크만 하고 닫아도 close가 정상 완료된다")
    void rawHandshake_thenClose_completesNormally() throws Exception {
        CompletableFuture<CloseStatus> closed = new CompletableFuture<>();
        WebSocketSession session = new StandardWebSocketClient().execute(new TextWebSocketHandler() {
            @Override
            public void afterConnectionClosed(WebSocketSession s, CloseStatus status) {
                closed.complete(status);
            }
        }, handshakeHeaders(), URI.create(url())).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

        assertThat(session.isOpen()).isTrue();
        session.close(CloseStatus.NORMAL);

        assertThat(closed.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).getCode())
                .isEqualTo(CloseStatus.NORMAL.getCode());
    }

    @Test
    @DisplayName("연결과 종료를 여러 번 반복해도 세션이 남지 않고 서버가 계속 응답한다")
    void repeatedConnectAndClose_leavesNoSessions() throws Exception {
        for (int i = 0; i < 30; i++) {
            StompSession session = connect(sender.getClerkId());
            session.disconnect();
        }

        await().atMost(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .untilAsserted(() -> assertThat(sessionRegistry.getAllSessions()).isEmpty());

        assertThat(connect(sender.getClerkId()).isConnected()).isTrue();
    }

    private StompSession connect(String clerkId) throws Exception {
        StompHeaders connectHeaders = new StompHeaders();
        connectHeaders.add("Authorization", "Bearer " + clerkId);

        StompSession session = stompClient()
                .connectAsync(url(), handshakeHeaders(), connectHeaders, new StompSessionHandlerAdapter() {})
                .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        openSessions.add(session);
        return session;
    }

    private WebSocketStompClient stompClient() {
        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setMessageConverter(new MappingJackson2MessageConverter());
        return client;
    }

    private WebSocketHttpHeaders handshakeHeaders() {
        WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
        headers.add(HttpHeaders.ORIGIN, ALLOWED_ORIGIN);
        return headers;
    }

    private String url() {
        return "ws://localhost:" + port + "/ws/chat";
    }

    /**
     * simple broker가 해당 회원의 구독을 실제로 등록했는지 확인한다.
     * /user/queue/... 구독은 "/queue/...-user{서버 세션 ID}"로 변환돼 브로커에 등록된다.
     */
    private boolean isSubscribedInBroker(Member member, String destination) {
        SubscriptionRegistry registry = ((SimpleBrokerMessageHandler) simpleBroker).getSubscriptionRegistry();
        return sessionRegistry.getAllSessions().entrySet().stream()
                .filter(entry -> entry.getValue().getMemberId().equals(member.getId()))
                .anyMatch(entry -> {
                    SimpMessageHeaderAccessor accessor = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
                    accessor.setDestination(destination + "-user" + entry.getKey());
                    Message<byte[]> probe = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
                    return !registry.findSubscriptions(probe).isEmpty();
                });
    }

    private long sessionCountOf(Member member) {
        return sessionRegistry.getAllSessions().values().stream()
                .filter(info -> info.getMemberId().equals(member.getId()))
                .count();
    }
}
