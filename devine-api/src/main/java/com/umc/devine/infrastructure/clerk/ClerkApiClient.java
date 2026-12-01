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

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Component
public class ClerkApiClient {

    private static final String CLERK_API_BASE_URL = "https://api.clerk.com/v1";
    private static final Set<String> GITHUB_PROVIDERS = Set.of("oauth_github", "github");

    private final RestClient restClient;
    private final RestClient externalApiRestClient;
    private final Environment env;

    public ClerkApiClient(
            RestClient restClient,
            @Qualifier("externalApiRestClient") RestClient externalApiRestClient,
            Environment env
    ) {
        this.restClient = restClient;
        this.externalApiRestClient = externalApiRestClient;
        this.env = env;
    }

    /**
     * Clerk API를 통해 사용자의 GitHub OAuth Access Token 조회
     *
     * @param clerkUserId Clerk 사용자 ID (user_xxx 형식)
     * @return GitHub Access Token
     * @throws AuthException GitHub 연동 정보가 없거나 API 호출 실패 시
     */
    public String getGitHubAccessToken(String clerkUserId) {
        String clerkSecretKey = env.getProperty("clerk.secret-key");
        String url = CLERK_API_BASE_URL + "/users/" + clerkUserId + "/oauth_access_tokens/oauth_github";

        try {
            List<ClerkOAuthTokenResponse> tokens = restClient.get()
                    .uri(url)
                    .header("Authorization", "Bearer " + clerkSecretKey)
                    .retrieve()
                    .onStatus(HttpStatusCode::is4xxClientError, (request, response) -> {
                        throw new AuthException(AuthErrorReason.GITHUB_TOKEN_NOT_FOUND);
                    })
                    .onStatus(HttpStatusCode::is5xxServerError, (request, response) -> {
                        throw new AuthException(AuthErrorReason.CLERK_API_ERROR);
                    })
                    .body(new ParameterizedTypeReference<>() {});

            if (tokens == null || tokens.isEmpty()) {
                throw new AuthException(AuthErrorReason.GITHUB_TOKEN_NOT_FOUND);
            }

            String accessToken = tokens.get(0).getToken();

            if (accessToken == null || accessToken.isEmpty()) {
                throw new AuthException(AuthErrorReason.GITHUB_TOKEN_NOT_FOUND);
            }

            return accessToken;

        } catch (AuthException e) {
            throw e;
        } catch (Exception e) {
            throw new AuthException(AuthErrorReason.GITHUB_TOKEN_FETCH_FAILED);
        }
    }

    public Optional<String> findGitHubAccessToken(String clerkUserId) {
        String clerkSecretKey = env.getProperty("clerk.secret-key");
        String url = CLERK_API_BASE_URL + "/users/" + clerkUserId + "/oauth_access_tokens/oauth_github";

        List<ClerkOAuthTokenResponse> tokens = externalApiRestClient.get()
                .uri(url)
                .header("Authorization", "Bearer " + clerkSecretKey)
                .exchange((request, response) -> {
                    int status = response.getStatusCode().value();
                    if (status == 404) {
                        return List.of();
                    }
                    if (!response.getStatusCode().is2xxSuccessful()) {
                        throw new IllegalStateException("Clerk GitHub 토큰 조회 실패: HTTP " + status);
                    }
                    List<ClerkOAuthTokenResponse> body = response.bodyTo(new ParameterizedTypeReference<>() {});
                    return body == null ? List.of() : body;
                });

        return tokens.stream()
                .map(ClerkOAuthTokenResponse::getToken)
                .filter(token -> token != null && !token.isEmpty())
                .findFirst();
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
     * external_accounts 중 GitHub 계정의 username을 반환하고, 계정이 없거나 username이 비어 있으면 빈 값을 반환한다.
     *
     * @param clerkUserId Clerk 사용자 ID (user_xxx 형식)
     * @throws IllegalStateException Clerk API 호출 실패 시
     */
    public Optional<String> findGitHubUsername(String clerkUserId) {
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
        return extractGitHubUsername(user);
    }

    /**
     * Clerk 사용자 응답에서 GitHub 외부 계정의 username을 꺼낸다.
     */
    @SuppressWarnings("unchecked")
    static Optional<String> extractGitHubUsername(Map<String, Object> user) {
        if (user == null || !(user.get("external_accounts") instanceof List<?> accounts)) {
            return Optional.empty();
        }

        // 백엔드 API의 provider 값은 oauth_github 형태다. (프론트 SDK는 oauth_ 접두사를 떼고 github로 노출)
        // 응답 형식이 바뀌어도 놓치지 않도록 접두사 없는 github도 함께 허용한다.
        return accounts.stream()
                .filter(Map.class::isInstance)
                .map(account -> (Map<String, Object>) account)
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
