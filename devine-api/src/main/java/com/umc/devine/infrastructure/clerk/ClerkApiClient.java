package com.umc.devine.infrastructure.clerk;

import com.umc.devine.domain.auth.exception.AuthException;
import com.umc.devine.domain.auth.exception.code.AuthErrorReason;
import com.umc.devine.infrastructure.clerk.dto.ClerkOAuthTokenResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Component
public class ClerkApiClient {

    private static final String CLERK_API_BASE_URL = "https://api.clerk.com/v1";
    private static final Set<String> GITHUB_PROVIDERS = Set.of("oauth_github", "github");

    private final RestClient externalApiRestClient;
    private final Environment env;

    public ClerkApiClient(
            @Qualifier("externalApiRestClient") RestClient externalApiRestClient,
            Environment env
    ) {
        this.externalApiRestClient = externalApiRestClient;
        this.env = env;
    }

    /**
     * 연결된 GitHub 계정의 토큰. externalAccountId는 Clerk 외부 계정 ID(eac_xxx)로, 같은 계정의 username을 찾을 때 쓴다.
     */
    public record GitHubToken(String accessToken, String externalAccountId) {}

    /**
     * Clerk API를 통해 사용자의 GitHub OAuth Access Token 조회 (리포트 생성, 레포 동기화용)
     * 토큰 선택과 미연동 판단은 {@link #findGitHubToken(String)}과 같다.
     *
     * @param clerkUserId Clerk 사용자 ID (user_xxx 형식)
     * @return GitHub Access Token
     * @throws AuthException 연동 정보가 없으면 GITHUB_TOKEN_NOT_FOUND, Clerk가 404 외 오류로 응답하면 CLERK_API_ERROR,
     *                       그 밖의 호출 실패(타임아웃 등)는 GITHUB_TOKEN_FETCH_FAILED
     */
    public String getGitHubAccessToken(String clerkUserId) {
        Optional<GitHubToken> token;
        try {
            token = findGitHubToken(clerkUserId);
        } catch (ClerkApiStatusException e) {
            throw new AuthException(AuthErrorReason.CLERK_API_ERROR);
        } catch (Exception e) {
            throw new AuthException(AuthErrorReason.GITHUB_TOKEN_FETCH_FAILED);
        }
        return token.map(GitHubToken::accessToken)
                .orElseThrow(() -> new AuthException(AuthErrorReason.GITHUB_TOKEN_NOT_FOUND));
    }

    /**
     * GitHub 토큰 조회. 연결되지 않았으면 빈 값을 반환한다.
     *
     * @throws IllegalStateException Clerk API 호출 실패 시
     */
    public Optional<String> findGitHubAccessToken(String clerkUserId) {
        return findGitHubToken(clerkUserId).map(GitHubToken::accessToken);
    }

    /**
     * GitHub 토큰과 토큰이 속한 외부 계정 ID 조회.
     * 미연동은 Clerk가 404로 응답했거나 사용 가능한 토큰이 없는 경우뿐이고, 그 밖의 오류(401, 403, 429, 5xx 등)는 예외로 던진다.
     * 토큰이 여러 개면 빈 값이 아닌 첫 번째 토큰을 고른다.
     *
     * @throws IllegalStateException Clerk API 호출 실패 시 (응답 상태 오류는 {@link ClerkApiStatusException})
     */
    public Optional<GitHubToken> findGitHubToken(String clerkUserId) {
        String clerkSecretKey = env.getProperty("clerk.secret-key");
        String url = CLERK_API_BASE_URL + "/users/" + clerkUserId + "/oauth_access_tokens/oauth_github";

        List<ClerkOAuthTokenResponse> tokens;
        try {
            tokens = externalApiRestClient.get()
                    .uri(url)
                    .header("Authorization", "Bearer " + clerkSecretKey)
                    .exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        if (status == 404) {
                            return List.of();
                        }
                        if (!response.getStatusCode().is2xxSuccessful()) {
                            throw new ClerkApiStatusException("Clerk GitHub 토큰 조회 실패: HTTP " + status);
                        }
                        List<ClerkOAuthTokenResponse> body = response.bodyTo(new ParameterizedTypeReference<>() {});
                        return body == null ? List.of() : body;
                    });
        } catch (ClerkApiStatusException e) {
            throw e;
        } catch (RestClientException e) {
            throw new IllegalStateException("Clerk GitHub 토큰 조회 실패: " + e.getMessage(), e);
        }

        return tokens.stream()
                .filter(token -> token != null && token.getToken() != null && !token.getToken().isEmpty())
                .map(token -> new GitHubToken(token.getToken(), token.getExternalAccountId()))
                .findFirst();
    }

    /**
     * Clerk가 404 외 오류 상태로 응답한 경우
     */
    public static class ClerkApiStatusException extends IllegalStateException {
        public ClerkApiStatusException(String message) {
            super(message);
        }
    }

    @SuppressWarnings("unchecked")
    public Optional<String> getPrimaryEmail(String clerkUserId) {
        String clerkSecretKey = env.getProperty("clerk.secret-key");
        String url = CLERK_API_BASE_URL + "/users/" + clerkUserId;

        Map<String, Object> user;
        try {
            user = externalApiRestClient.get()
                    .uri(url)
                    .header("Authorization", "Bearer " + clerkSecretKey)
                    .retrieve()
                    .body(new ParameterizedTypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            throw new IllegalStateException("Clerk 사용자 조회 실패: " + e.getMessage(), e);
        }
        if (user == null) {
            return Optional.empty();
        }

        Object primaryId = user.get("primary_email_address_id");
        Object addresses = user.get("email_addresses");
        if (!(addresses instanceof List<?> list)) {
            return Optional.empty();
        }
        return list.stream()
                .filter(Map.class::isInstance)
                .map(entry -> (Map<String, Object>) entry)
                .filter(entry -> primaryId == null || primaryId.equals(entry.get("id")))
                .map(entry -> entry.get("email_address"))
                .filter(String.class::isInstance)
                .map(String.class::cast)
                .findFirst();
    }

    /**
     * Clerk 사용자 정보에 연결된 GitHub 계정의 username 조회
     * external_accounts 중 토큰이 속한 GitHub 계정의 username을 반환하고,
     * 계정 ID가 없거나, 일치하는 계정이 없거나, username이 비어 있으면 빈 값을 반환한다.
     *
     * @param clerkUserId Clerk 사용자 ID (user_xxx 형식)
     * @param externalAccountId 토큰이 속한 Clerk 외부 계정 ID ({@link GitHubToken#externalAccountId()})
     * @throws IllegalStateException Clerk API 호출 실패 시
     */
    public Optional<String> findGitHubUsername(String clerkUserId, String externalAccountId) {
        if (externalAccountId == null) {
            return Optional.empty();
        }

        String clerkSecretKey = env.getProperty("clerk.secret-key");
        String url = CLERK_API_BASE_URL + "/users/" + clerkUserId;

        Map<String, Object> user;
        try {
            user = externalApiRestClient.get()
                    .uri(url)
                    .header("Authorization", "Bearer " + clerkSecretKey)
                    .retrieve()
                    .body(new ParameterizedTypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            throw new IllegalStateException("Clerk 사용자 조회 실패: " + e.getMessage(), e);
        }
        return extractGitHubUsername(user, externalAccountId);
    }

    /**
     * Clerk 사용자 응답에서 지정한 GitHub 외부 계정의 username을 꺼낸다.
     * GitHub 계정이 여러 개 연결될 수 있으므로 토큰이 속한 계정(externalAccountId)과 ID가 같은 계정만 본다.
     */
    @SuppressWarnings("unchecked")
    static Optional<String> extractGitHubUsername(Map<String, Object> user, String externalAccountId) {
        if (externalAccountId == null || user == null || !(user.get("external_accounts") instanceof List<?> accounts)) {
            return Optional.empty();
        }

        // 백엔드 API의 provider 값은 oauth_github 형태다. (프론트 SDK는 oauth_ 접두사를 떼고 github로 노출)
        // 응답 형식이 바뀌어도 놓치지 않도록 접두사 없는 github도 함께 허용한다.
        return accounts.stream()
                .filter(Map.class::isInstance)
                .map(account -> (Map<String, Object>) account)
                .filter(account -> externalAccountId.equals(account.get("id")))
                .filter(account -> account.get("provider") instanceof String provider
                        && GITHUB_PROVIDERS.contains(provider))
                .map(account -> account.get("username"))
                .filter(String.class::isInstance)
                .map(String.class::cast)
                .filter(username -> !username.isBlank())
                .findFirst();
    }

    public void deleteUser(String clerkUserId) {
        String clerkSecretKey = env.getProperty("clerk.secret-key");
        String url = CLERK_API_BASE_URL + "/users/" + clerkUserId;

        externalApiRestClient.delete()
                .uri(url)
                .header("Authorization", "Bearer " + clerkSecretKey)
                .exchange((request, response) -> {
                    HttpStatusCode status = response.getStatusCode();
                    if (status.is2xxSuccessful() || status.value() == 404) {
                        return null;
                    }
                    throw new IllegalStateException("Clerk 사용자 삭제 실패: HTTP " + status.value());
                });
    }
}
