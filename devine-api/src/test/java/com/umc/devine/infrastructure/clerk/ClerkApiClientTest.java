package com.umc.devine.infrastructure.clerk;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ClerkApiClientTest {

    private static final String ACCOUNT_ID = "eac_github";

    @Test
    @DisplayName("provider가 oauth_github인 외부 계정의 username을 꺼낸다")
    void extractGitHubUsername_oauthGithub() {
        Map<String, Object> user = userWith(
                account("eac_google", "oauth_google", "google-user"),
                account(ACCOUNT_ID, "oauth_github", "octocat")
        );

        assertThat(ClerkApiClient.extractGitHubUsername(user, ACCOUNT_ID)).contains("octocat");
    }

    @Test
    @DisplayName("접두사 없는 github provider도 GitHub 계정으로 인식한다")
    void extractGitHubUsername_github() {
        Map<String, Object> user = userWith(account(ACCOUNT_ID, "github", "octocat"));

        assertThat(ClerkApiClient.extractGitHubUsername(user, ACCOUNT_ID)).contains("octocat");
    }

    @Test
    @DisplayName("GitHub 계정이 없으면 빈 값을 반환한다")
    void extractGitHubUsername_noGithubAccount() {
        Map<String, Object> user = userWith(account(ACCOUNT_ID, "oauth_google", "google-user"));

        assertThat(ClerkApiClient.extractGitHubUsername(user, ACCOUNT_ID)).isEmpty();
    }

    @Test
    @DisplayName("GitHub 계정의 username이 null이거나 공백이면 빈 값을 반환한다")
    void extractGitHubUsername_blankUsername() {
        assertThat(ClerkApiClient.extractGitHubUsername(userWith(account(ACCOUNT_ID, "oauth_github", null)), ACCOUNT_ID)).isEmpty();
        assertThat(ClerkApiClient.extractGitHubUsername(userWith(account(ACCOUNT_ID, "oauth_github", " ")), ACCOUNT_ID)).isEmpty();
    }

    @Test
    @DisplayName("provider가 없는 계정이 섞여 있어도 예외 없이 처리한다")
    void extractGitHubUsername_nullProvider() {
        Map<String, Object> user = userWith(
                account("eac_unknown", null, "unknown"),
                account(ACCOUNT_ID, "oauth_github", "octocat")
        );

        assertThat(ClerkApiClient.extractGitHubUsername(user, ACCOUNT_ID)).contains("octocat");
    }

    @Test
    @DisplayName("external_accounts가 없거나 사용자 응답이 null이면 빈 값을 반환한다")
    void extractGitHubUsername_noExternalAccounts() {
        assertThat(ClerkApiClient.extractGitHubUsername(Map.of("id", "user_1"), ACCOUNT_ID)).isEmpty();
        assertThat(ClerkApiClient.extractGitHubUsername(null, ACCOUNT_ID)).isEmpty();
    }

    @Test
    @DisplayName("GitHub 계정이 여러 개면 토큰이 속한 계정의 username만 꺼낸다")
    void extractGitHubUsername_matchesAccountId() {
        Map<String, Object> user = userWith(
                account("eac_B", "oauth_github", "account-B"),
                account("eac_A", "oauth_github", "account-A")
        );

        assertThat(ClerkApiClient.extractGitHubUsername(user, "eac_A")).contains("account-A");
        assertThat(ClerkApiClient.extractGitHubUsername(user, "eac_C")).isEmpty();
    }

    @Test
    @DisplayName("토큰의 계정 ID를 모르면 다른 계정의 username으로 대체하지 않는다")
    void extractGitHubUsername_nullAccountId() {
        Map<String, Object> user = userWith(account(ACCOUNT_ID, "oauth_github", "octocat"));

        assertThat(ClerkApiClient.extractGitHubUsername(user, null)).isEmpty();
    }

    @SafeVarargs
    private static Map<String, Object> userWith(Map<String, Object>... accounts) {
        return Map.of("id", "user_1", "external_accounts", List.of(accounts));
    }

    // Map.of는 null 값을 허용하지 않으므로 HashMap 사용
    private static Map<String, Object> account(String id, String provider, String username) {
        Map<String, Object> account = new HashMap<>();
        account.put("id", id);
        account.put("provider", provider);
        account.put("username", username);
        return account;
    }
}
