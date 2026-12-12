package com.umc.devine.global.handler;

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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;

/**
 * Accept: text/event-stream처럼 JSON을 받지 않는 요청에도 클라이언트 오류가 정의된 상태 코드와
 * JSON 본문으로 응답되는지 검증한다.
 *
 * <p>Accept 헤더에 따른 응답 본문 변환과 그 실패 뒤의 오류 디스패치는 서블릿 컨테이너를 거쳐야
 * 실제와 같으므로 MockMvc 대신 실제 포트로 요청한다.
 *
 * <p>서버 스레드가 테스트 데이터를 봐야 하므로 테스트 트랜잭션을 쓰지 않고 커밋한 뒤 직접 지운다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class EventStreamAcceptErrorResponseIntegrationTest extends IntegrationTestSupport {

    private static final long TIMEOUT_SECONDS = 10;

    @LocalServerPort
    private int port;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Autowired private MemberRepository memberRepository;

    private final HttpClient httpClient = HttpClient.newHttpClient();

    private Member member;

    @BeforeEach
    void setUp() {
        // 토큰 값을 그대로 clerkId로 쓰는 가짜 디코더
        given(jwtDecoder.decode(anyString())).willAnswer(invocation -> {
            String token = invocation.getArgument(0);
            return Jwt.withTokenValue(token).header("alg", "none").subject(token).build();
        });

        String suffix = UUID.randomUUID().toString().substring(0, 8);
        member = memberRepository.save(Member.builder()
                .clerkId("clerk_es_err_" + suffix).nickname("eserr" + suffix)
                .mainType(MemberMainType.PM).used(MemberStatus.ACTIVE).build());
    }

    @AfterEach
    void tearDown() {
        memberRepository.deleteById(member.getId());
    }

    @Test
    @DisplayName("깨진 JSON 본문은 Accept: text/event-stream이어도 400 JSON으로 응답한다")
    void malformedJsonBody() throws Exception {
        HttpResponse<String> response = send(request("/api/v1/chat/rooms")
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString("{\"targetClerkId\": ")));

        assertJsonError(response, 400, "COMMON400_1");
    }

    @Test
    @DisplayName("경로 변수 타입 불일치는 Accept: text/event-stream이어도 400 JSON으로 응답한다")
    void pathVariableTypeMismatch() throws Exception {
        HttpResponse<String> response = send(request("/api/v1/chat/rooms/abc/messages").GET());

        assertJsonError(response, 400, "COMMON400_1");
        assertThat(response.body()).contains("요청 파라미터 'roomId'의 값이 올바르지 않습니다.");
    }

    @Test
    @DisplayName("지원하지 않는 HTTP 메서드는 Accept: text/event-stream이어도 405 JSON과 Allow 헤더로 응답한다")
    void methodNotSupported() throws Exception {
        HttpResponse<String> response = send(request("/api/v1/chat/rooms")
                .PUT(HttpRequest.BodyPublishers.noBody()));

        assertJsonError(response, 405, "COMMON405_1");
        assertThat(response.headers().firstValue(HttpHeaders.ALLOW).orElse(""))
                .contains("GET").contains("POST");
        assertThat(response.body()).contains("허용 메서드: GET, POST");
    }

    @Test
    @DisplayName("존재하지 않는 경로는 Accept: text/event-stream이어도 404 JSON으로 응답한다")
    void noResourceFound() throws Exception {
        HttpResponse<String> response = send(request("/api/v1/chat/no-such-path").GET());

        assertJsonError(response, 404, "COMMON404_1");
    }

    private void assertJsonError(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse(""))
                .startsWith(MediaType.APPLICATION_JSON_VALUE);
        assertThat(response.body())
                .contains("\"isSuccess\":false")
                .contains("\"code\":\"" + code + "\"");
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + member.getClerkId())
                .header(HttpHeaders.ACCEPT, MediaType.TEXT_EVENT_STREAM_VALUE);
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return httpClient.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString())
                .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
