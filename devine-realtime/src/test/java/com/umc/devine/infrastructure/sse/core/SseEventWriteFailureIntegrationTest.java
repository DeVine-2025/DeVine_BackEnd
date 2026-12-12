package com.umc.devine.infrastructure.sse.core;

import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.support.IntegrationTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;

/**
 * 살아 있는 SSE 연결에서 이벤트 하나의 직렬화가 실패해도 연결이 유지되고 후속 이벤트가 전달되는지 검증한다.
 *
 * <p>직렬화 실패는 응답에 연결된 emitter에서만 일어나므로 실제 내장 Tomcat에 HTTP로 붙어 확인한다.
 *
 * <p>서버 스레드가 테스트 데이터를 봐야 하므로 테스트 트랜잭션을 쓰지 않고 커밋한 뒤 직접 지운다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class SseEventWriteFailureIntegrationTest extends IntegrationTestSupport {

    private static final long TIMEOUT_SECONDS = 10;

    @LocalServerPort
    private int port;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Autowired private MemberRepository memberRepository;
    @Autowired private SseEmitterManager sseEmitterManager;

    private final LinkedBlockingQueue<String> receivedLines = new LinkedBlockingQueue<>();

    private Member member;
    private InputStream stream;

    @BeforeEach
    void setUp() throws Exception {
        // 토큰 값을 그대로 clerkId로 쓰는 가짜 디코더
        given(jwtDecoder.decode(anyString())).willAnswer(invocation -> {
            String token = invocation.getArgument(0);
            return Jwt.withTokenValue(token).header("alg", "none").subject(token).build();
        });

        String suffix = UUID.randomUUID().toString().substring(0, 8);
        member = memberRepository.save(Member.builder()
                .clerkId("clerk_sse_wf_" + suffix).nickname("ssewf" + suffix)
                .mainType(MemberMainType.PM).used(MemberStatus.ACTIVE).build());

        stream = openStream(member.getClerkId());
        awaitLine("event:connect");
    }

    @AfterEach
    void tearDown() throws IOException {
        stream.close();
        memberRepository.deleteById(member.getId());
    }

    @Test
    @DisplayName("이벤트 하나의 직렬화가 실패해도 연결은 유지되고 후속 이벤트가 전달된다")
    void sendToClient_serializationFailure_keepsConnection() {
        assertThatCode(() -> sseEmitterManager.sendToClient(member.getId(), "broken", new Unserializable()))
                .doesNotThrowAnyException();
        assertThat(sseEmitterManager.isConnected(member.getId())).isTrue();

        sseEmitterManager.sendToClient(member.getId(), "after-send", Map.of("value", "ok"));

        awaitEvent("after-send", "data:{\"value\":\"ok\"}");
        assertNoTraceOfBrokenEvent();
    }

    @Test
    @DisplayName("ID가 있는 이벤트의 직렬화가 실패해도 연결은 유지되고 후속 이벤트가 전달된다")
    void sendWithId_serializationFailure_keepsConnection() {
        assertThatCode(() -> sseEmitterManager.sendWithId(member.getId(), "1", "broken", new Unserializable()))
                .doesNotThrowAnyException();
        assertThat(sseEmitterManager.isConnected(member.getId())).isTrue();

        sseEmitterManager.sendWithId(member.getId(), "2", "after-send-with-id", Map.of("value", "ok"));

        awaitEvent("after-send-with-id", "data:{\"value\":\"ok\"}", "id:2");
        assertNoTraceOfBrokenEvent();
    }

    @Test
    @DisplayName("브로드캐스트 이벤트의 직렬화가 실패해도 연결은 유지되고 하트비트가 이어진다")
    void broadcast_serializationFailure_keepsConnection() {
        assertThatCode(() -> sseEmitterManager.broadcast("broken", new Unserializable()))
                .doesNotThrowAnyException();
        assertThat(sseEmitterManager.isConnected(member.getId())).isTrue();

        sseEmitterManager.sendHeartbeatToAll();

        awaitLine("event:" + SseEventType.HEARTBEAT.getEventName());
        assertNoTraceOfBrokenEvent();
    }

    private InputStream openStream(String token) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/sse/v1/subscribe"))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .header(HttpHeaders.ACCEPT, MediaType.TEXT_EVENT_STREAM_VALUE)
                .GET()
                .build();
        HttpResponse<InputStream> response = HttpClient.newHttpClient()
                .sendAsync(request, HttpResponse.BodyHandlers.ofInputStream())
                .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertThat(response.statusCode()).isEqualTo(200);

        Thread reader = new Thread(() -> {
            try (BufferedReader lines = new BufferedReader(
                    new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = lines.readLine()) != null) {
                    receivedLines.add(line);
                }
            } catch (IOException e) {
                // 테스트가 끝나며 스트림을 닫으면 읽기가 중단된다.
            }
        });
        reader.setDaemon(true);
        reader.start();
        return response.body();
    }

    /** 이벤트 이름 줄 바로 뒤에 기대한 줄들이 이어지고 빈 줄로 프레임이 끝나는지 확인한다. */
    private void awaitEvent(String eventName, String... followingLines) {
        List<String> frame = new ArrayList<>();
        frame.add("event:" + eventName);
        frame.addAll(List.of(followingLines));
        frame.add("");
        await().atMost(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .untilAsserted(() -> assertThat(new ArrayList<>(receivedLines)).containsSequence(frame));
    }

    /** 직렬화에 실패한 이벤트는 스트림에 한 글자도 쓰이지 않아야 다음 이벤트가 깨지지 않는다. */
    private void assertNoTraceOfBrokenEvent() {
        assertThat(receivedLines).noneMatch(line -> line.contains("broken"));
    }

    private void awaitLine(String expected) {
        await().atMost(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .untilAsserted(() -> assertThat(receivedLines).contains(expected));
    }

    /** Jackson이 직렬화하다 실패하는 페이로드 */
    static class Unserializable {
        public String getValue() {
            throw new IllegalStateException("직렬화 실패 유도");
        }
    }
}
