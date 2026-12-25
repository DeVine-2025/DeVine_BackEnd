package com.umc.devine.infrastructure.fastapi;

import com.umc.devine.domain.auth.exception.AuthException;
import com.umc.devine.domain.auth.exception.code.AuthErrorReason;
import com.umc.devine.domain.report.event.ReportCreatedEvent;
import com.umc.devine.domain.report.service.command.ReportCommandService;
import com.umc.devine.infrastructure.clerk.ClerkApiClient;
import com.umc.devine.infrastructure.github.GitHubApiClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.web.client.RestClient;

import java.net.SocketTimeoutException;
import java.util.List;
import java.util.stream.Stream;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** FastApiReportClient의 리포트 생성 요청 처리 검증 (FastAPI는 MockRestServiceServer로 대체) */
@ExtendWith(MockitoExtension.class)
class FastApiReportClientTest {

    private static final String FASTAPI_URL = "http://fastapi.test";
    private static final String GENERATE_URL = FASTAPI_URL + "/api/v1/reports/generate";
    private static final String CALLBACK_BASE_URL = "https://api.devine.test";
    private static final String GIT_URL = "https://github.com/devine/report-repo";
    private static final String ACCEPTED = "{\"mainReportId\":1,\"detailReportId\":2,\"status\":\"ACCEPTED\",\"message\":\"ok\"}";

    private static final ReportCreatedEvent EVENT = ReportCreatedEvent.builder()
            .mainReportId(1L)
            .detailReportId(2L)
            .gitUrl(GIT_URL)
            .clerkId("clerk_1")
            .memberId(10L)
            .build();

    @Mock
    private ReportCommandService reportCommandService;
    @Mock
    private ClerkApiClient clerkApiClient;
    @Mock
    private GitHubApiClient gitHubApiClient;

    private MockRestServiceServer server;
    private FastApiReportClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(FASTAPI_URL);
        server = MockRestServiceServer.bindTo(builder).build();
        client = new FastApiReportClient(builder.build(), reportCommandService, clerkApiClient, gitHubApiClient);
        ReflectionTestUtils.setField(client, "callbackBaseUrl", CALLBACK_BASE_URL);
    }

    private void givenGitHubLinked(List<String> authorEmails) {
        given(clerkApiClient.getGitHubAccessToken("clerk_1")).willReturn("gho_token");
        given(gitHubApiClient.getAllAuthorEmails("gho_token")).willReturn(authorEmails);
    }

    @Test
    @DisplayName("GitHub 토큰 조회에 실패하면 전송 실패로 처리하고 FastAPI에는 요청하지 않는다")
    void tokenLookupFails_marksDispatchFailedWithoutRequest() {
        given(clerkApiClient.getGitHubAccessToken("clerk_1"))
                .willThrow(new AuthException(AuthErrorReason.GITHUB_TOKEN_NOT_FOUND));

        client.handleReportCreated(EVENT);

        then(reportCommandService).should().handleReportDispatchFailed(
                eq(1L), eq(2L), eq(10L), eq(GIT_URL), startsWith("GitHub 토큰 조회 실패"));
        then(gitHubApiClient).shouldHaveNoInteractions();
        server.verify();
    }

    @Test
    @DisplayName("GitHub 작성자 이메일 조회에 실패해도 빈 목록으로 요청을 보낸다")
    void authorEmailLookupFails_sendsWithEmptyEmails() {
        given(clerkApiClient.getGitHubAccessToken("clerk_1")).willReturn("gho_token");
        given(gitHubApiClient.getAllAuthorEmails("gho_token")).willThrow(new IllegalStateException("GitHub API 오류"));
        server.expect(requestTo(GENERATE_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.authorEmails").isArray())
                .andExpect(jsonPath("$.authorEmails").isEmpty())
                .andRespond(withSuccess(ACCEPTED, MediaType.APPLICATION_JSON));

        client.handleReportCreated(EVENT);

        server.verify();
        then(reportCommandService).shouldHaveNoInteractions();
    }

    static Stream<Arguments> fastApiFailures() {
        return Stream.of(
                Arguments.of("5xx 응답", withServerError()),
                Arguments.of("응답 시간 초과", withException(new SocketTimeoutException("Read timed out")))
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fastApiFailures")
    @DisplayName("FastAPI 호출이 실패하면 전송 실패로 처리한다")
    void fastApiFails_marksDispatchFailed(String caseName, ResponseCreator failure) {
        givenGitHubLinked(List.of("dev@example.com"));
        server.expect(requestTo(GENERATE_URL)).andRespond(failure);

        client.handleReportCreated(EVENT);

        server.verify();
        then(reportCommandService).should().handleReportDispatchFailed(
                eq(1L), eq(2L), eq(10L), eq(GIT_URL), startsWith("FastAPI 호출 실패"));
    }

    @Test
    @DisplayName("요청 본문에 리포트 콜백 URL과 임베딩 콜백 URL을 담는다")
    void requestBody_containsCallbackUrls() {
        givenGitHubLinked(List.of("dev@example.com"));
        server.expect(requestTo(GENERATE_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.callbackUrl").value(CALLBACK_BASE_URL + "/api/v1/reports/callback"))
                .andExpect(jsonPath("$.embeddingCallbackUrl").value(CALLBACK_BASE_URL + "/api/v1/embeddings/callback"))
                .andRespond(withSuccess(ACCEPTED, MediaType.APPLICATION_JSON));

        client.handleReportCreated(EVENT);

        server.verify();
        then(reportCommandService).should(never())
                .handleReportDispatchFailed(anyLong(), anyLong(), anyLong(), anyString(), anyString());
    }
}
