package com.umc.devine.infrastructure.github;

import com.umc.devine.domain.auth.exception.AuthException;
import com.umc.devine.domain.auth.exception.code.AuthErrorReason;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** GitHubApiClient.getUserInfo의 실제 HTTP 응답 처리 검증 (MockRestServiceServer) */
class GitHubApiClientHttpTest {

    private static final String USER_URL = "https://api.github.com/user";

    private MockRestServiceServer server;
    private GitHubApiClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        RestClient restClient = builder.build();
        client = new GitHubApiClient(restClient, restClient, timeout -> restClient, 10_000, 20_000);
    }

    @Test
    @DisplayName("사용자 정보 조회가 성공하면 응답을 그대로 반환한다")
    void userInfo_success() {
        server.expect(requestTo(USER_URL))
                .andRespond(withSuccess("{\"login\":\"octocat\",\"id\":1}", MediaType.APPLICATION_JSON));

        assertThat(client.getUserInfo("token")).containsEntry("login", "octocat");
    }

    @Test
    @DisplayName("토큰이 철회되어 401이면 GitHub 장애가 아니라 GITHUB_TOKEN_NOT_FOUND로 응답한다")
    void userInfo401_isTokenNotFound() {
        server.expect(requestTo(USER_URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThatThrownBy(() -> client.getUserInfo("revoked"))
                .isInstanceOfSatisfying(AuthException.class,
                        e -> assertThat(e.getReason()).isEqualTo(AuthErrorReason.GITHUB_TOKEN_NOT_FOUND));
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 403, 404, 422, 429, 500, 502, 503})
    @DisplayName("401 외 오류는 연동 정보 없음으로 보지 않고 GITHUB_API_ERROR로 응답한다")
    void userInfoOtherErrors_areGithubApiError(int status) {
        server.expect(requestTo(USER_URL)).andRespond(withStatus(HttpStatus.valueOf(status)));

        assertThatThrownBy(() -> client.getUserInfo("token"))
                .isInstanceOfSatisfying(AuthException.class,
                        e -> assertThat(e.getReason()).isEqualTo(AuthErrorReason.GITHUB_API_ERROR));
    }
}
