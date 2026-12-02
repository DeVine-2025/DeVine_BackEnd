package com.umc.devine.infrastructure.clerk;

import com.umc.devine.domain.auth.exception.AuthException;
import com.umc.devine.domain.auth.exception.code.AuthErrorReason;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.ExpectedCount.manyTimes;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** ClerkApiClient의 실제 HTTP 응답 처리 검증 (MockRestServiceServer) */
class ClerkApiClientHttpTest {

    private static final String TOKEN_URL = "https://api.clerk.com/v1/users/user_1/oauth_access_tokens/oauth_github";
    private static final String USER_URL = "https://api.clerk.com/v1/users/user_1";
    private static final String TOKENS_FIRST_EMPTY = "[{\"external_account_id\":\"eac_B\",\"token\":\"\"},"
            + "{\"external_account_id\":\"eac_A\",\"token\":\"tok_A\"}]";

    private MockRestServiceServer server;
    private ClerkApiClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).ignoreExpectOrder(true).build();
        client = new ClerkApiClient(builder.build(), new MockEnvironment().withProperty("clerk.secret-key", "sk_test"));
    }

    private void tokensRespond(String json) {
        server.expect(manyTimes(), requestTo(TOKEN_URL)).andRespond(withSuccess(json, MediaType.APPLICATION_JSON));
    }

    @Test
    @DisplayName("토큰 조회가 404면 미연동(빈 값)으로 본다")
    void token404_isNotLinked() {
        server.expect(requestTo(TOKEN_URL)).andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThat(client.findGitHubToken("user_1")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 422, 429, 500})
    @DisplayName("404 외 오류는 미연동으로 보지 않고 예외를 던진다")
    void tokenErrors_areNotTreatedAsNotLinked(int status) {
        server.expect(requestTo(TOKEN_URL)).andRespond(withStatus(HttpStatus.valueOf(status)));

        assertThatThrownBy(() -> client.findGitHubToken("user_1")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("토큰 목록이 비어 있으면 미연동으로 본다")
    void emptyTokenList_isNotLinked() {
        tokensRespond("[]");

        assertThat(client.findGitHubToken("user_1")).isEmpty();
    }

    @Test
    @DisplayName("빈 토큰은 건너뛰고 사용 가능한 토큰과 그 계정 ID를 고른다")
    void skipsEmptyToken() {
        tokensRespond(TOKENS_FIRST_EMPTY);

        assertThat(client.findGitHubToken("user_1"))
                .contains(new ClerkApiClient.GitHubToken("tok_A", "eac_A"));
    }

    @Test
    @DisplayName("같은 토큰 목록이면 리포트 경로도 상태 API와 같은 토큰을 고른다")
    void reportPath_selectsSameTokenAsStatusApi() {
        tokensRespond(TOKENS_FIRST_EMPTY);

        String statusToken = client.findGitHubToken("user_1").orElseThrow().accessToken();

        assertThat(client.getGitHubAccessToken("user_1")).isEqualTo(statusToken);
    }

    @Test
    @DisplayName("리포트 경로는 404와 빈 토큰 목록만 GITHUB_TOKEN_NOT_FOUND로 응답한다")
    void reportPath_notLinked() {
        server.expect(requestTo(TOKEN_URL)).andRespond(withStatus(HttpStatus.NOT_FOUND));
        server.expect(requestTo(TOKEN_URL)).andRespond(withSuccess("[{\"token\":\"\"}]", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.getGitHubAccessToken("user_1"))
                .isInstanceOfSatisfying(AuthException.class,
                        e -> assertThat(e.getReason()).isEqualTo(AuthErrorReason.GITHUB_TOKEN_NOT_FOUND));
        assertThatThrownBy(() -> client.getGitHubAccessToken("user_1"))
                .isInstanceOfSatisfying(AuthException.class,
                        e -> assertThat(e.getReason()).isEqualTo(AuthErrorReason.GITHUB_TOKEN_NOT_FOUND));
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 422, 429, 500})
    @DisplayName("리포트 경로도 404 외 오류는 미연동이 아니라 CLERK_API_ERROR로 응답한다")
    void reportPath_errors_areClerkApiError(int status) {
        server.expect(requestTo(TOKEN_URL)).andRespond(withStatus(HttpStatus.valueOf(status)));

        assertThatThrownBy(() -> client.getGitHubAccessToken("user_1"))
                .isInstanceOfSatisfying(AuthException.class,
                        e -> assertThat(e.getReason()).isEqualTo(AuthErrorReason.CLERK_API_ERROR));
    }

    @Test
    @DisplayName("GitHub 계정이 여러 개면 토큰 계정의 username을 조회한다")
    void findGitHubUsername_matchesAccount() {
        server.expect(manyTimes(), requestTo(USER_URL))
                .andRespond(withSuccess("{\"id\":\"user_1\",\"external_accounts\":["
                        + "{\"id\":\"eac_B\",\"provider\":\"oauth_github\",\"username\":\"account-B\"},"
                        + "{\"id\":\"eac_A\",\"provider\":\"oauth_github\",\"username\":\"account-A\"}]}", MediaType.APPLICATION_JSON));

        assertThat(client.findGitHubUsername("user_1", "eac_A")).contains("account-A");
    }

    @Test
    @DisplayName("Clerk 사용자 조회가 실패하면 IllegalStateException으로 감싼다")
    void userLookupFailure_wrapped() {
        server.expect(requestTo(USER_URL)).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThatThrownBy(() -> client.findGitHubUsername("user_1", "eac_A")).isInstanceOf(IllegalStateException.class);
    }
}
