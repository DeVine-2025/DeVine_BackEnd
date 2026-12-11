package com.umc.devine.infrastructure.sse.controller;

import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.infrastructure.sse.core.SseEmitterManager;
import com.umc.devine.support.IntegrationTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;

/**
 * 실제 내장 Tomcat에 HTTP로 붙어 SSE 구독(/sse/v1/subscribe)의 타임아웃과 구독 실패 응답을 검증한다.
 *
 * <p>타임아웃 뒤의 비동기 재디스패치와 Accept 헤더에 따른 응답 본문 변환은 서블릿 컨테이너를
 * 거쳐야 재현되므로 MockMvc 대신 실제 포트로 요청한다. 타임아웃은 테스트가 기다릴 수 있게 줄였다.
 *
 * <p>서버 스레드가 테스트 데이터를 봐야 하므로 테스트 트랜잭션을 쓰지 않고 커밋한 뒤 직접 지운다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = "sse.timeout=300")
@ExtendWith(OutputCaptureExtension.class)
class SseSubscribeIntegrationTest extends IntegrationTestSupport {

    private static final long TIMEOUT_SECONDS = 10;

    @LocalServerPort
    private int port;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Autowired private MemberRepository memberRepository;
    @Autowired private SseEmitterManager sseEmitterManager;

    private final HttpClient httpClient = HttpClient.newHttpClient();
    private final List<Long> savedMemberIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        // 토큰 값을 그대로 clerkId로 쓰는 가짜 디코더
        given(jwtDecoder.decode(anyString())).willAnswer(invocation -> {
            String token = invocation.getArgument(0);
            return Jwt.withTokenValue(token).header("alg", "none").subject(token).build();
        });
    }

    @AfterEach
    void tearDown() {
        memberRepository.deleteAllById(savedMemberIds);
        savedMemberIds.clear();
    }

    @Test
    @DisplayName("SSE 연결이 타임아웃되면 오류 로그 없이 스트림이 정상 종료되고 연결이 정리된다")
    void timeout_completesStreamWithoutErrorLog(CapturedOutput output) throws Exception {
        Member member = saveMember(MemberStatus.ACTIVE);

        // 본문은 스트림이 끝나야 완성되므로, 응답이 돌아왔다는 것은 서버가 연결을 닫았다는 뜻이다.
        HttpResponse<String> response = subscribe(member.getClerkId(), MediaType.TEXT_EVENT_STREAM_VALUE);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse(""))
                .startsWith(MediaType.TEXT_EVENT_STREAM_VALUE);
        assertThat(response.body()).contains("event:connect");

        await().atMost(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .untilAsserted(() -> assertThat(sseEmitterManager.isConnected(member.getId())).isFalse());
        assertThat(output.getAll())
                .contains("SSE 타임아웃 - memberId: " + member.getId())
                .doesNotContain("Unhandled Exception")
                .doesNotContain("AsyncRequestTimeoutException")
                .doesNotContain("HttpMessageNotWritableException");
    }

    @Test
    @DisplayName("미가입 회원이 Accept: text/event-stream으로 구독하면 빈 500이 아니라 403 JSON으로 응답한다")
    void subscribe_notRegistered_withEventStreamAccept() throws Exception {
        HttpResponse<String> response = subscribe("clerk_sse_unknown_" + suffix(), MediaType.TEXT_EVENT_STREAM_VALUE);

        assertNotRegistered(response);
    }

    @Test
    @DisplayName("비활성 회원이 Accept: text/event-stream으로 구독하면 403 JSON으로 응답한다")
    void subscribe_inactiveMember_withEventStreamAccept() throws Exception {
        Member member = saveMember(MemberStatus.INACTIVE);

        HttpResponse<String> response = subscribe(member.getClerkId(), MediaType.TEXT_EVENT_STREAM_VALUE);

        assertNotRegistered(response);
        assertThat(sseEmitterManager.isConnected(member.getId())).isFalse();
    }

    @Test
    @DisplayName("미가입 회원의 구독 실패 응답은 Accept 헤더와 무관하게 같다")
    void subscribe_notRegistered_withAnyAccept() throws Exception {
        HttpResponse<String> response = subscribe("clerk_sse_unknown_" + suffix(), MediaType.ALL_VALUE);

        assertNotRegistered(response);
    }

    private void assertNotRegistered(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse(""))
                .startsWith(MediaType.APPLICATION_JSON_VALUE);
        assertThat(response.body())
                .contains("\"isSuccess\":false")
                .contains("\"code\":\"AUTH403_1\"");
    }

    private HttpResponse<String> subscribe(String token, String accept) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/sse/v1/subscribe"))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .header(HttpHeaders.ACCEPT, accept)
                .GET()
                .build();
        return httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    private Member saveMember(MemberStatus status) {
        String suffix = suffix();
        Member member = memberRepository.save(Member.builder()
                .clerkId("clerk_sse_" + suffix).nickname("sse" + suffix)
                .mainType(MemberMainType.PM).used(status).build());
        savedMemberIds.add(member.getId());
        return member;
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
